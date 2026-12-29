package dev.kimihakiwi.artprotect;

import java.nio.file.Path;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

final class Journal implements AutoCloseable {
    record Remote(String url, String user, String password) {}
    record Status(boolean ready, boolean mirrorHealthy, int memoryPending, long mirrorPending,
                  long lastLocalSave, long lastMirrorSave, long failures, long rejected) {}

    static final String FIELDS = "event_id,event_time,node_id,world_uuid,world_name,x,y,z,actor_id,actor_name,action_name,target_name,before_data,after_data,detail_data,repairable";
    static final String VALUES = "?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?";
    static final String TABLE = "artprotect_events";
    private final String localUrl;
    private final Path recoveryDirectory;
    private Path retryFile;
    private final AtomicInteger recoveryFiles=new AtomicInteger();
    private final PreSpool preSpool;
    private final ScheduledExecutorService spooler;
    private volatile long recovered;
    private volatile long unresolvedAtStartup;
    private final Remote remote;
    private final int batchSize;
    private final int flushMs;
    private final int mirrorMs;
    private final Logger logger;
    private final BlockingQueue<AuditRecord> pending;
    private final List<AuditRecord> retry = new ArrayList<>();
    private final ScheduledExecutorService writer = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "ArtProtect-journal"));
    private final ScheduledExecutorService replicator = Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "ArtProtect-mirror"));
    private final Semaphore requests = new Semaphore(64);
    private final Semaphore remoteRequests = new Semaphore(4);
    private final AtomicLong failures = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();
    private final AtomicLong queuedChars = new AtomicLong();
    private final AtomicInteger queuedRecords=new AtomicInteger();
    private final int capacity;
    private final AtomicLong lastWarning = new AtomicLong();
    private volatile boolean ready;
    private volatile boolean closed;
    private volatile boolean mirrorHealthy;
    private volatile int retrySize;
    private volatile long mirrorPending = -1;
    private volatile long lastLocalSave;
    private volatile long lastMirrorSave;
    private Connection local;

    Journal(Path file, Remote remote, int capacity, int batchSize, int flushMs, int mirrorMs, Logger logger) {
        this(file,remote,capacity,batchSize,flushMs,mirrorMs,logger,false);
    }
    Journal(Path file, Remote remote, int capacity, int batchSize, int flushMs, int mirrorMs, Logger logger,boolean preSpoolEnabled) {
        this.localUrl = "jdbc:sqlite:" + file.toAbsolutePath();
        this.recoveryDirectory=file.toAbsolutePath().resolveSibling("recovery");
        this.remote = remote;
        this.pending = new ArrayBlockingQueue<>(capacity);
        this.capacity=capacity;
        this.batchSize = batchSize;
        this.flushMs = flushMs;
        this.mirrorMs = mirrorMs;
        this.logger = logger;
        this.preSpool=preSpoolEnabled?new PreSpool(pending,Math.min(capacity,1024),batchSize,recoveryDirectory,recoveryFiles):null;
        this.spooler=preSpoolEnabled?Executors.newSingleThreadScheduledExecutor(r->new Thread(r,"ArtProtect-spool")):null;
    }

    CompletableFuture<Void> start() {
        CompletableFuture<Void> done = new CompletableFuture<>();
        writer.execute(() -> {
            try {
                if (closed) throw new IllegalStateException("Journal closed");
                local = openLocal();
                createLocal(local);
                recover();
                unresolvedAtStartup=countUnresolved(local);
                ready = true;
                if(spooler!=null)spooler.scheduleWithFixedDelay(this::stageSafely,0,Math.min(flushMs,50),TimeUnit.MILLISECONDS);
                writer.scheduleWithFixedDelay(this::flushSafely, flushMs, flushMs, TimeUnit.MILLISECONDS);
                if (remote != null) replicator.scheduleWithFixedDelay(this::mirrorSafely, 0, mirrorMs, TimeUnit.MILLISECONDS);
                done.complete(null);
            } catch (Exception e) {
                fail("Startup", e);
                done.completeExceptionally(e);
            }
        });
        return done;
    }

    private static Connection openDriver(String clazz, String url, Properties props) throws Exception {
        Driver driver = (Driver) Class.forName(clazz).getDeclaredConstructor().newInstance();
        Connection connection = driver.connect(url, props);
        if (connection == null) throw new SQLException("Driver rejected URL");
        return connection;
    }

    private Connection openLocal() throws Exception {
        Connection connection = openDriver("org.sqlite.JDBC", localUrl, new Properties());
        try (Statement s = connection.createStatement()) {
            s.execute("PRAGMA busy_timeout=5000");
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA synchronous=FULL");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return connection;
    }

    private static String columns(String text) {
        return "event_id VARCHAR(36) NOT NULL UNIQUE,event_time BIGINT NOT NULL,node_id VARCHAR(64) NOT NULL,"
            + "world_uuid VARCHAR(36) NOT NULL,world_name VARCHAR(128) NOT NULL,x INT NOT NULL,y INT NOT NULL,z INT NOT NULL,"
            + "actor_id VARCHAR(128) NOT NULL,actor_name VARCHAR(128) NOT NULL,action_name VARCHAR(64) NOT NULL,"
            + "target_name VARCHAR(255) NOT NULL,before_data " + text + " NOT NULL,after_data " + text
            + " NOT NULL,detail_data " + text + " NOT NULL,repairable INT NOT NULL";
    }

    static void createLocal(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(seq INTEGER PRIMARY KEY AUTOINCREMENT," + columns("TEXT") + ",mirrored INT NOT NULL DEFAULT 0)");
            s.execute("CREATE INDEX IF NOT EXISTS ap_time ON " + TABLE + "(event_time)");
            s.execute("CREATE INDEX IF NOT EXISTS ap_location ON " + TABLE + "(world_uuid,x,y,z,event_time)");
            s.execute("CREATE INDEX IF NOT EXISTS ap_actor ON " + TABLE + "(actor_id,event_time)");
            s.execute("CREATE INDEX IF NOT EXISTS ap_mirror ON " + TABLE + "(mirrored,seq)");
            s.execute("CREATE INDEX IF NOT EXISTS ap_action ON " + TABLE + "(action_name,event_time)");
        }
    }

    private static void createRemote(Connection c) throws SQLException {
        try (Statement s = c.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS " + TABLE + "(seq BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,"
                + columns("MEDIUMTEXT") + ",INDEX ap_time(event_time),INDEX ap_location(node_id,world_uuid,x,y,z,event_time),"
                + "INDEX ap_actor(actor_id,event_time)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        }
    }

    private static long weight(AuditRecord record){return 1024L+record.before().length()+record.after().length()+record.detail().length();}

    synchronized boolean offer(AuditRecord record) {
        long weight=weight(record);
        if (!ready || closed || queuedChars.get()+weight>32_000_000L||(preSpool!=null&&queuedRecords.get()>=capacity)) {
            rejected.incrementAndGet();
            warn("Audit queue rejected a record; inspect status immediately.");
            return false;
        }
        queuedChars.addAndGet(weight);queuedRecords.incrementAndGet();
        if (!pending.offer(record)) {
            queuedChars.addAndGet(-weight);queuedRecords.decrementAndGet();
            rejected.incrementAndGet();
            warn("Audit queue rejected a record; inspect status immediately.");
            return false;
        }
        return true;
    }

    private static void bind(PreparedStatement s, AuditRecord r) throws SQLException {
        s.setString(1,r.id()); s.setLong(2,r.time()); s.setString(3,r.node());
        s.setString(4,r.worldId()); s.setString(5,r.worldName());
        s.setInt(6,r.x()); s.setInt(7,r.y()); s.setInt(8,r.z());
        s.setString(9,r.actorId()); s.setString(10,r.actor()); s.setString(11,r.action());
        s.setString(12,r.target()); s.setString(13,r.before()); s.setString(14,r.after());
        s.setString(15,r.detail()); s.setInt(16,r.repairable()?1:0);
    }

    static void insert(Connection c, List<AuditRecord> records, boolean mysql) throws SQLException {
        String suffix = mysql ? " ON DUPLICATE KEY UPDATE event_id=event_id" : " ON CONFLICT(event_id) DO NOTHING";
        c.setAutoCommit(false);
        try (PreparedStatement s = c.prepareStatement("INSERT INTO " + TABLE + "(" + FIELDS + ") VALUES(" + VALUES + ")" + suffix)) {
            for (AuditRecord record : records) { bind(s,record); s.addBatch(); }
            s.executeBatch();
            c.commit();
        } catch (SQLException e) {
            try { c.rollback(); }
            catch (SQLException other) {
                e.addSuppressed(other);
                try { c.close(); } catch(SQLException closing){e.addSuppressed(closing);}
                throw e;
            }
            throw e;
        } finally {
            if(!c.isClosed())c.setAutoCommit(true);
        }
    }

    private void recover() throws Exception {
        List<Path> files=RecoveryBatch.files(recoveryDirectory);
        recoveryFiles.set(files.size());
        for(Path file:files){
            List<AuditRecord> records=RecoveryBatch.load(file);
            insert(local,records,false);
            RecoveryBatch.remove(file);
            recoveryFiles.decrementAndGet();recovered+=records.size();
        }
    }

    private void stageSafely(){
        if(closed||!ready)return;
        try{
            long deadline=System.nanoTime()+25_000_000L;
            for(int i=0;i<8&&preSpool.stage();i++)if(System.nanoTime()>=deadline)break;
        }catch(Exception e){fail("Pre-spool",e);}
    }
    private boolean spoolStopped(){return spooler==null||spooler.isTerminated();}
    private void flush() throws Exception {
        if(retry.isEmpty()){
            if(preSpool==null)pending.drainTo(retry,batchSize);
            else{
                PreSpool.Batch batch=preSpool.poll();
                if(batch!=null){retry.addAll(batch.records());retryFile=batch.file();}
                else if(closed&&spoolStopped()){
                    preSpool.takeStaging(retry);
                    if(retry.isEmpty())pending.drainTo(retry,batchSize);
                }
            }
        }
        retrySize = retry.size();
        if (retry.isEmpty()) return;
        if(retryFile==null){retryFile=RecoveryBatch.save(recoveryDirectory,retry);recoveryFiles.incrementAndGet();}
        insert(local,retry,false);
        RecoveryBatch.remove(retryFile);retryFile=null;recoveryFiles.decrementAndGet();
        queuedChars.addAndGet(-retry.stream().mapToLong(Journal::weight).sum());queuedRecords.addAndGet(-retry.size());
        retry.clear();
        retrySize = 0;
        lastLocalSave = System.currentTimeMillis();
    }

    private void flushSafely() {
        if (closed || !ready) return;
        try {
            if(local==null||local.isClosed()){local=openLocal();createLocal(local);}
            long deadline=System.nanoTime()+25_000_000L;
            for(int i=0;i<8;i++){
                flush();
                if((preSpool==null?pending.isEmpty():!preSpool.hasSaved())||System.nanoTime()>=deadline)break;
            }
        } catch (Exception e) {
            fail("Local save",e);
            if(local!=null){try{local.close();}catch(SQLException closing){fail("Reconnect close",closing);}local=null;}
        }
    }

    private static AuditRecord read(ResultSet r) throws SQLException {
        return new AuditRecord(r.getString("event_id"),r.getLong("event_time"),r.getString("node_id"),
            r.getString("world_uuid"),r.getString("world_name"),r.getInt("x"),r.getInt("y"),r.getInt("z"),
            r.getString("actor_id"),r.getString("actor_name"),r.getString("action_name"),r.getString("target_name"),
            r.getString("before_data"),r.getString("after_data"),r.getString("detail_data"),r.getInt("repairable") != 0);
    }

    private Connection openRemote() throws Exception {
        if(remote==null)throw new IllegalStateException("MySQL mirror is not configured");
        Properties props=new Properties();
        props.setProperty("user",remote.user());
        props.setProperty("password",remote.password());
        props.setProperty("connectTimeout","3000");
        props.setProperty("socketTimeout","5000");
        return openDriver("com.mysql.cj.jdbc.Driver",remote.url(),props);
    }

    CompletableFuture<List<AuditRecord>> networkLookup(AuditQuery q) {
        if(remote==null||!ready||closed||!remoteRequests.tryAcquire())return CompletableFuture.failedFuture(new IllegalStateException("Network lookup unavailable"));
        CompletableFuture<List<AuditRecord>> result=new CompletableFuture<>();
        try {
            replicator.execute(()->{
                try(Connection c=openRemote()){result.complete(query(c,q));}
                catch(Exception e){result.completeExceptionally(e);}
                finally{remoteRequests.release();}
            });
        }catch(RejectedExecutionException e){remoteRequests.release();result.completeExceptionally(e);}
        return result;
    }

    CompletableFuture<Void> persist(List<AuditRecord> records) {
        List<AuditRecord> copy=List.copyOf(records);
        if(!ready||closed||copy.isEmpty()||copy.size()>100||!requests.tryAcquire())return CompletableFuture.failedFuture(new IllegalStateException("Durable write unavailable"));
        CompletableFuture<Void> result=new CompletableFuture<>();
        try {
            writer.execute(()->{
                try{
                    if(local==null||local.isClosed())throw new SQLException("Local journal unavailable");
                    Path saved=RecoveryBatch.save(recoveryDirectory,copy);recoveryFiles.incrementAndGet();
                    insert(local,copy,false);
                    RecoveryBatch.remove(saved);recoveryFiles.decrementAndGet();
                    lastLocalSave=System.currentTimeMillis();
                    result.complete(null);
                }catch(Exception e){fail("Durable write",e);result.completeExceptionally(e);}
                finally{requests.release();}
            });
        }catch(RejectedExecutionException e){requests.release();result.completeExceptionally(e);}
        return result;
    }

    private void mirrorSafely() {
        if (closed || !ready) return;
        try (Connection source = openLocal()) {
            List<AuditRecord> batch = new ArrayList<>();
            try (PreparedStatement s = source.prepareStatement("SELECT " + FIELDS + " FROM " + TABLE + " WHERE mirrored=0 ORDER BY seq LIMIT ?")) {
                s.setInt(1,batchSize);
                try (ResultSet r = s.executeQuery()) {
                    long size=0;
                    while(r.next()){
                        AuditRecord record=read(r);
                        if(!batch.isEmpty()&&size+weight(record)>8_000_000L)break;
                        size+=weight(record);batch.add(record);
                    }
                }
            }
            try (Statement s = source.createStatement(); ResultSet r = s.executeQuery("SELECT COUNT(*) FROM " + TABLE + " WHERE mirrored=0")) {
                if (r.next()) mirrorPending = r.getLong(1);
            }
            try (Connection target = openRemote()) {
                createRemote(target);
                if (!batch.isEmpty()) {
                    insert(target,batch,true);
                    try (PreparedStatement s = source.prepareStatement("UPDATE " + TABLE + " SET mirrored=1 WHERE event_id=?")) {
                        source.setAutoCommit(false);
                        try {
                            for (AuditRecord record:batch) {s.setString(1,record.id());s.addBatch();}
                            s.executeBatch();
                            source.commit();
                        } catch(SQLException e){source.rollback();throw e;}
                    }
                    mirrorPending = Math.max(0,mirrorPending-batch.size());
                    lastMirrorSave = System.currentTimeMillis();
                }
                mirrorHealthy = true;
            }
        } catch(Exception e) {
            mirrorHealthy = false;
            fail("MySQL mirror",e);
        }
    }

    CompletableFuture<List<AuditRecord>> lookup(AuditQuery q) {
        if (!ready || closed || !requests.tryAcquire()) return CompletableFuture.failedFuture(new IllegalStateException("Journal busy"));
        CompletableFuture<List<AuditRecord>> future = new CompletableFuture<>();
        try {
            writer.execute(() -> {
                try { future.complete(query(local,q)); }
                catch(Exception e) {future.completeExceptionally(e);}
                finally {requests.release();}
            });
        } catch(RejectedExecutionException e){requests.release();future.completeExceptionally(e);}
        return future;
    }

    CompletableFuture<Path> export(AuditQuery q,Path directory) {
        if(!ready||closed||!requests.tryAcquire())return CompletableFuture.failedFuture(new IllegalStateException("Export unavailable"));
        CompletableFuture<Path> result=new CompletableFuture<>();
        try{
            writer.execute(()->{
                Path file=null;
                try{
                    List<AuditRecord> rows=query(local,q);
                    java.nio.file.Files.createDirectories(directory);
                    file=directory.resolve("audit-"+UUID.randomUUID()+".jsonl");
                    try(var output=java.nio.file.Files.newBufferedWriter(file,java.nio.charset.StandardCharsets.UTF_8,java.nio.file.StandardOpenOption.CREATE_NEW)){
                        for(AuditRecord r:rows){output.write(AuditExport.json(r));output.newLine();}
                    }
                    result.complete(file);
                }catch(Exception e){
                    if(file!=null)try{java.nio.file.Files.deleteIfExists(file);}catch(java.io.IOException cleanup){e.addSuppressed(cleanup);}
                    result.completeExceptionally(e);
                }finally{requests.release();}
            });
        }catch(RejectedExecutionException e){requests.release();result.completeExceptionally(e);}
        return result;
    }

    CompletableFuture<Map<String,Long>> activity(String node,long since) {
        if(!ready||closed||!requests.tryAcquire())return CompletableFuture.failedFuture(new IllegalStateException("Statistics unavailable"));
        CompletableFuture<Map<String,Long>> result=new CompletableFuture<>();
        try{
            writer.execute(()->{
                try(PreparedStatement s=local.prepareStatement("SELECT action_name,COUNT(*) AS total FROM "+TABLE+" WHERE node_id=? AND event_time>=? GROUP BY action_name ORDER BY total DESC,action_name LIMIT 50")){
                    s.setString(1,node);s.setLong(2,since);
                    Map<String,Long> counts=new LinkedHashMap<>();
                    try(ResultSet rows=s.executeQuery()){while(rows.next())counts.put(rows.getString(1),rows.getLong(2));}
                    result.complete(Collections.unmodifiableMap(counts));
                }catch(Exception e){result.completeExceptionally(e);}
                finally{requests.release();}
            });
        }catch(RejectedExecutionException e){requests.release();result.completeExceptionally(e);}
        return result;
    }

    static List<AuditRecord> query(Connection c, AuditQuery q) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT ").append(FIELDS).append(" FROM ").append(TABLE).append(" WHERE event_time>=?");
        List<Object> params = new ArrayList<>();
        params.add(q.since());
        if(q.id()!=null){sql.append(" AND event_id=?");params.add(q.id());}
        if(q.node()!=null){sql.append(" AND node_id=?");params.add(q.node());}
        if(q.world()!=null){sql.append(" AND (world_uuid=? OR world_name=?)");params.add(q.world());params.add(q.world());}
        if(q.actor()!=null){sql.append(" AND (actor_id=? OR LOWER(actor_name)=?)");params.add(q.actor());params.add(q.actor().toLowerCase(Locale.ROOT));}
        if(q.action()!=null){sql.append(" AND action_name=?");params.add(q.action());}
        if(q.target()!=null){sql.append(" AND LOWER(target_name)=?");params.add(q.target().toLowerCase(Locale.ROOT));}
        if(q.evidence()!=null){
            sql.append(" AND LOWER(detail_data) LIKE ? ESCAPE '!'");
            params.add("%"+q.evidence().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%");
        }
        if(q.bounds()!=null){
            AuditQuery.Bounds b=q.bounds();
            sql.append(" AND x BETWEEN ? AND ? AND y BETWEEN ? AND ? AND z BETWEEN ? AND ?");
            params.addAll(List.of(b.minX(),b.maxX(),b.minY(),b.maxY(),b.minZ(),b.maxZ()));
        }
        if(q.x()!=null){
            sql.append(" AND x BETWEEN ? AND ? AND y BETWEEN ? AND ? AND z BETWEEN ? AND ?");
            for(int value:new int[]{q.x(),q.y(),q.z()}){params.add((long)value-q.radius());params.add((long)value+q.radius());}
        }
        boolean filtered=q.itemFilter()!=null;
        if(filtered){
            sql.append(" AND action_name IN (").append(String.join(",",Collections.nCopies(ItemFilter.ACTIONS.size(),"?"))).append(")");
            params.addAll(ItemFilter.ACTIONS);
        }
        sql.append(" ORDER BY event_time DESC,seq DESC LIMIT ? OFFSET ?");
        params.add(filtered?2001:q.limit());params.add(filtered?0:q.offset());
        try(PreparedStatement s=c.prepareStatement(sql.toString())){
            for(int i=0;i<params.size();i++)s.setObject(i+1,params.get(i));
            if(filtered&&c.getMetaData().getDatabaseProductName().equalsIgnoreCase("MySQL"))s.setFetchSize(Integer.MIN_VALUE);
            List<AuditRecord> result=new ArrayList<>();
            try(ResultSet r=s.executeQuery()){
                long size=0,scannedSize=0;
                int scanned=0,matched=0;
                long deadline=System.nanoTime()+2_000_000_000L;
                while(r.next()){
                    AuditRecord record=read(r);
                    if(filtered){
                        scannedSize+=weight(record);
                        if(++scanned>2000||scannedSize>32_000_000L||System.nanoTime()>deadline)throw new ItemFilter.ScanLimit();
                        if(!q.itemFilter().matches(record)||matched++<q.offset())continue;
                    }
                    size+=weight(record);
                    if(size>8_000_000L)throw new SQLException("Lookup payload exceeds memory limit");
                    result.add(record);
                    if(filtered&&result.size()>=q.limit())break;
                }
            }
            return List.copyOf(result);
        }
    }

    int recoveryFiles(){return recoveryFiles.get();}
    int preSpoolWaiting(){return preSpool==null?0:preSpool.waiting();}
    long recovered(){return recovered;}
    long unresolvedAtStartup(){return unresolvedAtStartup;}

    private static final String UNRESOLVED=" FROM "+TABLE+" i WHERE i.action_name='repair_intent' AND NOT EXISTS (SELECT 1 FROM "+TABLE+" r WHERE r.node_id=i.node_id AND r.action_name IN ('repair','repair_sign','repair_layout','repair_tile_settings','repair_regroup','repair_player_layout','repair_frame_rotation','repair_skipped','repair_ack') AND (instr(char(10)||r.detail_data||char(10),char(10)||'intent='||i.event_id||char(10))>0))";
    static long countUnresolved(Connection c)throws SQLException{
        try(Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT COUNT(*)"+UNRESOLVED)){return r.next()?r.getLong(1):0;}
    }
    CompletableFuture<List<AuditRecord>> unresolved(){
        if(!ready||closed||!requests.tryAcquire())return CompletableFuture.failedFuture(new IllegalStateException("Journal unavailable"));
        CompletableFuture<List<AuditRecord>> result=new CompletableFuture<>();
        try{writer.execute(()->{
            try(Statement s=local.createStatement();ResultSet r=s.executeQuery("SELECT i.*"+UNRESOLVED+" ORDER BY i.seq DESC LIMIT 20")){
                List<AuditRecord> rows=new ArrayList<>();while(r.next())rows.add(read(r));result.complete(List.copyOf(rows));
            }catch(Exception e){result.completeExceptionally(e);}finally{requests.release();}
        });}catch(RejectedExecutionException e){requests.release();result.completeExceptionally(e);}
        return result;
    }

    CompletableFuture<Long> acknowledge(AuditRecord marker,String intent){
        if(!ready||closed||!requests.tryAcquire())return CompletableFuture.failedFuture(new IllegalStateException("Journal unavailable"));
        CompletableFuture<Long> result=new CompletableFuture<>();
        try{writer.execute(()->{
            try{
                try(PreparedStatement s=local.prepareStatement("SELECT COUNT(*)"+UNRESOLVED+" AND i.event_id=? AND i.node_id=?")){
                    s.setString(1,intent);s.setString(2,marker.node());
                    try(ResultSet rows=s.executeQuery()){if(!rows.next()||rows.getLong(1)!=1)throw new SQLException("Intent is not unresolved on this node");}
                }
                Path saved=RecoveryBatch.save(recoveryDirectory,List.of(marker));recoveryFiles.incrementAndGet();
                insert(local,List.of(marker),false);RecoveryBatch.remove(saved);recoveryFiles.decrementAndGet();
                unresolvedAtStartup=countUnresolved(local);result.complete(unresolvedAtStartup);
            }catch(Exception e){result.completeExceptionally(e);}finally{requests.release();}
        });}catch(RejectedExecutionException e){requests.release();result.completeExceptionally(e);}
        return result;
    }

    CompletableFuture<Long> retention(String node,long cutoff,boolean apply){
        if(!ready||closed||!requests.tryAcquire())return CompletableFuture.failedFuture(new IllegalStateException("Journal unavailable"));
        CompletableFuture<Long> result=new CompletableFuture<>();
        try{writer.execute(()->{
            try{result.complete(purge(local,node,cutoff,remote!=null,apply));}
            catch(Exception e){result.completeExceptionally(e);}finally{requests.release();}
        });}catch(RejectedExecutionException e){requests.release();result.completeExceptionally(e);}
        return result;
    }
    static long purge(Connection c,String node,long cutoff,boolean mirror,boolean apply)throws SQLException{
        String filter="node_id=? AND event_time<? AND action_name NOT LIKE 'repair%'"+(mirror?" AND mirrored=1":"");
        String sql=apply?"DELETE FROM "+TABLE+" WHERE seq IN (SELECT seq FROM "+TABLE+" WHERE "+filter+" ORDER BY seq LIMIT 1000)":"SELECT COUNT(*) FROM "+TABLE+" WHERE "+filter;
        try(PreparedStatement s=c.prepareStatement(sql)){
            s.setString(1,node);s.setLong(2,cutoff);
            if(apply)return s.executeUpdate();
            try(ResultSet r=s.executeQuery()){return r.next()?r.getLong(1):0;}
        }
    }

    private void preserveOnShutdown()throws Exception{
        if(!retry.isEmpty()){
            if(retryFile==null){retryFile=RecoveryBatch.save(recoveryDirectory,retry);recoveryFiles.incrementAndGet();}
            queuedChars.addAndGet(-retry.stream().mapToLong(Journal::weight).sum());queuedRecords.addAndGet(-retry.size());retry.clear();retrySize=0;
        }
        if(preSpool!=null&&!spoolStopped())return;
        if(preSpool!=null)preSpool.takeStaging(retry);
        while(!pending.isEmpty()||!retry.isEmpty()){
            if(retry.isEmpty())pending.drainTo(retry,batchSize);retrySize=retry.size();
            RecoveryBatch.save(recoveryDirectory,retry);recoveryFiles.incrementAndGet();
            queuedChars.addAndGet(-retry.stream().mapToLong(Journal::weight).sum());queuedRecords.addAndGet(-retry.size());retry.clear();retrySize=0;
        }
    }

    Status status(){return new Status(ready&&!closed,mirrorHealthy,pending.size()+retrySize+preSpoolWaiting(),remote==null?0:mirrorPending,lastLocalSave,lastMirrorSave,failures.get(),rejected.get());}

    private void fail(String operation,Exception e){
        failures.incrementAndGet();
        String code=e instanceof SQLException s?" SQLState="+s.getSQLState()+" code="+s.getErrorCode():"";
        warn(operation+" failed: "+e.getClass().getSimpleName()+code);
    }

    private void warn(String message){
        long now=System.currentTimeMillis(),old=lastWarning.get();
        if(now-old>=60_000&&lastWarning.compareAndSet(old,now))logger.warning(message);
    }

    @Override public void close(){
        synchronized(this){closed=true;ready=false;}
        replicator.shutdownNow();
        if(spooler!=null){
            spooler.shutdown();
            try{if(!spooler.awaitTermination(3,TimeUnit.SECONDS)){logger.warning("Pre-spool worker still active at shutdown; durable files retained.");spooler.shutdownNow();}}
            catch(InterruptedException e){Thread.currentThread().interrupt();spooler.shutdownNow();}
        }
        try{
            Future<?> finish=writer.submit(()->{
                try{
                    if(local==null||local.isClosed()){local=openLocal();createLocal(local);}
                    while(!retry.isEmpty()||(preSpool!=null&&preSpool.hasSaved())||(spoolStopped()&&(!pending.isEmpty()||(preSpool!=null&&preSpool.staged()>0))))flush();
                }catch(Exception e){fail("Shutdown flush",e);try{preserveOnShutdown();}catch(Exception spool){fail("Shutdown recovery file",spool);}}
                finally{if(local!=null)try{local.close();}catch(SQLException e){fail("Shutdown close",e);}}
            });
            finish.get(10,TimeUnit.SECONDS);
        }catch(InterruptedException e){Thread.currentThread().interrupt();}
        catch(Exception e){fail("Shutdown",e);}
        finally{writer.shutdownNow();}
        if(recoveryFiles.get()>0)logger.warning("Recovery batches retained: "+recoveryFiles.get());
        if(!pending.isEmpty()||retrySize!=0||(preSpool!=null&&preSpool.staged()>0))logger.severe("Unflushed ArtProtect audit records remain in memory.");
    }
}

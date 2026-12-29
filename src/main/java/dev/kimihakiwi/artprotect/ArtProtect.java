package dev.kimihakiwi.artprotect;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.*;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import static dev.kimihakiwi.artprotect.OriginTracker.Actor;

public final class ArtProtect extends JavaPlugin implements Listener,TabExecutor {
    private Journal journal;
    private ArtProtectAPI api;
    private RepairEngine repairs;
    private VaultMonitor vault;
    private EditAuditBridge edits;
    private boolean editBlockObservation;
    private volatile boolean untrackedEdit;
    private TeleportWatch teleportWatch;
    private boolean vaultPolling;
    private int vaultTicks,vaultBatch,teleportSeconds,teleportRadius;
    private String node;
    private final Set<UUID> inspectors=new HashSet<>();
    private final Map<OriginTracker.Key,String> latest=new LinkedHashMap<>(128,0.75f,true);
    private final Map<UUID,String> subjectLatest=new LinkedHashMap<>(128,0.75f,true);
    private final Map<String,String> predecessors=new LinkedHashMap<>();
    private final AtomicLong captureErrors=new AtomicLong();
    private final AtomicLong lastCaptureWarning=new AtomicLong();
    private Set<String> groups=Set.of(),worlds=Set.of(),actors=Set.of(),materials=Set.of(),entities=Set.of(),actions=Set.of(),commands=Set.of(),repairMaterials=Set.of();
    private boolean repairEnabled,signRepairEnabled,layoutRepairEnabled,tileRepairEnabled,regroupRepairEnabled,playerLayoutEnabled,frameRotationEnabled,repairBlocked;
    private int retentionDays;
    private volatile boolean operational;

    @Override public void onEnable(){
        saveDefaultConfig();
        try{
            try{
                int added=ConfigUpgrade.merge(getDataFolder().toPath().resolve("config.yml"),getResource("config.yml"));
                if(added>0){reloadConfig();getLogger().info("Added missing config keys: "+added);}
            }catch(IllegalArgumentException e){getLogger().warning("Configuration merge skipped; original retained. Add missing defaults manually if needed.");}
            catch(java.io.IOException e){throw new IllegalStateException("Cannot safely read or update config.yml",e);}
            catch(org.bukkit.configuration.InvalidConfigurationException e){throw new IllegalArgumentException("Invalid config.yml YAML",e);}
            vaultPolling=flag("economy.vault-polling.enabled");
            vaultTicks=bounded("economy.vault-polling.interval-ticks",20,1200);
            vaultBatch=bounded("economy.vault-polling.players-per-pass",1,20);
            teleportSeconds=bounded("teleport-suspicion.window-seconds",1,120);
            teleportRadius=bounded("teleport-suspicion.radius",1,32);
            node=required("server-id","[A-Za-z0-9_.-]{1,64}");
            String type=required("database.type","(?i)(sqlite|mysql|h2)").toLowerCase(Locale.ROOT);
            if(type.equals("h2"))getLogger().warning("Legacy h2 setting uses SQLite; H2 is not implemented.");
            Journal.Remote remote=null;
            if(type.equals("mysql")){
                String host=required("database.mysql.host","[A-Za-z0-9.-]{1,253}");
                String database=required("database.mysql.database","[A-Za-z0-9_]{1,64}");
                String user=required("database.mysql.user",".{1,128}");
                String ssl=required("database.mysql.ssl-mode","REQUIRED|VERIFY_CA|VERIFY_IDENTITY|DISABLED");
                String password=getConfig().getString("database.mysql.password","");
                remote=new Journal.Remote("jdbc:mysql://"+host+":"+bounded("database.mysql.port",1,65535)+"/"+database+"?sslMode="+ssl,user,password);
            }
            Set<String> g=new HashSet<>();
            for(String key:List.of("blocks","natural","chat","commands","sessions","player-actions","entities","item-actions","containers","automatic-transfer","inventory-snapshot","economy","custom-content","shop","teleport-suspicion","worldedit")){
                if(flag("logs."+key))g.add(key);
            }
            groups=Set.copyOf(g);
            worlds=list("exclusions.worlds");actors=list("exclusions.actors");
            materials=list("exclusions.materials");entities=list("exclusions.entities");
            actions=list("exclusions.actions");commands=list("exclusions.command-prefixes");
            repairMaterials=list("repair.materials");repairEnabled=flag("repair.enabled");
            signRepairEnabled=flag("repair.sign-metadata");
            layoutRepairEnabled=flag("repair.container-layout");
            tileRepairEnabled=flag("repair.tile-settings");
            regroupRepairEnabled=flag("repair.container-regroup");
            playerLayoutEnabled=flag("repair.player-layout");
            frameRotationEnabled=flag("repair.frame-rotation");
            editBlockObservation=flag("worldedit.block-observation");
            retentionDays=bounded("storage.retention-days",0,3650);
            journal=new Journal(getDataFolder().toPath().resolve("journal.db"),remote,bounded("storage.max-pending",256,65536),
                bounded("storage.batch-size",16,2048),bounded("storage.flush-ms",50,5000),bounded("storage.mirror-ms",1000,60000),getLogger());
        }catch(RuntimeException e){
            getLogger().severe("Configuration error: "+e.getMessage());
            getServer().getPluginManager().disablePlugin(this);return;
        }
        PluginCommand command=Objects.requireNonNull(getCommand("artprotect"));
        command.setExecutor(this);command.setTabCompleter(this);
        journal.start().whenComplete((ignored,error)->{
            if(!isEnabled())return;
            Bukkit.getScheduler().runTask(this,()->{
                if(error!=null){getLogger().severe("ArtProtect journal could not start; audit listeners were not enabled.");getServer().getPluginManager().disablePlugin(this);return;}
                operational=true;
                repairs=new RepairEngine(this,journal);
                if(journal.unresolvedAtStartup()>0)getLogger().warning("Incomplete repair intents detected: "+journal.unresolvedAtStartup()+". Repair blocked; use /ap intents.");
                if(retentionDays>0)Bukkit.getScheduler().runTaskTimer(this,()->journal.retention(node,retentionCutoff(),true).whenComplete((count,failure)->{
                    if(failure!=null)getLogger().warning("Local retention pass failed.");
                }),1200L,1200L);
                getServer().getPluginManager().registerEvents(new AuditListener(this),this);
                if(playerLayoutEnabled||frameRotationEnabled)getServer().getPluginManager().registerEvents(new SubjectObserver(this),this);
                getServer().getPluginManager().registerEvents(this,this);
                api=new ArtProtectAPI(this);
                if(enabled("teleport-suspicion")){
                    teleportWatch=new TeleportWatch(this,teleportSeconds,teleportRadius);
                    getServer().getPluginManager().registerEvents(teleportWatch,this);
                }
                new OptionalHooks(this,api).register();
                edits=new EditAuditBridge(this);edits.register();
                if(vaultPolling&&enabled("economy")){vault=new VaultMonitor(this,api,vaultBatch);vault.start(vaultTicks);}
                getServer().getServicesManager().register(ArtProtectAPI.class,api,this,ServicePriority.Normal);
                getLogger().info("ArtProtect audit journal ready. Paper "+Bukkit.getMinecraftVersion()+".");
            });
        });
    }

    private String required(String path,String pattern){
        Object raw=getConfig().get(path);
        if(!(raw instanceof String s)||!s.matches(pattern))throw new IllegalArgumentException("Invalid configuration: "+path);
        return s;
    }

    private boolean flag(String path){
        Object raw=getConfig().get(path);
        if(!(raw instanceof Boolean b))throw new IllegalArgumentException("Expected boolean: "+path);
        return b;
    }

    private int bounded(String path,int min,int max){
        Object raw=getConfig().get(path);
        if(!(raw instanceof Integer i)||i<min||i>max)throw new IllegalArgumentException("Invalid configuration: "+path);
        return i;
    }

    private Set<String> list(String path){
        Object raw=getConfig().get(path);
        if(!(raw instanceof List<?> values)||values.stream().anyMatch(v->!(v instanceof String)))throw new IllegalArgumentException("Expected string list: "+path);
        Set<String> result=new HashSet<>();
        for(String s:getConfig().getStringList(path))if(!s.isBlank())result.add(normal(s.trim()));
        return Set.copyOf(result);
    }

    private static String normal(String s){return s.toLowerCase(Locale.ROOT);}
    private static String material(String s){return normal(s).replace("minecraft:","").split("\\[",2)[0];}
    boolean enabled(String category){return operational&&groups.contains(category);}
    String node(){return node;}
    TeleportWatch teleportWatch(){return teleportWatch;}

    boolean excludedCommand(String text){
        String first=normal(text.trim().split("\\s+",2)[0]);
        int colon=first.indexOf(':');
        String unqualified=colon>=0?"/"+first.substring(colon+1):first;
        for(String prefix:commands)if(first.equals(prefix)||unqualified.equals(prefix))return true;
        return false;
    }

    void captureFailure(Throwable e){
        captureErrors.incrementAndGet();
        long now=System.currentTimeMillis(),old=lastCaptureWarning.get();
        if(now-old>=60_000&&lastCaptureWarning.compareAndSet(old,now))
            getLogger().warning("State capture incomplete: "+e.getClass().getSimpleName());
    }

    boolean log(String category,Actor actor,Location l,String action,String target,String before,String after,String detail,boolean repairable){
        if(!enabled(category))return false;
        if(l!=null&&l.getWorld()!=null&&(worlds.contains(normal(l.getWorld().getName()))||worlds.contains(l.getWorld().getUID().toString())))return false;
        if(actors.contains(normal(actor.id()))||actors.contains(normal(actor.name()))||actions.contains(normal(action)))return false;
        if(materials.contains(material(target))||(!before.isEmpty()&&materials.contains(material(before)))||(!after.isEmpty()&&materials.contains(material(after))))return false;
        if(category.equals("entities")&&entities.contains(material(target)))return false;
        try{
            AuditRecord r=newRecord(actor,l,action,target,before,after,detail,repairable);
            boolean accepted=journal.offer(r);
            if(SubjectRepair.record(r))rememberSubject(SubjectRepair.subject(after),accepted?r.id():"rejected");
            else if(l!=null&&l.getWorld()!=null&&!before.isEmpty()&&!after.isEmpty())remember(l,accepted?r.id():"rejected");
            return accepted;
        }catch(RuntimeException e){captureFailure(e);return false;}
    }

    AuditRecord newRecord(Actor a,Location l,String action,String target,String before,String after,String detail,boolean repairable){
        World w=l==null?null:l.getWorld();
        return new AuditRecord(UUID.randomUUID().toString(),System.currentTimeMillis(),node,w==null?"":w.getUID().toString(),w==null?"":w.getName(),
            l==null?0:l.getBlockX(),l==null?0:l.getBlockY(),l==null?0:l.getBlockZ(),a.id(),a.name(),action,target,before,after,detail,repairable);
    }

    void rememberSubject(UUID subject,String id){
        subjectLatest.put(subject,id);
        while(subjectLatest.size()>100_000)subjectLatest.remove(subjectLatest.keySet().iterator().next());
    }
    void invalidateSubject(UUID id){subjectLatest.remove(id);}
    boolean currentSubject(UUID id,String record){return record.equals(subjectLatest.get(id));}
    void remember(Location l,String id){
        latest.put(OriginTracker.Key.of(l),id);
        while(latest.size()>100_000)latest.remove(latest.keySet().iterator().next());
    }

    CompletableFuture<List<AuditRecord>> lookup(AuditQuery query){
        if(!operational)return CompletableFuture.failedFuture(new IllegalStateException("ArtProtect not ready"));
        return journal.lookup(query);
    }

    CompletableFuture<List<AuditRecord>> lookupNetwork(AuditQuery query){
        if(!operational)return CompletableFuture.failedFuture(new IllegalStateException("ArtProtect not ready"));
        return journal.networkLookup(query);
    }

    private boolean externalAllowed(AuditRecord record){
        if(!operational||!record.node().equals(node)||record.repairable())return false;
        if(!record.action().startsWith("external:")&&!record.action().equals("economy"))return false;
        if(record.action().equals("economy")&&!enabled("economy"))return false;
        if(actors.contains(normal(record.actorId()))||actors.contains(normal(record.actor()))||actions.contains(normal(record.action()))||
            worlds.contains(normal(record.worldName()))||worlds.contains(record.worldId())||materials.contains(material(record.target())))return false;
        return true;
    }

    boolean external(AuditRecord record){return externalAllowed(record)&&journal.offer(record);}
    CompletableFuture<Void> externalDurable(AuditRecord record){
        if(!externalAllowed(record))return CompletableFuture.failedFuture(new IllegalArgumentException("External record rejected"));
        return journal.persist(List.of(record));
    }

    @Override public void onDisable(){
        if(edits!=null)edits.close();
        operational=false;
        getServer().getServicesManager().unregisterAll(this);
        inspectors.clear();latest.clear();subjectLatest.clear();predecessors.clear();if(repairs!=null)repairs.clear();
        if(journal!=null)journal.close();
    }

    void stopInspect(UUID id){if(vault!=null)vault.forget(id);inspectors.remove(id);if(repairs!=null)repairs.forget(id);}
    void invalidate(Location l){remember(l,"unverified");}
    boolean readyForRepair(){
        Journal.Status s=journal.status();
        return operational&&repairEnabled&&!repairBlocked&&!untrackedEdit&&journal.unresolvedAtStartup()==0&&s.ready()&&s.rejected()==0&&s.failures()==0&&captureErrors.get()==0
            &&groups.contains("blocks")&&groups.contains("natural")&&worlds.isEmpty()&&actors.isEmpty()&&materials.isEmpty()&&actions.isEmpty();
    }
    String latestRecord(Location l){return latest.get(OriginTracker.Key.of(l));}
    void linkRecorded(Location l,String previous){
        String current=latestRecord(l);
        if(previous==null||previous.length()!=36||current==null||current.length()!=36||current.equals(previous))return;
        predecessors.put(current,previous);
        while(predecessors.size()>100_000)predecessors.remove(predecessors.keySet().iterator().next());
    }
    String predecessor(String id){return predecessors.get(id);}
    boolean currentRecord(Location l,String id){return id.equals(latest.get(OriginTracker.Key.of(l)));}
    boolean canRepair(Player p){return p.isOnline()&&(p.hasPermission("artprotect.admin")||p.hasPermission("artprotect.repair"));}
    boolean isRepairEnabled(){return repairEnabled;}
    boolean signRepairEnabled(){return signRepairEnabled;}
    boolean layoutRepairEnabled(){return layoutRepairEnabled;}
    boolean regroupRepairEnabled(){return regroupRepairEnabled;}
    boolean containerRepairEnabled(){return layoutRepairEnabled||regroupRepairEnabled;}
    boolean playerLayoutEnabled(){return playerLayoutEnabled;}
    boolean frameRotationEnabled(){return frameRotationEnabled&&entities.isEmpty();}
    boolean tileRepairEnabled(){return tileRepairEnabled;}
    void blockRepairs(){repairBlocked=true;}
    boolean editBlockObservation(){return editBlockObservation;}
    void markUntrackedEdit(){if(repairEnabled)untrackedEdit=true;}
    void logEditSession(Actor actor,String world,String action,String target,String detail){
        World loaded=Bukkit.getWorld(world);
        if(worlds.contains(normal(world))||(loaded!=null&&worlds.contains(loaded.getUID().toString())))return;
        // Session positions are unknown: no fictitious world coordinate. / 세션 좌표 없음.
        log("worldedit",actor,null,action,target,"","",detail,false);
    }
    private long retentionCutoff(){return System.currentTimeMillis()-retentionDays*86_400_000L;}
    boolean allowed(Material m){return m.isAir()||Set.of("STONE","COBBLESTONE","DIRT","GRASS_BLOCK","NETHERRACK","DEEPSLATE","ANDESITE","DIORITE","GRANITE").contains(m.name())&&repairMaterials.contains(normal(m.name()));}
    private boolean permit(CommandSender s,String permission){
        if(s.hasPermission("artprotect.admin")||s.hasPermission("artprotect."+permission))return true;
        s.sendMessage("ArtProtect: permission denied.");return false;
    }
    void sync(Runnable r){if(isEnabled())Bukkit.getScheduler().runTask(this,r);}
    private void error(CommandSender sender){sender.sendMessage("ArtProtect: lookup failed or journal busy.");}
    private void error(CommandSender sender,Throwable failure){
        Throwable cause=failure instanceof CompletionException&&failure.getCause()!=null?failure.getCause():failure;
        if(cause instanceof ItemFilter.ScanLimit)sender.sendMessage("ArtProtect: item search limit reached; narrow t:, u:, a: or r:.");
        else error(sender);
    }
    private void show(CommandSender sender,List<AuditRecord> records){
        if(records.isEmpty()){sender.sendMessage("ArtProtect: no matching records.");return;}
        for(AuditRecord r:records){
            String where=Set.of("worldedit_session","fawe_session","worldedit_capture_limit").contains(r.action())?" (location not recorded)":"/"+r.worldName()+" "+r.x()+","+r.y()+","+r.z();
            sender.sendMessage("["+java.time.Instant.ofEpochMilli(r.time())+"] "+r.actor()+" "+r.action()+" "+r.target()+" @ "+r.node()+where+" #"+r.id());
        }
    }

    @EventHandler(priority=EventPriority.LOWEST)
    public void inspect(PlayerInteractEvent e){
        if(!inspectors.contains(e.getPlayer().getUniqueId()))return;
        if(!e.getPlayer().hasPermission("artprotect.inspect")&&!e.getPlayer().hasPermission("artprotect.admin")){
            inspectors.remove(e.getPlayer().getUniqueId());return;
        }
        if(e.getClickedBlock()==null||e.getHand()!=org.bukkit.inventory.EquipmentSlot.HAND||
            (e.getAction()!=Action.LEFT_CLICK_BLOCK&&e.getAction()!=Action.RIGHT_CLICK_BLOCK))return;
        e.setCancelled(true);
        Block b=e.getClickedBlock();
        AuditQuery q=new AuditQuery(null,node,b.getWorld().getUID().toString(),null,null,null,0,b.getX(),b.getY(),b.getZ(),0,10,0);
        lookup(q).whenComplete((rows,failure)->sync(()->{if(failure!=null)error(e.getPlayer());else show(e.getPlayer(),rows);}));
    }

    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        String sub=args.length==0?"help":normal(args[0]);
        if(!operational&&!Set.of("help","stats","status").contains(sub)){sender.sendMessage("ArtProtect: journal not ready.");return true;}
        try{
            switch(sub){
                case "help"->sender.sendMessage("/ap lookup u:<player> t:<1h> r:<radius|#world|#global|#we> a:<action> i:<target> w:<world> p:<page> | item:<material> name:<text> lore:<text> ench:<key> qty:<1-64> | /ap inspect | /ap detail <uuid> | /ap stats db | /ap rollback <uuid> [confirm] | /ap plan u:<player> t:<1h> r:<radius> | /ap apply <token> | /ap markers | /ap network n:<server> | /ap export t:1h p:1 | /ap stats activity [24h] | /ap intents | /ap ack-intent <uuid> confirm | /ap retention");
                case "stats","status"->{
                    if(!permit(sender,"status"))return true;
                    if(journal==null){sender.sendMessage("ArtProtect: journal unavailable.");return true;}
                    if(args.length>=2&&args[1].equalsIgnoreCase("activity")){
                        if(!permit(sender,"lookup"))return true;
                        long since=Math.max(0,System.currentTimeMillis()-(args.length==3?duration(args[2]):86_400_000L));
                        journal.activity(node,since).whenComplete((counts,failure)->sync(()->{
                            if(failure!=null){error(sender);return;}
                            sender.sendMessage("ArtProtect: committed activity counts (top 50 action types)");
                            counts.forEach((action,count)->sender.sendMessage(action+": "+count));
                        }));
                        return true;
                    }
                    Journal.Status status=journal.status();
                    sender.sendMessage("ArtProtect: ready="+status.ready()+", memoryPending="+status.memoryPending()+", mirrorHealthy="+status.mirrorHealthy()+", mirrorPending="+status.mirrorPending());
                    sender.sendMessage("lastLocalSave="+status.lastLocalSave()+", lastMirrorSave="+status.lastMirrorSave()+", failures="+status.failures()+", rejected="+status.rejected()+", captureErrors="+captureErrors.get());
                    sender.sendMessage("recoveryFiles="+journal.recoveryFiles()+", recovered="+journal.recovered()+", unresolvedAtStartup="+journal.unresolvedAtStartup()+", repairBlocked="+repairBlocked+", untrackedEdit="+untrackedEdit);
                }
                case "intents"->{
                    if(!permit(sender,"repair"))return true;
                    journal.unresolved().whenComplete((rows,failure)->sync(()->{
                        if(failure!=null){error(sender);return;}
                        sender.sendMessage("Unresolved repair intents (up to 20; never replay automatically):");show(sender,rows);
                    }));
                }
                case "ack-intent"->{
                    if(!permit(sender,"admin"))return true;
                    if(args.length!=3||!args[2].equalsIgnoreCase("confirm"))throw new IllegalArgumentException("Usage: /ap ack-intent <uuid> confirm (only after manual world inspection)");
                    if(journal.unresolvedAtStartup()==0){sender.sendMessage("No startup-blocking intent to acknowledge. Restart after inspecting a failed current-session repair.");return true;}
                    String id=UUID.fromString(args[1]).toString();
                    Actor operator=sender instanceof Player p?AuditListener.actor(p):Actor.natural("=console");
                    AuditRecord marker=newRecord(operator,null,"repair_ack","MANUAL_REVIEW","","","intent="+id,false);
                    journal.acknowledge(marker,id).whenComplete((remaining,failure)->sync(()->{
                        if(failure!=null){error(sender);return;}
                        sender.sendMessage("Intent acknowledged without changing the world. Remaining unresolved: "+remaining);
                    }));
                }
                case "retention"->{
                    if(!permit(sender,"admin"))return true;
                    if(retentionDays==0){sender.sendMessage("Local retention disabled (storage.retention-days: 0).");return true;}
                    journal.retention(node,retentionCutoff(),false).whenComplete((count,failure)->sync(()->{
                        if(failure!=null)error(sender);else sender.sendMessage("Local retention eligible records: "+count+"; automatic batches of up to 1000 per minute. MySQL and repair evidence are retained.");
                    }));
                }
                case "inspect","i"->{
                    if(!permit(sender,"inspect"))return true;
                    if(!(sender instanceof Player p)){sender.sendMessage("Players only.");return true;}
                    boolean on=inspectors.add(p.getUniqueId());
                    if(!on)inspectors.remove(p.getUniqueId());
                    p.sendMessage("ArtProtect inspect: "+(on?"on":"off"));
                }
                case "lookup","l"->{
                    if(!permit(sender,"lookup"))return true;
                    AuditQuery q=parseQuery(sender,Arrays.copyOfRange(args,1,args.length),false);
                    lookup(q).whenComplete((rows,failure)->sync(()->{if(failure!=null)error(sender,failure);else show(sender,rows);}));
                }
                case "export"->{
                    if(!permit(sender,"export"))return true;
                    AuditQuery q=parseQuery(sender,Arrays.copyOfRange(args,1,args.length),false);
                    AuditQuery page=new AuditQuery(null,node,q.world(),q.actor(),q.action(),q.target(),q.since(),q.x(),q.y(),q.z(),q.radius(),200,q.offset()*20,q.evidence(),q.bounds(),q.itemFilter());
                    journal.export(page,getDataFolder().toPath().resolve("exports")).whenComplete((file,failure)->sync(()->{
                        if(failure!=null){error(sender,failure);return;}
                        sender.sendMessage("ArtProtect: export saved to exports/"+file.getFileName());
                    }));
                }
                case "network"->{
                    if(!permit(sender,"network"))return true;
                    AuditQuery q=parseQuery(sender,Arrays.copyOfRange(args,1,args.length),true);
                    sender.sendMessage("ArtProtect: committed MySQL mirror records only; recent local records may be absent.");
                    journal.networkLookup(q).whenComplete((rows,failure)->sync(()->{if(failure!=null)error(sender,failure);else show(sender,rows);}));
                }
                case "plan"->{
                    if(!permit(sender,"repair"))return true;
                    if(!(sender instanceof Player p)){sender.sendMessage("Players only.");return true;}
                    AuditQuery q=parseQuery(sender,Arrays.copyOfRange(args,1,args.length),false);
                    if((q.x()==null&&q.bounds()==null)||q.radius()>64||q.actor()==null||q.offset()!=0||q.since()<System.currentTimeMillis()-86_400_000L-1000L)
                        throw new IllegalArgumentException("Plan requires u:<player>, r:0..64 or #we, time <= 24h and page 1");
                    repairs.preview(p,new AuditQuery(null,node,q.world(),q.actor(),q.action(),q.target(),q.since(),q.x(),q.y(),q.z(),q.radius(),101,0,q.evidence(),q.bounds(),q.itemFilter()),null,false);
                }
                case "markers"->{
                    if(!permit(sender,"repair"))return true;
                    if(!(sender instanceof Player p))throw new IllegalArgumentException("Players only.");
                    repairs.markers(p);
                }
                case "apply"->{
                    if(!permit(sender,"repair"))return true;
                    if(!(sender instanceof Player p)||args.length!=2)throw new IllegalArgumentException("Usage: /ap apply <token>");
                    repairs.apply(p,args[1],null);
                }
                case "detail"->{
                    if(!permit(sender,"detail"))return true;
                    if(args.length!=2)throw new IllegalArgumentException("Usage: /ap detail <uuid>");
                    lookup(byId(args[1])).whenComplete((rows,failure)->sync(()->{
                        if(failure!=null){error(sender);return;}
                        show(sender,rows);
                        if(!rows.isEmpty()){
                            AuditRecord r=rows.getFirst();
                            sender.sendMessage("Before: "+r.before()+" | After: "+r.after());
                            String d=r.detail();sender.sendMessage(d.substring(0,Math.min(2000,d.length())));
                            if(d.length()>2000)sender.sendMessage("Detail truncated; full evidence remains in the journal.");
                        }
                    }));
                }
                case "rollback","undo","restore"->{
                    if(!permit(sender,"repair"))return true;
                    if(!(sender instanceof Player p)){sender.sendMessage("Players only.");return true;}
                    if(args.length<2||args.length>3||(args.length==3&&!args[2].equalsIgnoreCase("confirm")))throw new IllegalArgumentException("Usage: /ap "+sub+" <uuid> [confirm]");
                    AuditQuery q=byId(args[1]);
                    if(args.length==3)repairs.apply(p,null,q.id());
                    else repairs.preview(p,q,q.id(),!sub.equals("rollback"));
                }
                default->sender.sendMessage("ArtProtect: unknown command. Use /ap help.");
            }
        }catch(IllegalArgumentException e){sender.sendMessage("ArtProtect: "+e.getMessage());}
        return true;
    }

    CompletableFuture<RepairPreview> previewRepair(UUID operator,String recordId){
        if(!Bukkit.isPrimaryThread()||!operational||repairs==null)return CompletableFuture.failedFuture(new IllegalStateException("Call repair API on the active server thread"));
        Player player=Bukkit.getPlayer(operator);
        if(player==null||!canRepair(player))return CompletableFuture.failedFuture(new SecurityException("Online repair operator required"));
        try{return repairs.preview(player,byId(recordId),UUID.fromString(recordId).toString(),false);}
        catch(IllegalArgumentException e){return CompletableFuture.failedFuture(e);}
    }
    CompletableFuture<RepairResult> applyRepair(UUID operator,String token){
        if(!Bukkit.isPrimaryThread()||!operational||repairs==null)return CompletableFuture.failedFuture(new IllegalStateException("Call repair API on the active server thread"));
        Player player=Bukkit.getPlayer(operator);
        if(player==null||!canRepair(player))return CompletableFuture.failedFuture(new SecurityException("Online repair operator required"));
        return repairs.apply(player,token,null);
    }

    private AuditQuery byId(String value){
        String id=UUID.fromString(value).toString();
        return new AuditQuery(id,node,null,null,null,null,0,null,null,null,0,1,0);
    }

    private AuditQuery parseQuery(CommandSender sender,String[] args,boolean network){
        String actor=null,action=null,target=null,world=null,evidence=null,searchNode=network?null:node;
        long since=System.currentTimeMillis()-3_600_000;
        Integer x=null,y=null,z=null;int radius=0,page=1;
        AuditQuery.Bounds bounds=null;
        String item=null,itemName=null,itemLore=null,enchant=null;
        Integer min=null,max=null;
        for(String arg:ItemFilter.arguments(args)){
            String[] pair=arg.split(":",2);
            if(pair.length!=2||pair[1].isBlank())throw new IllegalArgumentException("Invalid lookup filter: "+arg);
            switch(normal(pair[0])){
                case "n"->{if(!network)throw new IllegalArgumentException("Server filter requires /ap network");searchNode=pair[1];}
                case "u"->actor=pair[1];
                case "a"->action=normal(pair[1]);
                case "i"->target=pair[1];
                case "q"->evidence=pair[1];
                case "item"->item=pair[1];
                case "name"->itemName=pair[1];
                case "lore"->itemLore=pair[1];
                case "ench"->enchant=pair[1];
                case "qty"->{
                    String[] range=pair[1].split("-",-1);
                    if(range.length>2)throw new IllegalArgumentException("Use qty:8 or qty:1-64");
                    min=Integer.parseInt(range[0]);max=range.length==1?min:Integer.parseInt(range[1]);
                }
                case "w"->{if(bounds!=null)throw new IllegalArgumentException("Do not combine w: and #we");world=pair[1];}
                case "p"->page=Integer.parseInt(pair[1]);
                case "t"->since=Math.max(0,System.currentTimeMillis()-duration(pair[1]));
                case "r"->{
                    bounds=null;
                    if(pair[1].equalsIgnoreCase("#global")){world=null;x=y=z=null;radius=0;break;}
                    if(!(sender instanceof Player p))throw new IllegalArgumentException("Radius requires a player");
                    if(pair[1].equalsIgnoreCase("#we")){
                        if(network)throw new IllegalArgumentException("Selection is local only");
                        if(Arrays.stream(args).anyMatch(arg2->arg2.regionMatches(true,0,"w:",0,2)))throw new IllegalArgumentException("Do not combine w: and #we");
                        SelectionBridge.Selection selected=SelectionBridge.read(p);
                        world=selected.world();bounds=selected.bounds();x=y=z=null;radius=0;break;
                    }
                    Location l=p.getLocation();world=l.getWorld().getUID().toString();
                    if(pair[1].equalsIgnoreCase("#world")){x=y=z=null;radius=0;break;}
                    radius=Integer.parseInt(pair[1]);x=l.getBlockX();y=l.getBlockY();z=l.getBlockZ();
                }
                default->throw new IllegalArgumentException("Unsupported filter: "+pair[0]);
            }
        }
        if(page<1||page>10_001)throw new IllegalArgumentException("Invalid page");
        if(x!=null&&network)throw new IllegalArgumentException("Use w:<world> for network lookup");
        ItemFilter filter=item!=null||itemName!=null||itemLore!=null||enchant!=null||min!=null?new ItemFilter(item,itemName,itemLore,enchant,min,max):null;
        return new AuditQuery(null,searchNode,world,actor,action,target,since,x,y,z,radius,10,(page-1)*10,evidence,bounds,filter);
    }

    static long duration(String input){
        Matcher m=Pattern.compile("(\\d+)([smhdw])",Pattern.CASE_INSENSITIVE).matcher(input);
        int end=0;long result=0;
        try{
            while(m.find()){
                if(m.start()!=end)throw new IllegalArgumentException("Invalid duration");
                long unit=switch(normal(m.group(2))){case "s"->1000L;case "m"->60_000L;case "h"->3_600_000L;case "d"->86_400_000L;default->604_800_000L;};
                result=Math.addExact(result,Math.multiplyExact(Long.parseLong(m.group(1)),unit));end=m.end();
            }
        }catch(ArithmeticException e){throw new IllegalArgumentException("Invalid duration",e);}
        if(end!=input.length()||result<1||result>315_360_000_000L)throw new IllegalArgumentException("Invalid duration");
        return result;
    }

    @Override public List<String> onTabComplete(CommandSender sender,Command command,String alias,String[] args){
        if(args.length==1)return List.of("help","lookup","network","inspect","detail","stats","rollback","restore","undo","plan","apply","markers","export","intents","ack-intent","retention").stream().filter(s->s.startsWith(normal(args[0]))).toList();
        if(args.length>=2&&List.of("lookup","network","plan","export").contains(normal(args[0])))return List.of("u:","t:1h","r:10","r:#world","r:#global","r:#we","a:","i:","q:","item:","name:","lore:","ench:","qty:1-64","w:","n:","p:1").stream().filter(s->s.startsWith(normal(args[args.length-1]))).toList();
        if(args.length==2&&args[0].equalsIgnoreCase("stats"))return List.of("db","activity");
        if(args.length==3&&List.of("rollback","restore","undo").contains(normal(args[0])))return List.of("confirm");
        return List.of();
    }
}

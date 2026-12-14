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
    private String node;
    private final Set<UUID> inspectors=new HashSet<>();
    private final Map<OriginTracker.Key,String> latest=new LinkedHashMap<>(128,0.75f,true);
    private final AtomicLong captureErrors=new AtomicLong();
    private final AtomicLong lastCaptureWarning=new AtomicLong();
    private Set<String> groups=Set.of(),worlds=Set.of(),actors=Set.of(),materials=Set.of(),entities=Set.of(),actions=Set.of(),commands=Set.of(),repairMaterials=Set.of();
    private boolean repairEnabled;
    private volatile boolean operational;

    @Override public void onEnable(){
        saveDefaultConfig();
        try{
            node=required("server-id","[A-Za-z0-9_.-]{1,64}");
            String type=required("database.type","(?i)(sqlite|mysql|h2)").toLowerCase(Locale.ROOT);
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
            for(String key:List.of("blocks","natural","chat","commands","sessions","player-actions","entities","item-actions","containers","automatic-transfer","inventory-snapshot","economy","custom-content","shop")){
                if(getConfig().getBoolean("logs."+key))g.add(key);
            }
            groups=Set.copyOf(g);
            worlds=list("exclusions.worlds");actors=list("exclusions.actors");
            materials=list("exclusions.materials");entities=list("exclusions.entities");
            actions=list("exclusions.actions");commands=list("exclusions.command-prefixes");
            repairMaterials=list("repair.materials");repairEnabled=getConfig().getBoolean("repair.enabled");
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
                getServer().getPluginManager().registerEvents(new AuditListener(this),this);
                getServer().getPluginManager().registerEvents(this,this);
                api=new ArtProtectAPI(this);
                new OptionalHooks(this,api).register();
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

    private int bounded(String path,int min,int max){
        Object raw=getConfig().get(path);
        if(!(raw instanceof Integer i)||i<min||i>max)throw new IllegalArgumentException("Invalid configuration: "+path);
        return i;
    }

    private Set<String> list(String path){
        Set<String> result=new HashSet<>();
        for(String s:getConfig().getStringList(path))if(!s.isBlank())result.add(normal(s.trim()));
        return Set.copyOf(result);
    }

    private static String normal(String s){return s.toLowerCase(Locale.ROOT);}
    private static String material(String s){return normal(s).replace("minecraft:","").split("\\[",2)[0];}
    boolean enabled(String category){return operational&&groups.contains(category);}
    String node(){return node;}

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
            if(l!=null&&l.getWorld()!=null&&!before.isEmpty()&&!after.isEmpty())remember(l,accepted?r.id():"rejected");
            return accepted;
        }catch(RuntimeException e){captureFailure(e);return false;}
    }

    private AuditRecord newRecord(Actor a,Location l,String action,String target,String before,String after,String detail,boolean repairable){
        World w=l==null?null:l.getWorld();
        return new AuditRecord(UUID.randomUUID().toString(),System.currentTimeMillis(),node,w==null?"":w.getUID().toString(),w==null?"":w.getName(),
            l==null?0:l.getBlockX(),l==null?0:l.getBlockY(),l==null?0:l.getBlockZ(),a.id(),a.name(),action,target,before,after,detail,repairable);
    }

    private void remember(Location l,String id){
        latest.put(OriginTracker.Key.of(l),id);
        while(latest.size()>100_000)latest.remove(latest.keySet().iterator().next());
    }

    CompletableFuture<List<AuditRecord>> lookup(AuditQuery query){
        if(!operational)return CompletableFuture.failedFuture(new IllegalStateException("ArtProtect not ready"));
        return journal.lookup(query);
    }

    boolean external(AuditRecord record){
        if(!operational||!record.node().equals(node)||record.repairable())return false;
        if(!record.action().startsWith("external:")&&!record.action().equals("economy"))return false;
        if(record.action().equals("economy")&&!enabled("economy"))return false;
        if(actors.contains(normal(record.actorId()))||actors.contains(normal(record.actor()))||actions.contains(normal(record.action()))||
            worlds.contains(normal(record.worldName()))||worlds.contains(record.worldId())||materials.contains(material(record.target())))return false;
        return journal.offer(record);
    }

    @Override public void onDisable(){
        operational=false;
        getServer().getServicesManager().unregisterAll(this);
        inspectors.clear();latest.clear();
        if(journal!=null)journal.close();
    }

    void stopInspect(UUID id){inspectors.remove(id);}
    private boolean permit(CommandSender s,String permission){
        if(s.hasPermission("artprotect.admin")||s.hasPermission("artprotect."+permission))return true;
        s.sendMessage("ArtProtect: permission denied.");return false;
    }
    private void sync(Runnable r){if(isEnabled())Bukkit.getScheduler().runTask(this,r);}
    private void error(CommandSender sender){sender.sendMessage("ArtProtect: lookup failed or journal busy.");}
    private void show(CommandSender sender,List<AuditRecord> records){
        if(records.isEmpty()){sender.sendMessage("ArtProtect: no matching records.");return;}
        for(AuditRecord r:records){
            sender.sendMessage("["+java.time.Instant.ofEpochMilli(r.time())+"] "+r.actor()+" "+r.action()+" "+r.target()+" @ "+r.worldName()+" "+r.x()+","+r.y()+","+r.z()+" #"+r.id());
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
        try{
            switch(sub){
                case "help"->sender.sendMessage("/ap lookup u:<player> t:<1h> r:<radius|#world|#global> a:<action> i:<target> w:<world> p:<page> | /ap inspect | /ap detail <uuid> | /ap stats db | /ap rollback <uuid> [confirm]");
                case "stats","status"->{
                    if(!permit(sender,"status"))return true;
                    if(journal==null){sender.sendMessage("ArtProtect: journal unavailable.");return true;}
                    Journal.Status status=journal.status();
                    sender.sendMessage("ArtProtect: ready="+status.ready()+", memoryPending="+status.memoryPending()+", mirrorHealthy="+status.mirrorHealthy()+", mirrorPending="+status.mirrorPending());
                    sender.sendMessage("lastLocalSave="+status.lastLocalSave()+", lastMirrorSave="+status.lastMirrorSave()+", failures="+status.failures()+", rejected="+status.rejected()+", captureErrors="+captureErrors.get());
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
                    AuditQuery q=parseQuery(sender,Arrays.copyOfRange(args,1,args.length));
                    lookup(q).whenComplete((rows,failure)->sync(()->{if(failure!=null)error(sender);else show(sender,rows);}));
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
                    repair(p,args[1],args.length==3,sub);
                }
                default->sender.sendMessage("ArtProtect: unknown command. Use /ap help.");
            }
        }catch(IllegalArgumentException e){sender.sendMessage("ArtProtect: "+e.getMessage());}
        return true;
    }

    private AuditQuery byId(String value){
        String id=UUID.fromString(value).toString();
        return new AuditQuery(id,node,null,null,null,null,0,null,null,null,0,1,0);
    }

    private AuditQuery parseQuery(CommandSender sender,String[] args){
        String actor=null,action=null,target=null,world=null;
        long since=System.currentTimeMillis()-3_600_000;
        Integer x=null,y=null,z=null;int radius=0,page=1;
        for(String arg:args){
            String[] pair=arg.split(":",2);
            if(pair.length!=2||pair[1].isBlank())throw new IllegalArgumentException("Invalid lookup filter: "+arg);
            switch(normal(pair[0])){
                case "u"->actor=pair[1];
                case "a"->action=normal(pair[1]);
                case "i"->target=pair[1];
                case "w"->world=pair[1];
                case "p"->page=Integer.parseInt(pair[1]);
                case "t"->since=Math.max(0,System.currentTimeMillis()-duration(pair[1]));
                case "r"->{
                    if(pair[1].equalsIgnoreCase("#global")){world=null;x=y=z=null;radius=0;break;}
                    if(!(sender instanceof Player p))throw new IllegalArgumentException("Radius requires a player");
                    Location l=p.getLocation();world=l.getWorld().getUID().toString();
                    if(pair[1].equalsIgnoreCase("#world")){x=y=z=null;radius=0;break;}
                    radius=Integer.parseInt(pair[1]);x=l.getBlockX();y=l.getBlockY();z=l.getBlockZ();
                }
                default->throw new IllegalArgumentException("Unsupported filter: "+pair[0]);
            }
        }
        if(page<1||page>10_001)throw new IllegalArgumentException("Invalid page");
        return new AuditQuery(null,node,world,actor,action,target,since,x,y,z,radius,10,(page-1)*10);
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

    private void repair(Player player,String value,boolean confirm,String sub){
        lookup(byId(value)).thenCompose(rows->{
            if(rows.isEmpty())return CompletableFuture.completedFuture(List.<AuditRecord>of());
            AuditRecord r=rows.getFirst();
            if(!r.repairable()||r.worldId().isEmpty()||r.before().isEmpty()||r.after().isEmpty())
                return CompletableFuture.completedFuture(List.<AuditRecord>of());
            if((sub.equals("undo")||sub.equals("restore"))&&!r.action().equals("repair"))return CompletableFuture.completedFuture(List.<AuditRecord>of());
            AuditQuery q=new AuditQuery(null,node,r.worldId(),null,null,null,0,r.x(),r.y(),r.z(),0,200,0);
            return lookup(q).thenApply(history->{
                Optional<AuditRecord> newest=history.stream().filter(e->!e.before().isEmpty()&&!e.after().isEmpty()).findFirst();
                return newest.isPresent()&&newest.get().id().equals(r.id())?List.of(r):List.<AuditRecord>of();
            });
        }).whenComplete((rows,failure)->sync(()->{
            if(failure!=null){error(player);return;}
            if(rows.isEmpty()){player.sendMessage("Repair refused: not the latest reversible simple-block record.");return;}
            AuditRecord r=rows.getFirst();
            player.sendMessage("Repair preview: "+r.worldName()+" "+r.x()+","+r.y()+","+r.z()+" | "+r.after()+" -> "+r.before());
            if(!confirm){player.sendMessage("Use the same command with confirm. Repair is disabled by default.");return;}
            if(!repairEnabled||!permit(player,"repair")||!player.isOnline()||journal.status().memoryPending()!=0||
                journal.status().rejected()!=0||journal.status().failures()!=0||captureErrors.get()!=0||
                !groups.contains("blocks")||!groups.contains("natural")||!worlds.isEmpty()||!actors.isEmpty()||!materials.isEmpty()||!actions.isEmpty()){
                player.sendMessage("Repair refused: disabled or uncommitted audit records.");return;
            }
            try{
                World world=Bukkit.getWorld(UUID.fromString(r.worldId()));
                if(world==null||!world.isChunkLoaded(r.x()>>4,r.z()>>4)||r.y()<world.getMinHeight()||r.y()>=world.getMaxHeight())throw new IllegalArgumentException("World or chunk is not available");
                Block b=world.getBlockAt(r.x(),r.y(),r.z());
                String last=latest.get(OriginTracker.Key.of(b));
                if(!r.id().equals(last))throw new IllegalArgumentException("Only current-session verified changes can be repaired");
                BlockData expected=Bukkit.createBlockData(r.after()),desired=Bukkit.createBlockData(r.before());
                if(b.getState() instanceof TileState||!allowed(expected.getMaterial())||!allowed(desired.getMaterial())||!b.getBlockData().getAsString().equals(expected.getAsString()))
                    throw new IllegalArgumentException("Current block differs or is not in the repair allowlist");
                if(!desired.getMaterial().isAir()&&!world.getNearbyEntities(b.getLocation().add(0.5,0.5,0.5),0.6,0.6,0.6).isEmpty())
                    throw new IllegalArgumentException("Entity occupies target position");
                AuditRecord audit=newRecord(AuditListener.actor(player),b.getLocation(),"repair",desired.getMaterial().name(),expected.getAsString(),desired.getAsString(),"source="+r.id(),true);
                b.setBlockData(desired,false);
                if(!journal.offer(audit)){
                    b.setBlockData(expected,false);throw new IllegalArgumentException("Audit queue unavailable; change reverted");
                }
                remember(b.getLocation(),audit.id());
                player.sendMessage("Repair applied, audit ID: "+audit.id()+". No item or entity restoration performed.");
            }catch(RuntimeException e){player.sendMessage("Repair refused: "+e.getMessage());}
        }));
    }
    private boolean allowed(Material m){return m.isAir()||Set.of("STONE","COBBLESTONE","DIRT","GRASS_BLOCK","NETHERRACK","DEEPSLATE","ANDESITE","DIORITE","GRANITE").contains(m.name())&&repairMaterials.contains(normal(m.name()));}

    @Override public List<String> onTabComplete(CommandSender sender,Command command,String alias,String[] args){
        if(args.length==1)return List.of("help","lookup","inspect","detail","stats","rollback","restore","undo").stream().filter(s->s.startsWith(normal(args[0]))).toList();
        if(args.length>=2&&args[0].equalsIgnoreCase("lookup"))return List.of("u:","t:1h","r:10","r:#world","r:#global","a:","i:","w:","p:1").stream().filter(s->s.startsWith(normal(args[args.length-1]))).toList();
        if(args.length==2&&args[0].equalsIgnoreCase("stats"))return List.of("db");
        if(args.length==3&&List.of("rollback","restore","undo").contains(normal(args[0])))return List.of("confirm");
        return List.of();
    }
}

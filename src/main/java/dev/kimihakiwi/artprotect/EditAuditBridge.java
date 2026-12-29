package dev.kimihakiwi.artprotect;

import java.lang.reflect.*;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import static dev.kimihakiwi.artprotect.OriginTracker.Actor;

/** Optional read-only edit evidence. / 편집 기록 전용 선택 연동. */
public final class EditAuditBridge {
    private record Session(String id,String provider,Actor actor,String world,int maxBlocks,boolean blockCapture){}
    private final ArtProtect plugin;
    private final ArrayBlockingQueue<Session> sessions=new ArrayBlockingQueue<>(256);
    private final AtomicBoolean active=new AtomicBoolean();
    private Object bus,handler;
    private Class<?> eventType,extentType;
    private Method unsubscribe,stage,eventActor,eventWorld,maxBlocks,actorName,actorId,worldName,getExtent,setExtent,
        setBlock,getBlock,asString,x,y,z;
    private BukkitTask drainTask;
    private boolean fawe;
    private int tickBudget=512;
    EditAuditBridge(ArtProtect plugin){this.plugin=plugin;}

    void register(){
        Plugin provider=Bukkit.getPluginManager().getPlugin("FastAsyncWorldEdit");
        fawe=provider!=null&&provider.isEnabled();
        if(!fawe)provider=Bukkit.getPluginManager().getPlugin("WorldEdit");
        if(provider==null||!provider.isEnabled())return;
        if(!plugin.enabled("worldedit")&&!plugin.isRepairEnabled())return;
        try{
            ClassLoader loader=provider.getClass().getClassLoader();
            Class<?> we=type(loader,"WorldEdit"),busType=type(loader,"util.eventbus.EventBus"),
                handlerType=type(loader,"util.eventbus.EventHandler"),priority=type(loader,"util.eventbus.EventHandler$Priority");
            eventType=type(loader,"event.extent.EditSessionEvent");
            Class<?> actor=type(loader,"extension.platform.Actor"),world=type(loader,"world.World");
            stage=eventType.getMethod("getStage");eventActor=eventType.getMethod("getActor");eventWorld=eventType.getMethod("getWorld");
            maxBlocks=eventType.getMethod("getMaxBlocks");
            actorName=actor.getMethod("getName");actorId=actor.getMethod("getUniqueId");worldName=world.getMethod("getName");
            if(!fawe&&plugin.editBlockObservation()){
                try{resolveExtent(loader);}
                catch(ReflectiveOperationException|RuntimeException|LinkageError e){
                    extentType=null;plugin.getLogger().warning("WorldEdit block evidence unavailable; session evidence only.");
                }
            }
            bus=we.getMethod("getEventBus").invoke(we.getMethod("getInstance").invoke(null));
            handler=type(loader,"util.eventbus.MethodEventHandler").getConstructor(priority,Object.class,Method.class)
                .newInstance(priority.getField("VERY_LATE").get(null),this,EditAuditBridge.class.getMethod("handle",Object.class));
            unsubscribe=busType.getMethod("unsubscribe",Class.class,handlerType);
            active.set(true);
            busType.getMethod("subscribe",Class.class,handlerType).invoke(bus,eventType,handler);
            drainTask=Bukkit.getScheduler().runTaskTimer(plugin,this::drain,1L,1L);
            plugin.getLogger().info((fawe?"FAWE":"WorldEdit")+" session evidence available; block observation="+(extentType!=null));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){
            close();plugin.markUntrackedEdit();
            plugin.getLogger().warning("WorldEdit/FAWE edit observation unavailable: "+e.getClass().getSimpleName());
        }
    }

    private static Class<?> type(ClassLoader loader,String name)throws ClassNotFoundException{
        return Class.forName("com.sk89q.worldedit."+name,false,loader);
    }

    private void resolveExtent(ClassLoader loader)throws ReflectiveOperationException{
        Class<?> extent=type(loader,"extent.Extent"),vector=type(loader,"math.BlockVector3"),state=type(loader,"world.block.BlockStateHolder");
        getExtent=eventType.getMethod("getExtent");setExtent=eventType.getMethod("setExtent",extent);
        setBlock=extent.getMethod("setBlock",vector,state);getBlock=extent.getMethod("getBlock",vector);
        asString=state.getMethod("getAsString");
        x=vector.getMethod("x");y=vector.getMethod("y");z=vector.getMethod("z");
        extentType=extent;
    }

    // WorldEdit dispatch uses this public method; no Bukkit world access on async threads.
    // WorldEdit 비동기 스레드에서는 Bukkit 월드에 접근하지 않음.
    public void handle(Object event){
        if(!active.get())return;
        try{
            if(!"BEFORE_CHANGE".equals(String.valueOf(stage.invoke(event))))return;
            // Session construction is not proof of a completed edit; all coverage is incomplete.
            plugin.markUntrackedEdit();
            if(!plugin.enabled("worldedit"))return;
            Object who=eventActor.invoke(event),where=eventWorld.invoke(event);
            if(where==null)return;
            Actor actor=who==null?Actor.natural("=worldedit"):
                new Actor(String.valueOf(actorId.invoke(who)),String.valueOf(actorName.invoke(who)));
            String name=String.valueOf(worldName.invoke(where)),id=UUID.randomUUID().toString();
            boolean wrap=!fawe&&extentType!=null&&Bukkit.isPrimaryThread();
            if(wrap){
                Object delegate=getExtent.invoke(event);
                if(delegate==null)wrap=false;
                else{
                    try{setExtent.invoke(event,Proxy.newProxyInstance(extentType.getClassLoader(),new Class<?>[]{extentType},
                        new BlockEvidence(delegate,actor,name,id)));}
                    catch(ReflectiveOperationException|RuntimeException|LinkageError e){wrap=false;plugin.captureFailure(e);}
                }
            }
            Session session=new Session(id,fawe?"FAWE":"WorldEdit",actor,name,((Number)maxBlocks.invoke(event)).intValue(),wrap);
            if(!sessions.offer(session))plugin.captureFailure(new IllegalStateException("Edit session queue full"));
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){plugin.captureFailure(e);}
    }

    private void drain(){
        tickBudget=512;
        for(int i=0;i<64;i++){
            Session s=sessions.poll();if(s==null)return;
            plugin.logEditSession(s.actor(),s.world(),s.provider().equals("FAWE")?"fawe_session":"worldedit_session",
                s.provider(),"session="+s.id()+"\nworld="+s.world()+"\nmax_blocks="+s.maxBlocks()
                    +"\nblock_observation="+s.blockCapture()+"\nlocation=not_recorded\ncompletion=unknown");
        }
    }

    private final class BlockEvidence implements InvocationHandler {
        private final Object delegate;
        private final Actor actor;
        private final String world,id;
        private int remaining=4096;
        private boolean limited;
        BlockEvidence(Object delegate,Actor actor,String world,String id){this.delegate=delegate;this.actor=actor;this.world=world;this.id=id;}
        @Override public Object invoke(Object proxy,Method method,Object[] args)throws Throwable{
            if(method.getDeclaringClass()==Object.class){
                return switch(method.getName()){
                    case "equals" -> proxy==args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "ArtProtectExtent["+delegate+"]";
                    default -> invokeDelegate(delegate,method,args);
                };
            }
            if(!active.get()||!method.equals(setBlock)||!plugin.enabled("worldedit")||!Bukkit.isPrimaryThread())
                return invokeDelegate(delegate,method,args);
            if(remaining<=0||tickBudget<=0){
                if(!limited){limited=true;plugin.logEditSession(actor,world,"worldedit_capture_limit","WorldEdit","session="+id+"\ncoverage=partial\nlocation=not_recorded");}
                return invokeDelegate(delegate,method,args);
            }
            remaining--;tickBudget--;
            Location location=null;String before=null;
            try{
                World w=Bukkit.getWorld(world);
                int bx=coordinate(x,args[0]),by=coordinate(y,args[0]),bz=coordinate(z,args[0]);
                if(w!=null&&by>=w.getMinHeight()&&by<w.getMaxHeight()&&w.isChunkLoaded(bx>>4,bz>>4)){
                    location=new Location(w,bx,by,bz);plugin.invalidate(location);
                    before=state(delegate,args[0]);
                }
            }catch(ReflectiveOperationException|RuntimeException|LinkageError e){plugin.captureFailure(e);}
            // Delegate exactly once. Do not convert or swallow the editor's exception.
            Object result=invokeDelegate(delegate,method,args);
            if(Boolean.TRUE.equals(result)&&location!=null&&before!=null){
                try{
                    String after=state(delegate,args[0]);
                    plugin.log("worldedit",actor,location,"worldedit_block",after.split("\\[",2)[0],before,after,
                        "session="+id+"\nrequested="+asString.invoke(args[1])+"\ndelegate_success=true\ncompletion=unknown\nnbt=not_recorded",false);
                }catch(ReflectiveOperationException|RuntimeException|LinkageError e){plugin.captureFailure(e);}
            }
            return result;
        }
    }

    static Object invokeDelegate(Object delegate,Method method,Object[] args)throws Throwable{
        try{return method.invoke(delegate,args);}
        catch(InvocationTargetException e){throw e.getCause();}
    }
    private int coordinate(Method accessor,Object vector)throws ReflectiveOperationException{return ((Number)accessor.invoke(vector)).intValue();}
    private String state(Object delegate,Object vector)throws ReflectiveOperationException{
        return String.valueOf(asString.invoke(getBlock.invoke(delegate,vector)));
    }

    void close(){
        active.set(false);
        if(drainTask!=null)drainTask.cancel();
        // Drain completed, copied session metadata before the journal is closed.
        if(Bukkit.isPrimaryThread()&&plugin.enabled("worldedit"))for(int i=0;i<4;i++)drain();
        sessions.clear();
        if(bus!=null&&handler!=null&&unsubscribe!=null){
            try{unsubscribe.invoke(bus,eventType,handler);}
            catch(ReflectiveOperationException|RuntimeException|LinkageError e){plugin.getLogger().warning("WorldEdit session handler removal failed.");}
        }
        bus=null;handler=null;
    }
}

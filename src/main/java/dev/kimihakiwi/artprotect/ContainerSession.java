package dev.kimihakiwi.artprotect;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

final class ContainerSession {
    private record Session(UUID player,String layout,String regroup){}
    private final ArtProtect plugin;
    private final Map<OriginTracker.Key,Session> sessions=new LinkedHashMap<>();
    ContainerSession(ArtProtect plugin){this.plugin=plugin;}
    void invalidate(Location l){if(l!=null&&l.getWorld()!=null)sessions.remove(OriginTracker.Key.of(l));}
    private static Location location(Inventory inv){
        Location l=inv.getLocation();return l!=null&&l.getWorld()!=null&&inv.getHolder() instanceof org.bukkit.block.Container?l:null;
    }
    void open(Inventory inv,Player p){
        if(!plugin.containerRepairEnabled()||!plugin.enabled("containers"))return;
        Location l=location(inv);if(l==null)return;
        OriginTracker.Key key=OriginTracker.Key.of(l);
        Session previous=sessions.remove(key);plugin.invalidate(l);
        if(previous!=null||inv.getViewers().stream().anyMatch(v->!v.getUniqueId().equals(p.getUniqueId())))return;
        try{
            Inventory live=ContainerLayout.inventory(l.getBlock());
            if(live==null||!Snapshots.same(live.getContents(),inv.getContents()))return;
            if(sessions.size()>=1024)sessions.remove(sessions.keySet().iterator().next());
            sessions.put(key,new Session(p.getUniqueId(),ContainerLayout.capture(l.getBlock(),live.getContents()),plugin.regroupRepairEnabled()?ContainerLayout.regroupCapture(l.getBlock(),live.getContents()):""));
        }catch(RuntimeException|LinkageError e){plugin.captureFailure(e);}
    }
    void close(Inventory inv,Player p){
        if(!plugin.containerRepairEnabled()||!plugin.enabled("containers"))return;
        Location l=location(inv);if(l==null)return;
        Session session=sessions.remove(OriginTracker.Key.of(l));
        if(session==null||!session.player().equals(p.getUniqueId())||inv.getViewers().stream().anyMatch(v->!v.getUniqueId().equals(p.getUniqueId())))return;
        try{
            Inventory live=ContainerLayout.inventory(l.getBlock());
            if(live==null||!Snapshots.same(live.getContents(),inv.getContents()))return;
            String current=ContainerLayout.capture(l.getBlock(),live.getContents());
            if(plugin.layoutRepairEnabled()&&!current.equals(session.layout())&&ContainerLayout.compatible(current,session.layout()))
                plugin.log("containers",AuditListener.actor(p),l,"container_layout",l.getBlock().getType().name(),session.layout(),current,"Whole-stack permutation during one viewer session",true);
            else if(plugin.regroupRepairEnabled()&&!session.regroup().isEmpty()){
                String regroup=ContainerLayout.regroupCapture(l.getBlock(),live.getContents());
                if(!regroup.equals(session.regroup())&&StackLayout.compatible(regroup,session.regroup()))
                    plugin.log("containers",AuditListener.actor(p),l,"container_regroup",l.getBlock().getType().name(),session.regroup(),regroup,"Quantity-conserving regroup during one viewer session",true);
            }
        }catch(RuntimeException|LinkageError e){plugin.captureFailure(e);plugin.invalidate(l);}
    }
    void forget(UUID player){sessions.values().removeIf(session->session.player().equals(player));}
}

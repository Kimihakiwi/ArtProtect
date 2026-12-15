package dev.kimihakiwi.artprotect;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

final class TileSession {
    private record Session(UUID owner,String state){}
    private final ArtProtect plugin;
    private final Map<OriginTracker.Key,Session> sessions=new LinkedHashMap<>();
    TileSession(ArtProtect plugin){this.plugin=plugin;}
    void invalidate(Location l){if(l!=null&&l.getWorld()!=null)sessions.remove(OriginTracker.Key.of(l));}
    void forget(UUID player){sessions.values().removeIf(s->s.owner().equals(player));}
    private Location location(Inventory inventory){
        if(!Set.of("CRAFTER","LECTERN").contains(inventory.getType().name()))return null;
        if(!(inventory.getHolder(false) instanceof org.bukkit.inventory.BlockInventoryHolder holder))return null;
        Location l=inventory.getLocation();
        if(l==null||!holder.getBlock().getLocation().equals(l))return null;
        return l!=null&&l.getWorld()!=null&&l.getWorld().isChunkLoaded(l.getBlockX()>>4,l.getBlockZ()>>4)?l:null;
    }
    private boolean otherViewer(Inventory inv,Player p){return inv.getViewers().stream().anyMatch(v->!v.getUniqueId().equals(p.getUniqueId()));}
    void open(Inventory inv,Player p){
        if(!plugin.tileRepairEnabled()||!plugin.enabled("blocks"))return;
        Location l=location(inv);if(l==null)return;
        OriginTracker.Key key=OriginTracker.Key.of(l);Session prior=sessions.remove(key);plugin.invalidate(l);
        if(prior!=null||otherViewer(inv,p))return;
        try{
            String state=TileSettings.capture(l.getBlock().getState());
            if(state.isEmpty())return;
            if(sessions.size()>=1024)sessions.remove(sessions.keySet().iterator().next());
            sessions.put(key,new Session(p.getUniqueId(),state));
        }catch(Exception|LinkageError e){plugin.captureFailure(e);}
    }
    void close(Inventory inv,Player p){
        if(!plugin.tileRepairEnabled()||!plugin.enabled("blocks"))return;
        Location l=location(inv);if(l==null)return;
        Session session=sessions.remove(OriginTracker.Key.of(l));
        if(session==null||!session.owner().equals(p.getUniqueId())||otherViewer(inv,p))return;
        try{
            String state=TileSettings.capture(l.getBlock().getState());
            if(!state.isEmpty()&&!state.equals(session.state())&&TileSettings.compatible(session.state(),state))
                plugin.log("blocks",AuditListener.actor(p),l,"tile_settings",l.getBlock().getType().name(),session.state(),state,"Single-viewer metadata session; no item restoration",true);
        }catch(Exception|LinkageError e){plugin.captureFailure(e);plugin.invalidate(l);}
    }
}

package dev.kimihakiwi.artprotect;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import io.papermc.paper.event.player.PlayerItemFrameChangeEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import static dev.kimihakiwi.artprotect.OriginTracker.Actor;

/** One bounded observation per subject per tick; contention invalidates the evidence. */
final class SubjectObserver implements Listener {
    private record Pending(UUID subject,Actor actor,Location location,String previous,boolean player){}
    private final ArtProtect plugin;
    private final Map<UUID,Pending> pending=new LinkedHashMap<>();
    private boolean scheduled;
    SubjectObserver(ArtProtect plugin){this.plugin=plugin;}
    private void invalidate(UUID id){plugin.invalidateSubject(id);if(pending.containsKey(id))pending.put(id,null);}
    private void observe(Entity e,Player actor,boolean player){
        UUID id=e.getUniqueId();plugin.invalidateSubject(id);
        if(pending.containsKey(id)){pending.put(id,null);return;}
        if(pending.size()>=1024){plugin.captureFailure(new IllegalStateException("Subject buffer full"));return;}
        try{
            String state=player?SubjectRepair.playerCapture((Player)e):SubjectRepair.frameCapture((ItemFrame)e);
            if(state.isEmpty())return;
            pending.put(id,new Pending(id,AuditListener.actor(actor),e.getLocation(),state,player));
            if(!scheduled){scheduled=true;Bukkit.getScheduler().runTask(plugin,this::finish);}
        }catch(RuntimeException|LinkageError failure){plugin.captureFailure(failure);}
    }
    private void finish(){
        scheduled=false;var batch=new ArrayList<>(pending.values());pending.clear();
        for(Pending p:batch){
            if(p==null)continue;
            try{
                Entity entity=Bukkit.getEntity(p.subject());
                if(entity==null||!entity.getWorld().equals(p.location().getWorld()))continue;
                String next;
                if(p.player()&&entity instanceof Player player)next=SubjectRepair.playerCapture(player);
                else if(!p.player()&&entity instanceof ItemFrame frame&&frame.getLocation().getBlockX()==p.location().getBlockX()&&frame.getLocation().getBlockY()==p.location().getBlockY()&&frame.getLocation().getBlockZ()==p.location().getBlockZ())next=SubjectRepair.frameCapture(frame);
                else continue;
                if(next.isEmpty()||next.equals(p.previous()))continue;
                if(p.player()?StackLayout.compatible(p.previous(),next):SubjectRepair.frameCompatible(p.previous(),next))
                    plugin.log(p.player()?"inventory-snapshot":"entities",p.actor(),entity.getLocation(),p.player()?"player_layout":"frame_rotation",p.player()?"PLAYER":entity.getType().name(),p.previous(),next,"Observed state-only change, UUID="+p.subject(),true);
            }catch(RuntimeException|LinkageError failure){plugin.captureFailure(failure);}
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void click(InventoryClickEvent e){if(plugin.playerLayoutEnabled()&&plugin.enabled("inventory-snapshot")&&e.getWhoClicked() instanceof Player p)observe(p,p,true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void drag(InventoryDragEvent e){if(plugin.playerLayoutEnabled()&&plugin.enabled("inventory-snapshot")&&e.getWhoClicked() instanceof Player p)observe(p,p,true);}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void frameChange(PlayerItemFrameChangeEvent e){
        if(!plugin.frameRotationEnabled()||!plugin.enabled("entities"))return;
        if(e.getAction()==PlayerItemFrameChangeEvent.ItemFrameChangeAction.ROTATE)observe(e.getItemFrame(),e.getPlayer(),false);
        else invalidate(e.getItemFrame().getUniqueId());
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void removed(EntityRemoveFromWorldEvent e){if(e.getEntity() instanceof ItemFrame)invalidate(e.getEntity().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void damage(EntityDamageEvent e){if(e.getEntity() instanceof ItemFrame)invalidate(e.getEntity().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void hanging(HangingBreakEvent e){if(e.getEntity() instanceof ItemFrame)invalidate(e.getEntity().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void pickup(EntityPickupItemEvent e){if(plugin.playerLayoutEnabled()&&e.getEntity() instanceof Player p)invalidate(p.getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void drop(PlayerDropItemEvent e){if(plugin.playerLayoutEnabled())invalidate(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void swap(PlayerSwapHandItemsEvent e){if(plugin.playerLayoutEnabled())invalidate(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void consume(PlayerItemConsumeEvent e){if(plugin.playerLayoutEnabled())invalidate(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void open(InventoryOpenEvent e){if(plugin.playerLayoutEnabled())invalidate(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void death(PlayerDeathEvent e){if(plugin.playerLayoutEnabled())invalidate(e.getEntity().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void quit(PlayerQuitEvent e){if(plugin.playerLayoutEnabled())invalidate(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void teleport(PlayerTeleportEvent e){if(plugin.playerLayoutEnabled())invalidate(e.getPlayer().getUniqueId());}
}

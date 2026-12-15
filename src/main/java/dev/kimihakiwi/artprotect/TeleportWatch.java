package dev.kimihakiwi.artprotect;

import java.util.*;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

final class TeleportWatch implements Listener {
    private record Visit(long time,UUID world,String cause,Set<UUID> nearby,UUID acceptedPeer){}
    private record Acceptance(UUID peer,long time){}
    private final ArtProtect plugin;
    private final long window;
    private final int radius;
    private final Map<UUID,Visit> visits=new LinkedHashMap<>();
    private final Map<UUID,Acceptance> accepted=new LinkedHashMap<>();
    TeleportWatch(ArtProtect plugin,int seconds,int radius){this.plugin=plugin;window=seconds*1000L;this.radius=radius;}
    void accepted(UUID mover,UUID peer){
        long now=System.currentTimeMillis();
        accepted.values().removeIf(a->now-a.time()>120_000);
        if(accepted.size()>=1024)accepted.remove(accepted.keySet().iterator().next());
        accepted.put(mover,new Acceptance(peer,now));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void teleport(PlayerTeleportEvent event){
        Player player=event.getPlayer();visits.remove(player.getUniqueId());
        Acceptance response=accepted.remove(player.getUniqueId());
        if(!plugin.enabled("teleport-suspicion")||event.getTo()==null||!Set.of("COMMAND","PLUGIN").contains(event.getCause().name()))return;
        Location to=event.getTo();if(to.getWorld()==null)return;
        if(Objects.equals(event.getFrom().getWorld(),to.getWorld())&&event.getFrom().distanceSquared(to)<radius*radius)return;
        Set<UUID> nearby=new HashSet<>();
        for(Player other:to.getWorld().getNearbyPlayers(to,radius))if(!other.getUniqueId().equals(player.getUniqueId())){
            if(nearby.size()>=16)return;nearby.add(other.getUniqueId());
        }
        if(nearby.isEmpty())return;
        long now=System.currentTimeMillis();visits.values().removeIf(v->now-v.time()>window);
        if(visits.size()>=1024)visits.remove(visits.keySet().iterator().next());
        UUID peer=response!=null&&now-response.time()>=0&&now-response.time()<=120_000&&nearby.contains(response.peer())?response.peer():null;
        visits.put(player.getUniqueId(),new Visit(now,to.getWorld().getUID(),event.getCause().name(),Set.copyOf(nearby),peer));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void death(PlayerDeathEvent event){
        Player victim=event.getEntity();Visit visit=visits.remove(victim.getUniqueId());Player killer=victim.getKiller();
        if(visit==null||killer==null||!plugin.enabled("teleport-suspicion"))return;
        long elapsed=System.currentTimeMillis()-visit.time();
        if(elapsed<0||elapsed>window||!visit.world().equals(victim.getWorld().getUID())||!visit.nearby().contains(killer.getUniqueId()))return;
        boolean accepted=plugin.log("teleport-suspicion",AuditListener.actor(killer),victim.getLocation(),"teleport_death_suspect","PLAYER","","",
            "victim="+victim.getUniqueId()+"\nvictim_name="+victim.getName()+"\ncause="+visit.cause()+"\nelapsed_ms="+elapsed+"\nessentials_accepted_peer="+killer.getUniqueId().equals(visit.acceptedPeer())+"\nheuristic_only=true",false);
        if(accepted)for(Player admin:org.bukkit.Bukkit.getOnlinePlayers())if(admin.hasPermission("artprotect.alert"))
            admin.sendMessage("[ArtProtect] Teleport-related death suspicion: "+victim.getName()+" / "+killer.getName()+" (review required)");
    }
    @EventHandler public void quit(PlayerQuitEvent e){visits.remove(e.getPlayer().getUniqueId());accepted.remove(e.getPlayer().getUniqueId());accepted.values().removeIf(a->a.peer().equals(e.getPlayer().getUniqueId()));}
}

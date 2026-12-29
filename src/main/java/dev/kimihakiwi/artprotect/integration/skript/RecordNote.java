package dev.kimihakiwi.artprotect.integration.skript;
import ch.njol.skript.Skript;
import ch.njol.skript.lang.*;
import ch.njol.util.Kleenean;
import dev.kimihakiwi.artprotect.*;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;

public final class RecordNote extends Effect {
    private Expression<?> note,subject;
    private long lastWarning;
    @Override public boolean init(Expression<?>[] exprs,int pattern,Kleenean delayed,SkriptParser.ParseResult parsed){
        note=exprs[0];subject=exprs[1];return true;
    }
    @Override protected void execute(Event event){
        if(!Bukkit.isPrimaryThread())return; // Bukkit world state is synchronous only.
        Object n=note.getSingle(event),s=subject.getSingle(event);
        if(!(n instanceof String text)||text.isBlank()||text.length()>4096||!(s instanceof Player p)||!p.isOnline())return;
        ArtProtectAPI api=Bukkit.getServicesManager().load(ArtProtectAPI.class);if(api==null)return;
        var l=p.getLocation();
        if(!api.record(new AuditRecord(UUID.randomUUID().toString(),System.currentTimeMillis(),api.serverId(),l.getWorld().getUID().toString(),l.getWorld().getName(),
            l.getBlockX(),l.getBlockY(),l.getBlockZ(),p.getUniqueId().toString(),p.getName(),"external:skript","NOTE","","",text,false))){
            // Rejections are reflected in the journal health status when applicable.
            long now=System.currentTimeMillis();if(now-lastWarning>=60_000){lastWarning=now;Skript.warning("ArtProtect rejected a Skript audit note.");}
        }
    }
    @Override public String toString(Event event,boolean debug){return "artprotect record note";}
}

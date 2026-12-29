package dev.kimihakiwi.artprotect.integration.skript;
import ch.njol.skript.lang.*;
import ch.njol.util.Kleenean;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;

public final class PreviewRepair extends Effect {
    private Expression<?> source,operator;
    @Override public boolean init(Expression<?>[] exprs,int pattern,Kleenean delayed,SkriptParser.ParseResult parsed){
        source=exprs[0];operator=exprs[1];return true;
    }
    @Override protected void execute(Event event){
        if(!Bukkit.isPrimaryThread())return;
        Object value=source.getSingle(event),user=operator.getSingle(event);
        if(!(value instanceof String text)||!(user instanceof Player p)||!p.isOnline())return;
        if(!text.matches("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))return;
        // Use the existing player command, never console or auto-confirm.
        Bukkit.dispatchCommand(p,"artprotect rollback "+UUID.fromString(text));
    }
    @Override public String toString(Event event,boolean debug){return "artprotect preview repair";}
}

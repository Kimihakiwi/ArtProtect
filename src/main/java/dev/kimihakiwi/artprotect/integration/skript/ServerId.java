package dev.kimihakiwi.artprotect.integration.skript;
import ch.njol.skript.lang.*;
import ch.njol.skript.lang.util.SimpleExpression;
import ch.njol.util.Kleenean;
import dev.kimihakiwi.artprotect.ArtProtectAPI;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;

public final class ServerId extends SimpleExpression<String> {
    @Override public boolean init(Expression<?>[] exprs,int pattern,Kleenean delayed,SkriptParser.ParseResult parsed){return true;}
    @Override protected String[] get(Event event){
        if(!Bukkit.isPrimaryThread())return new String[0];
        ArtProtectAPI api=Bukkit.getServicesManager().load(ArtProtectAPI.class);
        return api==null?new String[0]:new String[]{api.serverId()};
    }
    @Override public Class<? extends String> getReturnType(){return String.class;}
    @Override public boolean isSingle(){return true;}
    @Override public String toString(Event event,boolean debug){return "artprotect server id";}
}

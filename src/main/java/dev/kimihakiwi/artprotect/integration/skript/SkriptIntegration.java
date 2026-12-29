package dev.kimihakiwi.artprotect.integration.skript;

import ch.njol.skript.Skript;
import org.skriptlang.skript.registration.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.ArrayList;
import java.util.List;

/** Loaded only when Skript is present. / Skript 설치 시에만 로드. */
public final class SkriptIntegration implements AutoCloseable {
    private final SyntaxRegistry registry;
    private final List<SyntaxInfo<?>> registered=new ArrayList<>();
    private SkriptIntegration(SyntaxRegistry registry){this.registry=registry;}
    public static SkriptIntegration register(JavaPlugin plugin){
        if(!Skript.isAcceptRegistrations()){
            plugin.getLogger().warning("Skript registration is closed; restart with ArtProtect and Skript installed.");
            return null;
        }
        var addon=Skript.instance().registerAddon(plugin.getClass(),plugin.getName());
        var bridge=new SkriptIntegration(addon.syntaxRegistry());
        try{
            bridge.add(SyntaxRegistry.EFFECT,SyntaxInfo.simple(RecordNote.class,RecordNote::new,"artprotect record note %string% for %player%"));
            bridge.add(SyntaxRegistry.EFFECT,SyntaxInfo.simple(PreviewRepair.class,PreviewRepair::new,"artprotect preview repair %string% for %player%"));
            bridge.add(SyntaxRegistry.EXPRESSION,DefaultSyntaxInfos.Expression.simple(ServerId.class,ServerId::new,String.class,"[the] artprotect server id"));
            plugin.getLogger().info("Registered ArtProtect Skript syntax.");return bridge;
        }catch(RuntimeException|LinkageError e){bridge.close();throw e;}
    }
    private <I extends SyntaxInfo<?>> void add(SyntaxRegistry.Key<I> key,I info){registry.register(key,info);registered.add(info);}
    @Override public void close(){for(var info:registered)registry.unregister(info);registered.clear();}
}

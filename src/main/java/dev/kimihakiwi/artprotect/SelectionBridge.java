package dev.kimihakiwi.artprotect;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

final class SelectionBridge {
    record Selection(String world,AuditQuery.Bounds bounds){}
    private SelectionBridge(){}
    static Selection read(Player player){
        Plugin dependency=Bukkit.getPluginManager().getPlugin("WorldEdit");
        if(dependency==null||!dependency.isEnabled())dependency=Bukkit.getPluginManager().getPlugin("FastAsyncWorldEdit");
        if(dependency==null||!dependency.isEnabled())throw new IllegalArgumentException("WorldEdit or FAWE is not enabled");
        try{
            ClassLoader loader=dependency.getClass().getClassLoader();
            Class<?> adapter=Class.forName("com.sk89q.worldedit.bukkit.BukkitAdapter",false,loader);
            Class<?> we=Class.forName("com.sk89q.worldedit.WorldEdit",false,loader);
            Class<?> owner=Class.forName("com.sk89q.worldedit.session.SessionOwner",false,loader);
            Class<?> local=Class.forName("com.sk89q.worldedit.LocalSession",false,loader);
            Class<?> region=Class.forName("com.sk89q.worldedit.regions.CuboidRegion",false,loader);
            Class<?> world=Class.forName("com.sk89q.worldedit.world.World",false,loader);
            Class<?> vector=Class.forName("com.sk89q.worldedit.math.BlockVector3",false,loader);
            Object actor=adapter.getMethod("adapt",Player.class).invoke(null,player);
            Object instance=we.getMethod("getInstance").invoke(null);
            Object manager=we.getMethod("getSessionManager").invoke(instance);
            Object session=manager.getClass().getMethod("get",owner).invoke(manager,actor);
            Object selectedWorld=local.getMethod("getSelectionWorld").invoke(session);
            if(selectedWorld==null)throw new IllegalArgumentException("Select a complete cuboid first");
            Object selected=local.getMethod("getSelection",world).invoke(session,selectedWorld);
            if(!region.isInstance(selected))throw new IllegalArgumentException("Only cuboid selections are supported");
            World bukkitWorld=(World)adapter.getMethod("adapt",world).invoke(null,selectedWorld);
            if(bukkitWorld==null)throw new IllegalArgumentException("Selection world is not loaded");
            Object min=region.getMethod("getMinimumPoint").invoke(selected),max=region.getMethod("getMaximumPoint").invoke(selected);
            return new Selection(bukkitWorld.getUID().toString(),new AuditQuery.Bounds(coord(vector,min,"x"),coord(vector,min,"y"),coord(vector,min,"z"),coord(vector,max,"x"),coord(vector,max,"y"),coord(vector,max,"z")));
        }catch(ReflectiveOperationException|LinkageError e){
            throw new IllegalArgumentException("WorldEdit selection unavailable; select a complete cuboid and check integration version",e);
        }
    }
    private static int coord(Class<?> type,Object value,String axis)throws ReflectiveOperationException{
        return ((Number)type.getMethod(axis).invoke(value)).intValue();
    }
}

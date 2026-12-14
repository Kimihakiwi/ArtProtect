package dev.kimihakiwi.artprotect;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.Block;

final class OriginTracker {
    record Key(UUID world,int x,int y,int z) {
        static Key of(Location l){return new Key(l.getWorld().getUID(),l.getBlockX(),l.getBlockY(),l.getBlockZ());}
        static Key of(Block b){return of(b.getLocation());}
    }
    record Actor(String id,String name) {
        static Actor natural(String name){return new Actor(name,name);}
    }
    private record Origin(Actor actor,long expires) {}
    private final Map<Key,Origin> data=new LinkedHashMap<>(128,0.75f,true);
    private final int capacity;
    private final long ttl;
    OriginTracker(int capacity,long ttl){this.capacity=capacity;this.ttl=ttl;}
    void put(Block block,Actor actor){
        data.put(Key.of(block),new Origin(actor,System.currentTimeMillis()+ttl));
        while(data.size()>capacity)data.remove(data.keySet().iterator().next());
    }
    Actor get(Block block,String fallback){
        if(block==null)return Actor.natural(fallback);
        Key key=Key.of(block);
        Origin origin=data.get(key);
        if(origin==null)return Actor.natural(fallback);
        if(origin.expires()<System.currentTimeMillis()){data.remove(key);return Actor.natural(fallback);}
        return origin.actor();
    }
    void remove(Block block){data.remove(Key.of(block));}
    void clear(){data.clear();}
}

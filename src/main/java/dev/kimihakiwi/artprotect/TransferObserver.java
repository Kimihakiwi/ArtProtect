package dev.kimihakiwi.artprotect;

import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import static dev.kimihakiwi.artprotect.OriginTracker.Actor;

final class TransferObserver {
    private record Attempt(Location source,Location destination,String sourceData,String destinationData,ItemStack item,int sourceCount,int destinationCount,Actor actor){}
    private final ArtProtect plugin;
    private final List<Attempt> attempts=new ArrayList<>();
    private final Map<OriginTracker.Key,Integer> touches=new HashMap<>();
    private boolean scheduled,overflow;
    TransferObserver(ArtProtect plugin){this.plugin=plugin;}
    private static Location location(Inventory inv){
        Location l=inv.getLocation();return l!=null&&l.getWorld()!=null?l:null;
    }
    private void mark(Location l){
        if(l==null)return;
        if(touches.size()>=1024){overflow=true;return;}
        touches.merge(OriginTracker.Key.of(l),1,Integer::sum);
        if(!scheduled){scheduled=true;Bukkit.getScheduler().runTask(plugin,this::finish);}
    }
    void touch(Inventory inv){if(plugin.enabled("automatic-transfer"))mark(location(inv));}
    void touch(Location l){if(plugin.enabled("automatic-transfer"))mark(l);}
    private static Inventory resolve(Location l){
        if(l==null||l.getWorld()==null||!l.getWorld().isChunkLoaded(l.getBlockX()>>4,l.getBlockZ()>>4))return null;
        if(!(l.getBlock().getState() instanceof Container c))return null;
        if(c instanceof org.bukkit.loot.Lootable loot&&loot.getLootTable()!=null)return null;
        Inventory inv=c.getInventory();
        return inv.getHolder() instanceof Container&&inv.getSize()<=54?inv:null;
    }
    private static int count(Inventory inv,ItemStack item){
        int total=0;
        for(ItemStack stack:inv.getContents())if(stack!=null&&stack.isSimilar(item))total+=stack.getAmount();
        return total;
    }
    static boolean plausible(int requested,int sourceDelta,int destinationDelta){
        return requested>0&&destinationDelta>0&&destinationDelta<=requested&&(sourceDelta==0||sourceDelta==-destinationDelta);
    }
    void observe(InventoryMoveItemEvent event,Actor actor){
        Location from=location(event.getSource()),to=location(event.getDestination());mark(from);mark(to);
        if(from==null||to==null||OriginTracker.Key.of(from).equals(OriginTracker.Key.of(to))||attempts.size()>=256){if(attempts.size()>=256)overflow=true;return;}
        if(resolve(from)==null||resolve(to)==null||!event.getSource().getViewers().isEmpty()||!event.getDestination().getViewers().isEmpty())return;
        ItemStack item=event.getItem().clone();
        if(item.getType().isAir()||item.getAmount()<1)return;
        attempts.add(new Attempt(from.clone(),to.clone(),from.getBlock().getBlockData().getAsString(),to.getBlock().getBlockData().getAsString(),item,count(event.getSource(),item),count(event.getDestination(),item),actor));
    }
    private void finish(){
        try{
            if(overflow)return;
            for(Attempt a:attempts){
                if(touches.getOrDefault(OriginTracker.Key.of(a.source()),0)!=1||touches.getOrDefault(OriginTracker.Key.of(a.destination()),0)!=1)continue;
                Inventory source=resolve(a.source()),destination=resolve(a.destination());
                if(source==null||destination==null||!source.getViewers().isEmpty()||!destination.getViewers().isEmpty())continue;
                if(!a.source().getBlock().getBlockData().getAsString().equals(a.sourceData())||!a.destination().getBlock().getBlockData().getAsString().equals(a.destinationData()))continue;
                int sourceDelta=count(source,a.item())-a.sourceCount(),destinationDelta=count(destination,a.item())-a.destinationCount();
                if(!plausible(a.item().getAmount(),sourceDelta,destinationDelta))continue;
                plugin.log("automatic-transfer",a.actor(),a.destination(),"transfer_observed",a.item().getType().name(),"","",
                    "from="+position(a.source())+"\nto="+position(a.destination())+"\nrequested="+a.item().getAmount()+"\ndestination_gain="+destinationDelta+"\nsource_delta_since_event="+sourceDelta+"\nitem="+Snapshots.item(a.item()),false);
            }
        }catch(RuntimeException|LinkageError e){plugin.captureFailure(e);}
        finally{attempts.clear();touches.clear();overflow=false;scheduled=false;}
    }
    private static String position(Location l){return l.getWorld().getUID()+":"+l.getBlockX()+","+l.getBlockY()+","+l.getBlockZ();}
}

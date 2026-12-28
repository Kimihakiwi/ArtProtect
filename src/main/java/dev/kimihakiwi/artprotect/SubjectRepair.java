package dev.kimihakiwi.artprotect;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.*;

/** State-only repair on an existing UUID; never spawns entities or grants missing items. */
final class SubjectRepair {
    private SubjectRepair(){}
    static boolean playerRecord(AuditRecord r){return Set.of("player_layout","repair_player_layout").contains(r.action());}
    static boolean frameRecord(AuditRecord r){return Set.of("frame_rotation","repair_frame_rotation").contains(r.action());}
    static boolean record(AuditRecord r){return playerRecord(r)||frameRecord(r);}
    static UUID subject(String state){
        String[] head=state.split("\n",2)[0].split(":",-1);
        if(head.length<3||!Set.of("player-layout-v1","frame-rotation-v1").contains(head[0]))throw new IllegalArgumentException("Unknown subject state");
        return UUID.fromString(head[1]);
    }
    static boolean compatible(AuditRecord r){
        if(!subject(r.before()).equals(subject(r.after())))return false;
        return playerRecord(r)?StackLayout.compatible(r.before(),r.after()):frameCompatible(r.before(),r.after());
    }
    private static String playerHeader(Player p){
        StringJoiner fixed=new StringJoiner(";");
        for(ItemStack item:p.getInventory().getArmorContents())fixed.add(StackLayout.fullFingerprint(item));
        for(ItemStack item:p.getInventory().getExtraContents())fixed.add(StackLayout.fullFingerprint(item));
        fixed.add(String.valueOf(p.getInventory().getHeldItemSlot()));
        return "player-layout-v1:"+p.getUniqueId()+":"+StackLayout.digest(fixed.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    static String playerCapture(Player p){
        if(!p.isOnline()||p.isDead()||p.getGameMode()==GameMode.CREATIVE||p.getGameMode()==GameMode.SPECTATOR)return "";
        var view=p.getOpenInventory();
        if(view.getType()!=InventoryType.CRAFTING||!StackLayout.empty(view.getCursor()))return "";
        for(ItemStack item:view.getTopInventory().getContents())if(!StackLayout.empty(item))return "";
        return StackLayout.capture(playerHeader(p),p.getInventory().getStorageContents());
    }
    static String frameCapture(ItemFrame frame){
        if(!frame.isValid()||frame.isDead()||frame.isFixed()||frame.customName()!=null||!frame.getPersistentDataContainer().isEmpty()||!frame.getScoreboardTags().isEmpty()||StackLayout.empty(frame.getItem()))return "";
        return "frame-rotation-v1:"+frame.getUniqueId()+":"+frame.getType().name()+":"+frame.getFacing().name()+":"+frame.isVisible()+":"+frame.getItemDropChance()+":"+StackLayout.fullFingerprint(frame.getItem())+"\n"+frame.getRotation().name();
    }
    static boolean frameCompatible(String a,String b){
        String[] x=a.split("\n",-1),y=b.split("\n",-1);
        if(x.length!=2||y.length!=2||!x[0].equals(y[0])||!x[0].startsWith("frame-rotation-v1:"))return false;
        subject(a);Rotation.valueOf(x[1]);Rotation.valueOf(y[1]);return true;
    }
    static Entity find(AuditRecord r){
        if(!compatible(r))return null;
        Entity e=Bukkit.getEntity(subject(r.after()));
        if(e==null||!e.isValid()||e.isDead()||!e.getWorld().getUID().toString().equals(r.worldId()))return null;
        if(playerRecord(r)&&e instanceof Player p&&playerCapture(p).equals(r.after()))return p;
        if(frameRecord(r)&&e instanceof ItemFrame frame&&frame.getLocation().getBlockX()==r.x()&&frame.getLocation().getBlockY()==r.y()&&frame.getLocation().getBlockZ()==r.z()&&frameCapture(frame).equals(r.after()))return frame;
        return null;
    }
    static void apply(Entity e,AuditRecord r){
        Entity current=find(r);
        if(current==null||!current.getUniqueId().equals(e.getUniqueId()))throw new IllegalStateException("Subject state changed");
        if(e instanceof Player p){
            PlayerInventory inv=p.getInventory();ItemStack[] old=inv.getStorageContents();
            for(int i=0;i<old.length;i++)if(old[i]!=null)old[i]=old[i].clone();
            ItemStack[] next=StackLayout.regroup(playerHeader(p),old,r.after(),r.before());
            try{inv.setStorageContents(next);if(!playerCapture(p).equals(r.before()))throw new IllegalStateException("Player layout verification failed");}
            catch(RuntimeException failure){try{inv.setStorageContents(old);}catch(RuntimeException restore){failure.addSuppressed(restore);}throw failure;}
        }else if(e instanceof ItemFrame frame){
            Rotation old=frame.getRotation();
            try{frame.setRotation(Rotation.valueOf(r.before().split("\n",-1)[1]));if(!frameCapture(frame).equals(r.before()))throw new IllegalStateException("Frame rotation verification failed");}
            catch(RuntimeException failure){try{frame.setRotation(old);}catch(RuntimeException restore){failure.addSuppressed(restore);}throw failure;}
        }else throw new IllegalStateException("Unsupported subject");
    }
}

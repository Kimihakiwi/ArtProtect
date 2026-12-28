package dev.kimihakiwi.artprotect;

import java.util.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.data.Openable;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.loot.Lootable;

final class ContainerLayout {
    private ContainerLayout(){}
    static Inventory inventory(Block b){
        if(!Set.of("CHEST","TRAPPED_CHEST","BARREL").contains(b.getType().name()))return null;
        if(b.getBlockData() instanceof org.bukkit.block.data.type.Chest chest&&chest.getType()!=org.bukkit.block.data.type.Chest.Type.SINGLE)return null;
        if(!(b.getState() instanceof Container c)||!c.getPersistentDataContainer().isEmpty()||c.customName()!=null||c.isLocked())return null;
        if(c instanceof Lootable loot&&loot.getLootTable()!=null)return null;
        Inventory inv=c.getInventory();
        return inv.getSize()==27&&inv.getHolder() instanceof Container?inv:null;
    }
    static String header(Block b){
        var data=b.getBlockData();
        if(data instanceof Openable o)o.setOpen(false);
        return "layout-v1:"+data.getAsString();
    }
    private static String fingerprint(ItemStack stack){
        if(stack==null||stack.getType().isAir())return "-";
        if(stack.getAmount()<1||stack.getAmount()>stack.getMaxStackSize())throw new IllegalArgumentException("Invalid stack size");
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stack.serializeAsBytes()));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    static String capture(Block b,ItemStack[] items){
        if(items.length!=27)throw new IllegalArgumentException("Invalid inventory size");
        StringJoiner result=new StringJoiner("\n");result.add(header(b));
        for(ItemStack stack:items)result.add(fingerprint(stack));
        return result.toString();
    }
    private static String[] parse(String state){
        String[] lines=state.split("\n",-1);
        if(lines.length!=28||!lines[0].startsWith("layout-v1:"))throw new IllegalArgumentException("Invalid layout");
        for(int i=1;i<lines.length;i++)if(!lines[i].equals("-")&&!lines[i].matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Invalid slot fingerprint");
        return lines;
    }
    static boolean compatible(String a,String b){
        String[] x=parse(a),y=parse(b);
        if(!x[0].equals(y[0]))return false;
        Arrays.sort(x,1,x.length);Arrays.sort(y,1,y.length);
        return Arrays.equals(x,y);
    }
    static boolean matches(Block b,String expected,String desired){
        Inventory inv=inventory(b);
        return inv!=null&&inv.getViewers().isEmpty()&&compatible(expected,desired)&&capture(b,inv.getContents()).equals(expected);
    }
    static <T> List<T> reorder(List<T> old,java.util.function.Function<T,String> fingerprint,String desired){
        if(old.size()!=27)throw new IllegalArgumentException("Invalid inventory size");
        Map<String,ArrayDeque<T>> available=new HashMap<>();
        for(T stack:old){
            String key=fingerprint.apply(stack);
            if(!key.equals("-"))available.computeIfAbsent(key,k->new ArrayDeque<>()).add(stack);
        }
        String[] slots=parse(desired);List<T> next=new ArrayList<>(27);
        for(int i=1;i<slots.length;i++){
            if(slots[i].equals("-")){next.add(null);continue;}
            var list=available.get(slots[i]);if(list==null||list.isEmpty())throw new IllegalStateException("Missing live stack");
            next.add(list.removeFirst());
        }
        if(available.values().stream().anyMatch(q->!q.isEmpty()))throw new IllegalStateException("Unassigned live stack");
        return next;
    }
    static String regroupCapture(Block b,ItemStack[] items){return StackLayout.capture("regroup-v1:"+header(b),items);}
    static boolean regroupMatches(Block b,String expected,String desired){
        Inventory inv=inventory(b);
        return inv!=null&&inv.getViewers().isEmpty()&&StackLayout.compatible(expected,desired)&&regroupCapture(b,inv.getContents()).equals(expected);
    }
    static void regroupApply(Block b,String expected,String desired){
        Inventory inv=inventory(b);
        if(inv==null||!inv.getViewers().isEmpty())throw new IllegalStateException("Container unavailable");
        ItemStack[] old=Snapshots.copy(inv);
        ItemStack[] next=StackLayout.regroup("regroup-v1:"+header(b),old,expected,desired);
        try{
            inv.setContents(next);
            if(!regroupCapture(b,inv.getContents()).equals(desired))throw new IllegalStateException("Container regroup verification failed");
        }catch(RuntimeException e){
            try{inv.setContents(old);}catch(RuntimeException restore){e.addSuppressed(restore);}
            throw e;
        }
    }
    static void apply(Block b,String expected,String desired){
        Inventory inv=inventory(b);
        if(inv==null||!inv.getViewers().isEmpty()||!compatible(expected,desired))throw new IllegalStateException("Container unavailable");
        ItemStack[] old=Snapshots.copy(inv);
        if(!capture(b,old).equals(expected))throw new IllegalStateException("Container changed");
        ItemStack[] next=reorder(Arrays.asList(old),ContainerLayout::fingerprint,desired).toArray(ItemStack[]::new);
        try{
            inv.setContents(next);
            if(!capture(b,inv.getContents()).equals(desired))throw new IllegalStateException("Container verification failed");
        }catch(RuntimeException e){
            try{inv.setContents(old);}catch(RuntimeException restore){e.addSuppressed(restore);}
            throw e;
        }
    }
}

package dev.kimihakiwi.artprotect;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import org.bukkit.inventory.ItemStack;

/** Quantity-conserving layout. No historical ItemStack bytes are deserialized. */
final class StackLayout {
    record Slot(String fingerprint,int amount) {
        Slot {
            if (!fingerprint.matches("[0-9a-f]{64}") || amount<1 || amount>99) throw new IllegalArgumentException("Invalid stack slot");
        }
        String encode(){return fingerprint+":"+amount;}
    }
    record State(String header,List<Slot> slots) {
        State {
            if(!header.startsWith("regroup-v1:")&&!header.startsWith("player-layout-v1:"))throw new IllegalArgumentException("Invalid layout header");
            int size=header.startsWith("regroup-v1:")?27:36;
            if(slots.size()!=size||header.indexOf('\n')>=0||header.length()>512)throw new IllegalArgumentException("Invalid layout size");
            slots=Collections.unmodifiableList(new ArrayList<>(slots));
        }
        String encode(){StringJoiner out=new StringJoiner("\n").add(header);for(Slot slot:slots)out.add(slot==null?"-":slot.encode());return out.toString();}
        Map<String,Integer> totals(){Map<String,Integer> out=new HashMap<>();for(Slot slot:slots)if(slot!=null)out.merge(slot.fingerprint(),slot.amount(),Math::addExact);return out;}
    }
    private StackLayout(){}
    static State parse(String text){
        String[] lines=text.split("\n",-1);List<Slot> slots=new ArrayList<>();
        for(int i=1;i<lines.length;i++){
            if(lines[i].equals("-")){slots.add(null);continue;}
            String[] parts=lines[i].split(":",-1);
            if(parts.length!=2)throw new IllegalArgumentException("Invalid stack slot");
            slots.add(new Slot(parts[0],Integer.parseInt(parts[1])));
        }
        State state=new State(lines[0],slots);
        if(!state.encode().equals(text))throw new IllegalArgumentException("Noncanonical layout");
        return state;
    }
    static boolean compatible(String a,String b){State x=parse(a),y=parse(b);return x.header().equals(y.header())&&x.totals().equals(y.totals());}
    static String digest(byte[] bytes){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    static boolean empty(ItemStack item){return item==null||item.getType().isAir();}
    static String fullFingerprint(ItemStack item){return empty(item)?"-":digest(item.serializeAsBytes());}
    static String typeFingerprint(ItemStack item){ItemStack copy=item.clone();copy.setAmount(1);return digest(copy.serializeAsBytes());}
    static Slot slot(ItemStack item){
        if(empty(item))return null;
        if(item.getAmount()>item.getMaxStackSize())throw new IllegalArgumentException("Oversize stack");
        return new Slot(typeFingerprint(item),item.getAmount());
    }
    static String capture(String header,ItemStack[] items){List<Slot> slots=new ArrayList<>();for(ItemStack item:items)slots.add(slot(item));return new State(header,slots).encode();}
    static ItemStack[] regroup(String header,ItemStack[] current,String expected,String desired){
        if(!capture(header,current).equals(expected)||!compatible(expected,desired))throw new IllegalStateException("Inventory changed or different totals");
        Map<String,ItemStack> prototypes=new HashMap<>();
        for(ItemStack item:current)if(!empty(item)){
            ItemStack existing=prototypes.putIfAbsent(typeFingerprint(item),item);
            if(existing!=null&&!existing.isSimilar(item))throw new IllegalStateException("Ambiguous item fingerprint");
        }
        State next=parse(desired);ItemStack[] result=new ItemStack[current.length];
        for(int i=0;i<result.length;i++){
            Slot slot=next.slots().get(i);if(slot==null)continue;
            ItemStack prototype=prototypes.get(slot.fingerprint());
            if(prototype==null||slot.amount()>prototype.getMaxStackSize())throw new IllegalStateException("Missing or oversized live stack");
            ItemStack item=prototype.clone();item.setAmount(slot.amount());result[i]=item;
        }
        if(!capture(header,result).equals(desired))throw new IllegalStateException("Regroup verification failed");
        return result;
    }
}

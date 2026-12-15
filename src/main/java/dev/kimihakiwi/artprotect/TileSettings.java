package dev.kimihakiwi.artprotect;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.bukkit.Material;
import org.bukkit.block.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.WritableBookMeta;
import org.bukkit.loot.Lootable;

final class TileSettings {
    record State(String kind,String blockData,String fingerprint,int value,int max) {
        State {
            if(!kind.equals("crafter")&&!kind.equals("lectern"))throw new IllegalArgumentException("Unknown tile kind");
            if(!blockData.startsWith("minecraft:"+kind+"[")||!fingerprint.matches("[0-9a-f]{64}")||value<0||value>max||max<0||max>1023||kind.equals("crafter")&&max!=511)
                throw new IllegalArgumentException("Invalid tile settings");
        }
        String encode(){return "tile-settings-v1\n"+kind+"\n"+blockData+"\n"+fingerprint+"\n"+value+"\n"+max;}
    }
    private TileSettings(){}
    static State parse(String text){
        String[] fields=text.split("\n",-1);
        if(fields.length!=6||!fields[0].equals("tile-settings-v1"))throw new IllegalArgumentException("Invalid tile state format");
        State state=new State(fields[1],fields[2],fields[3],Integer.parseInt(fields[4]),Integer.parseInt(fields[5]));
        if(!state.encode().equals(text))throw new IllegalArgumentException("Noncanonical tile state");
        return state;
    }
    static boolean compatible(String first,String second){
        State a=parse(first),b=parse(second);
        return a.kind().equals(b.kind())&&a.blockData().equals(b.blockData())&&a.fingerprint().equals(b.fingerprint())&&a.max()==b.max();
    }
    private static String digest(byte[] value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));}
        catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static boolean empty(ItemStack stack){return stack==null||stack.getType().isAir();}
    static String capture(BlockState state)throws IOException{
        if(!(state instanceof TileState tile)||!tile.getPersistentDataContainer().isEmpty())return "";
        String data=state.getBlockData().getAsString();
        if(state instanceof Crafter crafter){
            if(crafter.customName()!=null||crafter.isLocked()||crafter.isTriggered()||crafter.getCraftingTicks()!=0||
                !(crafter.getBlockData() instanceof org.bukkit.block.data.type.Crafter block)||block.isCrafting()||block.isTriggered())return "";
            if(crafter instanceof Lootable loot&&loot.getLootTable()!=null)return "";
            for(ItemStack item:crafter.getSnapshotInventory().getContents())if(!empty(item))return "";
            int mask=0;
            for(int i=0;i<9;i++)if(crafter.isSlotDisabled(i))mask|=1<<i;
            return new State("crafter",data,digest(tile.getPersistentDataContainer().serializeToBytes()),mask,511).encode();
        }
        if(state instanceof Lectern lectern){
            if(!(lectern.getBlockData() instanceof org.bukkit.block.data.type.Lectern block)||!block.hasBook()||block.isPowered())return "";
            ItemStack book=lectern.getSnapshotInventory().getItem(0);
            if(empty(book)||book.getAmount()!=1||!SetBook.isBook(book.getType())||!(book.getItemMeta() instanceof WritableBookMeta meta)||meta.getPageCount()<1)return "";
            int page=lectern.getPage(),max=meta.getPageCount()-1;
            if(page<0||page>max||max>1023)return "";
            return new State("lectern",data,digest(book.serializeAsBytes()),page,max).encode();
        }
        return "";
    }
    private static final class SetBook {
        static boolean isBook(Material material){return material==Material.WRITTEN_BOOK||material==Material.WRITABLE_BOOK;}
    }
    private static Inventory inventory(BlockState state){
        if(state instanceof Crafter crafter)return crafter.getInventory();
        if(state instanceof Lectern lectern)return lectern.getInventory();
        return null;
    }
    static boolean matches(Block block,String expected,String desired)throws IOException{
        if(!compatible(expected,desired))return false;
        BlockState state=block.getState();Inventory inv=inventory(state);
        return inv!=null&&inv.getViewers().isEmpty()&&capture(state).equals(expected);
    }
    static void apply(Block block,String expected,String desired)throws IOException{
        if(!compatible(expected,desired))throw new IllegalArgumentException("Incompatible tile settings");
        BlockState state=block.getState();Inventory inv=inventory(state);
        if(inv==null||!inv.getViewers().isEmpty()||!capture(state).equals(expected))throw new IllegalStateException("Tile settings changed");
        State next=parse(desired);
        if(state instanceof Crafter crafter){for(int i=0;i<9;i++)crafter.setSlotDisabled(i,(next.value()&(1<<i))!=0);}
        else if(state instanceof Lectern lectern)lectern.setPage(next.value());
        else throw new IllegalStateException("Unsupported tile");
        if(!state.update(false,false)||!capture(block.getState()).equals(desired))throw new IllegalStateException("Tile update verification failed");
    }
}

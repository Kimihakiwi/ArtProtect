package dev.kimihakiwi.artprotect;

import java.io.IOException;
import java.util.Base64;
import java.util.Arrays;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.Sign;
import org.bukkit.block.TileState;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Tameable;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.EntityEquipment;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.block.DecoratedPot;
import org.bukkit.block.ChiseledBookshelf;
import org.bukkit.block.Lectern;
import org.bukkit.block.Jukebox;
import org.bukkit.block.Crafter;

final class Snapshots {
    private Snapshots() {}

    static String encode(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    static String item(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return "-";
        StringBuilder result=new StringBuilder(stack.getType().getKey()+","+stack.getAmount()+","+encode(stack.serializeAsBytes()));
        var meta=stack.getItemMeta();
        if(meta!=null){
            if(meta.hasDisplayName())result.append("\tname=").append(text(MiniMessage.miniMessage().serialize(meta.displayName())));
            if(meta.hasLore()&&meta.lore()!=null)for(var line:meta.lore())result.append("\tlore=").append(text(MiniMessage.miniMessage().serialize(line)));
            meta.getEnchants().forEach((enchant,level)->result.append("\tenchant=").append(enchant.getKey()).append(':').append(level));
            if(meta instanceof org.bukkit.inventory.meta.EnchantmentStorageMeta book)book.getStoredEnchants().forEach((enchant,level)->result.append("\tstored_enchant=").append(enchant.getKey()).append(':').append(level));
        }
        if(result.length()>900_000)throw new IllegalArgumentException("Item snapshot too large");
        return result.toString();
    }

    private static String text(String value){return value.replace("\\","\\\\").replace("\r","\\r").replace("\n","\\n").replace("\t","\\t");}

    static ItemStack[] copy(Inventory inventory) {
        ItemStack[] source=inventory.getContents();
        ItemStack[] result=new ItemStack[source.length];
        for(int i=0;i<source.length;i++)if(source[i]!=null)result[i]=source[i].clone();
        return result;
    }

    static String inventory(ItemStack[] contents) {
        StringBuilder text=new StringBuilder("size=").append(contents.length);
        for(int i=0;i<contents.length;i++){
            if(contents[i]!=null&&!contents[i].getType().isAir())
                text.append('\n').append(i).append('=').append(item(contents[i]));
            if(text.length()>900_000)throw new IllegalArgumentException("Inventory snapshot too large");
        }
        return text.toString();
    }

    static boolean same(ItemStack[] a,ItemStack[] b){return Arrays.equals(a,b);}

    static String delta(ItemStack[] before,ItemStack[] after){
        java.util.Map<ItemStack,Integer> counts=new java.util.LinkedHashMap<>();
        for(int pass=0;pass<2;pass++){
            for(ItemStack stack:pass==0?before:after){
                if(stack==null||stack.getType().isAir())continue;
                ItemStack key=stack.clone();key.setAmount(1);
                counts.merge(key,pass==0?-stack.getAmount():stack.getAmount(),Integer::sum);
            }
        }
        StringBuilder text=new StringBuilder();
        for(var entry:counts.entrySet())if(entry.getValue()!=0){
            text.append("\n").append(entry.getKey().getType().getKey()).append(':').append(entry.getValue());
        }
        return text.toString();
    }

    static String block(BlockState state) throws IOException {
        StringBuilder text=new StringBuilder();
        if(state instanceof TileState tile){
            text.append("tile=true\npdc=").append(encode(tile.getPersistentDataContainer().serializeToBytes()));
        }
        if(state instanceof Container container){
            text.append("\n").append(inventory(container.getSnapshotInventory().getContents()));
        }
        if(state instanceof DecoratedPot pot){
            text.append("\nsherds=").append(pot.getSherds());
            text.append("\n").append(inventory(pot.getSnapshotInventory().getContents()));
        }else if(state instanceof ChiseledBookshelf shelf){
            text.append("\nlastSlot=").append(shelf.getLastInteractedSlot());
            text.append("\n").append(inventory(shelf.getSnapshotInventory().getContents()));
        }else if(state instanceof Lectern lectern){
            text.append("\npage=").append(lectern.getPage());
            text.append("\n").append(inventory(lectern.getSnapshotInventory().getContents()));
        }else if(state instanceof Jukebox jukebox){
            text.append("\nrecord=").append(item(jukebox.getRecord()));
        }
        if(state instanceof Crafter crafter){
            text.append("\ndisabledSlots=");
            for(int i=0;i<9;i++)if(crafter.isSlotDisabled(i))text.append(i).append(',');
        }
        if(state instanceof Sign sign){
            text.append("\nwaxed=").append(sign.isWaxed());
            for(Side side:Side.values()){
                var face=sign.getSide(side);
                text.append('\n').append(side.name()).append(".color=").append(face.getColor());
                text.append('\n').append(side.name()).append(".glowing=").append(face.isGlowingText());
                for(int i=0;i<4;i++)text.append('\n').append(side.name()).append('.').append(i).append('=')
                    .append(encode(MiniMessage.miniMessage().serialize(face.line(i)).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            }
        }
        return text.toString();
    }

    static String entity(Entity entity){
        StringBuilder text=new StringBuilder("uuid=").append(entity.getUniqueId())
            .append("\nname=").append(text(String.valueOf(entity.getCustomName())))
            .append("\nrotation=").append(entity.getLocation().getYaw()).append(',').append(entity.getLocation().getPitch());
        if(entity instanceof LivingEntity living){
            text.append("\nhealth=").append(living.getHealth());
            text.append("\npickup=").append(living.getCanPickupItems());
            text.append("\ncollidable=").append(living.isCollidable());
            text.append("\ninvisible=").append(living.isInvisible());
            for(var effect:living.getActivePotionEffects())text.append("\neffect=").append(effect.getType().getKey()).append(',').append(effect.getAmplifier()).append(',').append(effect.getDuration());
            EntityEquipment equipment=living.getEquipment();
            if(equipment!=null){
                text.append("\nmain=").append(item(equipment.getItemInMainHand()));
                text.append("\noff=").append(item(equipment.getItemInOffHand()));
                text.append("\narmor=").append(inventory(equipment.getArmorContents()));
            }
        }
        if(entity instanceof org.bukkit.entity.Ageable ageable)text.append("\nage=").append(ageable.getAge()).append("\nageLocked=").append(ageable.getAgeLock());
        if(entity instanceof Tameable tame){
            text.append("\ntamed=").append(tame.isTamed());
            if(tame.getOwner()!=null)text.append("\nowner=").append(tame.getOwner().getUniqueId());
        }
        return text.toString();
    }
}

package dev.kimihakiwi.artprotect;

import java.lang.reflect.Method;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;

final class OptionalHooks implements Listener {
    private final ArtProtect plugin;
    private final ArtProtectAPI api;
    OptionalHooks(ArtProtect plugin,ArtProtectAPI api){this.plugin=plugin;this.api=api;}

    @FunctionalInterface private interface Capture {void accept(Event event)throws ReflectiveOperationException;}
    @FunctionalInterface private interface Factory {Capture resolve(Class<?> event)throws ReflectiveOperationException;}

    private void bind(String provider,String eventName,Factory factory){
        Plugin dependency=plugin.getServer().getPluginManager().getPlugin(provider);
        if(dependency==null||!dependency.isEnabled())return;
        try{
            Class<? extends Event> event=Class.forName(eventName,false,dependency.getClass().getClassLoader()).asSubclass(Event.class);
            Capture capture=factory.resolve(event);
            plugin.getServer().getPluginManager().registerEvent(event,this,EventPriority.MONITOR,(listener,value)->{
                try{capture.accept(value);}catch(ReflectiveOperationException|RuntimeException|LinkageError e){plugin.captureFailure(e);}
            },plugin,true);
        }catch(ReflectiveOperationException|RuntimeException|LinkageError e){plugin.getLogger().warning("Optional integration unavailable: "+provider+" / "+eventName);}
    }

    private Factory custom(String action,String locationMethod,boolean nexo){
        return event->{
            Method player=event.getMethod("getPlayer"),location=event.getMethod(locationMethod);
            Method id=nexo?event.getMethod("getMechanic"):event.getMethod("getNamespacedID");
            Method mechanicId=nexo?id.getReturnType().getMethod("getItemID"):null;
            return value->{
                if(!plugin.enabled("custom-content"))return;
                if(value.isAsynchronous()){plugin.captureFailure(new IllegalStateException("Async custom content event"));return;}
                Object owner=player.invoke(value),object=location.invoke(value),identifier=id.invoke(value);
                Location where=object instanceof Block b?b.getLocation():object instanceof Entity entity?entity.getLocation():null;
                if(where==null)return;
                String name=String.valueOf(nexo?mechanicId.invoke(identifier):identifier);
                plugin.log("custom-content",AuditListener.actor(owner instanceof Entity e?e:null),where,action,name,"","",object instanceof Entity e?e.getUniqueId().toString():"",false);
            };
        };
    }

    void register(){
        String n="com.nexomc.nexo.api.events.";
        bind("Nexo",n+"custom_block.NexoBlockPlaceEvent",custom("nexo_block_place","getBlock",true));
        bind("Nexo",n+"custom_block.NexoBlockBreakEvent",custom("nexo_block_break","getBlock",true));
        bind("Nexo",n+"furniture.NexoFurniturePlaceEvent",custom("nexo_furniture_place","getBaseEntity",true));
        bind("Nexo",n+"furniture.NexoFurnitureBreakEvent",custom("nexo_furniture_break","getBaseEntity",true));
        String i="dev.lone.itemsadder.api.Events.";
        bind("ItemsAdder",i+"CustomBlockPlaceEvent",custom("itemsadder_block_place","getBlock",false));
        bind("ItemsAdder",i+"CustomBlockBreakEvent",custom("itemsadder_block_break","getBlock",false));
        bind("ItemsAdder",i+"FurniturePlaceSuccessEvent",custom("itemsadder_furniture_place","getBukkitEntity",false));
        bind("ItemsAdder",i+"FurnitureBreakEvent",custom("itemsadder_furniture_break","getBukkitEntity",false));
        bind("ExcellentEconomy","su.nightexpress.excellenteconomy.api.event.ChangeBalanceEvent",event->{
            Method user=event.getMethod("getUser"),currency=event.getMethod("getCurrency"),before=event.getMethod("getOldAmount"),after=event.getMethod("getNewAmount");
            Method uuid=user.getReturnType().getMethod("getId"),name=user.getReturnType().getMethod("getName"),currencyId=currency.getReturnType().getMethod("getId");
            return value->{
                if(!plugin.enabled("economy"))return;
                Object account=user.invoke(value);
                api.recordEconomy((UUID)uuid.invoke(account),String.valueOf(name.invoke(account)),String.valueOf(currencyId.invoke(currency.invoke(value))),
                    String.valueOf(before.invoke(value)),String.valueOf(after.invoke(value)),"ExcellentEconomy balance event");
            };
        });
        Factory shop=event->{
            Method player=event.getMethod("getPlayer"),amount=event.getMethod("getAmount"),price=event.getMethod("getPrice"),
                result=event.getMethod("getTransactionResult"),type=event.getMethod("getTransactionType"),item=event.getMethod("getItemStack");
            return value->{
                if(!plugin.enabled("shop")||value.isAsynchronous())return;
                String outcome=String.valueOf(result.invoke(value));
                if(!outcome.equals("SUCCESS")&&!outcome.equals("SUCCESS_COMMANDS_EXECUTED"))return;
                Player p=(Player)player.invoke(value);
                if(p==null)return;
                Object stack=item.invoke(value);
                String evidence="type="+type.invoke(value)+"\namount="+amount.invoke(value)+"\nprice="+price.invoke(value);
                if(stack instanceof org.bukkit.inventory.ItemStack s)evidence+="\n"+Snapshots.item(s);
                plugin.log("shop",AuditListener.actor(p),p.getLocation(),"shop_transaction","EconomyShopGUI","","",evidence,false);
            };
        };
        bind("EconomyShopGUI","me.gypopo.economyshopgui.api.events.PostTransactionEvent",shop);
        bind("EconomyShopGUI-Premium","me.gypopo.economyshopgui.api.events.PostTransactionEvent",shop);
    }
}

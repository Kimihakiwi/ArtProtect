package dev.kimihakiwi.artprotect;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.Set;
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

    private Factory craftEngine(String action,boolean furniture){
        return event->{
            // All four events extend Bukkit PlayerEvent, including custom-block break.
            // 네 이벤트 모두 Bukkit PlayerEvent 상속.
            Method location=event.getMethod("location"),content=event.getMethod(furniture?"furniture":"customBlock");
            Method id=content.getReturnType().getMethod("id"),uuid=furniture?content.getReturnType().getMethod("uuid"):null;
            return value->{
                if(!plugin.enabled("custom-content"))return;
                if(value.isAsynchronous()){plugin.captureFailure(new IllegalStateException("Async CraftEngine event"));return;}
                Location where=(Location)location.invoke(value);
                if(where==null||where.getWorld()==null)return;
                Object object=content.invoke(value);
                if(object==null)return;
                Player player=((org.bukkit.event.player.PlayerEvent)value).getPlayer();
                plugin.invalidate(where);
                plugin.log("custom-content",AuditListener.actor(player),where,action,String.valueOf(id.invoke(object)),"","",
                    "provider=CraftEngine\nevent_observed=true"+(furniture?"\nfurniture_uuid="+uuid.invoke(object):""),false);
            };
        };
    }

    void register(){
        if(plugin.teleportWatch()!=null){
            bind("Essentials","net.essentialsx.api.v2.events.TeleportRequestResponseEvent",event->{
                Method requester=event.getMethod("getRequester"),requestee=event.getMethod("getRequestee"),accept=event.getMethod("isAccept"),request=event.getMethod("getTpaRequest");
                Method uuid=requester.getReturnType().getMethod("getUUID"),here=request.getReturnType().getMethod("isHere");
                return value->{
                    if(value.isAsynchronous()||!Boolean.TRUE.equals(accept.invoke(value)))return;
                    UUID sender=(UUID)uuid.invoke(requester.invoke(value)),receiver=(UUID)uuid.invoke(requestee.invoke(value));
                    boolean pull=Boolean.TRUE.equals(here.invoke(request.invoke(value)));
                    plugin.teleportWatch().accepted(pull?receiver:sender,pull?sender:receiver);
                };
            });
            bind("CMI","com.Zrips.CMI.events.CMIPlayerTeleportRequestEvent",event->{
                Method offer=event.getMethod("getWhoOffers"),recipient=event.getMethod("getWhoAccepts"),type=event.getMethod("getAction");
                return value->{
                    if(value.isAsynchronous())return;
                    String action=String.valueOf(type.invoke(value));
                    if(!Set.of("tpa","tpahere").contains(action))return;
                    Player from=(Player)offer.invoke(value),to=(Player)recipient.invoke(value);
                    if(from!=null&&to!=null)plugin.log("teleport-suspicion",AuditListener.actor(from),from.getLocation(),"tpa_request","PLAYER","","",
                        "provider=CMI\nkind="+action+"\nrecipient="+to.getUniqueId()+"\nrecipient_name="+to.getName()+"\nrequest_only=true",false);
                };
            });
        }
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
        String ce="net.momirealms.craftengine.bukkit.api.event.";
        bind("CraftEngine",ce+"CustomBlockPlaceEvent",craftEngine("craftengine_block_place",false));
        bind("CraftEngine",ce+"CustomBlockBreakEvent",craftEngine("craftengine_block_break",false));
        bind("CraftEngine",ce+"FurniturePlaceEvent",craftEngine("craftengine_furniture_place",true));
        bind("CraftEngine",ce+"FurnitureBreakEvent",craftEngine("craftengine_furniture_break",true));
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

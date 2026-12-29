package dev.kimihakiwi.artprotect;

import java.util.*;
import java.util.function.Supplier;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import static dev.kimihakiwi.artprotect.OriginTracker.Actor;

final class AuditListener implements Listener {
    private final ArtProtect plugin;
    private final TransferObserver transfers;
    private final ContainerSession containerSessions;
    private final TileSession tileSessions;
    private final OriginTracker fire=new OriginTracker(50_000,600_000);
    private final OriginTracker fluid=new OriginTracker(50_000,600_000);
    private final Map<OriginTracker.Key,PendingBlock> naturalChanges=new HashMap<>();
    private final Map<OriginTracker.Key,PendingInventory> inventories=new HashMap<>();
    private record PendingBlock(Location location,String before,String detail,Actor actor,String action){}
    private record PendingInventory(Inventory inventory,Location location,ItemStack[] before,Actor actor,String cause,String source){}
    private record SpecialChange(Location location,String type,String before,Actor actor,String signState){}
    private final Map<OriginTracker.Key,SpecialChange> special=new HashMap<>();
    private boolean blockTask,inventoryTask,specialTask;

    AuditListener(ArtProtect plugin){this.plugin=plugin;this.transfers=new TransferObserver(plugin);this.containerSessions=new ContainerSession(plugin);this.tileSessions=new TileSession(plugin);}
    static Actor actor(Entity entity){
        if(entity==null)return Actor.natural("=unknown");
        if(entity instanceof Player p)return new Actor(p.getUniqueId().toString(),p.getName());
        return new Actor(entity.getUniqueId().toString(),"="+entity.getType().name().toLowerCase(Locale.ROOT));
    }
    private String detail(Supplier<String> supplier){try{return supplier.get();}catch(RuntimeException|LinkageError e){plugin.captureFailure(e);return "capture_failed";}}
    private String blockDetail(BlockState state){
        try{return Snapshots.block(state);}catch(Exception|LinkageError e){plugin.captureFailure(e);return "capture_failed";}
    }
    private boolean simple(BlockState state){return !(state instanceof TileState);}
    private void action(String group,Entity e,String action,String target,String detail){
        plugin.log(group,actor(e),e==null?null:e.getLocation(),action,target,"","",detail,false);
    }
    private void block(String group,Actor actor,BlockState old,BlockState next,String action){
        if(!plugin.enabled(group))return;
        String before=old.getBlockData().getAsString(),after=next.getBlockData().getAsString();
        if(before.equals(after))return;
        tileSessions.invalidate(old.getLocation());special.remove(OriginTracker.Key.of(old.getLocation()));
        plugin.invalidate(old.getLocation());
        plugin.log(group,actor,old.getLocation(),action,next.getType().isAir()?old.getType().name():next.getType().name(),
            before,after,blockDetail(old)+"\n---after---\n"+blockDetail(next),simple(old)&&simple(next));
    }
    private static boolean fireType(Material type){return type==Material.FIRE||type.name().equals("SOUL_FIRE");}
    private static boolean liquid(Material type){return type==Material.WATER||type==Material.LAVA;}
    private void observe(Block block,Actor source,String action){
        if(!plugin.enabled("natural"))return;
        Location location=block.getLocation();
        transfers.touch(location);containerSessions.invalidate(location);tileSessions.invalidate(location);special.remove(OriginTracker.Key.of(location));plugin.invalidate(location);
        OriginTracker.Key key=OriginTracker.Key.of(location);
        PendingBlock prev=naturalChanges.get(key);
        if(prev!=null){
            Actor chosen=prev.actor().equals(source)?source:Actor.natural("=mixed");
            naturalChanges.put(key,new PendingBlock(location,prev.before(),prev.detail(),chosen,action));
            return;
        }
        if(naturalChanges.size()>=8192){plugin.captureFailure(new IllegalStateException("Natural event buffer full"));return;}
        BlockState old=block.getState();
        naturalChanges.put(key,new PendingBlock(location,old.getBlockData().getAsString(),blockDetail(old),source,action));
        if(!blockTask){
            blockTask=true;
            Bukkit.getScheduler().runTask(plugin,this::finishBlocks);
        }
    }
    private void finishBlocks(){
        blockTask=false;
        List<PendingBlock> changes=new ArrayList<>(naturalChanges.values());
        naturalChanges.clear();
        for(PendingBlock change:changes){
            Location l=change.location();
            if(l.getWorld()==null||!l.getWorld().isChunkLoaded(l.getBlockX()>>4,l.getBlockZ()>>4))continue;
            Block current=l.getBlock();
            String next=current.getBlockData().getAsString();
            if(!change.before().equals(next)){
                if(!fireType(current.getType()))fire.remove(current);
                if(!liquid(current.getType()))fluid.remove(current);
                plugin.log("natural",change.actor(),l,change.action(),current.getType().name(),change.before(),next,
                    change.detail()+"\n---after---\n"+blockDetail(current.getState()),false);
            }
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onPlace(BlockPlaceEvent e){
        if(!e.canBuild())return;
        Block placed=e.getBlockPlaced();
        String previous=plugin.latestRecord(placed.getLocation());
        transfers.touch(placed.getLocation());containerSessions.invalidate(placed.getLocation());tileSessions.invalidate(placed.getLocation());special.remove(OriginTracker.Key.of(placed));
        plugin.invalidate(placed.getLocation());
        if(e instanceof BlockMultiPlaceEvent multi){
            for(BlockState old:multi.getReplacedBlockStates()){
                Block b=old.getBlock();transfers.touch(b.getLocation());containerSessions.invalidate(b.getLocation());tileSessions.invalidate(b.getLocation());special.remove(OriginTracker.Key.of(b));plugin.invalidate(b.getLocation());fire.remove(b);fluid.remove(b);
                block("blocks",actor(e.getPlayer()),old,b.getState(),"block_multi_place");
            }
        }else{
            fire.remove(placed);fluid.remove(placed);
            block("blocks",actor(e.getPlayer()),e.getBlockReplacedState(),placed.getState(),"block_place");
            plugin.linkRecorded(placed.getLocation(),previous);
        }
        if(fireType(placed.getType()))fire.put(placed,actor(e.getPlayer()));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onBreak(BlockBreakEvent e){
        Block b=e.getBlock();
        String previous=plugin.latestRecord(b.getLocation());
        transfers.touch(b.getLocation());containerSessions.invalidate(b.getLocation());tileSessions.invalidate(b.getLocation());special.remove(OriginTracker.Key.of(b));plugin.invalidate(b.getLocation());
        fire.remove(b);fluid.remove(b);
        if(!plugin.enabled("blocks"))return;
        BlockState old=b.getState();
        plugin.log("blocks",actor(e.getPlayer()),b.getLocation(),"block_break",b.getType().name(),old.getBlockData().getAsString(),
            "minecraft:air",blockDetail(old),simple(old));
        plugin.linkRecorded(b.getLocation(),previous);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onBlockDrops(BlockDropItemEvent e){
        if(!plugin.enabled("recovery-evidence"))return;
        BlockState before=e.getBlockState();
        plugin.log("recovery-evidence",actor(e.getPlayer()),e.getBlock().getLocation(),"block_drop_evidence",before.getType().name(),"","",
            detail(()->"observed_event=true\n---block-before---\n"+blockDetail(before)+"\n---drops---\n"+
                Snapshots.inventory(e.getItems().stream().map(Item::getItemStack).toArray(ItemStack[]::new))),false);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e){
        Block b=e.getBlock();Actor a=actor(e.getPlayer());
        fluid.put(b,a);observe(b,a,"bucket_empty");
        action("player-actions",e.getPlayer(),"bucket_use",e.getBucket().name(),"empty at "+b.getX()+","+b.getY()+","+b.getZ());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onBucketFill(PlayerBucketFillEvent e){
        Block b=e.getBlock();observe(b,actor(e.getPlayer()),"bucket_fill");fluid.remove(b);
        action("player-actions",e.getPlayer(),"bucket_use",e.getBucket().name(),"fill at "+b.getX()+","+b.getY()+","+b.getZ());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onFlow(BlockFromToEvent e){
        Block from=e.getBlock(),to=e.getToBlock();
        if(!liquid(from.getType()))return;
        Actor a=fluid.get(from,from.getType()==Material.LAVA?"=lava":"=water");
        fluid.put(to,a);observe(to,a,"liquid_flow");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onIgnite(BlockIgniteEvent e){
        Block from=e.getIgnitingBlock(),to=e.getBlock();
        Actor a=switch(e.getCause().name()){
            case "LIGHTNING"->Actor.natural("=lightning");
            case "LAVA"->fluid.get(from,"=lava");
            case "SPREAD"->fire.get(from,"=fire");
            case "EXPLOSION"->Actor.natural("=explosion");
            default->e.getPlayer()!=null?actor(e.getPlayer()):Actor.natural("="+e.getCause().name().toLowerCase(Locale.ROOT));
        };
        fire.put(to,a);observe(to,a,"fire_ignite");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onSpread(BlockSpreadEvent e){
        if(fireType(e.getNewState().getType())){
            Actor a=fire.get(e.getSource(),"=fire");
            fire.put(e.getBlock(),a);observe(e.getBlock(),a,"fire_spread");
        }else block("natural",Actor.natural("=growth"),e.getBlock().getState(),e.getNewState(),"block_spread");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onBurn(BlockBurnEvent e){
        observe(e.getBlock(),fire.get(e.getIgnitingBlock(),"=fire"),"block_burn");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onFade(BlockFadeEvent e){
        Actor a=fireType(e.getBlock().getType())?fire.get(e.getBlock(),"=fire"):Actor.natural("=natural");
        block("natural",a,e.getBlock().getState(),e.getNewState(),"block_fade");
        fire.remove(e.getBlock());fluid.remove(e.getBlock());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onForm(BlockFormEvent e){block("natural",Actor.natural("=natural"),e.getBlock().getState(),e.getNewState(),"block_form");}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onGrow(BlockGrowEvent e){block("natural",Actor.natural("=growth"),e.getBlock().getState(),e.getNewState(),"block_grow");}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onPistonExtend(BlockPistonExtendEvent e){
        Actor a=Actor.natural("=piston");
        observe(e.getBlock(),a,"piston_move");
        observe(e.getBlock().getRelative(e.getDirection()),a,"piston_move");
        for(Block b:e.getBlocks()){observe(b,a,"piston_move");observe(b.getRelative(e.getDirection()),a,"piston_move");}
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onPistonRetract(BlockPistonRetractEvent e){
        Actor a=Actor.natural("=piston");
        observe(e.getBlock(),a,"piston_move");
        observe(e.getBlock().getRelative(e.getDirection()),a,"piston_move");
        for(Block b:e.getBlocks()){observe(b,a,"piston_move");observe(b.getRelative(e.getDirection().getOppositeFace()),a,"piston_move");observe(b.getRelative(e.getDirection()),a,"piston_move");}
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onEntityBlock(EntityChangeBlockEvent e){observe(e.getBlock(),actor(e.getEntity()),"entity_block_change");}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onEntityExplode(EntityExplodeEvent e){
        if(!plugin.enabled("natural"))return;
        Actor a=actor(e.getEntity());
        for(Block b:e.blockList())observe(b,a,"explosion");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onBlockExplode(BlockExplodeEvent e){
        if(!plugin.enabled("natural"))return;
        for(Block b:e.blockList())observe(b,Actor.natural("=explosion"),"explosion");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onSign(SignChangeEvent e){
        if(!plugin.enabled("blocks"))return;
        watchSpecial(e.getBlock(),actor(e.getPlayer()));
        StringBuilder lines=new StringBuilder("side=").append(e.getSide().name());
        lines.append("\n---before---\n").append(blockDetail(e.getBlock().getState()));
        lines.append("\n---new-lines---");
        for(var line:e.lines())lines.append('\n').append(MiniMessage.miniMessage().serialize(line));
        plugin.log("blocks",actor(e.getPlayer()),e.getBlock().getLocation(),"sign_change",e.getBlock().getType().name(),"","",lines.toString(),false);
    }

    private void watchSpecial(Block b,Actor a){
        if(!plugin.enabled("blocks"))return;
        String type=b.getType().name();
        if(!type.endsWith("_SIGN")&&!Set.of("DECORATED_POT","CHISELED_BOOKSHELF","LECTERN","JUKEBOX","CRAFTER").contains(type))return;
        OriginTracker.Key key=OriginTracker.Key.of(b);
        SpecialChange previous=special.get(key);
        if(previous!=null){
            if(!previous.actor().equals(a))special.put(key,new SpecialChange(previous.location(),previous.type(),previous.before(),Actor.natural("=mixed"),previous.signState()));
            return;
        }
        plugin.invalidate(b.getLocation());
        if(special.size()>=256){plugin.captureFailure(new IllegalStateException("Special block buffer full"));return;}
        String before=blockDetail(b.getState());
        if(before.equals("capture_failed"))return;
        String signState="";
        if(b.getState() instanceof org.bukkit.block.Sign sign){
            try{signState=SignState.capture(sign);}catch(Exception|LinkageError e){plugin.captureFailure(e);signState="";}
        }
        special.put(key,new SpecialChange(b.getLocation(),type,before,a,signState));
        if(!specialTask){specialTask=true;Bukkit.getScheduler().runTask(plugin,this::finishSpecial);}
    }
    private void finishSpecial(){
        specialTask=false;
        List<SpecialChange> changes=new ArrayList<>(special.values());special.clear();
        for(SpecialChange change:changes){
            Location l=change.location();
            if(l.getWorld()==null||!l.getWorld().isChunkLoaded(l.getBlockX()>>4,l.getBlockZ()>>4))continue;
            Block b=l.getBlock();
            if(!b.getType().name().equals(change.type()))continue;
            String after=blockDetail(b.getState());
            if(!change.signState().isEmpty()&&b.getState() instanceof org.bukkit.block.Sign sign){
                try{
                    String current=SignState.capture(sign);
                    if(!current.equals(change.signState())&&SignState.compatible(current,change.signState())){
                        plugin.log("blocks",change.actor(),l,"sign_state",change.type(),change.signState(),current,"Verified sign state change",!change.actor().name().equals("=mixed"));
                        continue;
                    }
                }catch(Exception|LinkageError e){plugin.captureFailure(e);plugin.invalidate(l);}
            }
            if(!after.equals("capture_failed")&&!after.equals(change.before())){
                plugin.invalidate(l);
                plugin.log("blocks",change.actor(),l,"special_block_change",change.type(),"","","---before---\n"+change.before()+"\n---after---\n"+after,false);
            }
        }
    }

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onTakeBook(PlayerTakeLecternBookEvent e){
        tileSessions.invalidate(e.getLectern().getLocation());
        plugin.invalidate(e.getLectern().getLocation());
        special.remove(OriginTracker.Key.of(e.getLectern().getLocation()));
    }

    private void watch(Inventory inv,Actor a,String cause,String source){
        Location l=inv.getLocation();
        if(l==null||l.getWorld()==null||inv.getHolder() instanceof Player)return;
        OriginTracker.Key key=OriginTracker.Key.of(l);
        PendingInventory prev=inventories.get(key);
        if(prev!=null){
            Actor merged=prev.actor().equals(a)&&prev.source().equals(source)?a:Actor.natural("=mixed");
            inventories.put(key,new PendingInventory(prev.inventory(),prev.location(),prev.before(),merged,
                prev.cause().equals(cause)?cause:"mixed",prev.source().equals(source)?source:"multiple"));
            return;
        }
        if(inventories.size()>=2048){plugin.captureFailure(new IllegalStateException("Inventory buffer full"));return;}
        if(inv.getSize()>256){plugin.captureFailure(new IllegalArgumentException("Inventory exceeds capture limit"));return;}
        try{
            inventories.put(key,new PendingInventory(inv,l.clone(),Snapshots.copy(inv),a,cause,source));
            if(plugin.containerRepairEnabled())plugin.invalidate(l);
        }
        catch(RuntimeException|LinkageError e){plugin.captureFailure(e);return;}
        if(!inventoryTask){inventoryTask=true;Bukkit.getScheduler().runTask(plugin,this::finishInventories);}
    }
    private void finishInventories(){
        inventoryTask=false;
        List<PendingInventory> changes=new ArrayList<>(inventories.values());inventories.clear();
        for(PendingInventory p:changes){
            Location l=p.location();
            if(l.getWorld()==null||!l.getWorld().isChunkLoaded(l.getBlockX()>>4,l.getBlockZ()>>4))continue;
            ItemStack[] after;
            try{after=Snapshots.copy(p.inventory());}
            catch(RuntimeException|LinkageError e){plugin.captureFailure(e);continue;}
            if(Snapshots.same(p.before(),after))continue;
            String evidence=detail(()->"cause="+p.cause()+"\nsource="+p.source()+"\n---net-delta---"+Snapshots.delta(p.before(),after)+"\n---before---\n"+Snapshots.inventory(p.before())+"\n---after---\n"+Snapshots.inventory(after));
            plugin.log("containers",p.actor(),l,"container_change",p.inventory().getType().name(),"","",evidence,false);

        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onClick(InventoryClickEvent e){
        transfers.touch(e.getView().getTopInventory());
        if(plugin.enabled("containers")&&e.getWhoClicked() instanceof Player p)
            watch(e.getView().getTopInventory(),actor(p),"click",p.getUniqueId().toString());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onDrag(InventoryDragEvent e){
        transfers.touch(e.getView().getTopInventory());
        if(plugin.enabled("containers")&&e.getWhoClicked() instanceof Player p)
            watch(e.getView().getTopInventory(),actor(p),"drag",p.getUniqueId().toString());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onMove(InventoryMoveItemEvent e){
        if(plugin.tileRepairEnabled())for(Inventory inv:List.of(e.getSource(),e.getDestination())){
            Location l=inv.getLocation();if(l!=null&&l.getWorld()!=null&&Set.of("CRAFTER","LECTERN").contains(inv.getType().name())){plugin.invalidate(l);tileSessions.invalidate(l);special.remove(OriginTracker.Key.of(l));}
        }
        if(plugin.containerRepairEnabled()){
            for(Inventory inv:List.of(e.getSource(),e.getDestination())){Location l=inv.getLocation();if(l!=null&&l.getWorld()!=null){containerSessions.invalidate(l);plugin.invalidate(l);}}
        }
        if(!plugin.enabled("automatic-transfer"))return;
        Location l=e.getSource().getLocation(),initiator=e.getInitiator().getLocation(),destination=e.getDestination().getLocation();
        if(l==null||initiator==null||destination==null||l.getWorld()==null||initiator.getWorld()==null||destination.getWorld()==null){transfers.touch(e.getSource());transfers.touch(e.getDestination());return;}
        String type=initiator.getBlock().getType().name().toLowerCase(Locale.ROOT);
        try{transfers.observe(e,Actor.natural("="+type));}catch(RuntimeException|LinkageError error){plugin.captureFailure(error);}
        plugin.log("automatic-transfer",Actor.natural("="+type),destination,"transfer_attempt",e.getItem().getType().name(),"","",
            detail(()->"from="+position(l)+"\nto="+position(destination)+"\ninitiator="+position(initiator)+"\nrequested="+Snapshots.item(e.getItem())),false);
        if(plugin.enabled("containers"))watch(e.getDestination(),Actor.natural("="+type),"automatic",
            l.getWorld().getUID()+":"+l.getBlockX()+","+l.getBlockY()+","+l.getBlockZ());
    }
    private static String position(Location l){return l.getWorld().getUID()+":"+l.getBlockX()+","+l.getBlockY()+","+l.getBlockZ();}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onHopperPickup(InventoryPickupItemEvent e){
        transfers.touch(e.getInventory());
        containerSessions.invalidate(e.getInventory().getLocation());
        tileSessions.invalidate(e.getInventory().getLocation());
        Location l=e.getInventory().getLocation();if((plugin.containerRepairEnabled()||plugin.tileRepairEnabled())&&l!=null&&l.getWorld()!=null)plugin.invalidate(l);
        if(plugin.enabled("automatic-transfer")&&plugin.enabled("containers"))
            watch(e.getInventory(),Actor.natural("=hopper"),"item_pickup",e.getItem().getUniqueId().toString());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onDispense(BlockDispenseEvent e){
        transfers.touch(e.getBlock().getLocation());
        if(plugin.enabled("automatic-transfer"))
            plugin.log("automatic-transfer",Actor.natural("="+e.getBlock().getType().name().toLowerCase(Locale.ROOT)),e.getBlock().getLocation(),
                "dispense_attempt",e.getItem().getType().name(),"","",detail(()->Snapshots.item(e.getItem())),false);
    }
    private void snapshot(Player p){
        if(plugin.enabled("inventory-snapshot"))action("inventory-snapshot",p,"inventory_snapshot","PLAYER",
            detail(()->Snapshots.inventory(p.getInventory().getContents())));
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void onOpen(InventoryOpenEvent e){if(!e.isCancelled()&&e.getPlayer() instanceof Player p){transfers.touch(e.getInventory());containerSessions.open(e.getInventory(),p);tileSessions.open(e.getInventory(),p);}}
    @EventHandler(priority=EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e){if(e.getPlayer() instanceof Player p){transfers.touch(e.getInventory());containerSessions.close(e.getInventory(),p);tileSessions.close(e.getInventory(),p);snapshot(p);}}
    @EventHandler(priority=EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e){action("sessions",e.getPlayer(),"join","","");}
    @EventHandler(priority=EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e){
        containerSessions.forget(e.getPlayer().getUniqueId());tileSessions.forget(e.getPlayer().getUniqueId());snapshot(e.getPlayer());action("sessions",e.getPlayer(),"quit","","");plugin.stopInspect(e.getPlayer().getUniqueId());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onChat(AsyncChatEvent e){
        if(!plugin.enabled("chat"))return;
        String message=MiniMessage.miniMessage().serialize(e.message());
        Player p=e.getPlayer();
        if(e.isAsynchronous())Bukkit.getScheduler().runTask(plugin,()->action("chat",p,"chat","",message));
        else action("chat",p,"chat","",message);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onCommand(PlayerCommandPreprocessEvent e){
        if(!plugin.excludedCommand(e.getMessage()))action("commands",e.getPlayer(),"command","",e.getMessage());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onTeleport(PlayerTeleportEvent e){
        if(e.getTo()!=null)action("player-actions",e.getPlayer(),"teleport",e.getCause().name(),e.getFrom()+" -> "+e.getTo());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onMode(PlayerGameModeChangeEvent e){action("player-actions",e.getPlayer(),"game_mode",e.getNewGameMode().name(),e.getPlayer().getGameMode().name());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void onXp(PlayerExpChangeEvent e){action("player-actions",e.getPlayer(),"xp","",String.valueOf(e.getAmount()));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onInteract(PlayerInteractEvent e){
        if(e.getClickedBlock()!=null&&e.getAction()==Action.RIGHT_CLICK_BLOCK&&e.getHand()==org.bukkit.inventory.EquipmentSlot.HAND&&e.useInteractedBlock()!=Event.Result.DENY){
            watchSpecial(e.getClickedBlock(),actor(e.getPlayer()));
            plugin.log("player-actions",actor(e.getPlayer()),e.getClickedBlock().getLocation(),"block_use",e.getClickedBlock().getType().name(),"","","",false);
        }
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onConsume(PlayerItemConsumeEvent e){if(plugin.enabled("item-actions"))action("item-actions",e.getPlayer(),"consume",e.getItem().getType().name(),detail(()->Snapshots.item(e.getItem())));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onDrop(PlayerDropItemEvent e){if(plugin.enabled("item-actions"))action("item-actions",e.getPlayer(),"drop_item",e.getItemDrop().getItemStack().getType().name(),detail(()->Snapshots.item(e.getItemDrop().getItemStack())));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onPickup(EntityPickupItemEvent e){
        if(plugin.enabled("item-actions")&&e.getEntity() instanceof Player p)
            action("item-actions",p,"pickup_item",e.getItem().getItemStack().getType().name(),detail(()->Snapshots.item(e.getItem().getItemStack()))+"\nremaining="+e.getRemaining());
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onCraft(CraftItemEvent e){
        if(plugin.enabled("item-actions")&&e.getWhoClicked() instanceof Player p)
            action("item-actions",p,"craft_attempt",e.getRecipe().getResult().getType().name(),detail(()->Snapshots.item(e.getRecipe().getResult())));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onSmith(SmithItemEvent e){
        if(plugin.enabled("item-actions")&&e.getWhoClicked() instanceof Player p)
            action("item-actions",p,"smith_attempt","",detail(()->Snapshots.item(e.getCurrentItem())));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onEnchant(EnchantItemEvent e){
        if(plugin.enabled("item-actions"))action("item-actions",e.getEnchanter(),"enchant",e.getItem().getType().name(),e.getEnchantsToAdd().toString());
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void onExtract(FurnaceExtractEvent e){action("item-actions",e.getPlayer(),"furnace_extract",e.getItemType().name(),String.valueOf(e.getItemAmount()));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onDeath(PlayerDeathEvent e){
        if(plugin.enabled("player-actions"))action("player-actions",e.getEntity(),"death","PLAYER",e.deathMessage()==null?"":MiniMessage.miniMessage().serialize(e.deathMessage()));
        snapshot(e.getEntity());
        if(plugin.enabled("recovery-evidence"))action("recovery-evidence",e.getEntity(),"player_death_evidence","PLAYER",
            detail(()->"keep_inventory="+e.getKeepInventory()+"\nkeep_level="+e.getKeepLevel()+"\ndropped_exp="+e.getDroppedExp()+
                "\n---inventory---\n"+Snapshots.inventory(e.getEntity().getInventory().getContents())+
                "\n---drops---\n"+Snapshots.inventory(e.getDrops().toArray(ItemStack[]::new))+
                "\n---kept-items---\n"+Snapshots.inventory(e.getItemsToKeep().toArray(ItemStack[]::new))));
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onEntityDeath(EntityDeathEvent e){
        if((!plugin.enabled("entities")&&!plugin.enabled("recovery-evidence"))||e.getEntity() instanceof Player)return;
        LivingEntity entity=e.getEntity();
        Entity cause=e.getDamageSource().getCausingEntity();
        Actor a=cause==null?Actor.natural("="+e.getDamageSource().getDamageType().getKey().getKey()):actor(cause);
        if(plugin.enabled("entities"))plugin.log("entities",a,entity.getLocation(),"entity_death",entity.getType().name(),"","",detail(()->Snapshots.entity(entity)),false);
        if(plugin.enabled("recovery-evidence"))plugin.log("recovery-evidence",a,entity.getLocation(),"entity_death_evidence",entity.getType().name(),"","",
            detail(()->"dropped_exp="+e.getDroppedExp()+"\n---entity---\n"+Snapshots.entity(entity)+"\n---drops---\n"+
                Snapshots.inventory(e.getDrops().toArray(ItemStack[]::new))),false);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onSpawn(CreatureSpawnEvent e){
        if(plugin.enabled("entities"))
            plugin.log("entities",Actor.natural("="+e.getSpawnReason().name().toLowerCase(Locale.ROOT)),e.getLocation(),"entity_spawn",e.getEntityType().name(),"","",e.getEntity().getUniqueId().toString(),false);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onStructure(StructureGrowEvent e){
        if(!plugin.enabled("natural"))return;
        Actor a=e.getPlayer()==null?Actor.natural("=tree"):actor(e.getPlayer());
        for(BlockState state:e.getBlocks())block("natural",a,state.getBlock().getState(),state,"tree_grow");
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onCrafter(CrafterCraftEvent e){
        tileSessions.invalidate(e.getBlock().getLocation());plugin.invalidate(e.getBlock().getLocation());special.remove(OriginTracker.Key.of(e.getBlock()));
        transfers.touch(e.getBlock().getLocation());
        if(plugin.enabled("automatic-transfer"))plugin.log("automatic-transfer",Actor.natural("=crafter"),e.getBlock().getLocation(),"crafter_attempt",e.getResult().getType().name(),"","",detail(()->Snapshots.item(e.getResult())),false);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onMend(PlayerItemMendEvent e){if(plugin.enabled("item-actions"))action("item-actions",e.getPlayer(),"item_mend",e.getItem().getType().name(),"repair="+e.getRepairAmount()+"\n"+detail(()->Snapshots.item(e.getItem())));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onShoot(EntityShootBowEvent e){if(e.getEntity() instanceof Player p&&plugin.enabled("item-actions"))action("item-actions",p,"shoot",e.getProjectile().getType().name(),detail(()->Snapshots.item(e.getConsumable())));}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onEntityPlace(EntityPlaceEvent e){
        if(plugin.enabled("entities"))plugin.log("entities",actor(e.getPlayer()),e.getEntity().getLocation(),"entity_place",e.getEntityType().name(),"","",detail(()->Snapshots.entity(e.getEntity())),false);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onHangingPlace(HangingPlaceEvent e){
        if(plugin.enabled("entities"))plugin.log("entities",actor(e.getPlayer()),e.getEntity().getLocation(),"hanging_place",e.getEntity().getType().name(),"","",detail(()->Snapshots.entity(e.getEntity())),false);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onHangingBreak(HangingBreakByEntityEvent e){
        if(plugin.enabled("entities"))plugin.log("entities",actor(e.getRemover()),e.getEntity().getLocation(),"hanging_break",e.getEntity().getType().name(),"","",detail(()->Snapshots.entity(e.getEntity())),false);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onTame(EntityTameEvent e){action("entities",e.getEntity(),"tame",e.getEntityType().name(),e.getOwner().getUniqueId().toString());}
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onBreed(EntityBreedEvent e){action("entities",e.getEntity(),"breed",e.getEntityType().name(),e.getBreeder()==null?"":e.getBreeder().getUniqueId().toString());}
}

package dev.kimihakiwi.artprotect;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

final class RepairEngine {
    private record Plan(String token,String exactId,long expires,List<AuditRecord> records) {}
    private final ArtProtect plugin;
    private final Journal journal;
    private final Map<UUID,Plan> plans=new LinkedHashMap<>();
    private final Map<UUID,UUID> previewRequests=new HashMap<>();
    private final Map<UUID,Long> markedAt=new HashMap<>();
    private final Map<UUID,CompletableFuture<RepairPreview>> previewFutures=new HashMap<>();
    private CompletableFuture<RepairResult> activeApply;
    private boolean busy;
    RepairEngine(ArtProtect plugin,Journal journal){this.plugin=plugin;this.journal=journal;}
    void forget(UUID player){
        plans.remove(player);previewRequests.remove(player);markedAt.remove(player);
        CompletableFuture<RepairPreview> previous=previewFutures.remove(player);
        if(previous!=null)previous.completeExceptionally(new IllegalStateException("Preview cancelled"));
    }
    void clear(){
        plans.clear();previewRequests.clear();markedAt.clear();
        var pending=List.copyOf(previewFutures.values());previewFutures.clear();
        for(var future:pending)future.completeExceptionally(new IllegalStateException("Plugin disabled"));
        if(activeApply!=null){activeApply.completeExceptionally(new IllegalStateException("Plugin disabled; inspect durable intents before retrying"));activeApply=null;}
        busy=false;
    }
    private void finish(RepairResult.Status status,int committed,int changed,int planned,String message){
        CompletableFuture<RepairResult> future=activeApply;activeApply=null;busy=false;
        if(future!=null)future.complete(new RepairResult(status,committed,changed,planned,message));
    }

    private record Target(Location location,Object key,Block block,org.bukkit.entity.Entity entity){}
    private static Target blockTarget(Block b){return new Target(b.getLocation(),OriginTracker.Key.of(b),b,null);}
    private Target target(AuditRecord r)throws java.io.IOException{
        if(!r.repairable()||!Set.of("block_place","block_break","repair","sign_state","repair_sign","container_layout","repair_layout","tile_settings","repair_tile_settings","container_regroup","repair_regroup","player_layout","repair_player_layout","frame_rotation","repair_frame_rotation").contains(r.action())||r.worldId().isEmpty()||r.before().isEmpty()||r.after().isEmpty())return null;
        if(SubjectRepair.record(r)){
            if(!plugin.currentSubject(SubjectRepair.subject(r.after()),r.id()))return null;
            if(SubjectRepair.playerRecord(r)&&(!plugin.playerLayoutEnabled()||!plugin.enabled("inventory-snapshot")))return null;
            if(SubjectRepair.frameRecord(r)&&(!plugin.frameRotationEnabled()||!plugin.enabled("entities")))return null;
            var entity=SubjectRepair.find(r);return entity==null?null:new Target(entity.getLocation(),entity.getUniqueId(),null,entity);
        }
        World w=Bukkit.getWorld(UUID.fromString(r.worldId()));
        if(w==null||r.y()<w.getMinHeight()||r.y()>=w.getMaxHeight()||!w.isChunkLoaded(r.x()>>4,r.z()>>4))return null;
        Block b=w.getBlockAt(r.x(),r.y(),r.z());
        if(!plugin.currentRecord(b.getLocation(),r.id()))return null;
        if(signRecord(r)){
            return plugin.signRepairEnabled()&&b.getState() instanceof org.bukkit.block.Sign sign&&SignState.matches(sign,r.after(),r.before())?blockTarget(b):null;
        }
        if(tileRecord(r))return plugin.tileRepairEnabled()&&TileSettings.matches(b,r.after(),r.before())?blockTarget(b):null;
        if(regroupRecord(r))return plugin.regroupRepairEnabled()&&plugin.enabled("containers")&&ContainerLayout.regroupMatches(b,r.after(),r.before())?blockTarget(b):null;
        if(layoutRecord(r))return plugin.layoutRepairEnabled()&&plugin.enabled("containers")&&ContainerLayout.matches(b,r.after(),r.before())?blockTarget(b):null;
        if(b.getState() instanceof TileState)return null;
        BlockData expected=Bukkit.createBlockData(r.after()),desired=Bukkit.createBlockData(r.before());
        if(!plugin.allowed(expected.getMaterial())||!plugin.allowed(desired.getMaterial())||!b.getBlockData().getAsString().equals(expected.getAsString()))return null;
        if(!desired.getMaterial().isAir()&&!w.getNearbyEntities(b.getLocation().add(0.5,0.5,0.5),0.75,0.75,0.75).isEmpty())return null;
        return blockTarget(b);
    }

    private static boolean regroupRecord(AuditRecord r){return r.action().equals("container_regroup")||r.action().equals("repair_regroup");}
    private static boolean tileRecord(AuditRecord r){return r.action().equals("tile_settings")||r.action().equals("repair_tile_settings");}
    private static boolean layoutRecord(AuditRecord r){return r.action().equals("container_layout")||r.action().equals("repair_layout");}
    private static boolean signRecord(AuditRecord r){return r.action().equals("sign_state")||r.action().equals("repair_sign");}
    private Target safeTarget(AuditRecord r){try{return target(r);}catch(Exception|LinkageError e){plugin.captureFailure(e);return null;}}

    CompletableFuture<RepairPreview> preview(Player p,AuditQuery query,String exactId,boolean repairOnly){
        UUID owner=p.getUniqueId();
        plans.remove(owner);markedAt.remove(owner);
        CompletableFuture<RepairPreview> previous=previewFutures.remove(owner);
        UUID request=UUID.randomUUID();
        CompletableFuture<RepairPreview> future=new CompletableFuture<>();
        previewRequests.put(owner,request);previewFutures.put(owner,future);
        if(previous!=null)previous.completeExceptionally(new IllegalStateException("Preview superseded"));
        plugin.lookup(query).whenComplete((rows,error)->plugin.sync(()->{
            if(!previewRequests.remove(owner,request))return;
            previewFutures.remove(owner,future);
            if(!plugin.canRepair(p)){future.completeExceptionally(new SecurityException("Repair permission or player session unavailable"));return;}
            if(error!=null){p.sendMessage("ArtProtect: repair lookup failed.");future.completeExceptionally(error);return;}
            if(rows.size()>100){p.sendMessage("ArtProtect: too many records; narrow the search to at most 100.");future.completeExceptionally(new IllegalArgumentException("Too many candidate records"));return;}
            List<AuditRecord> records=new ArrayList<>();
            Set<Object> seen=new HashSet<>();
            Map<String,AuditRecord> selected=new HashMap<>();
            for(AuditRecord r:rows)selected.put(r.id(),r);
            for(AuditRecord r:rows){
                if(repairOnly&&!Set.of("repair","repair_sign","repair_layout","repair_tile_settings","repair_regroup","repair_player_layout","repair_frame_rotation").contains(r.action()))continue;
                AuditRecord candidate=exactId==null&&!repairOnly?RepairChain.collapse(r,selected,plugin::predecessor):r;
                if(candidate.before().equals(candidate.after()))continue;
                Target block=safeTarget(candidate);
                if(block!=null&&seen.add(block.key()))records.add(candidate);
            }
            if(records.isEmpty()){p.sendMessage("ArtProtect: no eligible current-session records.");future.completeExceptionally(new IllegalStateException("No eligible current-session records"));return;}
            if(plans.size()>=128)plans.remove(plans.keySet().iterator().next());
            String token=UUID.randomUUID().toString();
            long expires=System.currentTimeMillis()+60_000;
            plans.put(owner,new Plan(token,exactId,expires,List.copyOf(records)));
            p.sendMessage("ArtProtect preview: eligible="+records.size()+", skipped="+(rows.size()-records.size())+"; expires in 60 seconds.");
            records.stream().limit(10).forEach(r->p.sendMessage(r.worldName()+" "+r.x()+","+r.y()+","+r.z()+": "+(signRecord(r)?"sign metadata":layoutRecord(r)?"container slot layout":tileRecord(r)?"tile settings":regroupRecord(r)?"container stack regroup":SubjectRepair.playerRecord(r)?"player storage layout":SubjectRepair.frameRecord(r)?"frame rotation":r.after()+" -> "+r.before())));
            p.sendMessage("/ap apply "+token+" | /ap markers");
            if(!plugin.isRepairEnabled())p.sendMessage("Repair is disabled in config.yml; preview only.");
            future.complete(new RepairPreview(token,owner,expires,records.stream().map(AuditRecord::id).toList(),rows.size()-records.size(),plugin.readyForRepair()));
        }));
        return future.copy();
    }

    void markers(Player p){
        Plan plan=plans.get(p.getUniqueId());
        if(plan==null||plan.expires()<System.currentTimeMillis()||!plugin.canRepair(p)){p.sendMessage("ArtProtect: no active preview.");return;}
        long now=System.currentTimeMillis();
        if(now-markedAt.getOrDefault(p.getUniqueId(),0L)<1000)return;
        markedAt.put(p.getUniqueId(),now);
        int shown=0;
        for(AuditRecord record:plan.records()){
            Target block=safeTarget(record);
            if(block==null||!block.location().getWorld().equals(p.getWorld()))continue;
            Location location=block.location().clone().add(0.5,1.15,0.5);
            if(location.distanceSquared(p.getLocation())>4096)continue;
            p.spawnParticle(Particle.END_ROD,location,6,0.3,0.3,0.3,0);shown++;
        }
        p.sendMessage("ArtProtect: marked "+shown+" eligible targets within 64 blocks. No world changes.");
    }

    CompletableFuture<RepairResult> apply(Player p,String token,String exactId){
        Plan plan=plans.get(p.getUniqueId());
        if(plan==null||plan.expires()<System.currentTimeMillis()||!(token!=null?token.equals(plan.token()):Objects.equals(exactId,plan.exactId()))){
            p.sendMessage("ArtProtect: preview missing, expired or token mismatch.");return CompletableFuture.failedFuture(new IllegalArgumentException("Preview missing, expired or token mismatch"));
        }
        if(busy||!plugin.canRepair(p)||!plugin.readyForRepair()){
            p.sendMessage("ArtProtect: repair unavailable; check config, queue and capture health.");return CompletableFuture.failedFuture(new IllegalStateException("Repair unavailable"));
        }
        busy=true;
        forget(p.getUniqueId());
        CompletableFuture<RepairResult> future=new CompletableFuture<>();activeApply=future;
        List<AuditRecord> intents=new ArrayList<>();
        for(AuditRecord r:plan.records()){
            Target target=safeTarget(r);
            if(target!=null)intents.add(plugin.newRecord(AuditListener.actor(p),target.location(),"repair_intent",r.target(),"","","plan="+plan.token()+"\nsource="+r.id()+"\nexpected="+r.after()+"\ndesired="+r.before()+(r.detail().startsWith("chain=")?"\n"+r.detail():""),false));
        }
        if(intents.size()!=plan.records().size()||!plugin.readyForRepair()){
            p.sendMessage("ArtProtect: world state changed; preview again.");finish(RepairResult.Status.STOPPED,0,0,plan.records().size(),"State changed before intent");return future.copy();
        }
        journal.persist(intents).whenComplete((ignored,error)->plugin.sync(()->{
            if(error!=null){plugin.blockRepairs();p.sendMessage("ArtProtect: intent persistence failed; no changes applied.");finish(RepairResult.Status.STOPPED,0,0,plan.records().size(),"Intent persistence failed; inspect journal");return;}
            if(!plugin.canRepair(p)||!plugin.readyForRepair()){
                plugin.blockRepairs();p.sendMessage("ArtProtect: repair cancelled after intent; no changes applied.");finish(RepairResult.Status.STOPPED,0,0,plan.records().size(),"Cancelled after intent");return;
            }
            applyChunk(p,plan,intents,0,0);
        }));
        return future.copy();
    }

    private void applyChunk(Player p,Plan plan,List<AuditRecord> intents,int start,int applied){
        if(!plugin.canRepair(p)||!plugin.readyForRepair()){
            plugin.blockRepairs();p.sendMessage("ArtProtect: repair stopped; "+applied+" changes persisted. Remaining intents were not applied.");finish(RepairResult.Status.STOPPED,applied,applied,plan.records().size(),"Repair stopped; review remaining intents");return;
        }
        List<AuditRecord> results=new ArrayList<>();
        int count=applied,end=Math.min(start+8,plan.records().size());
        for(int i=start;i<end;i++){
            AuditRecord r=plan.records().get(i),intent=intents.get(i);
            Target target=safeTarget(r);
            if(!plugin.readyForRepair())break;
            if(target!=null&&SubjectRepair.record(r)&&(!target.location().getWorld().getUID().toString().equals(intent.worldId())||target.location().getBlockX()!=intent.x()||target.location().getBlockY()!=intent.y()||target.location().getBlockZ()!=intent.z()))target=null;
            if(target==null){
                World w=Bukkit.getWorld(UUID.fromString(r.worldId()));
                Location where=w==null?null:new Location(w,r.x(),r.y(),r.z());
                results.add(plugin.newRecord(AuditListener.actor(p),where,"repair_skipped",r.target(),"","","intent="+intent.id()+"\nreason=state_changed",false));
                continue;
            }
            try{
                Block b=target.block();
                AuditRecord outcome=plugin.newRecord(AuditListener.actor(p),target.location(),signRecord(r)?"repair_sign":layoutRecord(r)?"repair_layout":tileRecord(r)?"repair_tile_settings":regroupRecord(r)?"repair_regroup":SubjectRepair.playerRecord(r)?"repair_player_layout":SubjectRepair.frameRecord(r)?"repair_frame_rotation":"repair",r.target(),r.after(),r.before(),"plan="+plan.token()+"\nintent="+intent.id()+"\nsource="+r.id()+(r.detail().startsWith("chain=")?"\n"+r.detail():""),true);
                if(SubjectRepair.record(r))SubjectRepair.apply(target.entity(),r);
                else if(regroupRecord(r))ContainerLayout.regroupApply(b,r.after(),r.before());
                else if(signRecord(r)){
                    SignState.apply((org.bukkit.block.Sign)b.getState(),r.before());
                    if(!(b.getState() instanceof org.bukkit.block.Sign sign)||!SignState.capture(sign).equals(r.before()))throw new IllegalStateException("Sign state verification failed");
                }
                else if(layoutRecord(r)){ContainerLayout.apply(b,r.after(),r.before());}
                else if(tileRecord(r)){TileSettings.apply(b,r.after(),r.before());}
                else{
                    b.setBlockData(Bukkit.createBlockData(r.before()),false);
                    if(!b.getBlockData().getAsString().equals(r.before()))throw new IllegalStateException("Block state verification failed");
                }
                if(SubjectRepair.record(r))plugin.rememberSubject(target.entity().getUniqueId(),outcome.id());
                else plugin.remember(target.location(),outcome.id());
                results.add(outcome);count++;
            }catch(Exception|LinkageError e){plugin.captureFailure(e);plugin.blockRepairs();break;}
        }
        int total=count;
        if(results.isEmpty()){
            if(end==plan.records().size()||!plugin.readyForRepair()){plugin.blockRepairs();p.sendMessage("ArtProtect: repair ended; applied="+total+". Unapplied intents remain as evidence.");finish(RepairResult.Status.UNCERTAIN,applied,total,plan.records().size(),"Review incomplete intents; live state may be uncertain");}
            else Bukkit.getScheduler().runTask(plugin,()->applyChunk(p,plan,intents,end,total));
            return;
        }
        journal.persist(results).whenComplete((ignored,error)->plugin.sync(()->{
            if(error!=null){
                plugin.blockRepairs();plugin.captureFailure(error);
                int queued=0;
                for(AuditRecord r:results)if(journal.offer(r))queued++;
                p.sendMessage("ArtProtect: result persistence failed; retry queued="+queued+"/"+results.size()+". Inspect durable intents before any further repairs.");finish(RepairResult.Status.UNCERTAIN,applied,total,plan.records().size(),"Result persistence failed; world changes may already exist");return;
            }
            if(!plugin.readyForRepair()){plugin.blockRepairs();p.sendMessage("ArtProtect: repair stopped after "+total+" changes; inspect remaining intents.");finish(RepairResult.Status.UNCERTAIN,total,total,plan.records().size(),"Review incomplete intents; live state may be uncertain");}
            else if(end==plan.records().size()){p.sendMessage("ArtProtect: repair ended; applied="+total+", skipped="+(plan.records().size()-total)+". Use lookup to find repair result IDs.");finish(RepairResult.Status.COMPLETED,total,total,plan.records().size(),"Repair results committed locally");}
            else Bukkit.getScheduler().runTask(plugin,()->applyChunk(p,plan,intents,end,total));
        }));
    }
}

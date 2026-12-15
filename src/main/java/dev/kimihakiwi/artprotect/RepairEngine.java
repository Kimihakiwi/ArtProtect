package dev.kimihakiwi.artprotect;

import java.util.*;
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
    private boolean busy;
    RepairEngine(ArtProtect plugin,Journal journal){this.plugin=plugin;this.journal=journal;}
    void forget(UUID player){plans.remove(player);previewRequests.remove(player);markedAt.remove(player); }
    void clear(){plans.clear();previewRequests.clear();markedAt.clear();}

    private Block target(AuditRecord r)throws java.io.IOException{
        if(!r.repairable()||!Set.of("block_place","block_break","repair","sign_state","repair_sign","container_layout","repair_layout","tile_settings","repair_tile_settings").contains(r.action())||r.worldId().isEmpty()||r.before().isEmpty()||r.after().isEmpty())return null;
        World w=Bukkit.getWorld(UUID.fromString(r.worldId()));
        if(w==null||r.y()<w.getMinHeight()||r.y()>=w.getMaxHeight()||!w.isChunkLoaded(r.x()>>4,r.z()>>4))return null;
        Block b=w.getBlockAt(r.x(),r.y(),r.z());
        if(!plugin.currentRecord(b.getLocation(),r.id()))return null;
        if(signRecord(r)){
            return plugin.signRepairEnabled()&&b.getState() instanceof org.bukkit.block.Sign sign&&SignState.matches(sign,r.after(),r.before())?b:null;
        }
        if(tileRecord(r))return plugin.tileRepairEnabled()&&TileSettings.matches(b,r.after(),r.before())?b:null;
        if(layoutRecord(r))return plugin.layoutRepairEnabled()&&plugin.enabled("containers")&&ContainerLayout.matches(b,r.after(),r.before())?b:null;
        if(b.getState() instanceof TileState)return null;
        BlockData expected=Bukkit.createBlockData(r.after()),desired=Bukkit.createBlockData(r.before());
        if(!plugin.allowed(expected.getMaterial())||!plugin.allowed(desired.getMaterial())||!b.getBlockData().getAsString().equals(expected.getAsString()))return null;
        if(!desired.getMaterial().isAir()&&!w.getNearbyEntities(b.getLocation().add(0.5,0.5,0.5),0.75,0.75,0.75).isEmpty())return null;
        return b;
    }

    private static boolean tileRecord(AuditRecord r){return r.action().equals("tile_settings")||r.action().equals("repair_tile_settings");}
    private static boolean layoutRecord(AuditRecord r){return r.action().equals("container_layout")||r.action().equals("repair_layout");}
    private static boolean signRecord(AuditRecord r){return r.action().equals("sign_state")||r.action().equals("repair_sign");}
    private Block safeTarget(AuditRecord r){try{return target(r);}catch(Exception|LinkageError e){plugin.captureFailure(e);return null;}}

    void preview(Player p,AuditQuery query,String exactId,boolean repairOnly){
        UUID owner=p.getUniqueId();
        forget(owner);
        UUID request=UUID.randomUUID();
        previewRequests.put(owner,request);
        plugin.lookup(query).whenComplete((rows,error)->plugin.sync(()->{
            if(!previewRequests.remove(owner,request)||!plugin.canRepair(p))return;
            if(error!=null){p.sendMessage("ArtProtect: repair lookup failed.");return;}
            if(rows.size()>100){p.sendMessage("ArtProtect: too many records; narrow the search to at most 100.");return;}
            List<AuditRecord> records=new ArrayList<>();
            Set<OriginTracker.Key> seen=new HashSet<>();
            Map<String,AuditRecord> selected=new HashMap<>();
            for(AuditRecord r:rows)selected.put(r.id(),r);
            for(AuditRecord r:rows){
                if(repairOnly&&!Set.of("repair","repair_sign","repair_layout","repair_tile_settings").contains(r.action()))continue;
                AuditRecord candidate=exactId==null&&!repairOnly?RepairChain.collapse(r,selected,plugin::predecessor):r;
                if(candidate.before().equals(candidate.after()))continue;
                Block block=safeTarget(candidate);
                if(block!=null&&seen.add(OriginTracker.Key.of(block)))records.add(candidate);
            }
            if(records.isEmpty()){p.sendMessage("ArtProtect: no eligible current-session records.");return;}
            if(plans.size()>=128)plans.remove(plans.keySet().iterator().next());
            String token=UUID.randomUUID().toString();
            plans.put(owner,new Plan(token,exactId,System.currentTimeMillis()+60_000,List.copyOf(records)));
            p.sendMessage("ArtProtect preview: eligible="+records.size()+", skipped="+(rows.size()-records.size())+"; expires in 60 seconds.");
            records.stream().limit(10).forEach(r->p.sendMessage(r.worldName()+" "+r.x()+","+r.y()+","+r.z()+": "+(signRecord(r)?"sign metadata":layoutRecord(r)?"container slot layout":tileRecord(r)?"tile settings":r.after()+" -> "+r.before())));
            p.sendMessage("/ap apply "+token+" | /ap markers");
            if(!plugin.isRepairEnabled())p.sendMessage("Repair is disabled in config.yml; preview only.");
        }));
    }

    void markers(Player p){
        Plan plan=plans.get(p.getUniqueId());
        if(plan==null||plan.expires()<System.currentTimeMillis()||!plugin.canRepair(p)){p.sendMessage("ArtProtect: no active preview.");return;}
        long now=System.currentTimeMillis();
        if(now-markedAt.getOrDefault(p.getUniqueId(),0L)<1000)return;
        markedAt.put(p.getUniqueId(),now);
        int shown=0;
        for(AuditRecord record:plan.records()){
            Block block=safeTarget(record);
            if(block==null||!block.getWorld().equals(p.getWorld()))continue;
            Location location=block.getLocation().add(0.5,1.15,0.5);
            if(location.distanceSquared(p.getLocation())>4096)continue;
            p.spawnParticle(Particle.END_ROD,location,6,0.3,0.3,0.3,0);shown++;
        }
        p.sendMessage("ArtProtect: marked "+shown+" eligible blocks within 64 blocks. No world changes.");
    }

    void apply(Player p,String token,String exactId){
        Plan plan=plans.get(p.getUniqueId());
        if(plan==null||plan.expires()<System.currentTimeMillis()||!(token!=null?token.equals(plan.token()):Objects.equals(exactId,plan.exactId()))){
            p.sendMessage("ArtProtect: preview missing, expired or token mismatch.");return;
        }
        if(busy||!plugin.canRepair(p)||!plugin.readyForRepair()){
            p.sendMessage("ArtProtect: repair unavailable; check config, queue and capture health.");return;
        }
        forget(p.getUniqueId());
        busy=true;
        List<AuditRecord> intents=new ArrayList<>();
        for(AuditRecord r:plan.records()){
            Block b=safeTarget(r);
            if(b!=null)intents.add(plugin.newRecord(AuditListener.actor(p),b.getLocation(),"repair_intent",r.target(),"","","plan="+plan.token()+"\nsource="+r.id()+"\nexpected="+r.after()+"\ndesired="+r.before()+(r.detail().startsWith("chain=")?"\n"+r.detail():""),false));
        }
        if(intents.size()!=plan.records().size()){
            busy=false;p.sendMessage("ArtProtect: world state changed; preview again.");return;
        }
        journal.persist(intents).whenComplete((ignored,error)->plugin.sync(()->{
            if(error!=null){busy=false;plugin.blockRepairs();p.sendMessage("ArtProtect: intent persistence failed; no changes applied.");return;}
            if(!plugin.canRepair(p)||!plugin.readyForRepair()){
                busy=false;plugin.blockRepairs();p.sendMessage("ArtProtect: repair cancelled after intent; no changes applied.");return;
            }
            applyChunk(p,plan,intents,0,0);
        }));
    }

    private void applyChunk(Player p,Plan plan,List<AuditRecord> intents,int start,int applied){
        if(!plugin.canRepair(p)||!plugin.readyForRepair()){
            busy=false;plugin.blockRepairs();p.sendMessage("ArtProtect: repair stopped; "+applied+" changes persisted. Remaining intents were not applied.");return;
        }
        List<AuditRecord> results=new ArrayList<>();
        int count=applied,end=Math.min(start+8,plan.records().size());
        for(int i=start;i<end;i++){
            AuditRecord r=plan.records().get(i),intent=intents.get(i);
            Block b=safeTarget(r);
            if(b==null){
                World w=Bukkit.getWorld(UUID.fromString(r.worldId()));
                Location where=w==null?null:new Location(w,r.x(),r.y(),r.z());
                results.add(plugin.newRecord(AuditListener.actor(p),where,"repair_skipped",r.target(),"","","intent="+intent.id()+"\nreason=state_changed",false));
                continue;
            }
            try{
                AuditRecord outcome=plugin.newRecord(AuditListener.actor(p),b.getLocation(),signRecord(r)?"repair_sign":layoutRecord(r)?"repair_layout":tileRecord(r)?"repair_tile_settings":"repair",r.target(),r.after(),r.before(),"plan="+plan.token()+"\nintent="+intent.id()+"\nsource="+r.id()+(r.detail().startsWith("chain=")?"\n"+r.detail():""),true);
                if(signRecord(r)){
                    SignState.apply((org.bukkit.block.Sign)b.getState(),r.before());
                    if(!(b.getState() instanceof org.bukkit.block.Sign sign)||!SignState.capture(sign).equals(r.before()))throw new IllegalStateException("Sign state verification failed");
                }
                else if(layoutRecord(r)){ContainerLayout.apply(b,r.after(),r.before());}
                else if(tileRecord(r)){TileSettings.apply(b,r.after(),r.before());}
                else{
                    b.setBlockData(Bukkit.createBlockData(r.before()),false);
                    if(!b.getBlockData().getAsString().equals(r.before()))throw new IllegalStateException("Block state verification failed");
                }
                plugin.remember(b.getLocation(),outcome.id());
                results.add(outcome);count++;
            }catch(Exception|LinkageError e){plugin.captureFailure(e);plugin.blockRepairs();break;}
        }
        int total=count;
        if(results.isEmpty()){
            if(end==plan.records().size()||!plugin.readyForRepair()){busy=false;plugin.blockRepairs();p.sendMessage("ArtProtect: repair ended; applied="+total+". Unapplied intents remain as evidence.");}
            else Bukkit.getScheduler().runTask(plugin,()->applyChunk(p,plan,intents,end,total));
            return;
        }
        journal.persist(results).whenComplete((ignored,error)->plugin.sync(()->{
            if(error!=null){
                busy=false;plugin.blockRepairs();plugin.captureFailure(error);
                int queued=0;
                for(AuditRecord r:results)if(journal.offer(r))queued++;
                p.sendMessage("ArtProtect: result persistence failed; retry queued="+queued+"/"+results.size()+". Inspect durable intents before any further repairs.");return;
            }
            if(!plugin.readyForRepair()){busy=false;plugin.blockRepairs();p.sendMessage("ArtProtect: repair stopped after "+total+" changes; inspect remaining intents.");}
            else if(end==plan.records().size()){busy=false;p.sendMessage("ArtProtect: repair ended; applied="+total+", skipped="+(plan.records().size()-total)+". Use lookup to find repair result IDs.");}
            else Bukkit.getScheduler().runTask(plugin,()->applyChunk(p,plan,intents,end,total));
        }));
    }
}

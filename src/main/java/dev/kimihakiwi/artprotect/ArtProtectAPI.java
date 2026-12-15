package dev.kimihakiwi.artprotect;

import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class ArtProtectAPI {
    private final ArtProtect plugin;
    ArtProtectAPI(ArtProtect plugin){this.plugin=plugin;}
    public int version(){return 1;}
    public CompletableFuture<RepairPreview> previewRepair(UUID operator,String recordId){return plugin.previewRepair(Objects.requireNonNull(operator),Objects.requireNonNull(recordId));}
    public CompletableFuture<RepairResult> applyRepair(UUID operator,String token){return plugin.applyRepair(Objects.requireNonNull(operator),Objects.requireNonNull(token));}
    public String serverId(){return plugin.node();}
    public CompletableFuture<List<AuditRecord>> lookup(AuditQuery query){return plugin.lookup(Objects.requireNonNull(query));}
    public CompletableFuture<List<AuditRecord>> lookupNetwork(AuditQuery query){return plugin.lookupNetwork(Objects.requireNonNull(query));}
    public boolean record(AuditRecord record){return plugin.external(Objects.requireNonNull(record));}
    public CompletableFuture<Void> recordDurable(AuditRecord record){return plugin.externalDurable(Objects.requireNonNull(record));}
    public boolean recordEconomy(UUID player,String name,String currency,String previous,String next,String reason){
        return record(new AuditRecord(UUID.randomUUID().toString(),System.currentTimeMillis(),serverId(),"","",0,0,0,
            player.toString(),name,"economy",currency,previous,next,reason,false));
    }
}

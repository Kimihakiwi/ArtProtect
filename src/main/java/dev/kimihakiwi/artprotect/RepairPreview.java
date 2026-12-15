package dev.kimihakiwi.artprotect;

import java.util.List;
import java.util.UUID;

public record RepairPreview(String token,UUID operator,long expiresAt,List<String> recordIds,int skipped,boolean readyToApply) {
    public RepairPreview {recordIds=List.copyOf(recordIds);}
}

package dev.kimihakiwi.artprotect;

import java.util.Objects;
import java.util.UUID;

public record AuditRecord(String id, long time, String node, String worldId, String worldName,
                          int x, int y, int z, String actorId, String actor, String action,
                          String target, String before, String after, String detail, boolean repairable) {
    public AuditRecord {
        UUID.fromString(id);
        if (time <= 0) throw new IllegalArgumentException("Invalid timestamp");
        node = checked(node, 64);
        worldId = checked(worldId, 36);
        worldName = checked(worldName, 128);
        actorId = checked(actorId, 128);
        actor = checked(actor, 128);
        action = checked(action, 64);
        target = checked(target, 255);
        before = checked(before, 8192);
        after = checked(after, 8192);
        detail = checked(detail, 2_000_000);
    }

    private static String checked(String value, int max) {
        Objects.requireNonNull(value);
        if (value.length() > max) throw new IllegalArgumentException("Audit field too large");
        return value;
    }
}

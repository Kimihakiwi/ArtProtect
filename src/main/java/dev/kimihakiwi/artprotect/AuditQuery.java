package dev.kimihakiwi.artprotect;

public record AuditQuery(String id, String node, String world, String actor, String action,
                         String target, long since, Integer x, Integer y, Integer z,
                         int radius, int limit, int offset) {
    public AuditQuery {
        if (since < 0 || radius < 0 || radius > 256 || limit < 1 || limit > 200 || offset < 0 || offset > 100_000)
            throw new IllegalArgumentException("Invalid lookup range");
        if ((x == null || y == null || z == null) && (x != null || y != null || z != null))
            throw new IllegalArgumentException("All coordinates are required");
    }
}

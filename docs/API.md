# ArtProtect API — 1.0.0-dev

Use the ArtProtect artifact as a provided dependency and declare the dependency in your plugin metadata. Obtain the registered service after ArtProtect finishes journal initialization. `lookup`, `lookupNetwork`, `record` and `recordDurable` remain available. All repair APIs are restricted to the existing experimental repair engine.

```java
ArtProtectAPI api = Bukkit.getServicesManager().load(ArtProtectAPI.class);
if (api == null) return;
ItemFilter items = new ItemFilter("diamond_sword", "왕의 검", null, "sharpness", 1, 1);
AuditQuery query = new AuditQuery(null, api.serverId(), null, null, "drop_item", null,
    System.currentTimeMillis() - 3600000L, null, null, null, 0, 10, 0, null, null, items);
api.lookup(query).thenAccept(records -> { /* immutable records; no Bukkit world access here */ });
```

Call `previewRepair(operatorUuid, recordId)` on the Paper main thread. It returns `CompletableFuture<RepairPreview>`; the operator receives the same preview as the command. Show the returned token and require explicit operator confirmation. On a later main-thread action call `applyRepair(operatorUuid, token)`. Both require an online operator with repair permission; the token expires in 60 seconds and is bound to that player. Do not automatically apply or retry. The `readyToApply` flag is a snapshot, not permission to bypass confirmation. The result contains status, count of locally committed changes, count of verified world changes and planned count. `UNCERTAIN` means a mutation or commit may have partially succeeded; inspect `/ap intents` and the world before proceeding. Futures may complete exceptionally on shutdown, supersession, permission denial or missing preview. Never call `join` or `get` on the server thread. Callbacks should be short; schedule any further work on the appropriate thread. The same opt-in 0.8.0-dev state-only repairs (container regroup, online player storage layout, item-frame rotation) are eligible through this API. No missing-item restoration, offline/historical rollback, or guarantees about world persistence are added by the API.

## Skript command wrapper

Copy `examples/ArtProtect.sk` to `plugins/Skript/scripts/` and run `/sk reload ArtProtect`. `/apdiamondcheck` looks for diamond stacks recorded during the past hour. `/aprepairpreview <record UUID>` requests the normal rollback preview, never confirms it. Use the normal `/ap apply <token>` command only after verifying the preview. The example is based on the supplied Skript 2.16.2 syntax; in-server parser/reload verification remains necessary. No skript-reflect dependency is required. Native optional syntax is now also available on the inspected Skript 2.16.2 API.

WorldEdit/FAWE session, WorldEdit block and CraftEngine evidence is lookup-only. Editor session records have no spatial location; query with global scope and inspect the world/session ID in the detail. A detected edit session or failed editor hook setup with repair enabled blocks the repair API as well as commands until restart.

## Native Skript syntax

```skript
set {_server} to artprotect server id
artprotect record note "custom quest reward observed" for player
artprotect preview repair {_uuid} for player
```

The note is a non-repairable external audit record, not a durable acknowledgement or item transaction. The preview dispatches the existing command as the online player, preserves permissions and never applies a repair. Use synchronous trusted scripts; invalid notes/IDs or unavailable services do not execute. Native registration and compile signatures were checked, not in-server parsing.

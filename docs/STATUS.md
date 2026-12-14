# Development status — 0.1.0-dev

Independent implementation; not a production replacement. Source compiled with Java 21 against the supplied real Paper 1.21 API. The Python migration fixture test passed (dry run, repeated import, original SHA-256 unchanged). Maven, JDBC integration tests, Paper server runtime tests and 26.4 verification were unavailable in the development environment. Paper 26.4 support remains a target, not a certification.

## Available source

- Bounded asynchronous SQLite audit journal and optional idempotent MySQL mirror. Status reports queue, persistence and capture failures. Lookups use the node-local journal, not the remote database. Each server needs a unique server-id. Changing the MySQL destination requires a backfill procedure (not implemented).
- Unique event IDs prevent duplicate replay of persisted rows. Events still in memory can be lost during a crash, saturation or storage failure. Local history is retained; automatic retention and export are not implemented.
- Block placement, breakage, fire, fluids, explosion, growth, player actions, item actions, entity and container evidence; filtered lookup and inspector. Fire and fluid attribution is bounded and expires. Simultaneous inventory changes may be ambiguous; automatic transfer records destination snapshots rather than guaranteed exact item routing. Crafter and dispense attempts are not exact transaction records.
- Paper BlockData, item bytes, persistent data, container contents, sign faces, decorated pots, bookshelves, lecterns, jukeboxes and crafter slot state where exposed by the API. No external NBTContainer dependency. These are not full Minecraft NBT snapshots.
- Optional Nexo and ItemsAdder block/furniture hooks, ExcellentEconomy balance events, EconomyShopGUI transaction hooks; signatures checked against available plugin jars, not runtime tested. No automatic generic Vault polling. Public immutable logging and asynchronous lookup API.
- Limited simple-block repair by exact event ID, current session and expected state; default OFF. No inventory or entity restoration, no complete tile restoration. Item duplication through world drops is not ruled out; do not enable repair in production.
- Offline StellarProtect SQLite import of historical evidence only, with stable IDs and read-only source. Back up both databases and stop the destination server. Initialize its ArtProtect journal first. Dry run: python tools/import_stellar.py old.db journal.db --source-id stable-original-id --node survival-1 ; add --apply only after reviewing. Repeat using the same source ID. Historical action codes and raw references are retained; imported records are not repairable. Real production database migration and MySQL source import remain unverified/not implemented respectively.

## Outstanding requirements

Lossless inventory/container rollback, exact entity recreation and UUID-based undo, full special-block restoration, precise automatic movement/allay tracking, WorldEdit/FAWE interception, ShopGUIPlus hook, advanced item metadata filters, suspicious TPA detection, export/retention, full StellarProtect command/API/Skript compatibility and MySQL legacy import. Folia is not supported. Build and runtime validation on Paper 26.4 are required. No production performance or losslessness claim is made.

References for functional requirements: StellarProtect 2.0.4 (ea7c1aca), CoreProtect public source (e633334b), supplied StellarProtect 2.0.3 and CoreProtect CE 25.0 JAR metadata. No upstream implementation is included. Copyright notice applies to independently authored code; third-party dependencies retain their licenses.

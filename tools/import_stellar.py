import argparse
import base64
import json
import math
import pathlib
import re
import sqlite3
import uuid

FIELDS = "event_id,event_time,node_id,world_uuid,world_name,x,y,z,actor_id,actor_name,action_name,target_name,before_data,after_data,detail_data,repairable"


def json_value(value):
    if isinstance(value, bytes):
        return {"base64": base64.b64encode(value).decode("ascii")}
    raise TypeError(type(value).__name__)


def identifier(value):
    if not re.fullmatch(r"[A-Za-z0-9_]*", value):
        raise ValueError("Invalid table prefix")
    return value


def migrate(source, target, source_id, node, prefix="", world_map=None, apply=False):
    source, target = pathlib.Path(source).resolve(), pathlib.Path(target).resolve()
    if source == target or not source.is_file() or not target.is_file():
        raise ValueError("Use separate existing source and destination files")
    if not source_id.strip() or not re.fullmatch(r"[A-Za-z0-9_.-]{1,64}", node):
        raise ValueError("A stable source ID and valid server ID are required")
    prefix = identifier(prefix)
    world_map = world_map or {}
    namespace = uuid.uuid5(uuid.NAMESPACE_URL, "artprotect:stellar:" + source_id)
    count, inserted = 0, 0
    with sqlite3.connect(source.as_uri() + "?mode=ro", uri=True) as old, sqlite3.connect(target) as new:
        old.row_factory = sqlite3.Row
        old.execute("PRAGMA query_only=ON")
        new.execute("PRAGMA busy_timeout=5000")
        tables = {r[0] for r in old.execute("SELECT name FROM sqlite_master WHERE type='table'")}
        for name in ("log_entries", "players", "worlds"):
            if prefix + name not in tables:
                raise ValueError("Missing legacy table: " + prefix + name)
        columns = {r[1] for r in new.execute("PRAGMA table_info(artprotect_events)")}
        if not set(FIELDS.split(",")).issubset(columns):
            raise ValueError("Create the ArtProtect journal on a test server first")

        def ref(table, row_id):
            if row_id is None or prefix + table not in tables:
                return None
            row = old.execute(f'SELECT * FROM "{prefix + table}" WHERE id=?', (row_id,)).fetchone()
            return dict(row) if row else None

        def related(table, log_id):
            if prefix + table not in tables:
                return []
            return [dict(r) for r in old.execute(f'SELECT * FROM "{prefix + table}" WHERE log_entry_id=?', (log_id,))]

        if apply:
            new.execute("BEGIN IMMEDIATE")
        for row in old.execute(f'SELECT * FROM "{prefix}log_entries" ORDER BY id'):
            raw = dict(row)
            log_id = raw["id"]
            player = ref("players", raw.get("player_id")) or {}
            entity = ref("entity_ids", raw.get("player_id")) or {}
            world = ref("worlds", raw.get("world_id")) or {}
            world_name = str(world.get("name") or "")
            world_uuid = str(uuid.UUID(world_map[world_name])) if world_name in world_map else ""
            actor = str(player.get("realname") or player.get("name") or entity.get("entityType") or "=legacy_unknown")
            actor_id = str(player.get("uuid") or raw.get("player_id") or "=legacy_unknown")
            epoch = int(raw.get("created_at") or 0)
            if epoch <= 0:
                raise ValueError("Invalid timestamp in legacy log " + str(log_id))
            if epoch < 100_000_000_000:
                epoch *= 1000
            before = ref("block_templates", raw.get("old_block_id"))
            after = ref("block_templates", raw.get("block_id"))
            item = ref("item_templates", raw.get("item_id"))
            slots = related("inv_snapshots", log_id)
            transactions = related("inv_txns", log_id)
            templates = {str(i): ref("item_templates", i) for i in {r.get("item_id") for r in slots + transactions} if i is not None}
            data = json.dumps({"legacy": raw, "player": player, "entity": entity, "world": world,
                               "old_block_template": before, "block_template": after, "item_template": item,
                               "inventory_slots": slots, "inventory_transactions": transactions, "inventory_templates": templates},
                              ensure_ascii=False, default=json_value, separators=(",", ":"))
            if len(data) > 2_000_000 or len(world_name) > 128 or len(actor) > 128 or len(actor_id) > 128:
                raise ValueError("Legacy record exceeds safe field limits: " + str(log_id))
            target_name = str(raw.get("entity_type") or (after or {}).get("block_data") or "legacy")[:255]
            values = (str(uuid.uuid5(namespace, str(log_id))), epoch, node, world_uuid, world_name,
                      *(math.floor(float(raw.get(k) or 0)) for k in ("x", "y", "z")),
                      actor_id, actor, "legacy:" + str(raw.get("action_type")), target_name, "", "", data, 0)
            count += 1
            if apply:
                result = new.execute(f"INSERT INTO artprotect_events({FIELDS}) VALUES({','.join(['?'] * 16)}) ON CONFLICT(event_id) DO NOTHING", values)
                inserted += result.rowcount
        if apply:
            new.commit()
    return count, inserted


def main():
    p = argparse.ArgumentParser(description="Read-only import of historical StellarProtect SQLite evidence. Stop the destination server first.")
    p.add_argument("source")
    p.add_argument("target")
    p.add_argument("--source-id", required=True)
    p.add_argument("--node", required=True)
    p.add_argument("--prefix", default="")
    p.add_argument("--world-map", type=pathlib.Path)
    p.add_argument("--apply", action="store_true")
    args = p.parse_args()
    mapping = json.loads(args.world_map.read_text(encoding="utf-8")) if args.world_map else {}
    print("Scanned / inserted:", *migrate(args.source, args.target, args.source_id, args.node, args.prefix, mapping, args.apply))


if __name__ == "__main__":
    main()

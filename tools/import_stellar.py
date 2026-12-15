import argparse
import base64
import contextlib
import datetime
import decimal
import getpass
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
    if isinstance(value, decimal.Decimal):
        return {"decimal": str(value)}
    if isinstance(value, (datetime.datetime, datetime.date, datetime.time)):
        return {"iso": value.isoformat()}
    raise TypeError(type(value).__name__)


def identifier(value):
    if not re.fullmatch(r"[A-Za-z0-9_]*", value):
        raise ValueError("Invalid table prefix")
    return value


class LegacyReader:
    def __init__(self, connection, mysql=False):
        self.connection = connection
        self.mysql = mysql

    def fetch(self, sql, params=()):
        if not self.mysql:
            return self.connection.execute(sql, params).fetchall()
        with self.connection.cursor(dictionary=True, buffered=True) as cursor:
            cursor.execute(sql.replace('"', '`').replace('?', '%s'), params)
            return cursor.fetchall()

    def tables(self):
        if self.mysql:
            rows = self.fetch("SELECT TABLE_NAME AS name FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_TYPE='BASE TABLE'")
        else:
            rows = self.fetch("SELECT name FROM sqlite_master WHERE type='table'")
        return {r["name"] for r in rows}

    def logs(self, table):
        last = None
        while True:
            rows = self.fetch(f'SELECT * FROM "{table}" ORDER BY id LIMIT 128' if last is None else
                              f'SELECT * FROM "{table}" WHERE id>? ORDER BY id LIMIT 128',
                              () if last is None else (last,))
            if not rows:
                return
            for row in rows:
                yield row
            last = rows[-1]["id"]


def migrate(source, target, source_id, node, prefix="", world_map=None, apply=False):
    source, target = pathlib.Path(source).resolve(), pathlib.Path(target).resolve()
    if source == target or not source.is_file() or not target.is_file():
        raise ValueError("Use separate existing source and destination files")
    with contextlib.closing(sqlite3.connect(source.as_uri() + "?mode=ro", uri=True)) as old:
        old.row_factory = sqlite3.Row
        old.execute("PRAGMA query_only=ON")
        old.execute("BEGIN")
        return migrate_reader(LegacyReader(old), target, source_id, node, prefix, world_map, apply)


def migrate_mysql(connection, target, source_id, node, prefix="", world_map=None, apply=False):
    connection.start_transaction(consistent_snapshot=True, isolation_level="REPEATABLE READ", readonly=True)
    try:
        return migrate_reader(LegacyReader(connection, mysql=True), target, source_id, node, prefix, world_map, apply)
    finally:
        connection.rollback()


def migrate_reader(old, target, source_id, node, prefix="", world_map=None, apply=False):
    target = pathlib.Path(target).resolve()
    if not target.is_file():
        raise ValueError("Create the destination journal first")
    if not source_id.strip() or not re.fullmatch(r"[A-Za-z0-9_.-]{1,64}", node):
        raise ValueError("A stable source ID and valid server ID are required")
    prefix = identifier(prefix)
    world_map = world_map or {}
    namespace = uuid.uuid5(uuid.NAMESPACE_URL, "artprotect:stellar:" + source_id)
    count, inserted = 0, 0
    with contextlib.closing(sqlite3.connect(target)) as new, new:
        new.execute("PRAGMA busy_timeout=5000")
        tables = old.tables()
        for name in ("log_entries", "players", "worlds"):
            if prefix + name not in tables:
                raise ValueError("Missing legacy table: " + prefix + name)
        columns = {r[1] for r in new.execute("PRAGMA table_info(artprotect_events)")}
        if not set(FIELDS.split(",")).issubset(columns):
            raise ValueError("Create the ArtProtect journal on a test server first")

        def ref(table, row_id):
            if row_id is None or prefix + table not in tables:
                return None
            rows = old.fetch(f'SELECT * FROM "{prefix + table}" WHERE id=?', (row_id,))
            return dict(rows[0]) if rows else None

        def related(table, log_id):
            if prefix + table not in tables:
                return []
            return [dict(r) for r in old.fetch(f'SELECT * FROM "{prefix + table}" WHERE log_entry_id=?', (log_id,))]

        if apply:
            new.execute("BEGIN IMMEDIATE")
        for row in old.logs(prefix + "log_entries"):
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
    p = argparse.ArgumentParser(description="Read-only import of historical StellarProtect SQLite or MySQL evidence. Stop the destination server first.")
    p.add_argument("source")
    p.add_argument("target")
    p.add_argument("--source-id", required=True)
    p.add_argument("--node", required=True)
    p.add_argument("--prefix", default="")
    p.add_argument("--world-map", type=pathlib.Path)
    p.add_argument("--apply", action="store_true")
    p.add_argument("--mysql-host")
    p.add_argument("--mysql-port", type=int, default=3306)
    p.add_argument("--mysql-user")
    p.add_argument("--mysql-ca", type=pathlib.Path)

    args = p.parse_args()
    mapping = json.loads(args.world_map.read_text(encoding="utf-8")) if args.world_map else {}
    params = (args.target, args.source_id, args.node, args.prefix, mapping, args.apply)
    if args.mysql_host:
        if not args.mysql_user or not args.mysql_ca or not args.mysql_ca.is_file():
            p.error("MySQL requires --mysql-user and --mysql-ca pointing to a trusted CA file")
        try:
            import mysql.connector
        except ImportError:
            p.error("Install mysql-connector-python to use MySQL source import")
        password = getpass.getpass("Read-only MySQL password: ")
        with contextlib.closing(mysql.connector.connect(host=args.mysql_host, port=args.mysql_port,
                user=args.mysql_user, password=password, database=args.source, ssl_ca=str(args.mysql_ca),
                ssl_verify_cert=True, ssl_verify_identity=True, allow_local_infile=False,
                connection_timeout=10, autocommit=False)) as connection:
            print("Scanned / inserted:", *migrate_mysql(connection, *params))
    else:
        print("Scanned / inserted:", *migrate(args.source, *params))


if __name__ == "__main__":
    main()

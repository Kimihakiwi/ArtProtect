import datetime
import decimal
import json
import pathlib
import sqlite3
import tempfile
import unittest
from import_stellar import FIELDS, migrate_mysql, json_value


class FakeMySQL:
    def __init__(self, db):
        self.db = db
        self.options = None
        self.rolled_back = False

    def start_transaction(self, **options):
        self.options = options
        self.db.execute("BEGIN")

    def rollback(self):
        self.db.rollback()
        self.rolled_back = True

    def cursor(self, dictionary, buffered):
        assert dictionary and buffered
        return FakeCursor(self.db)


class FakeCursor:
    def __init__(self, db):
        self.db = db
        self.rows = []

    def __enter__(self):
        return self

    def __exit__(self, *_):
        pass

    def execute(self, sql, params):
        if "information_schema.TABLES" in sql:
            sql = "SELECT name FROM sqlite_master WHERE type='table'"
        else:
            assert sql.startswith("SELECT ") and '"' not in sql
            sql = sql.replace("%s", "?")
        self.rows = [dict(row) for row in self.db.execute(sql, params)]
        for row in self.rows:
            if "x" in row:
                row["x"] = decimal.Decimal(str(row["x"]))
            if "created_at" in row and "base64" in row:
                row["created_at"] = datetime.datetime(2026, 1, 1)

    def fetchall(self):
        return self.rows


class MySQLImportTest(unittest.TestCase):
    def test_read_only_pagination_and_rollback(self):
        with tempfile.TemporaryDirectory() as folder, sqlite3.connect(":memory:") as source:
            source.row_factory = sqlite3.Row
            source.executescript("CREATE TABLE sp_players(id INT,uuid TEXT,name TEXT); CREATE TABLE sp_worlds(id INT,name TEXT); CREATE TABLE sp_log_entries(id INTEGER PRIMARY KEY,player_id INT,world_id INT,x REAL,y REAL,z REAL,action_type INT,created_at INT,item_id INT); CREATE TABLE sp_item_templates(id INT,base64 TEXT,created_at TEXT); INSERT INTO sp_players VALUES(1,'uuid','Alice'); INSERT INTO sp_worlds VALUES(1,'world'); INSERT INTO sp_item_templates VALUES(3,'test','2026-01-01');")
            source.executemany("INSERT INTO sp_log_entries VALUES(?,1,1,-0.5,64,0,3,1700000000000,3)", [(i,) for i in range(1, 130)])
            source.commit()
            target = pathlib.Path(folder) / "journal.db"
            with sqlite3.connect(target) as new:
                new.execute("CREATE TABLE artprotect_events(seq INTEGER PRIMARY KEY,event_id TEXT UNIQUE," + ",".join(name + " TEXT" for name in FIELDS.split(",")[1:]) + ")")
            fake = FakeMySQL(source)
            self.assertEqual((129, 0), migrate_mysql(fake, target, "stable", "node", "sp_"))
            self.assertEqual(dict(consistent_snapshot=True, isolation_level="REPEATABLE READ", readonly=True), fake.options)
            self.assertTrue(fake.rolled_back)
            self.assertEqual((129, 129), migrate_mysql(fake, target, "stable", "node", "sp_", apply=True))
            self.assertEqual((129, 0), migrate_mysql(fake, target, "stable", "node", "sp_", apply=True))
            with sqlite3.connect(target) as new:
                x, evidence, repairable = new.execute("SELECT x, detail_data, repairable FROM artprotect_events LIMIT 1").fetchone()
                self.assertEqual(("-1", "0"), (x, repairable))
                parsed = json.loads(evidence)
                self.assertEqual({"decimal": "-0.5"}, parsed["legacy"]["x"])
                self.assertEqual({"iso": "2026-01-01T00:00:00"}, parsed["item_template"]["created_at"])
            source.execute("INSERT INTO sp_log_entries VALUES(130,1,1,0,64,0,3,0,3)")
            source.commit()
            with self.assertRaises(ValueError):
                migrate_mysql(fake, target, "different", "node", "sp_", apply=True)
            with sqlite3.connect(target) as new:
                self.assertEqual(129, new.execute("SELECT COUNT(*) FROM artprotect_events").fetchone()[0])
            self.assertEqual(130, source.execute("SELECT COUNT(*) FROM sp_log_entries").fetchone()[0])


if __name__ == "__main__":
    unittest.main()

import hashlib
import pathlib
import sqlite3
import tempfile
import unittest
from import_stellar import migrate, FIELDS


class ImportTest(unittest.TestCase):
    def test_repeat_and_source_integrity(self):
        with tempfile.TemporaryDirectory() as folder:
            source = pathlib.Path(folder) / "old.db"
            target = pathlib.Path(folder) / "new.db"
            with sqlite3.connect(source) as c:
                c.executescript("CREATE TABLE players(id INTEGER,uuid TEXT,name TEXT); CREATE TABLE worlds(id INTEGER,name TEXT); CREATE TABLE log_entries(id INTEGER,player_id INTEGER,world_id INTEGER,x REAL,y REAL,z REAL,action_type INTEGER,created_at INTEGER,extra_json TEXT); INSERT INTO players VALUES(1,'00000000-0000-0000-0000-000000000001','Alice'); INSERT INTO worlds VALUES(1,'world'); INSERT INTO log_entries VALUES(1,1,1,-0.5,64,4,0,1700000000000,'{}');")
            with sqlite3.connect(target) as c:
                c.execute("CREATE TABLE artprotect_events(seq INTEGER PRIMARY KEY,event_id TEXT UNIQUE," + ",".join(name + " TEXT" for name in FIELDS.split(",")[1:]) + ")")
            original = hashlib.sha256(source.read_bytes()).digest()
            self.assertEqual((1, 0), migrate(source, target, "source", "node"))
            self.assertEqual((1, 1), migrate(source, target, "source", "node", apply=True))
            self.assertEqual((1, 0), migrate(source, target, "source", "node", apply=True))
            self.assertEqual(original, hashlib.sha256(source.read_bytes()).digest())
            with sqlite3.connect(target) as c:
                self.assertEqual(("-1", "0", "Alice"), c.execute("SELECT x,repairable,actor_name FROM artprotect_events").fetchone())
            with self.assertRaises(ValueError):
                migrate(source, source, "source", "node", apply=True)


if __name__ == "__main__":
    unittest.main()

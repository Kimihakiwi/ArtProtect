# StellarProtect historical evidence import

This offline tool imports historical records for search, not for rollback. Back up both databases, stop the destination server and initialize the ArtProtect journal first. Prefer a stopped legacy source or consistent backup. Keep the same `--source-id` for repeat imports from the same source. Use the configured table prefix, including any trailing underscore. Use an independent server ID for each server.

SQLite dry run:

```sh
python tools/import_stellar.py old.db journal.db --source-id old-survival --node survival-1
```

MySQL source dry run (Python 3 and MySQL Connector/Python required):

```sh
python -m pip install mysql-connector-python==9.2.0
python tools/import_stellar.py stellarprotect journal.db --mysql-host db.example.net --mysql-port 3306 --mysql-user stellar_readonly --mysql-ca ca.pem --prefix sp_ --source-id old-survival --node survival-1
```

The tool prompts for a password and verifies TLS identity and CA. The source account must have SELECT-only access to the legacy database. `stellarprotect` is the source database name, not a local filename, in MySQL mode. Check the source table prefix against the real database. Use the real certificate and hostname. The importer uses a read-only repeatable-read transaction; the snapshot guarantee applies to transactional tables such as InnoDB. A stopped source or consistent backup is strongly recommended, particularly for very large histories. No source writes or DDL are issued by the importer. After a successful dry run, repeat with `--apply`. The destination is written in one transaction; large imports can require substantial disk space. All rows have `repairable=0`. An optional `--world-map world-map.json` accepts a JSON object mapping legacy world names to real current world UUIDs. Without it, the world name remains searchable but coordinate inspection by UUID may not match legacy records. Existing identical event IDs are skipped; use a stable unique source identifier to avoid collisions. `--apply` does not alter the old source. After testing, start ArtProtect; if its MySQL mirror is configured, the new journal records can be mirrored as usual.

The simulated MySQL test does not certify compatibility with a live database or every legacy schema. Stop if the importer reports a missing table or invalid record. Do not modify the original DB to bypass errors.

Connector API references: https://dev.mysql.com/doc/connector-python/en/connector-python-api-mysqlconnection-start-transaction.html and https://dev.mysql.com/doc/connector-python/en/connector-python-connectargs.html

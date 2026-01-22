#!/usr/bin/env python3
"""
E2E test for DBear with multiple databases.

Supported databases:
- SQLite (file-based, no server needed)
- H2 (embedded, no server needed)
- DuckDB (embedded, no server needed)
- PostgreSQL (via Docker)
- MySQL (via Docker)
- MariaDB (via Docker)
- ClickHouse (via Docker)
- MSSQL (via Docker, x86_64 only)

Usage:
    # Run all embedded DB tests (no Docker needed)
    python3 scripts/test-e2e-multidb.py --db embedded

    # Run specific database test
    python3 scripts/test-e2e-multidb.py --db sqlite
    python3 scripts/test-e2e-multidb.py --db postgresql

    # Run all tests (requires Docker containers running)
    python3 scripts/test-e2e-multidb.py --db all

    # Start Docker containers first:
    docker run -d --name dbear-test-postgres -e POSTGRES_USER=dbear -e POSTGRES_PASSWORD=dbear_test -e POSTGRES_DB=dbear_test -p 5432:5432 postgres:16
    docker run -d --name dbear-test-mysql -e MYSQL_ROOT_PASSWORD=dbear_root -e MYSQL_DATABASE=dbear_test -e MYSQL_USER=dbear -e MYSQL_PASSWORD=dbear_test -p 3306:3306 mysql:8.0
    docker run -d --name dbear-test-mariadb -e MARIADB_ROOT_PASSWORD=dbear_root -e MARIADB_DATABASE=dbear_test -e MARIADB_USER=dbear -e MARIADB_PASSWORD=dbear_test -p 3307:3306 mariadb:11
    docker run -d --name dbear-test-clickhouse -e CLICKHOUSE_DB=dbear_test -e CLICKHOUSE_USER=dbear -e CLICKHOUSE_PASSWORD=dbear_test -p 8123:8123 clickhouse/clickhouse-server:24-alpine
"""

import argparse
import subprocess
import struct
import sys
import time
import os
import tempfile

try:
    import msgpack
except ImportError:
    print("Installing msgpack...")
    subprocess.check_call([sys.executable, "-m", "pip", "install", "msgpack", "-q"])
    import msgpack


class DBearClient:
    def __init__(self, rust_binary, jar_path, driver_path):
        self.rust_binary = rust_binary
        self.jar_path = jar_path
        self.driver_path = driver_path
        self.proc = None

    def start(self):
        env = os.environ.copy()
        env["DBEAR_JDBC_JAR"] = self.jar_path
        env["DBEAR_DRIVER_PATH"] = self.driver_path
        env["RUST_LOG"] = "info"

        self.proc = subprocess.Popen(
            [self.rust_binary],
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            env=env,
        )
        time.sleep(2)
        return self

    def send(self, request):
        data = msgpack.packb(request, use_bin_type=True)
        length = struct.pack("<I", len(data))
        self.proc.stdin.write(length)
        self.proc.stdin.write(data)
        self.proc.stdin.flush()

    def recv(self):
        length_bytes = self.proc.stdout.read(4)
        if len(length_bytes) < 4:
            return None
        length = struct.unpack("<I", length_bytes)[0]
        data = self.proc.stdout.read(length)
        return msgpack.unpackb(data, raw=False)

    def request(self, req):
        self.send(req)
        return self.recv()

    def stop(self):
        if self.proc:
            self.send({"type": "shutdown"})
            try:
                self.recv()
            except:
                pass
            stderr = self.proc.stderr.read().decode("utf-8", errors="replace")
            self.proc.terminate()
            try:
                self.proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                self.proc.kill()
            return stderr
        return ""


def check_and_download_driver(client, driver_id):
    print(f"  Checking driver: {driver_id}")
    resp = client.request({"type": "check_driver", "driver_id": driver_id})

    if resp.get("type") == "error":
        print(f"    Error checking driver: {resp.get('message')}")
        return False

    data = resp.get("data", {})
    available = data.get("available", False)

    if available:
        print(f"    Driver already installed")
        return True

    print(f"    Driver not installed, downloading...")
    resp = client.request({"type": "download_driver", "driver_id": driver_id})

    if resp.get("type") == "error":
        print(f"    Download failed: {resp.get('message')}")
        return False

    data = resp.get("data", {})
    if data.get("available"):
        print(f"    Driver downloaded successfully")
        return True

    print(f"    Download result: {data}")
    return data.get("available", False)


def test_embedded_db(
    client, driver_id, db_name, create_table_sql, insert_sql, select_sql
):
    """Test an embedded database (SQLite, H2, DuckDB)"""
    print(f"\n{'=' * 60}")
    print(f"Testing {db_name}")
    print("=" * 60)

    if not check_and_download_driver(client, driver_id):
        print(f"  SKIP: Driver not available")
        return False

    test_db = tempfile.mktemp(suffix=f".{driver_id}")
    print(f"\n  Connecting to: {test_db}")

    resp = client.request(
        {
            "type": "connect",
            "driver": driver_id,
            "database": test_db,
        }
    )

    if resp.get("type") == "error":
        print(f"  Connection failed: {resp.get('message')}")
        return False

    conn_id = resp.get("data", {}).get("connection_id")
    print(f"  Connected: {conn_id}")

    print(f"\n  Creating test table...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": create_table_sql,
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    print(f"\n  Inserting data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": insert_sql,
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        affected = resp.get("data", {}).get("update_result", {}).get("affected_rows", 0)
        print(f"    Inserted {affected} rows")

    print(f"\n  Querying data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": select_sql,
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
        return False

    qr = resp.get("data", {}).get("query_result", {})
    columns = [c.get("name") for c in qr.get("columns", [])]
    rows = qr.get("rows", [])
    print(f"    Columns: {columns}")
    print(f"    Rows: {rows}")

    print(f"\n  Disconnecting...")
    resp = client.request({"type": "disconnect", "connection_id": conn_id})
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    try:
        os.remove(test_db)
    except:
        pass

    print(f"\n  {db_name}: PASS")
    return True


def test_sqlite(client):
    return test_embedded_db(
        client,
        "sqlite",
        "SQLite",
        "CREATE TABLE test_table (id INTEGER PRIMARY KEY, name TEXT, value REAL)",
        "INSERT INTO test_table (name, value) VALUES ('hello', 3.14), ('world', 2.71)",
        "SELECT * FROM test_table",
    )


def test_h2(client):
    return test_embedded_db(
        client,
        "h2",
        "H2",
        "CREATE TABLE test_table (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100), val DOUBLE)",
        "INSERT INTO test_table (name, val) VALUES ('hello', 3.14), ('world', 2.71)",
        "SELECT * FROM test_table",
    )


def test_duckdb(client):
    return test_embedded_db(
        client,
        "duckdb",
        "DuckDB",
        "CREATE TABLE test_table (id INTEGER PRIMARY KEY, name VARCHAR, value DOUBLE)",
        "INSERT INTO test_table VALUES (1, 'hello', 3.14), (2, 'world', 2.71)",
        "SELECT * FROM test_table",
    )


def test_server_db(
    client,
    driver_id,
    db_name,
    host,
    port,
    database,
    user,
    password,
    version_sql,
    create_table_sql,
    insert_sql,
    select_sql,
    cleanup_sql=None,
):
    """Test a server-based database (PostgreSQL, MySQL, etc.)"""
    print(f"\n{'=' * 60}")
    print(f"Testing {db_name}")
    print("=" * 60)

    if not check_and_download_driver(client, driver_id):
        print(f"  SKIP: Driver not available")
        return False

    print(f"\n  Connecting to {db_name}...")
    resp = client.request(
        {
            "type": "connect",
            "driver": driver_id,
            "host": host,
            "port": port,
            "database": database,
            "user": user,
            "password": password,
        }
    )

    if resp.get("type") == "error":
        msg = resp.get("message", "")
        if (
            "Connection refused" in msg
            or "connect" in msg.lower()
            or "Communications link failure" in msg
        ):
            print(f"  SKIP: {db_name} not running")
            return None
        print(f"  Connection failed: {msg}")
        return False

    conn_id = resp.get("data", {}).get("connection_id")
    print(f"  Connected: {conn_id}")

    if version_sql:
        print(f"\n  Querying {db_name} version...")
        resp = client.request(
            {
                "type": "query",
                "connection_id": conn_id,
                "sql": version_sql,
            }
        )
        if resp.get("type") == "error":
            print(f"    Error: {resp.get('message')}")
        else:
            qr = resp.get("data", {}).get("query_result", {})
            rows = qr.get("rows", [])
            if rows:
                version = str(rows[0][0])[:60]
                print(f"    Version: {version}...")

    print(f"\n  Creating test table...")
    client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "DROP TABLE IF EXISTS dbear_test_table",
        }
    )
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": create_table_sql,
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    print(f"\n  Inserting data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": insert_sql,
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        affected = resp.get("data", {}).get("update_result", {}).get("affected_rows", 0)
        print(f"    Inserted {affected} rows")

    print(f"\n  Querying data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": select_sql,
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
        return False

    qr = resp.get("data", {}).get("query_result", {})
    columns = [c.get("name") for c in qr.get("columns", [])]
    rows = qr.get("rows", [])
    print(f"    Columns: {columns}")
    for row in rows:
        print(f"    Row: {row}")

    print(f"\n  Cleaning up...")
    if cleanup_sql:
        client.request({"type": "query", "connection_id": conn_id, "sql": cleanup_sql})
    else:
        client.request(
            {
                "type": "query",
                "connection_id": conn_id,
                "sql": "DROP TABLE IF EXISTS dbear_test_table",
            }
        )

    print(f"\n  Disconnecting...")
    resp = client.request({"type": "disconnect", "connection_id": conn_id})
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    print(f"\n  {db_name}: PASS")
    return True


def test_postgresql(client):
    return test_server_db(
        client,
        "postgresql",
        "PostgreSQL",
        "localhost",
        5432,
        "dbear_test",
        "dbear",
        "dbear_test",
        "SELECT version()",
        "CREATE TABLE dbear_test_table (id SERIAL PRIMARY KEY, name VARCHAR(100), created_at TIMESTAMP DEFAULT NOW())",
        "INSERT INTO dbear_test_table (name) VALUES ('test1'), ('test2'), ('test3')",
        "SELECT * FROM dbear_test_table ORDER BY id",
    )


def test_mysql(client):
    return test_server_db(
        client,
        "mysql",
        "MySQL",
        "localhost",
        3306,
        "dbear_test",
        "dbear",
        "dbear_test",
        "SELECT VERSION()",
        "CREATE TABLE dbear_test_table (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
        "INSERT INTO dbear_test_table (name) VALUES ('mysql1'), ('mysql2'), ('mysql3')",
        "SELECT * FROM dbear_test_table ORDER BY id",
    )


def test_mariadb(client):
    return test_server_db(
        client,
        "mariadb",
        "MariaDB",
        "localhost",
        3307,
        "dbear_test",
        "dbear",
        "dbear_test",
        "SELECT VERSION()",
        "CREATE TABLE dbear_test_table (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
        "INSERT INTO dbear_test_table (name) VALUES ('maria1'), ('maria2'), ('maria3')",
        "SELECT * FROM dbear_test_table ORDER BY id",
    )


def test_clickhouse(client):
    return test_server_db(
        client,
        "clickhouse",
        "ClickHouse",
        "localhost",
        8123,
        "dbear_test",
        "dbear",
        "dbear_test",
        "SELECT version()",
        "CREATE TABLE dbear_test_table (id UInt32, name String, created_at DateTime DEFAULT now()) ENGINE = MergeTree() ORDER BY id",
        "INSERT INTO dbear_test_table (id, name) VALUES (1, 'click1'), (2, 'click2'), (3, 'click3')",
        "SELECT * FROM dbear_test_table ORDER BY id",
    )


def test_mssql(client):
    return test_server_db(
        client,
        "mssql",
        "Microsoft SQL Server",
        "localhost",
        1433,
        "master",
        "sa",
        "DBear_Test123!",
        "SELECT @@VERSION",
        "CREATE TABLE dbear_test_table (id INT IDENTITY(1,1) PRIMARY KEY, name NVARCHAR(100), created_at DATETIME DEFAULT GETDATE())",
        "INSERT INTO dbear_test_table (name) VALUES ('mssql1'), ('mssql2'), ('mssql3')",
        "SELECT * FROM dbear_test_table ORDER BY id",
    )


def main():
    parser = argparse.ArgumentParser(description="DBear Multi-DB E2E Test")
    parser.add_argument(
        "--db",
        choices=[
            "sqlite",
            "h2",
            "duckdb",
            "postgresql",
            "mysql",
            "mariadb",
            "clickhouse",
            "mssql",
            "embedded",
            "server",
            "all",
        ],
        default="embedded",
        help="Database to test (default: embedded)",
    )
    parser.add_argument("--verbose", "-v", action="store_true")
    args = parser.parse_args()

    script_dir = os.path.dirname(os.path.abspath(__file__))
    project_dir = os.path.dirname(script_dir)

    rust_binary = os.path.join(project_dir, "dbear-core/target/release/dbear")
    jar_path = os.path.join(
        project_dir, "dbear-jdbc/target/dbear-jdbc-0.1.0-SNAPSHOT.jar"
    )
    driver_path = os.path.join(project_dir, "drivers")

    if not os.path.exists(rust_binary):
        print(f"ERROR: Rust binary not found: {rust_binary}")
        print("Run: cd dbear-core && cargo build --release")
        sys.exit(1)

    if not os.path.exists(jar_path):
        print(f"ERROR: Java JAR not found: {jar_path}")
        print("Run: cd dbear-jdbc && ./mvnw package -DskipTests")
        sys.exit(1)

    os.makedirs(driver_path, exist_ok=True)

    print("Starting DBear...")
    client = DBearClient(rust_binary, jar_path, driver_path)
    client.start()

    results = {}

    embedded_dbs = ["sqlite", "h2", "duckdb"]
    server_dbs = ["postgresql", "mysql", "mariadb", "clickhouse", "mssql"]

    test_funcs = {
        "sqlite": test_sqlite,
        "h2": test_h2,
        "duckdb": test_duckdb,
        "postgresql": test_postgresql,
        "mysql": test_mysql,
        "mariadb": test_mariadb,
        "clickhouse": test_clickhouse,
        "mssql": test_mssql,
    }

    try:
        print("\nPing test...")
        resp = client.request({"type": "ping"})
        assert resp.get("type") == "pong", f"Ping failed: {resp}"
        print("  OK")

        if args.db == "embedded":
            dbs_to_test = embedded_dbs
        elif args.db == "server":
            dbs_to_test = server_dbs
        elif args.db == "all":
            dbs_to_test = embedded_dbs + server_dbs
        else:
            dbs_to_test = [args.db]

        for db in dbs_to_test:
            if db in test_funcs:
                results[db] = test_funcs[db](client)

    except Exception as e:
        print(f"\nERROR: {e}")
        import traceback

        traceback.print_exc()
        sys.exit(1)
    finally:
        stderr = client.stop()
        if args.verbose and stderr:
            print("\n--- STDERR LOG ---")
            for line in stderr.split("\n")[-30:]:
                print(line)

    print("\n" + "=" * 60)
    print("SUMMARY")
    print("=" * 60)
    for db, result in results.items():
        if result is True:
            status = "PASS"
        elif result is False:
            status = "FAIL"
        else:
            status = "SKIP"
        print(f"  {db:15} {status}")

    failed = [db for db, r in results.items() if r is False]
    if failed:
        print(f"\nFailed: {', '.join(failed)}")
        sys.exit(1)
    else:
        print("\nAll tests passed!")


if __name__ == "__main__":
    main()

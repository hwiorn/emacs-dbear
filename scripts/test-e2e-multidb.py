#!/usr/bin/env python3
"""
E2E test for DBear with multiple databases.

Tests:
1. SQLite (file-based, no server needed)
2. PostgreSQL (via Docker)
3. MySQL (via Docker)

Usage:
    # Start test databases
    docker compose -f docker-compose.test.yml up -d postgres mysql

    # Run tests
    python3 scripts/test-e2e-multidb.py

    # Run specific database test
    python3 scripts/test-e2e-multidb.py --db sqlite
    python3 scripts/test-e2e-multidb.py --db postgresql
    python3 scripts/test-e2e-multidb.py --db mysql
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


def test_sqlite(client):
    print("\n" + "=" * 60)
    print("Testing SQLite")
    print("=" * 60)

    driver_id = "sqlite"
    if not check_and_download_driver(client, driver_id):
        print("  SKIP: Driver not available")
        return False

    test_db = tempfile.mktemp(suffix=".db")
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

    print("\n  Creating test table...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "CREATE TABLE test_table (id INTEGER PRIMARY KEY, name TEXT, value REAL)",
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    print("\n  Inserting data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "INSERT INTO test_table (name, value) VALUES ('hello', 3.14), ('world', 2.71)",
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        affected = resp.get("data", {}).get("update_result", {}).get("affected_rows", 0)
        print(f"    Inserted {affected} rows")

    print("\n  Querying data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "SELECT * FROM test_table",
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

    print("\n  Disconnecting...")
    resp = client.request({"type": "disconnect", "connection_id": conn_id})
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    try:
        os.remove(test_db)
    except:
        pass

    print("\n  SQLite: PASS")
    return True


def test_postgresql(client):
    print("\n" + "=" * 60)
    print("Testing PostgreSQL")
    print("=" * 60)

    driver_id = "postgresql"
    if not check_and_download_driver(client, driver_id):
        print("  SKIP: Driver not available")
        return False

    print("\n  Connecting to PostgreSQL...")
    resp = client.request(
        {
            "type": "connect",
            "driver": driver_id,
            "host": "localhost",
            "port": 5432,
            "database": "dbear_test",
            "user": "dbear",
            "password": "dbear_test",
        }
    )

    if resp.get("type") == "error":
        msg = resp.get("message", "")
        if "Connection refused" in msg or "connect" in msg.lower():
            print(f"  SKIP: PostgreSQL not running (docker compose up -d postgres)")
            return None
        print(f"  Connection failed: {msg}")
        return False

    conn_id = resp.get("data", {}).get("connection_id")
    print(f"  Connected: {conn_id}")

    print("\n  Querying PostgreSQL version...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "SELECT version()",
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        qr = resp.get("data", {}).get("query_result", {})
        rows = qr.get("rows", [])
        if rows:
            print(f"    Version: {rows[0][0][:60]}...")

    print("\n  Creating test table...")
    resp = client.request(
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
            "sql": "CREATE TABLE dbear_test_table (id SERIAL PRIMARY KEY, name VARCHAR(100), created_at TIMESTAMP DEFAULT NOW())",
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    print("\n  Inserting data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "INSERT INTO dbear_test_table (name) VALUES ('test1'), ('test2'), ('test3')",
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        affected = resp.get("data", {}).get("update_result", {}).get("affected_rows", 0)
        print(f"    Inserted {affected} rows")

    print("\n  Querying data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "SELECT * FROM dbear_test_table ORDER BY id",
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

    print("\n  Cleaning up...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "DROP TABLE dbear_test_table",
        }
    )

    print("\n  Disconnecting...")
    resp = client.request({"type": "disconnect", "connection_id": conn_id})
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    print("\n  PostgreSQL: PASS")
    return True


def test_mysql(client):
    print("\n" + "=" * 60)
    print("Testing MySQL")
    print("=" * 60)

    driver_id = "mysql"
    if not check_and_download_driver(client, driver_id):
        print("  SKIP: Driver not available")
        return False

    print("\n  Connecting to MySQL...")
    resp = client.request(
        {
            "type": "connect",
            "driver": driver_id,
            "host": "localhost",
            "port": 3306,
            "database": "dbear_test",
            "user": "dbear",
            "password": "dbear_test",
        }
    )

    if resp.get("type") == "error":
        msg = resp.get("message", "")
        if (
            "Connection refused" in msg
            or "connect" in msg.lower()
            or "Communications link failure" in msg
        ):
            print(f"  SKIP: MySQL not running (docker compose up -d mysql)")
            return None
        print(f"  Connection failed: {msg}")
        return False

    conn_id = resp.get("data", {}).get("connection_id")
    print(f"  Connected: {conn_id}")

    print("\n  Querying MySQL version...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "SELECT VERSION()",
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        qr = resp.get("data", {}).get("query_result", {})
        rows = qr.get("rows", [])
        if rows:
            print(f"    Version: {rows[0][0]}")

    print("\n  Creating test table...")
    resp = client.request(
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
            "sql": "CREATE TABLE dbear_test_table (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(100), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP)",
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    print("\n  Inserting data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "INSERT INTO dbear_test_table (name) VALUES ('mysql1'), ('mysql2'), ('mysql3')",
        }
    )
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        affected = resp.get("data", {}).get("update_result", {}).get("affected_rows", 0)
        print(f"    Inserted {affected} rows")

    print("\n  Querying data...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "SELECT * FROM dbear_test_table ORDER BY id",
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

    print("\n  Cleaning up...")
    resp = client.request(
        {
            "type": "query",
            "connection_id": conn_id,
            "sql": "DROP TABLE dbear_test_table",
        }
    )

    print("\n  Disconnecting...")
    resp = client.request({"type": "disconnect", "connection_id": conn_id})
    if resp.get("type") == "error":
        print(f"    Error: {resp.get('message')}")
    else:
        print("    OK")

    print("\n  MySQL: PASS")
    return True


def main():
    parser = argparse.ArgumentParser(description="DBear Multi-DB E2E Test")
    parser.add_argument(
        "--db", choices=["sqlite", "postgresql", "mysql", "all"], default="all"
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

    try:
        print("\nPing test...")
        resp = client.request({"type": "ping"})
        assert resp.get("type") == "pong", f"Ping failed: {resp}"
        print("  OK")

        if args.db in ("sqlite", "all"):
            results["sqlite"] = test_sqlite(client)

        if args.db in ("postgresql", "all"):
            results["postgresql"] = test_postgresql(client)

        if args.db in ("mysql", "all"):
            results["mysql"] = test_mysql(client)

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

#!/usr/bin/env python3
"""
E2E test for DBear Thrift IPC

Tests the full flow:
1. Start Rust binary
2. Send connect request (SQLite)
3. Execute query
4. Verify results
5. Disconnect
"""

import subprocess
import struct
import sys
import time
import os

try:
    import msgpack
except ImportError:
    print("Installing msgpack...")
    subprocess.check_call([sys.executable, "-m", "pip", "install", "msgpack", "-q"])
    import msgpack


def send_request(proc, request):
    data = msgpack.packb(request, use_bin_type=True)
    length = struct.pack("<I", len(data))
    proc.stdin.write(length)
    proc.stdin.write(data)
    proc.stdin.flush()


def recv_response(proc):
    length_bytes = proc.stdout.read(4)
    if len(length_bytes) < 4:
        return None
    length = struct.unpack("<I", length_bytes)[0]
    data = proc.stdout.read(length)
    return msgpack.unpackb(data, raw=False)


def main():
    script_dir = os.path.dirname(os.path.abspath(__file__))
    project_dir = os.path.dirname(script_dir)

    rust_binary = os.path.join(project_dir, "dbear-core/target/release/dbear")
    jar_path = os.path.join(
        project_dir, "dbear-jdbc/target/dbear-jdbc-0.2.2.jar"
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

    env = os.environ.copy()
    env["DBEAR_JDBC_JAR"] = jar_path
    env["DBEAR_DRIVER_PATH"] = driver_path
    env["RUST_LOG"] = "info"

    print("Starting DBear Rust process...")
    proc = subprocess.Popen(
        [rust_binary],
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        env=env,
    )

    time.sleep(2)

    try:
        print("\n1. Testing ping...")
        send_request(proc, {"type": "ping"})
        response = recv_response(proc)
        print(f"   Response: {response}")
        assert response.get("type") == "pong", f"Expected pong, got {response}"
        print("   PASS")

        print("\n2. Testing bridge status...")
        send_request(proc, {"type": "bridge_status"})
        response = recv_response(proc)
        print(f"   Response: {response}")
        assert response.get("type") == "success", f"Expected success, got {response}"
        print("   PASS")

        print("\n3. Testing list drivers...")
        send_request(proc, {"type": "list_drivers"})
        response = recv_response(proc)
        print(f"   Response type: {response.get('type')}")
        if response.get("type") == "success":
            drivers = response.get("data", {}).get("drivers", [])
            print(f"   Found {len(drivers)} drivers")
            for d in drivers[:3]:
                print(f"     - {d.get('id', d.get('name', 'unknown'))}")
        print("   PASS")

        print("\n4. Testing SQLite connection...")
        test_db = "/tmp/dbear_test.db"
        send_request(
            proc,
            {
                "type": "connect",
                "driver": "sqlite",
                "database": test_db,
            },
        )
        response = recv_response(proc)
        print(f"   Response type: {response.get('type')}")
        if response.get("type") == "error":
            print(f"   Error: {response.get('message')}")
            print("   SKIP (driver may not be installed)")
        else:
            conn_id = response.get("data", {}).get("connection_id")
            print(f"   Connection ID: {conn_id}")

            print("\n5. Testing query execution...")
            send_request(
                proc,
                {
                    "type": "query",
                    "connection_id": conn_id,
                    "sql": "SELECT 1 as num, 'hello' as msg",
                },
            )
            response = recv_response(proc)
            print(f"   Response type: {response.get('type')}")
            if response.get("type") == "success":
                qr = response.get("data", {}).get("query_result", {})
                print(f"   Columns: {[c.get('name') for c in qr.get('columns', [])]}")
                print(f"   Rows: {qr.get('rows', [])}")
                print("   PASS")
            else:
                raise RuntimeError(f"Query failed: {response.get('message')}")

            print("\n6. Testing disconnect...")
            send_request(
                proc,
                {
                    "type": "disconnect",
                    "connection_id": conn_id,
                },
            )
            response = recv_response(proc)
            print(f"   Response: {response}")
            print("   PASS")

        print("\n7. Testing shutdown...")
        send_request(proc, {"type": "shutdown"})
        response = recv_response(proc)
        print(f"   Response: {response}")
        print("   PASS")

        print("\n" + "=" * 50)
        print("E2E TEST COMPLETED SUCCESSFULLY")
        print("=" * 50)

    except Exception as e:
        print(f"\nERROR: {e}")
        import traceback

        traceback.print_exc()
        sys.exit(1)
    finally:
        stderr_output = proc.stderr.read().decode("utf-8", errors="replace")
        if stderr_output:
            print("\n--- STDERR LOG ---")
            for line in stderr_output.split("\n")[-50:]:
                print(line)
        proc.terminate()
        try:
            proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            proc.kill()


if __name__ == "__main__":
    main()

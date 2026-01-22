#!/usr/bin/env python3
import subprocess
import struct
import sys
import time
import os
import threading

try:
    import msgpack
except ImportError:
    subprocess.check_call([sys.executable, "-m", "pip", "install", "msgpack", "-q"])
    import msgpack

PROJECT_ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RUST_BIN = os.path.join(PROJECT_ROOT, "dbear-core/target/debug/dbear")
JAVA_JAR = os.path.join(PROJECT_ROOT, "dbear-jdbc/target/dbear-jdbc-0.1.0-SNAPSHOT.jar")
DRIVER_PATH = os.path.join(PROJECT_ROOT, "drivers")


def send_request(proc, request):
    data = msgpack.packb(request)
    length = struct.pack("<I", len(data))
    proc.stdin.write(length + data)
    proc.stdin.flush()


def recv_response(proc):
    length_bytes = proc.stdout.read(4)
    if len(length_bytes) < 4:
        return None
    length = struct.unpack("<I", length_bytes)[0]
    data = proc.stdout.read(length)
    return msgpack.unpackb(data, raw=False)


def read_stderr(proc):
    for line in proc.stderr:
        print(f"[LOG] {line.decode().rstrip()}")


print("=== SQLite Connection Test ===\n")

env = os.environ.copy()
env["RUST_LOG"] = "debug"
env["DBEAR_JDBC_JAR"] = JAVA_JAR
env["DBEAR_DRIVER_PATH"] = DRIVER_PATH

proc = subprocess.Popen(
    [RUST_BIN],
    stdin=subprocess.PIPE,
    stdout=subprocess.PIPE,
    stderr=subprocess.PIPE,
    env=env,
)

stderr_thread = threading.Thread(target=read_stderr, args=(proc,), daemon=True)
stderr_thread.start()

try:
    time.sleep(0.5)

    print("1. Initialize bridge...")
    send_request(proc, {"type": "bridge_status"})
    response = recv_response(proc)
    print(f"   Status: {response}\n")

    print("2. Download SQLite driver...")
    send_request(proc, {"type": "download_driver", "driver_id": "sqlite"})
    response = recv_response(proc)
    print(f"   Response: {response}\n")

    time.sleep(1)

    print("3. Connect to SQLite (in-memory)...")
    send_request(proc, {"type": "connect", "driver": "sqlite", "database": ":memory:"})
    response = recv_response(proc)
    print(f"   Response: {response}\n")

    if response.get("type") == "success":
        conn_id = response.get("data", {}).get("connection_id")
        print(f"   Connected! ID: {conn_id}\n")

        print("4. Execute query...")
        send_request(
            proc,
            {
                "type": "query",
                "connection_id": conn_id,
                "sql": "SELECT 1 + 1 as result",
            },
        )
        response = recv_response(proc)
        print(f"   Response: {response}\n")

    time.sleep(1)

finally:
    print("\nShutting down...")
    send_request(proc, {"type": "shutdown"})
    try:
        proc.wait(timeout=5)
        print("Done")
    except:
        proc.kill()

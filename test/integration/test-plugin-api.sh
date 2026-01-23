#!/bin/bash
# Integration test for plugin hot reload API

set -e

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

DBEAR_BINARY="$PROJECT_ROOT/dbear-core/target/release/dbear"
JDBC_JAR="$PROJECT_ROOT/dbear-jdbc/target/dbear-jdbc-0.1.0-SNAPSHOT.jar"
PLUGIN_DIR="$HOME/.dbear/plugins"
DRIVER_DIR="$HOME/.dbear/drivers"

echo "=== Plugin Hot Reload API Test ==="
echo "Binary: $DBEAR_BINARY"
echo "JDBC JAR: $JDBC_JAR"
echo "Plugin Dir: $PLUGIN_DIR"

if [ ! -f "$DBEAR_BINARY" ]; then
    echo "ERROR: dbear binary not found"
    exit 1
fi

if [ ! -f "$JDBC_JAR" ]; then
    echo "ERROR: JDBC JAR not found"
    exit 1
fi

export RUST_LOG=info
export DBEAR_JDBC_JAR="$JDBC_JAR"
export DBEAR_DRIVER_PATH="$DRIVER_DIR"
export DBEAR_PLUGIN_PATH="$PLUGIN_DIR"

echo ""
echo "=== Starting dbear-core ==="

# Start dbear in background and capture PID
$DBEAR_BINARY &
DBEAR_PID=$!
echo "Started dbear-core (PID: $DBEAR_PID)"

# Wait for startup
sleep 3

# Function to send msgpack request
send_request() {
    local request="$1"
    echo "$request" | timeout 10 nc -U /tmp/dbear-*.sock 2>/dev/null || true
}

echo ""
echo "=== Testing list_plugins ==="

# Use Python to send msgpack request
python3 << 'EOF'
import socket
import msgpack
import os
import glob
import time

# Find socket
sockets = glob.glob('/tmp/dbear-*.sock')
if not sockets:
    print("ERROR: No dbear socket found")
    exit(1)

sock_path = sockets[0]
print(f"Using socket: {sock_path}")

# Connect
sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
sock.connect(sock_path)
sock.settimeout(10)

# Send list_plugins request
request = {"type": "list_plugins", "include_installed": True, "include_available": True}
packed = msgpack.packb(request)
length = len(packed).to_bytes(4, 'little')
sock.sendall(length + packed)

# Read response
resp_len = int.from_bytes(sock.recv(4), 'little')
resp_data = sock.recv(resp_len)
response = msgpack.unpackb(resp_data, raw=False)

print(f"Response type: {response.get('type')}")
if response.get('type') == 'success':
    data = response.get('data', {})
    plugins = data.get('plugins', [])
    print(f"Found {len(plugins)} plugins")
    for p in plugins[:5]:
        print(f"  - {p.get('plugin_id')}: installed={p.get('installed')}")
else:
    print(f"Error: {response}")

# Test reload_all_plugins
print("\n=== Testing reload_all_plugins ===")
request = {"type": "reload_all_plugins"}
packed = msgpack.packb(request)
length = len(packed).to_bytes(4, 'little')
sock.sendall(length + packed)

resp_len = int.from_bytes(sock.recv(4), 'little')
resp_data = sock.recv(resp_len)
response = msgpack.unpackb(resp_data, raw=False)

print(f"Response type: {response.get('type')}")
if response.get('type') == 'success':
    data = response.get('data', {})
    print(f"Success: {data.get('success')}, Loaded: {data.get('loaded_count')}")
else:
    print(f"Error: {response}")

sock.close()
print("\n=== Test Complete ===")
EOF

echo ""
echo "=== Stopping dbear-core ==="
kill $DBEAR_PID 2>/dev/null || true
wait $DBEAR_PID 2>/dev/null || true

echo "Done"

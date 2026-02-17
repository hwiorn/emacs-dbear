# Thrift Migration Guide

## Overview

This document describes the migration from msgpack-based IPC to Apache Thrift RPC between the Rust core and Java JDBC bridge.

## Architecture

```
Emacs (dbear.el) ↔ msgpack ↔ Rust Core (dbear-core) ↔ Thrift RPC ↔ Java Bridge (dbear-jdbc)
                                      |                              |
                                      +------ Thrift IPC ------------+
                                      (cursor-based pagination)
```

### Two Transport Channels

1. **Control Channel (stdin/stdout)**: Process lifecycle management
   - `ControlService`: ping, shutdown, getBridgeStatus, listDrivers
   
2. **Database Channel (Unix socket)**: All database operations
   - `DatabaseService`: connect, query, metadata, transactions, etc.

## Prerequisites

### Install Thrift Compiler

```bash
# Arch Linux
sudo pacman -S thrift

# Ubuntu/Debian
sudo apt install thrift-compiler

# macOS
brew install thrift
```

Verify installation:
```bash
thrift --version
# Should output: Thrift version 0.19.0 or higher
```

## Code Generation

### Automatic Generation

Run the generation script:

```bash
./scripts/generate-thrift.sh
```

This will generate:
- **Rust code**: `dbear-core/src/generated/`
- **Java code**: `dbear-jdbc/src/main/java/org/dbear/thrift/`

### Manual Generation

If you need to generate code manually:

```bash
# Generate Rust code
thrift --gen rs -out dbear-core/src/generated thrift/dbear.thrift

# Generate Java code
thrift --gen java -out dbear-jdbc/src/main/java thrift/dbear.thrift
```

## Thrift IDL Schema

The schema is defined in `thrift/dbear.thrift` and includes:

### Data Types
- `DriverInfo`: Driver metadata
- `ConnectionInfo`: Connection details
- `QueryResult`: Query execution results
- `ColumnMeta`: Column metadata
- `SqlParameter`: SQL parameter types
- `BridgeStatus`: Bridge health status

### Services

#### ControlService (stdin/stdout)
```thrift
service ControlService {
    i64 ping(),
    void shutdown(1: bool force),
    BridgeStatus getBridgeStatus(),
    list<DriverInfo> listDrivers()
}
```

#### DatabaseService (Unix socket)
```thrift
service DatabaseService {
    ConnectionInfo connect(1: ConnectRequest request) throws (1: DBearException error),
    QueryResult executeQuery(1: ExecuteQueryRequest request) throws (1: DBearException error),
    // ... and more
}
```

## Migration Checklist

### Phase 1: Setup ✅
- [x] Create Thrift IDL schema
- [x] Add Thrift dependency to Rust (Cargo.toml)
- [x] Add Thrift dependency to Java (pom.xml, minimal excludes)
- [ ] Generate Rust code from Thrift IDL
- [ ] Generate Java code from Thrift IDL

### Phase 2: Rust Implementation
- [ ] Update `dbear-core/src/ipc/bridge.rs` to use Thrift types
- [ ] Update `dbear-core/src/ipc/process.rs` for ControlService (stdin/stdout)
- [ ] Update `dbear-core/src/ipc/socket.rs` for DatabaseService (Unix socket)
- [ ] Add Thrift transport layer (TFramedTransport, TBinaryProtocol)

### Phase 3: Java Implementation
- [ ] Update `StdioTransport.java` to implement ControlService
- [ ] Update `UnixSocketHandler.java` to implement DatabaseService
- [ ] Update `RequestHandler.java` to use Thrift types
- [ ] Add Thrift server setup (TServer, TProcessor)

### Phase 4: Testing
- [ ] Run E2E tests with Thrift protocol
- [ ] Verify all database operations work
- [ ] Performance comparison with msgpack
- [ ] Remove old msgpack code

## Transport Configuration

### Rust Side

```rust
use thrift::protocol::{TBinaryInputProtocol, TBinaryOutputProtocol};
use thrift::transport::{TFramedReadTransport, TFramedWriteTransport};

// For stdin/stdout (ControlService)
let input = TFramedReadTransport::new(stdin());
let output = TFramedWriteTransport::new(stdout());
let i_prot = TBinaryInputProtocol::new(input);
let o_prot = TBinaryOutputProtocol::new(output);

// For Unix socket (DatabaseService)
let socket = UnixStream::connect(socket_path)?;
let transport = TFramedTransport::new(socket);
let protocol = TBinaryProtocol::new(transport);
```

### Java Side

```java
import org.apache.thrift.protocol.TBinaryProtocol;
import org.apache.thrift.transport.TFramedTransport;
import org.apache.thrift.transport.TIOStreamTransport;

// For stdin/stdout (ControlService)
TIOStreamTransport transport = new TIOStreamTransport(System.in, System.out);
TFramedTransport framedTransport = new TFramedTransport(transport);
TBinaryProtocol protocol = new TBinaryProtocol(framedTransport);

// For Unix socket (DatabaseService)
AFUNIXSocket socket = AFUNIXSocket.connectTo(socketPath);
TFramedTransport framedTransport = new TFramedTransport(new TIOStreamTransport(socket.getInputStream(), socket.getOutputStream()));
TBinaryProtocol protocol = new TBinaryProtocol(framedTransport);
```

## Benefits of Thrift

1. **Type Safety**: Compile-time type checking across Rust and Java
2. **Code Generation**: Automatic serialization/deserialization
3. **Versioning**: Built-in support for protocol evolution
4. **Performance**: Binary protocol is efficient
5. **Documentation**: IDL serves as API documentation

## Backward Compatibility

During migration, both msgpack and Thrift code will coexist. The old msgpack code will be removed once Thrift is fully tested and verified.

## Troubleshooting

### Thrift Compiler Not Found

Make sure the `thrift` binary is in your PATH:
```bash
which thrift
```

### Code Generation Fails

Check the Thrift IDL syntax:
```bash
thrift --gen rs thrift/dbear.thrift
```

### Build Errors

Ensure dependencies are up to date:
```bash
cd dbear-core && cargo update
cd dbear-jdbc && mvn clean install
```

## References

- [Apache Thrift Documentation](https://thrift.apache.org/docs/)
- [Thrift Rust Tutorial](https://github.com/apache/thrift/tree/master/tutorial/rs)
- [Thrift Java Tutorial](https://github.com/apache/thrift/tree/master/tutorial/java)

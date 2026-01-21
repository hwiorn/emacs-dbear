# DBear - Emacs Database Manager

## Project Overview

DBear is a modern database management tool for Emacs, inspired by DBeaver and emacs-edbi. It aims to provide a powerful, extensible, and user-friendly interface for database operations within Emacs.

### Architecture Pipeline

```
Emacs (dbear.el) <--msgpack--> dbear (Rust binary/module) <--msgpack (stdin/stdout + Unix socket)--> Java Process (JDBC)
                                      |                              |
                                      +------ Arrow Flight ----------+
                                      (Large dataset transfer)
```

**IPC Protocol**: All inter-process communication uses MessagePack for serialization.
- **Emacs ↔ Rust**: msgpack over stdin/stdout
- **Rust ↔ Java (control)**: msgpack over stdin/stdout (ping, shutdown, status)
- **Rust ↔ Java (database)**: msgpack over Unix socket (connect, query, metadata)

---

## Phase 1: Emacs UI Layer (dbear.el)

### 1.1 Design Goals

- Modern Emacs UI using EIEIO, magit-section, vtable
- Lazy loading for large datasets
- Tree view for database hierarchy
- Wizard-style connection configuration
- Replace ctable with vtable (Emacs 29+)

### 1.2 Reference Analysis: emacs-edbi

**Structure:**
- `edbi.el` - Main implementation (~2000 lines)
- `edbi-bridge.pl` - Perl DBI bridge (RPC::EPC::Service)
- Uses: deferred.el, concurrent.el, epc.el, ctable.el

**Key Patterns:**
- `edbi:connection` - Connection object (list-based, not EIEIO)
- `edbi:data-source` - URI, username, auth
- `edbi:dbd` - Driver abstraction (table-info, column-info, type-info, keywords)
- Async via `deferred.el` with `edbi:seq` macro
- Buffer management: dbview, query-editor, result-viewer, tabledef

**Limitations to Address:**
- No EIEIO - manual struct/list management
- Hardcoded DB drivers (no plugin architecture)
- Perl dependency
- ctable (not vtable)
- No modern completion frameworks

### 1.3 DBear UI Components

#### 1.3.1 vtable.el (Emacs 29+)

```elisp
;; Example: Query result table
(make-vtable
 :columns '((:name "ID" :width 10)
            (:name "Name" :width 30)
            (:name "Value" :width 40))
 :objects data-rows
 :getter (lambda (row column vtable)
           (nth column row))
 :actions '(("RET" . dbear-view-row)
            ("e" . dbear-edit-row)))
```

**Features:**
- Variable-pitch font support
- Images in cells
- Lazy loading via `:objects-function`
- Column sorting, filtering

#### 1.3.2 magit-section (Tree View)

```elisp
;; Database hierarchy
(defclass dbear-database-section (magit-section) ())
(defclass dbear-schema-section (magit-section) ())
(defclass dbear-table-section (magit-section) ())

(defun dbear-insert-database (db)
  (magit-insert-section (dbear-database-section db)
    (magit-insert-heading (format "%s" (dbear-db-name db)))
    (magit-insert-section-body
      (dolist (schema (dbear-db-schemas db))
        (dbear-insert-schema schema)))))
```

#### 1.3.3 transient.el (Connection Wizard)

```elisp
(transient-define-prefix dbear-connect ()
  "Database connection wizard."
  ["Connection Type"
   ("p" "PostgreSQL" dbear-connect-postgresql)
   ("m" "MySQL" dbear-connect-mysql)
   ("s" "SQLite" dbear-connect-sqlite)]
  ["Actions"
   ("c" "Connect" dbear-do-connect)
   ("t" "Test" dbear-test-connection)])

(transient-define-prefix dbear-connect-postgresql ()
  "PostgreSQL connection options."
  ["Server"
   ("h" "Host" "--host=" :class transient-option)
   ("p" "Port" "--port=" :class transient-option :init-value "5432")
   ("d" "Database" "--database=" :class transient-option)]
  ["Authentication"
   ("u" "User" "--user=" :class transient-option)
   ("P" "Password" "--password=" :class transient-option)])
```

### 1.4 EIEIO Class Design

```elisp
;; Connection
(defclass dbear-connection ()
  ((id :initarg :id :type string)
   (name :initarg :name :type string)
   (driver :initarg :driver :type dbear-driver)
   (config :initarg :config :type dbear-connection-config)
   (state :initarg :state :initform 'disconnected)
   (process :initarg :process :initform nil)))

;; Driver abstraction
(defclass dbear-driver ()
  ((id :initarg :id :type string)
   (name :initarg :name :type string)
   (icon :initarg :icon :type string)
   (default-port :initarg :default-port :type integer)
   (url-template :initarg :url-template :type string)))

;; Database objects
(defclass dbear-database ()
  ((name :initarg :name :type string)
   (schemas :initarg :schemas :initform nil)))

(defclass dbear-schema ()
  ((name :initarg :name :type string)
   (tables :initarg :tables :initform nil)
   (views :initarg :views :initform nil)
   (procedures :initarg :procedures :initform nil)))

(defclass dbear-table ()
  ((name :initarg :name :type string)
   (columns :initarg :columns :initform nil)
   (indexes :initarg :indexes :initform nil)
   (constraints :initarg :constraints :initform nil)))
```

---

## Phase 2: Rust Core (dbear-core)

### 2.1 Architecture Decision: Module vs Binary

**Option A: Emacs Dynamic Module (.so)**
- Pros: Direct function calls, no IPC overhead
- Cons: Complex async handling, GC considerations, build complexity

**Option B: External Binary with msgpack**
- Pros: Simpler async, easier debugging, can run standalone
- Cons: IPC overhead, process management

**Recommendation: Hybrid Approach**
- Start with external binary for development
- Optionally compile as module for performance-critical paths

### 2.2 Rust Project Structure

```
dbear-core/
├── Cargo.toml
├── src/
│   ├── main.rs              # Binary entry point
│   ├── lib.rs               # Library (for module)
│   ├── emacs/
│   │   ├── mod.rs
│   │   ├── module.rs        # Emacs module bindings
│   │   └── msgpack.rs       # msgpack communication
│   ├── ipc/
│   │   ├── mod.rs
│   │   ├── bridge.rs        # Bridge manager (control + database)
│   │   ├── socket.rs        # Unix socket client
│   │   ├── process.rs       # Java process management
│   │   └── messages.rs      # Message types (msgpack serialized)
│   ├── flight/
│   │   ├── mod.rs
│   │   └── client.rs        # Arrow Flight client
│   ├── config/
│   │   ├── mod.rs
│   │   ├── duckdb.rs        # DuckDB storage
│   │   └── encryption.rs    # Encryption utilities
│   └── driver/
│       ├── mod.rs
│       └── registry.rs      # Driver registry
├── schema/
│   ├── control.proto        # Control messages (Stdio) - documentation only
│   └── database.proto       # Database operations (Socket) - documentation only
└── tests/
```

### 2.3 MessagePack Message Format

All IPC uses MessagePack with length-prefixed framing: `[4-byte little-endian length][msgpack payload]`

**Control Messages (Stdio - Rust ↔ Java)**:
```
// Request
{ "type": "ping" | "shutdown" | "get_bridge_status" | "list_drivers",
  "force": bool (optional, for shutdown) }

// Response
{ "type": "pong" | "success" | "error",
  "data": { ... },
  "code": string (for errors),
  "message": string (for errors) }
```

**Database Messages (Unix Socket - Rust ↔ Java)**:
```
// Request
{ "id": u64,
  "type": "connect" | "disconnect" | "execute_query" | "fetch_more" | "get_metadata" | ...,
  "data": { connection_id, sql, ... } }

// Response  
{ "id": u64,
  "type": "connect_response" | "error" | ...,
  "data": { ... },
  "error": { "code": string, "message": string, "sql_state": string } (optional) }
```

See `schema/control.proto` and `schema/database.proto` for full message definitions.

### 2.4 Tokio Process Management

```rust
use tokio::process::{Command, Child};
use tokio::io::{AsyncReadExt, AsyncWriteExt, BufReader, BufWriter};

pub struct JavaBridge {
    child: Child,
    stdin: BufWriter<tokio::process::ChildStdin>,
    stdout: BufReader<tokio::process::ChildStdout>,
}

impl JavaBridge {
    pub async fn spawn(jar_path: &str, driver_path: &str) -> Result<Self> {
        let mut child = Command::new("java")
            .args(&["-jar", jar_path, "--driver-path", driver_path])
            .stdin(std::process::Stdio::piped())
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .spawn()?;

        let stdin = BufWriter::new(child.stdin.take().unwrap());
        let stdout = BufReader::new(child.stdout.take().unwrap());

        Ok(Self { child, stdin, stdout })
    }

    pub async fn send_request<T: Serialize>(&mut self, msg: &T) -> Result<()> {
        let buffer = rmp_serde::to_vec(msg)?;
        
        // Write length prefix
        let len = buffer.len() as u32;
        self.stdin.write_all(&len.to_le_bytes()).await?;
        self.stdin.write_all(&buffer).await?;
        self.stdin.flush().await?;
        Ok(())
    }

    pub async fn receive_response<T: DeserializeOwned>(&mut self) -> Result<T> {
        // Read length prefix
        let mut len_buf = [0u8; 4];
        self.stdout.read_exact(&mut len_buf).await?;
        let len = u32::from_le_bytes(len_buf) as usize;

        // Read message
        let mut buffer = vec![0u8; len];
        self.stdout.read_exact(&mut buffer).await?;

        let response: T = rmp_serde::from_slice(&buffer)?;
        Ok(response)
    }
}
```

### 2.5 DuckDB Configuration Storage

```rust
use duckdb::{Connection, params};
use ring::aead::{Aad, LessSafeKey, Nonce, UnboundKey, AES_256_GCM};
use ring::rand::{SecureRandom, SystemRandom};

pub struct ConfigStore {
    conn: Connection,
    key: LessSafeKey,
}

impl ConfigStore {
    pub fn open(path: &str, master_key: &[u8]) -> Result<Self> {
        let conn = Connection::open(path)?;
        
        // Initialize schema
        conn.execute_batch(r#"
            CREATE TABLE IF NOT EXISTS connections (
                id TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                driver TEXT NOT NULL,
                config_encrypted BLOB NOT NULL,
                created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
            );
            
            CREATE TABLE IF NOT EXISTS query_history (
                id INTEGER PRIMARY KEY,
                connection_id TEXT,
                sql TEXT NOT NULL,
                executed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                duration_ms INTEGER,
                row_count INTEGER,
                FOREIGN KEY (connection_id) REFERENCES connections(id)
            );
            
            CREATE TABLE IF NOT EXISTS query_cache (
                id INTEGER PRIMARY KEY,
                connection_id TEXT,
                sql_hash TEXT NOT NULL,
                result_compressed BLOB,
                cached_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                expires_at TIMESTAMP,
                FOREIGN KEY (connection_id) REFERENCES connections(id)
            );
        "#)?;

        // Derive encryption key
        let unbound_key = UnboundKey::new(&AES_256_GCM, master_key)?;
        let key = LessSafeKey::new(unbound_key);

        Ok(Self { conn, key })
    }

    pub fn save_connection(&self, id: &str, name: &str, driver: &str, config: &[u8]) -> Result<()> {
        let encrypted = self.encrypt(config)?;
        self.conn.execute(
            "INSERT OR REPLACE INTO connections (id, name, driver, config_encrypted, updated_at) 
             VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP)",
            params![id, name, driver, encrypted]
        )?;
        Ok(())
    }

    pub fn load_connection(&self, id: &str) -> Result<Option<ConnectionConfig>> {
        let mut stmt = self.conn.prepare(
            "SELECT name, driver, config_encrypted FROM connections WHERE id = ?"
        )?;
        
        let result = stmt.query_row(params![id], |row| {
            let encrypted: Vec<u8> = row.get(2)?;
            let decrypted = self.decrypt(&encrypted)?;
            Ok(ConnectionConfig {
                id: id.to_string(),
                name: row.get(0)?,
                driver: row.get(1)?,
                config: serde_json::from_slice(&decrypted)?,
            })
        }).optional()?;
        
        Ok(result)
    }

    fn encrypt(&self, plaintext: &[u8]) -> Result<Vec<u8>> {
        let rng = SystemRandom::new();
        let mut nonce_bytes = [0u8; 12];
        rng.fill(&mut nonce_bytes)?;
        
        let nonce = Nonce::assume_unique_for_key(nonce_bytes);
        let mut ciphertext = plaintext.to_vec();
        
        self.key.seal_in_place_append_tag(nonce, Aad::empty(), &mut ciphertext)?;
        
        // Prepend nonce to ciphertext
        let mut result = nonce_bytes.to_vec();
        result.extend(ciphertext);
        Ok(result)
    }

    fn decrypt(&self, ciphertext: &[u8]) -> Result<Vec<u8>> {
        if ciphertext.len() < 12 {
            return Err(Error::InvalidCiphertext);
        }
        
        let (nonce_bytes, encrypted) = ciphertext.split_at(12);
        let nonce = Nonce::assume_unique_for_key(nonce_bytes.try_into()?);
        
        let mut plaintext = encrypted.to_vec();
        self.key.open_in_place(nonce, Aad::empty(), &mut plaintext)?;
        
        // Remove tag
        plaintext.truncate(plaintext.len() - 16);
        Ok(plaintext)
    }
}
```

---

## Phase 2.5: Plugin System (dbear-plugins)

DBear uses a PF4J-based plugin architecture inspired by DBeaver, where **one plugin can support multiple database drivers**.

### 2.5.1 Architecture Overview

```
Before (1:1 mapping - inefficient):
  81 plugins → 81 drivers
  dbear-plugin-postgresql/     → PostgreSQL only
  dbear-plugin-timescaledb/    → TimescaleDB only
  dbear-plugin-yugabytedb/     → YugabyteDB only

After (1:N mapping - DBeaver-style):
  42 plugins → 130 drivers
  dbear-plugin-postgresql/     → PostgreSQL, TimescaleDB, YugabyteDB, CockroachDB,
                                  Redshift, Materialize, EDB, CrateDB, RisingWave,
                                  Greenplum, Yellowbrick, Google Cloud SQL (13 drivers)
  dbear-plugin-mysql/          → MySQL, MariaDB, StarRocks, NDB Cluster (5 drivers)
  dbear-plugin-generic/        → Informix, Teradata, Phoenix, Trino, Dremio, ... (54 drivers)
```

### 2.5.2 Plugin Directory Structure

```
dbear-plugins/
├── pom.xml                           # Parent POM with all modules
├── dbear-plugin-api/                 # Core API (DriverInfo, DriverRegistry, etc.)
│   └── src/main/java/org/dbear/plugin/api/
│       ├── DriverInfo.java           # Driver metadata
│       ├── DriverProvider.java       # Driver interface
│       ├── DriverRegistry.java       # Runtime plugin.xml parser
│       ├── MavenArtifact.java        # Maven dependency info
│       └── MetadataProvider.java     # Database metadata interface
├── dbear-plugin-postgresql/          # PostgreSQL plugin (13 drivers)
│   ├── pom.xml
│   └── src/main/
│       ├── java/org/dbear/plugin/postgresql/
│       │   ├── PostgresqlPlugin.java
│       │   ├── PostgresqlDriverProvider.java
│       │   └── PostgresqlMetadataProvider.java
│       └── resources/
│           └── plugin.xml            # Driver definitions
├── dbear-plugin-mysql/               # MySQL plugin (5 drivers)
├── dbear-plugin-generic/             # Generic plugin (54 drivers)
└── ... (42 plugins total)
```

### 2.5.3 plugin.xml Format

Each plugin defines its drivers in `src/main/resources/plugin.xml`:

```xml
<?xml version="1.0" encoding="UTF-8"?>
<dbear-plugin id="postgresql" version="0.1.0">
    <name>PostgreSQL</name>
    <description>PostgreSQL and compatible databases</description>

    <drivers>
        <!-- Primary driver -->
        <driver id="postgres-jdbc"
                name="PostgreSQL"
                class="org.postgresql.Driver"
                url-template="jdbc:postgresql://{host}[:{port}]/[{database}]"
                default-port="5432"
                default-database="postgres"
                default-user="postgres"
                icon="icons/postgresql_icon.png"
                categories="sql"
                description="PostgreSQL JDBC driver">
            <maven group="org.postgresql" artifact="postgresql" version="42.7.2"/>
            <maven group="net.postgis" artifact="postgis-jdbc" version="2.5.0"/>
            <properties>
                <property name="loginTimeout" value="20"/>
                <property name="connectTimeout" value="20"/>
            </properties>
            <parameters>
                <parameter name="serverType" value="postgresql"/>
            </parameters>
        </driver>

        <!-- Compatible database: TimescaleDB -->
        <driver id="postgres-timescale-jdbc"
                name="TimescaleDB"
                class="org.postgresql.Driver"
                url-template="jdbc:postgresql://{host}[:{port}]/[{database}]"
                default-port="5432"
                categories="timeseries">
            <maven group="org.postgresql" artifact="postgresql" version="42.7.2"/>
            <parameters>
                <parameter name="serverType" value="timescale"/>
            </parameters>
        </driver>

        <!-- Compatible database: CockroachDB -->
        <driver id="postgres-cockroach-jdbc"
                name="CockroachDB"
                class="org.postgresql.Driver"
                url-template="jdbc:postgresql://{host}[:{port}]/[{database}]"
                default-port="26257"
                default-database="system"
                default-user="root">
            <maven group="org.postgresql" artifact="postgresql" version="42.7.2"/>
            <parameters>
                <parameter name="serverType" value="cockroach"/>
            </parameters>
        </driver>

        <!-- More drivers: YugabyteDB, Redshift, Materialize, etc. -->
    </drivers>
</dbear-plugin>
```

### 2.5.4 DriverRegistry API

The `DriverRegistry` class parses plugin.xml at runtime:

```java
// Load drivers from plugin.xml
DriverRegistry registry = DriverRegistry.getInstance();
try (InputStream xml = getClass().getResourceAsStream("/plugin.xml")) {
    registry.loadFromPluginXml(xml, "postgresql");
}

// Get specific driver
Optional<DriverInfo> driver = registry.getDriver("postgres-jdbc");

// Get all drivers for a plugin
List<DriverInfo> pgDrivers = registry.getDriversForPlugin("postgresql");
// Returns: PostgreSQL, TimescaleDB, YugabyteDB, CockroachDB, Redshift, etc.

// Get all registered drivers
Collection<DriverInfo> allDrivers = registry.getAllDrivers();
// Returns: 130 drivers from 42 plugins
```

### 2.5.5 Key Consolidations

| Plugin | Drivers | Databases |
|--------|---------|-----------|
| **generic** | 54 | Informix, Teradata, NuoDB, Phoenix, Trino, Dremio, Ignite, Drill, Impala, Spark, Kyuubi, Derby, HSQLDB, Cache, IRIS, Ingres, Mimer, Virtuoso, Machbase, TDengine, DolphinDB, OrientDB, Presto, Solr, MonetDB, OmniSci, CrateDB, SQream, Calcite, Kylin, Teiid, ODBC, etc. |
| **postgresql** | 13 | PostgreSQL, TimescaleDB, YugabyteDB, CockroachDB, Redshift, Materialize, EDB, CrateDB, RisingWave, Greenplum, Yellowbrick, Google Cloud SQL |
| **mssql** | 9 | SQL Server (various), Sybase jTDS, Sybase jConnect, SAP ASE |
| **mysql** | 5 | MySQL, MariaDB, StarRocks, NDB Cluster |
| **sqlserver** | 4 | SQL Server, Azure SQL, Babelfish, jTDS |
| **h2** | 3 | H2 Server, H2 Embedded, H2 Embedded V.2 |
| **clickhouse** | 2 | ClickHouse (Legacy), ClickHouse (New) |
| **sqlite** | 2 | SQLite, LibSQL |

### 2.5.6 Scripts

```bash
# Extract driver definitions from DBeaver plugins
python3 scripts/extract-dbeaver-drivers.py

# Consolidate plugins (if restructuring needed)
python3 scripts/consolidate-plugins.py --dry-run
python3 scripts/consolidate-plugins.py

# Build all plugins
cd dbear-plugins && ./mvnw clean compile

# Build specific plugins
./mvnw compile -pl dbear-plugin-api,dbear-plugin-postgresql
```

### 2.5.7 Adding a New Driver

To add a new driver to an existing plugin:

1. Edit `plugin.xml` in the appropriate plugin
2. Add `<driver>` element with required attributes
3. Add Maven dependencies if needed
4. Rebuild: `./mvnw compile -pl dbear-plugin-<name>`

To create a new plugin:

1. Create directory `dbear-plugin-<name>/`
2. Create `pom.xml` with parent reference
3. Create `src/main/resources/plugin.xml`
4. Create Java classes (Plugin, DriverProvider, MetadataProvider)
5. Add module to parent `pom.xml`

---

## Phase 3: Java Bridge (dbear-jdbc)

### 3.1 DBeaver Plugin Analysis

**Plugin Structure:**
```
org.jkiss.dbeaver.ext.[dbtype]/
├── plugin.xml              # Driver definitions, UI tree, extensions
├── icons/                  # Database icons
├── src/
│   └── org/jkiss/dbeaver/ext/[dbtype]/
│       ├── [DbType]DataSourceProvider.java
│       ├── [DbType]Constants.java
│       ├── model/
│       │   ├── [DbType]DataSource.java
│       │   ├── [DbType]Database.java
│       │   ├── [DbType]Schema.java
│       │   ├── [DbType]Table.java
│       │   └── ...
│       └── edit/
│           └── [DbType]TableManager.java
```

**plugin.xml Key Elements:**
```xml
<driver
    id="postgres-jdbc"
    label="PostgreSQL"
    icon="icons/postgresql_icon.png"
    class="org.postgresql.Driver"
    sampleURL="jdbc:postgresql://{host}[:{port}]/[{database}]"
    defaultPort="5432"
    defaultDatabase="postgres"
    defaultUser="postgres">
    <file type="jar" path="maven:/org.postgresql:postgresql:RELEASE[42.7.2]"/>
    <property name="loginTimeout" value="20"/>
</driver>
```

### 3.2 Java Project Structure

```
dbear-jdbc/
├── pom.xml
├── src/main/java/org/dbear/
│   ├── Main.java                    # Entry point
│   ├── ipc/
│   │   ├── CapnpHandler.java        # Cap'n Proto message handling
│   │   └── StdioTransport.java      # stdin/stdout transport
│   ├── flight/
│   │   ├── FlightServer.java        # Arrow Flight server
│   │   └── ResultSetProducer.java   # JDBC to Arrow conversion
│   ├── driver/
│   │   ├── DriverRegistry.java      # Driver management
│   │   ├── DriverDescriptor.java    # Driver metadata
│   │   └── DriverLoader.java        # Dynamic JAR loading
│   ├── connection/
│   │   ├── ConnectionManager.java   # Connection pooling
│   │   └── ConnectionWrapper.java   # JDBC connection wrapper
│   └── ext/                         # Database-specific extensions
│       ├── postgresql/
│       │   └── PostgreSQLDriver.java
│       ├── mysql/
│       │   └── MySQLDriver.java
│       └── sqlite/
│           └── SQLiteDriver.java
└── src/main/resources/
    └── drivers/
        ├── postgresql.xml
        ├── mysql.xml
        └── sqlite.xml
```

### 3.3 Arrow Flight Server

```java
package org.dbear.flight;

import org.apache.arrow.flight.*;
import org.apache.arrow.memory.BufferAllocator;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.*;
import org.apache.arrow.vector.types.pojo.*;

import java.sql.*;

public class FlightServer implements AutoCloseable {
    private final BufferAllocator allocator;
    private final FlightServer server;
    private final ConnectionManager connectionManager;

    public FlightServer(int port, ConnectionManager connectionManager) {
        this.allocator = new RootAllocator();
        this.connectionManager = connectionManager;
        
        Location location = Location.forGrpcInsecure("localhost", port);
        this.server = FlightServer.builder(allocator, location, new DbearFlightProducer())
            .build();
    }

    private class DbearFlightProducer extends NoOpFlightProducer {
        @Override
        public void getStream(CallContext context, Ticket ticket, ServerStreamListener listener) {
            String connectionId = new String(ticket.getBytes());
            
            try {
                Connection conn = connectionManager.getConnection(connectionId);
                ResultSet rs = connectionManager.getCurrentResultSet(connectionId);
                
                if (rs == null) {
                    listener.error(CallStatus.NOT_FOUND.withDescription("No active result set"));
                    return;
                }

                Schema schema = resultSetToArrowSchema(rs.getMetaData());
                VectorSchemaRoot root = VectorSchemaRoot.create(schema, allocator);
                
                listener.start(root);
                
                int batchSize = 10000;
                while (true) {
                    int rowCount = fillBatch(rs, root, batchSize);
                    if (rowCount == 0) break;
                    
                    root.setRowCount(rowCount);
                    listener.putNext();
                    root.clear();
                }
                
                listener.completed();
                root.close();
                
            } catch (Exception e) {
                listener.error(CallStatus.INTERNAL.withDescription(e.getMessage()));
            }
        }

        private Schema resultSetToArrowSchema(ResultSetMetaData meta) throws SQLException {
            List<Field> fields = new ArrayList<>();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                String name = meta.getColumnName(i);
                ArrowType type = sqlTypeToArrowType(meta.getColumnType(i));
                boolean nullable = meta.isNullable(i) != ResultSetMetaData.columnNoNulls;
                fields.add(new Field(name, new FieldType(nullable, type, null), null));
            }
            return new Schema(fields);
        }

        private ArrowType sqlTypeToArrowType(int sqlType) {
            return switch (sqlType) {
                case Types.INTEGER -> new ArrowType.Int(32, true);
                case Types.BIGINT -> new ArrowType.Int(64, true);
                case Types.FLOAT, Types.REAL -> new ArrowType.FloatingPoint(FloatingPointPrecision.SINGLE);
                case Types.DOUBLE -> new ArrowType.FloatingPoint(FloatingPointPrecision.DOUBLE);
                case Types.VARCHAR, Types.CHAR, Types.LONGVARCHAR -> new ArrowType.Utf8();
                case Types.BOOLEAN -> new ArrowType.Bool();
                case Types.DATE -> new ArrowType.Date(DateUnit.DAY);
                case Types.TIMESTAMP -> new ArrowType.Timestamp(TimeUnit.MILLISECOND, null);
                case Types.BINARY, Types.VARBINARY -> new ArrowType.Binary();
                default -> new ArrowType.Utf8(); // Fallback to string
            };
        }
    }
}
```

### 3.4 Driver Registry

```java
package org.dbear.driver;

import javax.xml.parsers.*;
import org.w3c.dom.*;
import java.io.*;
import java.net.*;
import java.util.*;

public class DriverRegistry {
    private final Map<String, DriverDescriptor> drivers = new HashMap<>();
    private final Path driverCachePath;

    public void loadDriverDefinitions(Path definitionsPath) throws Exception {
        Files.walk(definitionsPath)
            .filter(p -> p.toString().endsWith(".xml"))
            .forEach(this::loadDriverXml);
    }

    private void loadDriverXml(Path xmlPath) {
        try {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document doc = builder.parse(xmlPath.toFile());
            
            NodeList driverNodes = doc.getElementsByTagName("driver");
            for (int i = 0; i < driverNodes.getLength(); i++) {
                Element driverEl = (Element) driverNodes.item(i);
                DriverDescriptor descriptor = parseDriver(driverEl);
                drivers.put(descriptor.getId(), descriptor);
            }
        } catch (Exception e) {
            log.error("Failed to load driver definition: " + xmlPath, e);
        }
    }

    private DriverDescriptor parseDriver(Element el) {
        DriverDescriptor desc = new DriverDescriptor();
        desc.setId(el.getAttribute("id"));
        desc.setLabel(el.getAttribute("label"));
        desc.setDriverClass(el.getAttribute("class"));
        desc.setSampleUrl(el.getAttribute("sampleURL"));
        desc.setDefaultPort(Integer.parseInt(el.getAttribute("defaultPort")));
        
        // Parse JAR files
        NodeList files = el.getElementsByTagName("file");
        for (int i = 0; i < files.getLength(); i++) {
            Element fileEl = (Element) files.item(i);
            if ("jar".equals(fileEl.getAttribute("type"))) {
                String path = fileEl.getAttribute("path");
                if (path.startsWith("maven:")) {
                    desc.addMavenDependency(parseMavenCoordinate(path));
                } else {
                    desc.addLocalJar(path);
                }
            }
        }
        
        return desc;
    }

    public Driver loadDriver(String driverId) throws Exception {
        DriverDescriptor desc = drivers.get(driverId);
        if (desc == null) {
            throw new IllegalArgumentException("Unknown driver: " + driverId);
        }

        // Download JARs if needed
        List<URL> jarUrls = new ArrayList<>();
        for (MavenCoordinate coord : desc.getMavenDependencies()) {
            Path jarPath = downloadMavenArtifact(coord);
            jarUrls.add(jarPath.toUri().toURL());
        }
        for (String localJar : desc.getLocalJars()) {
            jarUrls.add(new File(localJar).toURI().toURL());
        }

        // Create classloader and load driver
        URLClassLoader classLoader = new URLClassLoader(
            jarUrls.toArray(new URL[0]),
            getClass().getClassLoader()
        );
        
        Class<?> driverClass = classLoader.loadClass(desc.getDriverClass());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }
}
```

---

## Phase 4: Configuration & Security

### 4.1 Master Key Management

**dbear.el configuration:**
```elisp
(defcustom dbear-master-key nil
  "Master key for encrypting database credentials.
If nil, user will be prompted on first use.
Can be set in .dir-locals.el for project-specific keys."
  :type '(choice (const :tag "Prompt" nil)
                 (string :tag "Key"))
  :group 'dbear)

(defun dbear--get-master-key ()
  "Get or prompt for master key."
  (or dbear-master-key
      (let ((key (read-passwd "DBear master key: ")))
        (when (string-empty-p key)
          (error "Master key cannot be empty"))
        ;; Optionally save to session
        (when (y-or-n-p "Save key for this session? ")
          (setq dbear-master-key key))
        key)))
```

### 4.2 Project File Format (.dbear)

```
project.dbear (DuckDB database)
├── connections      # Encrypted connection configs
├── query_history    # SQL execution history
├── query_cache      # Cached query results (compressed)
├── bookmarks        # Saved queries
└── settings         # Project-specific settings
```

---

## Phase 5: Testing Strategy

### 5.1 Emacs Lisp Tests (ERT)

```elisp
;; test/dbear-test.el

(require 'ert)
(require 'dbear)

(ert-deftest dbear-test-connection-create ()
  "Test connection object creation."
  (let ((conn (dbear-connection-create
               :name "test"
               :driver "postgresql"
               :host "localhost"
               :port 5432
               :database "testdb")))
    (should (dbear-connection-p conn))
    (should (equal (oref conn name) "test"))
    (should (equal (oref conn state) 'disconnected))))

(ert-deftest dbear-test-driver-registry ()
  "Test driver registration and lookup."
  (dbear-driver-register
   (dbear-driver :id "test-driver"
                 :name "Test Driver"
                 :default-port 1234))
  (let ((driver (dbear-driver-get "test-driver")))
    (should driver)
    (should (equal (oref driver default-port) 1234))))

(ert-deftest dbear-test-msgpack-roundtrip ()
  "Test msgpack serialization roundtrip."
  (let* ((data '(:type "query" :sql "SELECT 1" :params nil))
         (encoded (dbear--msgpack-encode data))
         (decoded (dbear--msgpack-decode encoded)))
    (should (equal data decoded))))
```

### 5.2 Rust Tests

```rust
// tests/integration_test.rs

#[tokio::test]
async fn test_java_bridge_connection() {
    let bridge = JavaBridge::spawn("target/dbear-jdbc.jar", "drivers/").await.unwrap();
    
    let request = ConnectionRequest {
        id: "test-1".to_string(),
        driver: "sqlite".to_string(),
        database: ":memory:".to_string(),
        ..Default::default()
    };
    
    let result = bridge.connect(request).await.unwrap();
    assert!(result.success);
}

#[tokio::test]
async fn test_config_encryption() {
    let store = ConfigStore::open(":memory:", b"test-key-32-bytes-long!!!!!!!").unwrap();
    
    let config = r#"{"host": "localhost", "password": "secret"}"#.as_bytes();
    store.save_connection("test-1", "Test", "postgresql", config).unwrap();
    
    let loaded = store.load_connection("test-1").unwrap().unwrap();
    assert_eq!(loaded.name, "Test");
}

#[test]
fn test_msgpack_roundtrip() {
    use serde::{Serialize, Deserialize};
    
    #[derive(Serialize, Deserialize, PartialEq, Debug)]
    struct QueryRequest {
        connection_id: String,
        sql: String,
    }
    
    let request = QueryRequest {
        connection_id: "test-1".to_string(),
        sql: "SELECT * FROM users".to_string(),
    };
    
    let buffer = rmp_serde::to_vec(&request).unwrap();
    let decoded: QueryRequest = rmp_serde::from_slice(&buffer).unwrap();
    
    assert_eq!(request, decoded);
}
```

### 5.3 Java Tests

```java
// src/test/java/org/dbear/DriverRegistryTest.java

public class DriverRegistryTest {
    @Test
    public void testLoadSQLiteDriver() throws Exception {
        DriverRegistry registry = new DriverRegistry();
        registry.loadDriverDefinitions(Path.of("src/main/resources/drivers"));
        
        Driver driver = registry.loadDriver("sqlite_jdbc");
        assertNotNull(driver);
        assertTrue(driver.acceptsURL("jdbc:sqlite::memory:"));
    }

    @Test
    public void testArrowConversion() throws Exception {
        try (Connection conn = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            conn.createStatement().execute("CREATE TABLE test (id INT, name TEXT)");
            conn.createStatement().execute("INSERT INTO test VALUES (1, 'Alice'), (2, 'Bob')");
            
            ResultSet rs = conn.createStatement().executeQuery("SELECT * FROM test");
            
            try (BufferAllocator allocator = new RootAllocator();
                 VectorSchemaRoot root = ResultSetConverter.convert(rs, allocator)) {
                
                assertEquals(2, root.getRowCount());
                assertEquals(2, root.getFieldVectors().size());
            }
        }
    }
}
```

---

## Phase 6: Development Roadmap

### Milestone 1: Foundation (Week 1-2) ✅ COMPLETE
- [x] Set up project structure (Rust, Java, Elisp)
- [x] Implement basic msgpack communication (Emacs <-> Rust)
- [x] Implement msgpack IPC (Rust <-> Java via stdio and Unix socket)
- [x] Basic Java process spawning from Rust
- [x] **Plugin System**: 42 plugins with 130 drivers (DBeaver-style)
- [x] **Build System**: 37/42 plugins successfully compile
- [x] **Documentation**: Comprehensive plugin system docs

### Milestone 2: Core Connectivity (Week 3-4)
- [ ] Implement SQLite driver (simplest case)
- [ ] Basic query execution pipeline
- [ ] Simple result display in Emacs (vtable)
- [ ] Connection configuration storage (DuckDB)

### Milestone 3: UI Framework (Week 5-6)
- [ ] magit-section based database tree
- [ ] transient.el connection wizard
- [ ] Query editor with SQL mode
- [ ] Result viewer with pagination

### Milestone 4: Multi-Database Support (Week 7-8)
- [ ] PostgreSQL driver integration
- [ ] MySQL driver integration
- [ ] Driver registry and dynamic loading
- [ ] Arrow Flight for large results

### Milestone 5: Polish & Testing (Week 9-10)
- [ ] Comprehensive test suite
- [ ] Error handling improvements
- [ ] Performance optimization
- [ ] Documentation

---

## Dependencies

### Emacs
- Emacs 29+ (for vtable)
- magit-section
- transient
- hierarchy (optional)

### Rust
- tokio (async runtime)
- rmp-serde (msgpack)
- serde, serde_json
- arrow-flight (Arrow Flight client)
- duckdb (configuration storage)
- ring (encryption)
- emacs-module (optional, for .so module)

### Java
- jackson-dataformat-msgpack (msgpack)
- junixsocket (Unix socket)
- Apache Arrow Flight
- JDBC drivers (PostgreSQL, MySQL, SQLite, etc.)

---

## File Locations

```
emacs-dbear/
├── AGENTS.md                    # This document
├── README.md                    # User documentation
├── lisp/
│   ├── dbear.el                 # Main entry point
│   ├── dbear-connection.el      # Connection management
│   ├── dbear-ui.el              # UI components
│   ├── dbear-tree.el            # Database tree view
│   ├── dbear-query.el           # Query editor
│   ├── dbear-result.el          # Result viewer
│   └── dbear-driver.el          # Driver definitions
├── dbear-core/                  # Rust core
│   ├── Cargo.toml
│   ├── src/
│   └── schemas/
├── dbear-jdbc/                  # Java bridge
│   ├── pom.xml
│   └── src/
├── dbear-plugins/               # Database plugins (42 plugins, 130 drivers)
│   ├── pom.xml                  # Parent POM
│   ├── dbear-plugin-api/        # Core plugin API
│   │   └── src/main/java/org/dbear/plugin/api/
│   │       ├── DriverInfo.java
│   │       ├── DriverProvider.java
│   │       ├── DriverRegistry.java
│   │       ├── MavenArtifact.java
│   │       └── MetadataProvider.java
│   ├── dbear-plugin-postgresql/ # PostgreSQL (13 drivers)
│   ├── dbear-plugin-mysql/      # MySQL (5 drivers)
│   ├── dbear-plugin-generic/    # Generic (54 drivers)
│   ├── dbear-plugin-oracle/     # Oracle
│   ├── dbear-plugin-sqlite/     # SQLite (2 drivers)
│   └── ...                      # 37 more plugins
├── scripts/
│   ├── extract-dbeaver-drivers.py   # DBeaver → DBear converter
│   ├── consolidate-plugins.py       # Plugin consolidation tool
│   ├── fix-release-versions.py      # Fix RELEASE versions in plugin.xml/pom.xml
│   ├── make-deps-optional.py        # Mark unavailable deps as optional
│   ├── test-build-plugins.sh        # Build with skip list
│   └── track-dbeaver-changes.sh     # DBeaver upstream tracker
├── docs/
│   ├── PLUGIN_SYSTEM.md             # Plugin architecture documentation
│   └── BUILD_STATUS.md              # Build status and troubleshooting
├── test/
│   ├── dbear-test.el            # ERT tests
│   └── test-helper.el
└── references/
    ├── emacs-edbi/              # Reference implementation
    └── dbeaver/                 # DBeaver plugins reference
```

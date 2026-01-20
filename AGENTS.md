# DBear - Emacs Database Manager

## Project Overview

DBear is a modern database management tool for Emacs, inspired by DBeaver and emacs-edbi. It aims to provide a powerful, extensible, and user-friendly interface for database operations within Emacs.

### Architecture Pipeline

```
Emacs (dbear.el) <--msgpack--> dbear (Rust binary/module) <--Cap'n Proto (stdin/stdout)--> Java Process (JDBC)
                                      |                              |
                                      +------ Arrow Flight ----------+
                                      (Large dataset transfer)
```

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
│   │   ├── capnp.rs         # Cap'n Proto schemas
│   │   └── process.rs       # Java process management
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
├── schemas/
│   └── dbear.capnp          # Cap'n Proto schema
└── tests/
```

### 2.3 Cap'n Proto Schema

```capnp
@0xabcdef1234567890;

struct ConnectionRequest {
  id @0 :Text;
  driver @1 :Text;
  host @2 :Text;
  port @3 :UInt16;
  database @4 :Text;
  user @5 :Text;
  password @6 :Text;
  properties @7 :List(Property);
}

struct Property {
  key @0 :Text;
  value @1 :Text;
}

struct QueryRequest {
  connectionId @0 :Text;
  sql @1 :Text;
  parameters @2 :List(Parameter);
  fetchSize @3 :UInt32 = 1000;
  timeout @4 :UInt32 = 30000;
}

struct Parameter {
  union {
    null @0 :Void;
    boolean @1 :Bool;
    int32 @2 :Int32;
    int64 @3 :Int64;
    float64 @4 :Float64;
    text @5 :Text;
    bytes @6 :Data;
  }
}

struct QueryResult {
  union {
    rows @0 :RowSet;
    updateCount @1 :Int64;
    error @2 :Error;
  }
}

struct RowSet {
  columns @0 :List(ColumnMeta);
  rows @1 :List(Row);
  hasMore @2 :Bool;
}

struct ColumnMeta {
  name @0 :Text;
  type @1 :Text;
  nullable @2 :Bool;
}

struct Row {
  values @0 :List(Value);
}

struct Value {
  union {
    null @0 :Void;
    boolean @1 :Bool;
    int32 @2 :Int32;
    int64 @3 :Int64;
    float64 @4 :Float64;
    text @5 :Text;
    bytes @6 :Data;
  }
}

struct Error {
  code @0 :Text;
  message @1 :Text;
  sqlState @2 :Text;
}

interface DbearService {
  connect @0 (request :ConnectionRequest) -> (result :ConnectionResult);
  disconnect @1 (connectionId :Text) -> (success :Bool);
  execute @2 (request :QueryRequest) -> (result :QueryResult);
  fetchMore @3 (connectionId :Text) -> (result :RowSet);
  getMetadata @4 (connectionId :Text, type :MetadataType) -> (result :MetadataResult);
  cancelQuery @5 (connectionId :Text) -> (success :Bool);
}
```

### 2.4 Tokio Process Management

```rust
use tokio::process::{Command, Child};
use tokio::io::{AsyncReadExt, AsyncWriteExt, BufReader, BufWriter};
use capnp::serialize_packed;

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

    pub async fn send_request<T: capnp::traits::Owned>(&mut self, msg: &T) -> Result<()> {
        let mut buffer = Vec::new();
        serialize_packed::write_message(&mut buffer, msg)?;
        
        // Write length prefix
        let len = buffer.len() as u32;
        self.stdin.write_all(&len.to_le_bytes()).await?;
        self.stdin.write_all(&buffer).await?;
        self.stdin.flush().await?;
        Ok(())
    }

    pub async fn receive_response<T: capnp::traits::Owned>(&mut self) -> Result<T::Reader<'_>> {
        // Read length prefix
        let mut len_buf = [0u8; 4];
        self.stdout.read_exact(&mut len_buf).await?;
        let len = u32::from_le_bytes(len_buf) as usize;

        // Read message
        let mut buffer = vec![0u8; len];
        self.stdout.read_exact(&mut buffer).await?;

        let reader = serialize_packed::read_message(
            &mut buffer.as_slice(),
            capnp::message::ReaderOptions::default()
        )?;
        
        Ok(reader.get_root()?)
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
fn test_capnp_serialization() {
    let mut message = capnp::message::Builder::new_default();
    let mut request = message.init_root::<query_request::Builder>();
    request.set_connection_id("test-1");
    request.set_sql("SELECT * FROM users");
    
    let mut buffer = Vec::new();
    capnp::serialize_packed::write_message(&mut buffer, &message).unwrap();
    
    let reader = capnp::serialize_packed::read_message(
        &mut buffer.as_slice(),
        capnp::message::ReaderOptions::default()
    ).unwrap();
    
    let request_reader = reader.get_root::<query_request::Reader>().unwrap();
    assert_eq!(request_reader.get_sql().unwrap(), "SELECT * FROM users");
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

### Milestone 1: Foundation (Week 1-2)
- [ ] Set up project structure (Rust, Java, Elisp)
- [ ] Implement basic msgpack communication (Emacs <-> Rust)
- [ ] Create Cap'n Proto schema and code generation
- [ ] Basic Java process spawning from Rust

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
- capnp (Cap'n Proto)
- arrow-flight (Arrow Flight client)
- duckdb (configuration storage)
- ring (encryption)
- rmp-serde (msgpack)
- emacs-module (optional, for .so module)

### Java
- Cap'n Proto Java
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
├── test/
│   ├── dbear-test.el            # ERT tests
│   └── test-helper.el
└── references/
    ├── emacs-edbi/              # Reference implementation
    └── dbeaver/                 # DBeaver plugins reference
```

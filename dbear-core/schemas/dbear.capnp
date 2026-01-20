@0xd4b3c2a1e5f67890;

# DBear Cap'n Proto Schema
# Communication protocol between Rust core and Java JDBC bridge

# ============================================================================
# Request/Response Envelope
# ============================================================================

struct Message {
  id @0 :UInt64;  # Request ID for correlation
  union {
    request @1 :Request;
    response @2 :Response;
  }
}

struct Request {
  union {
    connect @0 :ConnectionRequest;
    disconnect @1 :DisconnectRequest;
    execute @2 :QueryRequest;
    fetchMore @3 :FetchMoreRequest;
    getMetadata @4 :MetadataRequest;
    cancelQuery @5 :CancelRequest;
    ping @6 :Void;
  }
}

struct Response {
  union {
    connection @0 :ConnectionResult;
    disconnect @1 :DisconnectResult;
    query @2 :QueryResult;
    metadata @3 :MetadataResult;
    cancel @4 :CancelResult;
    pong @5 :Void;
    error @6 :Error;
  }
}

# ============================================================================
# Connection Management
# ============================================================================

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

struct ConnectionResult {
  union {
    success @0 :ConnectionInfo;
    error @1 :Error;
  }
}

struct ConnectionInfo {
  connectionId @0 :Text;
  serverVersion @1 :Text;
  databaseProductName @2 :Text;
  driverVersion @3 :Text;
}

struct DisconnectRequest {
  connectionId @0 :Text;
}

struct DisconnectResult {
  success @0 :Bool;
}

# ============================================================================
# Query Execution
# ============================================================================

struct QueryRequest {
  connectionId @0 :Text;
  sql @1 :Text;
  parameters @2 :List(Parameter);
  fetchSize @3 :UInt32 = 1000;
  timeout @4 :UInt32 = 30000;  # milliseconds
  useArrowFlight @5 :Bool = false;  # Use Arrow Flight for large results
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
    date @7 :Int32;      # Days since epoch
    timestamp @8 :Int64;  # Microseconds since epoch
  }
}

struct QueryResult {
  union {
    rows @0 :RowSet;
    updateCount @1 :Int64;
    arrowFlightTicket @2 :Text;  # Ticket for Arrow Flight retrieval
    error @3 :Error;
  }
}

struct RowSet {
  columns @0 :List(ColumnMeta);
  rows @1 :List(Row);
  hasMore @2 :Bool;
  totalRows @3 :Int64 = -1;  # -1 if unknown
}

struct ColumnMeta {
  name @0 :Text;
  type @1 :Text;
  sqlType @2 :Int32;
  nullable @3 :Bool;
  precision @4 :Int32;
  scale @5 :Int32;
  tableName @6 :Text;
  schemaName @7 :Text;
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

struct FetchMoreRequest {
  connectionId @0 :Text;
  fetchSize @1 :UInt32 = 1000;
}

struct CancelRequest {
  connectionId @0 :Text;
}

struct CancelResult {
  success @0 :Bool;
}

# ============================================================================
# Metadata
# ============================================================================

struct MetadataRequest {
  connectionId @0 :Text;
  type @1 :MetadataType;
  catalog @2 :Text;
  schema @3 :Text;
  table @4 :Text;
}

enum MetadataType {
  catalogs @0;
  schemas @1;
  tables @2;
  views @3;
  columns @4;
  primaryKeys @5;
  foreignKeys @6;
  indexes @7;
  procedures @8;
  functions @9;
  tableTypes @10;
  typeInfo @11;
}

struct MetadataResult {
  union {
    catalogs @0 :List(CatalogInfo);
    schemas @1 :List(SchemaInfo);
    tables @2 :List(TableInfo);
    columns @3 :List(ColumnInfo);
    primaryKeys @4 :List(PrimaryKeyInfo);
    foreignKeys @5 :List(ForeignKeyInfo);
    indexes @6 :List(IndexInfo);
    procedures @7 :List(ProcedureInfo);
    typeInfo @8 :List(TypeInfo);
    error @9 :Error;
  }
}

struct CatalogInfo {
  name @0 :Text;
}

struct SchemaInfo {
  catalog @0 :Text;
  name @1 :Text;
}

struct TableInfo {
  catalog @0 :Text;
  schema @1 :Text;
  name @2 :Text;
  type @3 :Text;  # TABLE, VIEW, SYSTEM TABLE, etc.
  remarks @4 :Text;
}

struct ColumnInfo {
  catalog @0 :Text;
  schema @1 :Text;
  table @2 :Text;
  name @3 :Text;
  sqlType @4 :Int32;
  typeName @5 :Text;
  size @6 :Int32;
  decimalDigits @7 :Int32;
  nullable @8 :Bool;
  defaultValue @9 :Text;
  remarks @10 :Text;
  ordinalPosition @11 :Int32;
  autoIncrement @12 :Bool;
}

struct PrimaryKeyInfo {
  catalog @0 :Text;
  schema @1 :Text;
  table @2 :Text;
  column @3 :Text;
  keySeq @4 :Int16;
  pkName @5 :Text;
}

struct ForeignKeyInfo {
  pkCatalog @0 :Text;
  pkSchema @1 :Text;
  pkTable @2 :Text;
  pkColumn @3 :Text;
  fkCatalog @4 :Text;
  fkSchema @5 :Text;
  fkTable @6 :Text;
  fkColumn @7 :Text;
  keySeq @8 :Int16;
  updateRule @9 :Int16;
  deleteRule @10 :Int16;
  fkName @11 :Text;
  pkName @12 :Text;
}

struct IndexInfo {
  catalog @0 :Text;
  schema @1 :Text;
  table @2 :Text;
  indexName @3 :Text;
  nonUnique @4 :Bool;
  column @5 :Text;
  ordinalPosition @6 :Int16;
  ascOrDesc @7 :Text;
  cardinality @8 :Int64;
  type @9 :Int16;
}

struct ProcedureInfo {
  catalog @0 :Text;
  schema @1 :Text;
  name @2 :Text;
  remarks @3 :Text;
  procedureType @4 :Int16;
}

struct TypeInfo {
  typeName @0 :Text;
  sqlType @1 :Int32;
  precision @2 :Int32;
  literalPrefix @3 :Text;
  literalSuffix @4 :Text;
  nullable @5 :Int16;
  caseSensitive @6 :Bool;
  searchable @7 :Int16;
}

# ============================================================================
# Error Handling
# ============================================================================

struct Error {
  code @0 :Text;
  message @1 :Text;
  sqlState @2 :Text;
  vendorCode @3 :Int32;
  stackTrace @4 :Text;
}

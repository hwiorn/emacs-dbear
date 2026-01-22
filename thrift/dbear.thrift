// DBear Thrift IDL
// Defines the IPC protocol between Rust core and Java JDBC bridge

namespace rs dbear.thrift
namespace java org.dbear.thrift

// ============================================================================
// Common Types
// ============================================================================

// Generic JSON value for flexible data exchange
typedef string JsonString

// ============================================================================
// Driver Management
// ============================================================================

struct DriverInfo {
    1: required string id,
    2: required string name,
    3: required string version,
    4: required string className,
    5: required bool available,
    6: optional i32 defaultPort,
    7: optional string urlTemplate
}

// ============================================================================
// Connection Management
// ============================================================================

struct ConnectionSummary {
    1: required string connectionId,
    2: required string driver,
    3: required string database,
    4: required string state,
    5: required i64 connectedAt,
    6: required i64 lastUsedAt
}

struct ConnectionInfo {
    1: required string connectionId,
    2: required string driver,
    3: required string database,
    4: required string host,
    5: required i32 port,
    6: optional string user,
    7: required string state,
    8: required i64 connectedAt,
    9: required i64 lastUsedAt,
    10: optional string databaseProductName,
    11: optional string databaseProductVersion,
    12: required bool autoCommit,
    13: required string transactionIsolation,
    14: required i32 activeStatements,
    15: required bool hasResultSet
}

struct ConnectRequest {
    1: required string connectionId,
    2: required string driver,
    3: required string url,
    4: optional string user,
    5: optional string password,
    6: required map<string, string> properties
}

struct DisconnectRequest {
    1: required string connectionId
}

struct GetConnectionInfoRequest {
    1: required string connectionId
}

// ============================================================================
// Query Execution
// ============================================================================

struct ColumnMeta {
    1: required string name,
    2: required string label,
    3: required string typeName,
    4: required i32 sqlType,
    5: required bool nullable,
    6: required i32 precision,
    7: required i32 scale,
    8: required bool autoIncrement
}

struct QueryResultData {
    1: required list<ColumnMeta> columns,
    2: required list<list<JsonString>> rows,  // JSON-encoded values
    3: required i32 rowCount,
    4: required bool hasMore,
    5: required string cursorId
}

struct UpdateResult {
    1: required i64 affectedRows,
    2: required list<i64> generatedKeys
}

struct QueryResult {
    1: required string connectionId,
    2: optional QueryResultData queryResult,
    3: optional UpdateResult updateResult
}

enum SqlParameterType {
    NULL = 1,
    BOOLEAN = 2,
    INT = 3,
    LONG = 4,
    DOUBLE = 5,
    STRING = 6
}

struct SqlParameter {
    1: required SqlParameterType type,
    2: optional bool boolValue,
    3: optional i32 intValue,
    4: optional i64 longValue,
    5: optional double doubleValue,
    6: optional string stringValue
}

struct ExecuteQueryRequest {
    1: required string connectionId,
    2: required string sql,
    3: required list<SqlParameter> parameters,
    4: required i32 fetchSize
}

struct FetchMoreRequest {
    1: required string connectionId,
    2: required string cursorId,
    3: required i32 fetchSize
}

struct FetchMoreResult {
    1: required string connectionId,
    2: required list<list<JsonString>> rows,
    3: required i32 rowCount,
    4: required bool hasMore
}

struct CancelQueryRequest {
    1: required string connectionId
}

// ============================================================================
// Metadata & Completions
// ============================================================================

struct GetMetadataRequest {
    1: required string connectionId,
    2: optional string metadataType,
    3: optional string schema,
    4: optional string table
}

struct ListDriversRequest {
}

struct GetCompletionsRequest {
    1: required string connectionId,
    2: required string prefix,
    3: required string context
}

// ============================================================================
// Transaction Management
// ============================================================================

struct BeginTransactionRequest {
    1: required string connectionId
}

struct CommitRequest {
    1: required string connectionId
}

struct RollbackRequest {
    1: required string connectionId
}

// ============================================================================
// Driver Download
// ============================================================================

struct CheckDriverRequest {
    1: required string driverId
}

struct DownloadDriverRequest {
    1: required string driverId
}

// ============================================================================
// Bridge Status
// ============================================================================

struct BridgeStatus {
    1: required i64 pid,
    2: required i64 uptimeSeconds,
    3: required i64 memoryUsedBytes,
    4: required list<DriverInfo> loadedDrivers,
    5: required list<ConnectionSummary> activeConnections,
    6: required bool socketListening,
    7: optional string socketPath
}

// ============================================================================
// Error Handling
// ============================================================================

struct DBearError {
    1: required string code,
    2: required string message,
    3: optional string sqlState
}

exception DBearException {
    1: required DBearError error
}

// ============================================================================
// Control Service (stdin/stdout)
// ============================================================================

service ControlService {
    // Ping-pong for health check
    i64 ping(),
    
    // Graceful shutdown
    void shutdown(1: bool force),
    
    // Get bridge status
    BridgeStatus getBridgeStatus(),
    
    // List all available drivers
    list<DriverInfo> listDrivers()
}

// ============================================================================
// Database Service (Unix socket)
// ============================================================================

service DatabaseService {
    // Connection management
    ConnectionInfo connect(1: ConnectRequest request) throws (1: DBearException error),
    void disconnect(1: DisconnectRequest request) throws (1: DBearException error),
    ConnectionInfo getConnectionInfo(1: GetConnectionInfoRequest request) throws (1: DBearException error),
    
    // Query execution
    QueryResult executeQuery(1: ExecuteQueryRequest request) throws (1: DBearException error),
    FetchMoreResult fetchMore(1: FetchMoreRequest request) throws (1: DBearException error),
    void cancelQuery(1: CancelQueryRequest request) throws (1: DBearException error),
    
    // Metadata & completions
    JsonString getMetadata(1: GetMetadataRequest request) throws (1: DBearException error),
    JsonString getCompletions(1: GetCompletionsRequest request) throws (1: DBearException error),
    
    // Transaction management
    void beginTransaction(1: BeginTransactionRequest request) throws (1: DBearException error),
    void commit(1: CommitRequest request) throws (1: DBearException error),
    void rollback(1: RollbackRequest request) throws (1: DBearException error),
    
    // Driver management
    DriverInfo checkDriver(1: CheckDriverRequest request) throws (1: DBearException error),
    DriverInfo downloadDriver(1: DownloadDriverRequest request) throws (1: DBearException error),
    list<DriverInfo> listDrivers() throws (1: DBearException error)
}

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
// Dependency Download (Multi-threaded with Progress)
// ============================================================================

enum DownloadStatus {
    PENDING = 1,
    DOWNLOADING = 2,
    COMPLETED = 3,
    FAILED = 4,
    ALREADY_EXISTS = 5
}

struct ArtifactProgress {
    1: required string artifact,
    2: required DownloadStatus status,
    3: required i64 downloadedBytes,
    4: required i64 totalBytes,
    5: required i32 percent,
    6: optional string errorMessage
}

struct DownloadProgress {
    1: required string downloadId,
    2: required i32 totalArtifacts,
    3: required i32 completedArtifacts,
    4: required i32 failedArtifacts,
    5: required i32 overallPercent,
    6: required list<ArtifactProgress> artifacts,
    7: required bool isComplete
}

struct DownloadDependenciesRequest {
    1: required string driverId,
    2: required string downloadId,
    3: optional i32 maxConcurrent = 4
}

struct DownloadDependenciesResponse {
    1: required string downloadId,
    2: required bool started,
    3: required list<string> artifacts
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
// NoSQL Types
// ============================================================================

enum NoSqlCategory {
    DOCUMENT = 1,
    KEY_VALUE = 2,
    WIDE_COLUMN = 3,
    GRAPH = 4,
    VECTOR = 5,
    TIME_SERIES = 6,
    SEARCH = 7
}

struct NoSqlDriverInfo {
    1: required string id,
    2: required string name,
    3: required NoSqlCategory category,
    4: required bool available,
    5: required i32 defaultPort,
    6: optional string urlTemplate
}

struct NoSqlConnectRequest {
    1: required string connectionId,
    2: required string driver,
    3: required string url,
    4: optional string user,
    5: optional string password,
    6: required map<string, string> properties,
    7: optional bool useSsl,
    8: optional string sslCertPath,
    9: optional string authMechanism,
    10: optional i32 connectTimeoutMs,
    11: optional i32 socketTimeoutMs,
    12: optional string database
}

struct NoSqlConnectionInfo {
    1: required string connectionId,
    2: required string driver,
    3: required NoSqlCategory category,
    4: required string host,
    5: required i32 port,
    6: required string state,
    7: required i64 connectedAt,
    8: required i64 lastUsedAt
}

struct Document {
    1: required string id,
    2: required JsonString json
}

struct DocumentResult {
    1: required list<Document> documents,
    2: required i64 totalCount,
    3: required bool hasMore,
    4: optional string cursorId
}

struct CollectionInfo {
    1: required string name,
    2: required string type,
    3: required i64 documentCount,
    4: required i64 sizeBytes
}

struct InsertResult {
    1: required i64 insertedCount,
    2: required list<string> insertedIds
}

struct NoSqlUpdateResult {
    1: required i64 matchedCount,
    2: required i64 modifiedCount,
    3: optional string upsertedId
}

struct DeleteResult {
    1: required i64 deletedCount
}

struct DocumentFindRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: optional JsonString filter,
    5: optional JsonString projection,
    6: required i32 skip,
    7: required i32 limit
}

struct DocumentInsertRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required list<JsonString> documents
}

struct DocumentUpdateRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required JsonString filter,
    5: required JsonString update,
    6: required bool multi
}

struct DocumentDeleteRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required JsonString filter,
    5: required bool multi
}

struct KeyValue {
    1: required string key,
    2: required string value,
    3: required string type,
    4: required i64 ttl
}

struct ScanResult {
    1: required list<string> keys,
    2: required string cursor,
    3: required bool hasMore
}

struct KeyValueGetRequest {
    1: required string connectionId,
    2: required string key
}

struct KeyValueSetRequest {
    1: required string connectionId,
    2: required string key,
    3: required string value,
    4: optional i64 ttlSeconds
}

struct KeyValueDeleteRequest {
    1: required string connectionId,
    2: required list<string> keys
}

struct KeyValueScanRequest {
    1: required string connectionId,
    2: required string cursor,
    3: optional string pattern,
    4: required i32 count
}

struct GraphNode {
    1: required string id,
    2: required list<string> labels,
    3: required JsonString properties
}

struct GraphRelationship {
    1: required string id,
    2: required string type,
    3: required string startNodeId,
    4: required string endNodeId,
    5: required JsonString properties
}

struct GraphResult {
    1: required list<JsonString> records,
    2: required list<string> keys,
    3: required i64 totalCount
}

struct GraphQueryRequest {
    1: required string connectionId,
    2: required string query,
    3: required JsonString parameters
}

struct VectorCollectionInfo {
    1: required string name,
    2: required i32 dimension,
    3: required string metricType,
    4: required i64 vectorCount,
    5: optional string indexType,
    6: optional bool hasSparseIndex,
    7: optional JsonString indexParams
}

struct VectorMatch {
    1: required string id,
    2: required double score,
    3: optional list<double> vector,
    4: required JsonString metadata
}

struct VectorSearchResult {
    1: required list<VectorMatch> matches,
    2: required i64 totalCount
}

struct VectorInsertRequest {
    1: required string connectionId,
    2: required string collection,
    3: required list<string> ids,
    4: required list<list<double>> vectors,
    5: required list<JsonString> metadata
}

struct VectorSearchRequest {
    1: required string connectionId,
    2: required string collection,
    3: required list<double> queryVector,
    4: required i32 topK,
    5: optional JsonString filter
}

struct VectorHybridSearchRequest {
    1: required string connectionId,
    2: required string collection,
    3: required list<double> denseVector,
    4: optional map<i32, double> sparseVector,
    5: optional string textQuery,
    6: required i32 topK,
    7: optional JsonString filter,
    8: optional double denseWeight,
    9: optional double sparseWeight
}

struct DocumentAggregateRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required list<JsonString> pipeline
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
    list<DriverInfo> listDrivers() throws (1: DBearException error),
    
    // Dependency download (multi-threaded with progress)
    DownloadDependenciesResponse startDownload(1: DownloadDependenciesRequest request) throws (1: DBearException error),
    DownloadProgress getDownloadProgress(1: string downloadId) throws (1: DBearException error),
    void cancelDownload(1: string downloadId) throws (1: DBearException error)
}

// ============================================================================
// NoSQL Service (Unix socket)
// ============================================================================

service NoSqlService {
    // Connection management
    NoSqlConnectionInfo connect(1: NoSqlConnectRequest request) throws (1: DBearException error),
    void disconnect(1: DisconnectRequest request) throws (1: DBearException error),
    void ping(1: string connectionId) throws (1: DBearException error),
    
    // Driver management
    list<NoSqlDriverInfo> listDrivers() throws (1: DBearException error),
    NoSqlDriverInfo checkDriver(1: CheckDriverRequest request) throws (1: DBearException error),
    NoSqlDriverInfo downloadDriver(1: DownloadDriverRequest request) throws (1: DBearException error),
    
    // Dependency download (multi-threaded with progress)
    DownloadDependenciesResponse startDownload(1: DownloadDependenciesRequest request) throws (1: DBearException error),
    DownloadProgress getDownloadProgress(1: string downloadId) throws (1: DBearException error),
    void cancelDownload(1: string downloadId) throws (1: DBearException error),
    
    // Document operations
    list<string> listDatabases(1: string connectionId) throws (1: DBearException error),
    list<CollectionInfo> listCollections(1: string connectionId, 2: string database) throws (1: DBearException error),
    DocumentResult documentFind(1: DocumentFindRequest request) throws (1: DBearException error),
    InsertResult documentInsert(1: DocumentInsertRequest request) throws (1: DBearException error),
    NoSqlUpdateResult documentUpdate(1: DocumentUpdateRequest request) throws (1: DBearException error),
    DeleteResult documentDelete(1: DocumentDeleteRequest request) throws (1: DBearException error),
    
    // Key-Value operations
    KeyValue kvGet(1: KeyValueGetRequest request) throws (1: DBearException error),
    void kvSet(1: KeyValueSetRequest request) throws (1: DBearException error),
    i64 kvDelete(1: KeyValueDeleteRequest request) throws (1: DBearException error),
    ScanResult kvScan(1: KeyValueScanRequest request) throws (1: DBearException error),
    i64 kvTtl(1: string connectionId, 2: string key) throws (1: DBearException error),
    bool kvExpire(1: string connectionId, 2: string key, 3: i64 seconds) throws (1: DBearException error),
    string kvType(1: string connectionId, 2: string key) throws (1: DBearException error),
    
    // Graph operations
    list<string> graphListLabels(1: string connectionId) throws (1: DBearException error),
    list<string> graphListRelationshipTypes(1: string connectionId) throws (1: DBearException error),
    list<string> graphListPropertyKeys(1: string connectionId) throws (1: DBearException error),
    GraphResult graphQuery(1: GraphQueryRequest request) throws (1: DBearException error),
    GraphNode graphCreateNode(1: string connectionId, 2: list<string> labels, 3: JsonString properties) throws (1: DBearException error),
    GraphRelationship graphCreateRelationship(1: string connectionId, 2: string startNodeId, 3: string endNodeId, 4: string type, 5: JsonString properties) throws (1: DBearException error),
    GraphNode graphGetNode(1: string connectionId, 2: string nodeId) throws (1: DBearException error),
    GraphRelationship graphGetRelationship(1: string connectionId, 2: string relationshipId) throws (1: DBearException error),
    GraphNode graphUpdateNode(1: string connectionId, 2: string nodeId, 3: JsonString properties) throws (1: DBearException error),
    GraphRelationship graphUpdateRelationship(1: string connectionId, 2: string relationshipId, 3: JsonString properties) throws (1: DBearException error),
    void graphDeleteNode(1: string connectionId, 2: string nodeId) throws (1: DBearException error),
    void graphDeleteRelationship(1: string connectionId, 2: string relationshipId) throws (1: DBearException error),
    i64 graphCountNodes(1: string connectionId, 2: string label) throws (1: DBearException error),
    i64 graphCountRelationships(1: string connectionId, 2: string type) throws (1: DBearException error),
    
    // Vector operations
    list<VectorCollectionInfo> vectorListCollections(1: string connectionId) throws (1: DBearException error),
    VectorCollectionInfo vectorGetCollectionInfo(1: string connectionId, 2: string name) throws (1: DBearException error),
    void vectorCreateCollection(1: string connectionId, 2: string name, 3: i32 dimension, 4: string metricType) throws (1: DBearException error),
    void vectorDropCollection(1: string connectionId, 2: string name) throws (1: DBearException error),
    void vectorCreateIndex(1: string connectionId, 2: string collection, 3: string indexType, 4: JsonString params) throws (1: DBearException error),
    void vectorDropIndex(1: string connectionId, 2: string collection) throws (1: DBearException error),
    void vectorInsert(1: VectorInsertRequest request) throws (1: DBearException error),
    void vectorUpsert(1: VectorInsertRequest request) throws (1: DBearException error),
    VectorSearchResult vectorSearch(1: VectorSearchRequest request) throws (1: DBearException error),
    VectorSearchResult vectorHybridSearch(1: VectorHybridSearchRequest request) throws (1: DBearException error),
    void vectorDelete(1: string connectionId, 2: string collection, 3: list<string> ids) throws (1: DBearException error),
    
    // Document aggregation
    JsonString documentAggregate(1: DocumentAggregateRequest request) throws (1: DBearException error)
}

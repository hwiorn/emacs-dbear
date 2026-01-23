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
    15: required bool hasResultSet,
    16: optional bool pooled,
    17: optional PoolConfig poolConfig,
    18: optional PoolStats poolStats
}

struct PoolConfig {
    1: required i32 minimumIdle,
    2: required i32 maximumPoolSize,
    3: required i64 connectionTimeoutMs,
    4: required i64 idleTimeoutMs,
    5: required i64 maxLifetimeMs,
    6: optional i64 keepaliveTimeMs,
    7: optional i64 validationTimeoutMs,
    8: optional i64 leakDetectionThresholdMs,
    9: required bool autoCommit,
    10: optional string connectionTestQuery
}

struct PoolStats {
    1: required i32 totalConnections,
    2: required i32 activeConnections,
    3: required i32 idleConnections,
    4: required i32 threadsAwaitingConnection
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
    4: required i32 fetchSize,
    5: optional i64 timeoutMs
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
// Plugin Download (from GitHub Releases)
// ============================================================================

struct PluginInfo {
    1: required string pluginId,
    2: required string name,
    3: required string version,
    4: required bool installed,
    5: optional string description,
    6: optional string downloadUrl,
    7: optional i64 fileSize,
    8: optional string installedVersion,
    9: optional string latestVersion,
    10: optional bool hasUpdate,
    11: optional string installedPath
}

struct ListPluginsRequest {
    1: optional bool includeInstalled = true,
    2: optional bool includeAvailable = true
}

struct DownloadPluginRequest {
    1: required string pluginId,
    2: optional string version
}

struct DownloadPluginResponse {
    1: required string pluginId,
    2: required string version,
    3: required bool success,
    4: optional string installedPath,
    5: optional string errorMessage
}

struct ListPluginsResponse {
    1: required list<PluginInfo> plugins
}

// Uninstall plugin
struct UninstallPluginRequest {
    1: required string pluginId
}

struct UninstallPluginResponse {
    1: required string pluginId,
    2: required bool success,
    3: optional string errorMessage
}

// Reinstall plugin (uninstall + download)
struct ReinstallPluginRequest {
    1: required string pluginId,
    2: optional string version
}

struct ReinstallPluginResponse {
    1: required string pluginId,
    2: required string version,
    3: required bool success,
    4: optional string installedPath,
    5: optional string errorMessage
}

// Update all plugins
struct UpdateAllPluginsRequest {
    1: optional bool dryRun  // If true, just return what would be updated
}

struct PluginUpdateInfo {
    1: required string pluginId,
    2: required string currentVersion,
    3: required string newVersion,
    4: required bool success,
    5: optional string errorMessage
}

struct UpdateAllPluginsResponse {
    1: required list<PluginUpdateInfo> updates,
    2: required i32 successCount,
    3: required i32 failureCount
}

// Rollback plugin to previous version
struct RollbackPluginRequest {
    1: required string pluginId
}

struct RollbackPluginResponse {
    1: required string pluginId,
    2: required string restoredVersion,
    3: required bool success,
    4: optional string errorMessage
}

// List available backups for rollback
struct ListPluginBackupsRequest {
    1: optional string pluginId  // If null, list all backups
}

struct PluginBackupInfo {
    1: required string pluginId,
    2: required string version,
    3: required string backupPath,
    4: required i64 backupTime,
    5: required i64 fileSize
}

struct ListPluginBackupsResponse {
    1: required list<PluginBackupInfo> backups
}

// Reload plugin (hot reload after install/update)
struct ReloadPluginRequest {
    1: required string pluginPath
}

struct ReloadPluginResponse {
    1: required bool success,
    2: optional string pluginId,
    3: optional string errorMessage
}

// Reload all plugins
struct ReloadAllPluginsRequest {
}

struct ReloadAllPluginsResponse {
    1: required bool success,
    2: required i32 loadedCount,
    3: optional string errorMessage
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
    SEARCH = 7,
    DISTRIBUTED_SQL = 8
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
// MongoDB-Specific Types
// ============================================================================

struct MongoChangeStreamRequest {
    1: required string connectionId,
    2: optional string database,
    3: optional string collection,
    4: optional list<JsonString> pipeline,
    5: optional i64 maxAwaitTimeMs,
    6: optional string resumeToken
}

struct MongoChangeEvent {
    1: required string operationType,
    2: required JsonString documentKey,
    3: optional JsonString fullDocument,
    4: optional JsonString updateDescription,
    5: required string resumeToken,
    6: required i64 clusterTime
}

struct MongoChangeStreamResult {
    1: required list<MongoChangeEvent> events,
    2: required string resumeToken,
    3: required bool hasMore
}

struct MongoGridFsUploadRequest {
    1: required string connectionId,
    2: required string database,
    3: required string filename,
    4: required binary data,
    5: optional JsonString metadata
}

struct MongoGridFsDownloadRequest {
    1: required string connectionId,
    2: required string database,
    3: required string fileId
}

struct MongoGridFsListRequest {
    1: required string connectionId,
    2: required string database,
    3: optional JsonString filter,
    4: required i32 skip,
    5: required i32 limit
}

struct MongoGridFsFileInfo {
    1: required string id,
    2: required string filename,
    3: required i64 length,
    4: required i64 chunkSize,
    5: required i64 uploadDate,
    6: optional JsonString metadata
}

struct MongoStartTransactionRequest {
    1: required string connectionId,
    2: optional string readConcern,
    3: optional string writeConcern,
    4: optional i64 maxCommitTimeMs
}

struct MongoTextSearchRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string searchText,
    5: optional string language,
    6: optional bool caseSensitive,
    7: optional bool diacriticSensitive,
    8: required i32 skip,
    9: required i32 limit
}

struct MongoGeoPoint {
    1: required double longitude,
    2: required double latitude
}

struct MongoGeoNearRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string field,
    5: required MongoGeoPoint point,
    6: optional double maxDistanceMeters,
    7: optional double minDistanceMeters,
    8: required i32 limit
}

struct MongoGeoWithinRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string field,
    5: required list<MongoGeoPoint> polygon
}

struct MongoIndexInfo {
    1: required string name,
    2: required JsonString keys,
    3: required bool unique,
    4: required bool sparse,
    5: optional i64 expireAfterSeconds,
    6: optional JsonString partialFilterExpression
}

struct MongoCreateIndexRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required JsonString keys,
    5: optional string name,
    6: optional bool unique,
    7: optional bool sparse,
    8: optional i64 expireAfterSeconds,
    9: optional JsonString partialFilterExpression
}

struct MongoCreateCollectionRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: optional bool capped,
    5: optional i64 sizeInBytes,
    6: optional i64 maxDocuments
}

enum MongoTimeSeriesGranularity {
    SECONDS = 1,
    MINUTES = 2,
    HOURS = 3
}

struct MongoCreateTimeSeriesCollectionRequest {
    1: required string connectionId,
    2: required string database,
    3: required string collection,
    4: required string timeField,
    5: optional string metaField,
    6: optional MongoTimeSeriesGranularity granularity
}

// ============================================================================
// Redis-Specific Types
// ============================================================================

struct RedisStreamEntry {
    1: required string stream,
    2: required string id,
    3: required map<string, string> fields
}

struct RedisScoredValue {
    1: required string member,
    2: required double score
}

struct RedisGeoResult {
    1: required string member,
    2: required double distance,
    3: optional double longitude,
    4: optional double latitude,
    5: optional string geohash
}

struct RedisStreamReadRequest {
    1: required string connectionId,
    2: required i32 count,
    3: required i64 blockMs,
    4: required map<string, string> streams
}

struct RedisStreamGroupReadRequest {
    1: required string connectionId,
    2: required string group,
    3: required string consumer,
    4: required i32 count,
    5: required i64 blockMs,
    6: required map<string, string> streams
}

struct RedisEvalRequest {
    1: required string connectionId,
    2: required string script,
    3: required list<string> keys,
    4: required list<string> arguments
}

struct RedisGeoSearchRequest {
    1: required string connectionId,
    2: required string key,
    3: required double longitude,
    4: required double latitude,
    5: required double radius,
    6: required string unit,
    7: required i32 count
}

// Neo4j-specific types
struct Neo4jBatchQuery {
    1: required string query,
    2: optional JsonString parameters
}

struct Neo4jBatchResult {
    1: required list<JsonString> results,
    2: required i32 successCount,
    3: required i32 failureCount
}

struct Neo4jIndexInfo {
    1: required string name,
    2: required string state,
    3: required string type,
    4: required string entityType,
    5: required list<string> labelsOrTypes,
    6: required list<string> properties,
    7: optional string indexProvider
}

struct Neo4jConstraintInfo {
    1: required string name,
    2: required string type,
    3: required string entityType,
    4: required list<string> labelsOrTypes,
    5: required list<string> properties
}

struct Neo4jServerInfo {
    1: required string name,
    2: required list<string> versions,
    3: required string edition,
    4: optional JsonString config
}

struct Neo4jQueryPlan {
    1: required string operatorType,
    2: required JsonString arguments,
    3: required list<string> identifiers,
    4: optional list<Neo4jQueryPlan> children,
    5: optional i64 dbHits,
    6: optional i64 rows
}

// Milvus-specific types
struct MilvusCollectionStats {
    1: required i64 numOfEntities,
    2: optional JsonString additionalStats
}

// Qdrant-specific types
struct QdrantScrollResult {
    1: required JsonString points,
    2: optional string nextCursor
}

struct QdrantSnapshotInfo {
    1: required string name,
    2: required i64 createdAt,
    3: required i64 size
}

struct CassandraPagedResult {
    1: required JsonString rows,
    2: optional string nextPagingState,
    3: required bool hasMore
}

struct CassandraNodeInfo {
    1: required string hostId,
    2: required string address,
    3: required string datacenter,
    4: required string rack,
    5: required string state,
    6: optional string cassandraVersion
}

struct CassandraTraceResult {
    1: required JsonString results,
    2: required JsonString traceEvents,
    3: optional i64 durationMicros,
    4: optional string coordinator
}

struct MongoFieldInfo {
    1: required string path,
    2: required string type,
    3: required double frequency,
    4: optional list<MongoFieldInfo> nestedFields
}

struct MongoSchemaInfo {
    1: required list<MongoFieldInfo> fields,
    2: required i64 documentCount,
    3: required i64 sampleSize
}

// Turso/LibSQL-specific types
struct TursoDatabaseInfo {
    1: required string name,
    2: required string dbId,
    3: required string hostname,
    4: optional string group,
    5: optional string primaryRegion,
    6: optional list<string> regions,
    7: optional string dbType,
    8: optional string version,
    9: optional bool sleeping,
    10: optional bool blocked,
    11: optional i64 sizeBytes
}

struct TursoGroupInfo {
    1: required string name,
    2: required string uuid,
    3: required string primaryRegion,
    4: optional list<string> locations,
    5: optional bool archived,
    6: optional string version
}

struct TursoLocationInfo {
    1: required string code,
    2: required string description
}

struct TursoReplicaInfo {
    1: required string region,
    2: required string hostname,
    3: required string status,
    4: optional i64 lagBytes,
    5: optional i64 lagMs
}

struct TursoBranchInfo {
    1: required string name,
    2: required string parentDatabase,
    3: optional string createdAt
}

struct TursoTokenInfo {
    1: required string jwt,
    2: optional string expiresAt
}

struct TursoUsageInfo {
    1: optional string organization,
    2: optional string database,
    3: required i64 rowsRead,
    4: required i64 rowsWritten,
    5: required i64 storageBytes,
    6: required i64 bytesSynced,
    7: optional string periodStart,
    8: optional string periodEnd
}

struct ScyllaTableInfo {
    1: required string tableName,
    2: required string tableStatus,
    3: required list<ScyllaAttributeDefinition> attributeDefinitions,
    4: required list<ScyllaKeySchemaElement> keySchema,
    5: required i64 itemCount,
    6: required i64 tableSizeBytes,
    7: optional string creationDateTime
}

struct ScyllaAttributeDefinition {
    1: required string attributeName,
    2: required string attributeType
}

struct ScyllaKeySchemaElement {
    1: required string attributeName,
    2: required string keyType
}

struct ScyllaScanResult {
    1: required JsonString items,
    2: required i32 count,
    3: required i32 scannedCount,
    4: optional string lastEvaluatedKey
}

struct ScyllaQueryResult {
    1: required JsonString items,
    2: required i32 count,
    3: required i32 scannedCount,
    4: optional string lastEvaluatedKey
}

struct DataStaxCollectionInfo {
    1: required string name,
    2: optional bool upgradeAvailable,
    3: optional string upgradeType
}

struct DataStaxDocumentResult {
    1: required JsonString documents,
    2: optional string pageState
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
    void cancelDownload(1: string downloadId) throws (1: DBearException error),
    
    // Plugin management (GitHub Releases)
    list<PluginInfo> listPlugins(1: ListPluginsRequest request) throws (1: DBearException error),
    DownloadPluginResponse downloadPlugin(1: DownloadPluginRequest request) throws (1: DBearException error),
    UninstallPluginResponse uninstallPlugin(1: UninstallPluginRequest request) throws (1: DBearException error),
    ReinstallPluginResponse reinstallPlugin(1: ReinstallPluginRequest request) throws (1: DBearException error),
    UpdateAllPluginsResponse updateAllPlugins(1: UpdateAllPluginsRequest request) throws (1: DBearException error),
    RollbackPluginResponse rollbackPlugin(1: RollbackPluginRequest request) throws (1: DBearException error),
    ListPluginBackupsResponse listPluginBackups(1: ListPluginBackupsRequest request) throws (1: DBearException error),
    
    // Plugin hot reload
    ReloadPluginResponse reloadPlugin(1: ReloadPluginRequest request) throws (1: DBearException error),
    ReloadAllPluginsResponse reloadAllPlugins(1: ReloadAllPluginsRequest request) throws (1: DBearException error)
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
    JsonString documentAggregate(1: DocumentAggregateRequest request) throws (1: DBearException error),
    
    // MongoDB-specific operations
    MongoChangeStreamResult mongoWatchChanges(1: MongoChangeStreamRequest request) throws (1: DBearException error),
    string mongoGridFsUpload(1: MongoGridFsUploadRequest request) throws (1: DBearException error),
    binary mongoGridFsDownload(1: MongoGridFsDownloadRequest request) throws (1: DBearException error),
    list<MongoGridFsFileInfo> mongoGridFsList(1: MongoGridFsListRequest request) throws (1: DBearException error),
    void mongoGridFsDelete(1: string connectionId, 2: string database, 3: string fileId) throws (1: DBearException error),
    string mongoStartTransaction(1: MongoStartTransactionRequest request) throws (1: DBearException error),
    void mongoCommitTransaction(1: string connectionId, 2: string sessionId) throws (1: DBearException error),
    void mongoAbortTransaction(1: string connectionId, 2: string sessionId) throws (1: DBearException error),
    DocumentResult mongoTextSearch(1: MongoTextSearchRequest request) throws (1: DBearException error),
    DocumentResult mongoGeoNear(1: MongoGeoNearRequest request) throws (1: DBearException error),
    DocumentResult mongoGeoWithin(1: MongoGeoWithinRequest request) throws (1: DBearException error),
    void mongoCreateIndex(1: MongoCreateIndexRequest request) throws (1: DBearException error),
    list<MongoIndexInfo> mongoListIndexes(1: string connectionId, 2: string database, 3: string collection) throws (1: DBearException error),
    void mongoDropIndex(1: string connectionId, 2: string database, 3: string collection, 4: string indexName) throws (1: DBearException error),
    void mongoCreateCollection(1: MongoCreateCollectionRequest request) throws (1: DBearException error),
    void mongoCreateTimeSeriesCollection(1: MongoCreateTimeSeriesCollectionRequest request) throws (1: DBearException error),
    void mongoDropCollection(1: string connectionId, 2: string database, 3: string collection) throws (1: DBearException error),
    JsonString mongoGetCollectionStats(1: string connectionId, 2: string database, 3: string collection) throws (1: DBearException error),
    JsonString mongoGetDatabaseStats(1: string connectionId, 2: string database) throws (1: DBearException error),
    MongoSchemaInfo mongoInferDetailedSchema(1: string connectionId, 2: string database, 3: string collection, 4: i32 sampleSize) throws (1: DBearException error),
    
    // Redis-specific operations
    i64 redisPublish(1: string connectionId, 2: string channel, 3: string message) throws (1: DBearException error),
    string redisXadd(1: string connectionId, 2: string stream, 3: map<string, string> fields) throws (1: DBearException error),
    list<RedisStreamEntry> redisXrange(1: string connectionId, 2: string stream, 3: string start, 4: string end, 5: i32 count) throws (1: DBearException error),
    list<RedisStreamEntry> redisXread(1: RedisStreamReadRequest request) throws (1: DBearException error),
    void redisXgroupCreate(1: string connectionId, 2: string stream, 3: string group, 4: string id, 5: bool mkstream) throws (1: DBearException error),
    list<RedisStreamEntry> redisXreadGroup(1: RedisStreamGroupReadRequest request) throws (1: DBearException error),
    i64 redisXack(1: string connectionId, 2: string stream, 3: string group, 4: list<string> ids) throws (1: DBearException error),
    i64 redisXlen(1: string connectionId, 2: string stream) throws (1: DBearException error),
    JsonString redisEval(1: RedisEvalRequest request) throws (1: DBearException error),
    string redisScriptLoad(1: string connectionId, 2: string script) throws (1: DBearException error),
    JsonString redisEvalsha(1: string connectionId, 2: string sha, 3: list<string> keys, 4: list<string> arguments) throws (1: DBearException error),
    list<RedisScoredValue> redisZrangeWithScores(1: string connectionId, 2: string key, 3: i64 start, 4: i64 stop) throws (1: DBearException error),
    list<RedisScoredValue> redisZrangeByScore(1: string connectionId, 2: string key, 3: double min, 4: double max, 5: i32 offset, 6: i32 count) throws (1: DBearException error),
    i64 redisPfadd(1: string connectionId, 2: string key, 3: list<string> elements) throws (1: DBearException error),
    i64 redisPfcount(1: string connectionId, 2: list<string> keys) throws (1: DBearException error),
    i64 redisGeoadd(1: string connectionId, 2: string key, 3: double longitude, 4: double latitude, 5: string member) throws (1: DBearException error),
    list<RedisGeoResult> redisGeosearch(1: RedisGeoSearchRequest request) throws (1: DBearException error),
    JsonString redisInfo(1: string connectionId, 2: string section) throws (1: DBearException error),
    i64 redisDbsize(1: string connectionId) throws (1: DBearException error),
    
    // Neo4j-specific operations
    string neo4jBeginTransaction(1: string connectionId, 2: string database, 3: string accessMode) throws (1: DBearException error),
    GraphResult neo4jExecuteInTransaction(1: string connectionId, 2: string txId, 3: string query, 4: JsonString parameters) throws (1: DBearException error),
    void neo4jCommitTransaction(1: string connectionId, 2: string txId) throws (1: DBearException error),
    void neo4jRollbackTransaction(1: string connectionId, 2: string txId) throws (1: DBearException error),
    Neo4jBatchResult neo4jExecuteBatch(1: string connectionId, 2: list<Neo4jBatchQuery> queries) throws (1: DBearException error),
    list<string> neo4jListDatabases(1: string connectionId) throws (1: DBearException error),
    void neo4jCreateDatabase(1: string connectionId, 2: string database) throws (1: DBearException error),
    void neo4jDropDatabase(1: string connectionId, 2: string database) throws (1: DBearException error),
    list<Neo4jIndexInfo> neo4jListIndexes(1: string connectionId) throws (1: DBearException error),
    void neo4jCreateIndex(1: string connectionId, 2: string name, 3: string label, 4: list<string> properties, 5: string indexType) throws (1: DBearException error),
    void neo4jDropIndex(1: string connectionId, 2: string name) throws (1: DBearException error),
    list<Neo4jConstraintInfo> neo4jListConstraints(1: string connectionId) throws (1: DBearException error),
    void neo4jCreateConstraint(1: string connectionId, 2: string name, 3: string label, 4: list<string> properties, 5: string constraintType) throws (1: DBearException error),
    void neo4jDropConstraint(1: string connectionId, 2: string name) throws (1: DBearException error),
    Neo4jServerInfo neo4jGetServerInfo(1: string connectionId) throws (1: DBearException error),
    Neo4jQueryPlan neo4jExplainQuery(1: string connectionId, 2: string query, 3: JsonString parameters) throws (1: DBearException error),
    Neo4jQueryPlan neo4jProfileQuery(1: string connectionId, 2: string query, 3: JsonString parameters) throws (1: DBearException error),
    
    // Milvus-specific operations
    list<string> milvusListPartitions(1: string connectionId, 2: string collection) throws (1: DBearException error),
    void milvusCreatePartition(1: string connectionId, 2: string collection, 3: string partition) throws (1: DBearException error),
    void milvusDropPartition(1: string connectionId, 2: string collection, 3: string partition) throws (1: DBearException error),
    void milvusLoadPartitions(1: string connectionId, 2: string collection, 3: list<string> partitions) throws (1: DBearException error),
    void milvusReleasePartitions(1: string connectionId, 2: string collection, 3: list<string> partitions) throws (1: DBearException error),
    void milvusLoadCollection(1: string connectionId, 2: string collection) throws (1: DBearException error),
    void milvusReleaseCollection(1: string connectionId, 2: string collection) throws (1: DBearException error),
    bool milvusIsCollectionLoaded(1: string connectionId, 2: string collection) throws (1: DBearException error),
    void milvusFlush(1: string connectionId, 2: list<string> collections) throws (1: DBearException error),
    JsonString milvusQuery(1: string connectionId, 2: string collection, 3: string expr, 4: list<string> outputFields, 5: i32 limit) throws (1: DBearException error),
    JsonString milvusGetByIds(1: string connectionId, 2: string collection, 3: list<string> ids, 4: list<string> outputFields) throws (1: DBearException error),
    i64 milvusGetRowCount(1: string connectionId, 2: string collection) throws (1: DBearException error),
    MilvusCollectionStats milvusGetCollectionStats(1: string connectionId, 2: string collection) throws (1: DBearException error),
    list<string> milvusListAliases(1: string connectionId, 2: string collection) throws (1: DBearException error),
    void milvusCreateAlias(1: string connectionId, 2: string collection, 3: string alias) throws (1: DBearException error),
    void milvusDropAlias(1: string connectionId, 2: string alias) throws (1: DBearException error),
    
    // Qdrant-specific operations
    void qdrantCreatePayloadIndex(1: string connectionId, 2: string collection, 3: string field, 4: string fieldType) throws (1: DBearException error),
    void qdrantDeletePayloadIndex(1: string connectionId, 2: string collection, 3: string field) throws (1: DBearException error),
    QdrantScrollResult qdrantScroll(1: string connectionId, 2: string collection, 3: string cursor, 4: i32 limit, 5: bool withPayload, 6: bool withVectors) throws (1: DBearException error),
    VectorSearchResult qdrantRecommend(1: string connectionId, 2: string collection, 3: list<string> positiveIds, 4: list<string> negativeIds, 5: i32 limit) throws (1: DBearException error),
    string qdrantCreateSnapshot(1: string connectionId, 2: string collection) throws (1: DBearException error),
    list<QdrantSnapshotInfo> qdrantListSnapshots(1: string connectionId, 2: string collection) throws (1: DBearException error),
    void qdrantDeleteSnapshot(1: string connectionId, 2: string collection, 3: string snapshotName) throws (1: DBearException error),
    i64 qdrantCountPoints(1: string connectionId, 2: string collection, 3: string filter) throws (1: DBearException error),
    JsonString qdrantGetPoints(1: string connectionId, 2: string collection, 3: list<string> ids, 4: bool withPayload, 5: bool withVectors) throws (1: DBearException error),
    
    // Cassandra-specific operations
    void cassandraExecuteBatch(1: string connectionId, 2: list<string> statements, 3: string batchType) throws (1: DBearException error),
    void cassandraInsertWithTtl(1: string connectionId, 2: string keyspace, 3: string table, 4: JsonString values, 5: i32 ttlSeconds) throws (1: DBearException error),
    void cassandraUpdateWithTtl(1: string connectionId, 2: string keyspace, 3: string table, 4: JsonString values, 5: string whereClause, 6: i32 ttlSeconds) throws (1: DBearException error),
    bool cassandraInsertIfNotExists(1: string connectionId, 2: string keyspace, 3: string table, 4: JsonString values) throws (1: DBearException error),
    bool cassandraUpdateIf(1: string connectionId, 2: string keyspace, 3: string table, 4: JsonString values, 5: string whereClause, 6: string condition) throws (1: DBearException error),
    bool cassandraDeleteIf(1: string connectionId, 2: string keyspace, 3: string table, 4: string whereClause, 5: string condition) throws (1: DBearException error),
    string cassandraPrepareStatement(1: string connectionId, 2: string cql) throws (1: DBearException error),
    JsonString cassandraExecutePrepared(1: string connectionId, 2: string preparedId, 3: JsonString values) throws (1: DBearException error),
    CassandraPagedResult cassandraExecuteQueryPaged(1: string connectionId, 2: string cql, 3: i32 pageSize, 4: string pagingState) throws (1: DBearException error),
    CassandraTraceResult cassandraExecuteWithTracing(1: string connectionId, 2: string cql) throws (1: DBearException error),
    JsonString cassandraGetClusterInfo(1: string connectionId) throws (1: DBearException error),
    list<CassandraNodeInfo> cassandraListNodes(1: string connectionId) throws (1: DBearException error),
    
    // Turso/LibSQL-specific operations (Platform API)
    list<TursoDatabaseInfo> tursoListDatabases(1: string connectionId) throws (1: DBearException error),
    TursoDatabaseInfo tursoGetDatabaseInfo(1: string connectionId, 2: string database) throws (1: DBearException error),
    TursoDatabaseInfo tursoCreateDatabase(1: string connectionId, 2: string name, 3: string group, 4: string region) throws (1: DBearException error),
    void tursoDeleteDatabase(1: string connectionId, 2: string database) throws (1: DBearException error),
    list<TursoGroupInfo> tursoListGroups(1: string connectionId) throws (1: DBearException error),
    TursoGroupInfo tursoCreateGroup(1: string connectionId, 2: string name, 3: string primaryRegion, 4: list<string> replicaRegions) throws (1: DBearException error),
    void tursoDeleteGroup(1: string connectionId, 2: string group) throws (1: DBearException error),
    list<TursoLocationInfo> tursoListLocations(1: string connectionId) throws (1: DBearException error),
    list<TursoReplicaInfo> tursoListReplicas(1: string connectionId, 2: string database) throws (1: DBearException error),
    TursoReplicaInfo tursoAddReplica(1: string connectionId, 2: string database, 3: string region) throws (1: DBearException error),
    void tursoRemoveReplica(1: string connectionId, 2: string database, 3: string region) throws (1: DBearException error),
    TursoBranchInfo tursoCreateBranch(1: string connectionId, 2: string database, 3: string branchName) throws (1: DBearException error),
    list<TursoBranchInfo> tursoListBranches(1: string connectionId, 2: string database) throws (1: DBearException error),
    void tursoDeleteBranch(1: string connectionId, 2: string database, 3: string branchName) throws (1: DBearException error),
    TursoTokenInfo tursoCreateToken(1: string connectionId, 2: string database, 3: string expiration, 4: string authorization) throws (1: DBearException error),
    void tursoRevokeTokens(1: string connectionId, 2: string database) throws (1: DBearException error),
    TursoUsageInfo tursoGetUsage(1: string connectionId) throws (1: DBearException error),
    TursoUsageInfo tursoGetDatabaseUsage(1: string connectionId, 2: string database) throws (1: DBearException error),
    
    // ScyllaDB Alternator (DynamoDB-compatible) operations
    list<string> scyllaListTables(1: string connectionId) throws (1: DBearException error),
    ScyllaTableInfo scyllaDescribeTable(1: string connectionId, 2: string tableName) throws (1: DBearException error),
    void scyllaCreateTable(1: string connectionId, 2: string tableName, 3: list<ScyllaAttributeDefinition> attributes, 4: list<ScyllaKeySchemaElement> keySchema, 5: JsonString options) throws (1: DBearException error),
    void scyllaDeleteTable(1: string connectionId, 2: string tableName) throws (1: DBearException error),
    JsonString scyllaGetItem(1: string connectionId, 2: string tableName, 3: JsonString key) throws (1: DBearException error),
    void scyllaPutItem(1: string connectionId, 2: string tableName, 3: JsonString item) throws (1: DBearException error),
    void scyllaUpdateItem(1: string connectionId, 2: string tableName, 3: JsonString key, 4: JsonString updates) throws (1: DBearException error),
    void scyllaDeleteItem(1: string connectionId, 2: string tableName, 3: JsonString key) throws (1: DBearException error),
    ScyllaScanResult scyllaScan(1: string connectionId, 2: string tableName, 3: string filterExpression, 4: JsonString expressionValues, 5: i32 limit, 6: string startKey) throws (1: DBearException error),
    ScyllaQueryResult scyllaQuery(1: string connectionId, 2: string tableName, 3: string keyConditionExpression, 4: string filterExpression, 5: JsonString expressionValues, 6: i32 limit, 7: string startKey) throws (1: DBearException error),
    void scyllaBatchWriteItems(1: string connectionId, 2: JsonString requestItems) throws (1: DBearException error),
    JsonString scyllaBatchGetItems(1: string connectionId, 2: JsonString requestItems) throws (1: DBearException error),
    
    // DataStax Astra Document API operations
    list<string> datastaxListNamespaces(1: string connectionId) throws (1: DBearException error),
    void datastaxCreateNamespace(1: string connectionId, 2: string namespace) throws (1: DBearException error),
    void datastaxDeleteNamespace(1: string connectionId, 2: string namespace) throws (1: DBearException error),
    list<DataStaxCollectionInfo> datastaxListCollections(1: string connectionId, 2: string namespace) throws (1: DBearException error),
    void datastaxCreateCollection(1: string connectionId, 2: string namespace, 3: string collection) throws (1: DBearException error),
    void datastaxDeleteCollection(1: string connectionId, 2: string namespace, 3: string collection) throws (1: DBearException error),
    DataStaxDocumentResult datastaxSearchDocuments(1: string connectionId, 2: string namespace, 3: string collection, 4: string whereClause, 5: i32 pageSize, 6: string pageState) throws (1: DBearException error),
    string datastaxCreateDocument(1: string connectionId, 2: string namespace, 3: string collection, 4: JsonString documentJson) throws (1: DBearException error),
    JsonString datastaxGetDocument(1: string connectionId, 2: string namespace, 3: string collection, 4: string documentId) throws (1: DBearException error),
    void datastaxUpdateDocument(1: string connectionId, 2: string namespace, 3: string collection, 4: string documentId, 5: JsonString documentJson) throws (1: DBearException error),
    void datastaxPatchDocument(1: string connectionId, 2: string namespace, 3: string collection, 4: string documentId, 5: JsonString patchJson) throws (1: DBearException error),
    void datastaxDeleteDocument(1: string connectionId, 2: string namespace, 3: string collection, 4: string documentId) throws (1: DBearException error),
    JsonString datastaxGetDocumentPath(1: string connectionId, 2: string namespace, 3: string collection, 4: string documentId, 5: string path) throws (1: DBearException error),
    void datastaxUpdateDocumentPath(1: string connectionId, 2: string namespace, 3: string collection, 4: string documentId, 5: string path, 6: JsonString valueJson) throws (1: DBearException error),
    void datastaxDeleteDocumentPath(1: string connectionId, 2: string namespace, 3: string collection, 4: string documentId, 5: string path) throws (1: DBearException error),
    JsonString datastaxGetJsonSchema(1: string connectionId, 2: string namespace, 3: string collection) throws (1: DBearException error),
    void datastaxSetJsonSchema(1: string connectionId, 2: string namespace, 3: string collection, 4: JsonString schemaJson) throws (1: DBearException error)
}

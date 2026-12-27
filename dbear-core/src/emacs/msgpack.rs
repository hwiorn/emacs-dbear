use anyhow::Result;
use serde::{Deserialize, Serialize};
use tokio::io::{AsyncReadExt, AsyncWriteExt, BufReader, BufWriter};
use std::collections::HashMap;
use std::sync::Arc;
use tokio::sync::{Mutex, Notify, RwLock};

use crate::config::{ConfigStore, ConnectionConfig};
use crate::ipc::thrift_bridge::{ThriftBridgeManager, VectorLifecycleRequest};
use crate::generated::ConnectionInfo as ThriftConnectionInfo;
use crate::schema::provider::SchemaProvider;

#[derive(Debug, Deserialize)]
struct RequestEnvelope {
    #[serde(rename = "request_id")]
    request_id: Option<u64>,
    #[serde(flatten)]
    request: Request,
}

/// Request types from Emacs
#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum Request {
    // Connection management
    #[serde(rename = "connect")]
    Connect {
        id: Option<String>,
        name: Option<String>,
        driver: String,
        host: Option<String>,
        port: Option<u16>,
        database: String,
        user: Option<String>,
        password: Option<String>,
        save_connection: Option<bool>,
        save_password: Option<bool>,
        properties: Option<HashMap<String, String>>,
    },
    #[serde(rename = "disconnect")]
    Disconnect { connection_id: String },
    #[serde(rename = "test_connection")]
    TestConnection {
        driver: String,
        host: Option<String>,
        port: Option<u16>,
        database: String,
        user: Option<String>,
        password: Option<String>,
        properties: Option<HashMap<String, String>>,
    },

    // Connection history (stored in Rust backend)
    #[serde(rename = "list_saved_connections")]
    ListSavedConnections,
    #[serde(rename = "get_saved_connection")]
    GetSavedConnection { id: String },
    #[serde(rename = "delete_saved_connection")]
    DeleteSavedConnection { id: String },
    #[serde(rename = "save_connection")]
    SaveConnection {
        driver: String,
        name: Option<String>,
        host: Option<String>,
        port: Option<u16>,
        database: String,
        user: Option<String>,
        password: Option<String>,
        save_password: Option<bool>,
        properties: Option<HashMap<String, String>>,
    },
    #[serde(rename = "update_saved_connection")]
    UpdateSavedConnection {
        id: String,
        driver: Option<String>,
        name: Option<String>,
        host: Option<String>,
        port: Option<i32>,
        database: Option<String>,
        user: Option<String>,
        password: Option<String>,
        save_password: Option<bool>,
        properties: Option<HashMap<String, String>>,
    },
    #[serde(rename = "connection_ping")]
    ConnectionPing { connection_id: String },

    // Query execution
    #[serde(rename = "query")]
    Query {
        connection_id: String,
        sql: String,
        params: Option<Vec<QueryParamValue>>,
        fetch_size: Option<u32>,
        timeout_ms: Option<u64>,
    },
    #[serde(rename = "fetch_more")]
    FetchMore {
        connection_id: String,
        #[serde(default)]
        cursor_id: Option<String>,
        fetch_size: Option<u32>,
    },
    #[serde(rename = "cancel_query")]
    CancelQuery {
        connection_id: String,
        #[serde(default = "default_cancel_queued")]
        cancel_queued: bool,
        #[serde(default)]
        target_request_id: Option<u64>,
    },
    #[serde(rename = "close_cursor")]
    CloseCursor {
        connection_id: String,
        cursor_id: String,
    },
    #[serde(rename = "begin_transaction")]
    BeginTransaction { connection_id: String },
    #[serde(rename = "commit_transaction")]
    CommitTransaction { connection_id: String },
    #[serde(rename = "rollback_transaction")]
    RollbackTransaction { connection_id: String },

    // Metadata
    #[serde(rename = "metadata")]
    Metadata {
        connection_id: String,
        metadata_type: String,
        catalog: Option<String>,
        schema: Option<String>,
        table: Option<String>,
    },

    // Autocompletion (fetched from Java bridge)
    #[serde(rename = "get_completions")]
    GetCompletions {
        connection_id: String,
        prefix: Option<String>,
    },

    // Query history
    #[serde(rename = "add_to_history")]
    AddToHistory {
        connection_id: String,
        sql: String,
    },
    #[serde(rename = "get_history")]
    GetHistory {
        connection_id: Option<String>,
        limit: Option<u32>,
    },
    #[serde(rename = "clear_history")]
    ClearHistory {
        connection_id: Option<String>,
    },

    // Driver management
    #[serde(rename = "list_drivers")]
    ListDrivers,
    #[serde(rename = "check_driver")]
    CheckDriver { driver_id: String },
    #[serde(rename = "download_driver")]
    DownloadDriver { driver_id: String },

    // Plugin management
    #[serde(rename = "list_plugins")]
    ListPlugins {
        include_installed: Option<bool>,
        include_available: Option<bool>,
    },
    #[serde(rename = "download_plugin")]
    DownloadPlugin {
        plugin_id: String,
        version: Option<String>,
    },
    #[serde(rename = "uninstall_plugin")]
    UninstallPlugin { plugin_id: String },
    #[serde(rename = "reinstall_plugin")]
    ReinstallPlugin {
        plugin_id: String,
        version: Option<String>,
    },
    #[serde(rename = "update_all_plugins")]
    UpdateAllPlugins { dry_run: Option<bool> },
    #[serde(rename = "rollback_plugin")]
    RollbackPlugin { plugin_id: String },
    #[serde(rename = "list_plugin_backups")]
    ListPluginBackups { plugin_id: Option<String> },
    #[serde(rename = "reload_plugin")]
    ReloadPlugin { plugin_path: String },
    #[serde(rename = "reload_all_plugins")]
    ReloadAllPlugins,
    #[serde(rename = "disable_plugin")]
    DisablePlugin { plugin_id: String },
    #[serde(rename = "enable_plugin")]
    EnablePlugin { plugin_id: String },
    #[serde(rename = "unload_driver")]
    UnloadDriver { driver_id: String },
    #[serde(rename = "cleanup_unused_resources")]
    CleanupUnusedResources {
        unload_plugins: Option<bool>,
        unload_drivers: Option<bool>,
        delete_driver_jars: Option<bool>,
        cleanup_backups: Option<bool>,
        dry_run: Option<bool>,
        min_idle_seconds: Option<u64>,
    },
    #[serde(rename = "list_loaded_resources")]
    ListLoadedResources,

    // System
    #[serde(rename = "ping")]
    Ping,
    #[serde(rename = "shutdown")]
    Shutdown,
    #[serde(rename = "restart_bridge")]
    RestartBridge,
    #[serde(rename = "bridge_status")]
    BridgeStatus,

    #[serde(rename = "ack")]
    Ack {
        target_request_id: u64,
        chunk_index: u32,
    },

    // ========================================================================
    // NoSQL Operations
    // ========================================================================

    // Connection
    #[serde(rename = "nosql_connect")]
    NoSqlConnect {
        #[serde(rename = "connectionId")]
        connection_id: Option<String>,
        driver: String,
        url: String,
        user: Option<String>,
        password: Option<String>,
        properties: Option<std::collections::BTreeMap<String, String>>,
    },
    #[serde(rename = "nosql_disconnect")]
    NoSqlDisconnect {
        #[serde(rename = "connectionId")]
        connection_id: String,
    },
    #[serde(rename = "nosql_ping")]
    NoSqlPing {
        #[serde(rename = "connectionId")]
        connection_id: String,
    },
    #[serde(rename = "nosql_list_drivers")]
    NoSqlListDrivers {},

    // Document
    #[serde(rename = "nosql_list_databases")]
    NoSqlListDatabases {
        #[serde(rename = "connectionId")]
        connection_id: String,
    },
    #[serde(rename = "nosql_list_collections")]
    NoSqlListCollections {
        #[serde(rename = "connectionId")]
        connection_id: String,
        database: String,
    },
    #[serde(rename = "nosql_document_find")]
    NoSqlDocumentFind {
        #[serde(rename = "connectionId")]
        connection_id: String,
        database: String,
        collection: String,
        filter: Option<String>,
        projection: Option<String>,
        skip: Option<i32>,
        limit: Option<i32>,
    },
    #[serde(rename = "nosql_document_insert")]
    NoSqlDocumentInsert {
        #[serde(rename = "connectionId")]
        connection_id: String,
        database: String,
        collection: String,
        documents: Vec<String>,
    },
    #[serde(rename = "nosql_document_update")]
    NoSqlDocumentUpdate {
        #[serde(rename = "connectionId")]
        connection_id: String,
        database: String,
        collection: String,
        filter: String,
        update: String,
        multi: Option<bool>,
    },
    #[serde(rename = "nosql_document_delete")]
    NoSqlDocumentDelete {
        #[serde(rename = "connectionId")]
        connection_id: String,
        database: String,
        collection: String,
        filter: String,
        multi: Option<bool>,
    },

    // Key-Value
    #[serde(rename = "nosql_kv_get")]
    NoSqlKvGet {
        #[serde(rename = "connectionId")]
        connection_id: String,
        key: String,
    },
    #[serde(rename = "nosql_kv_set")]
    NoSqlKvSet {
        #[serde(rename = "connectionId")]
        connection_id: String,
        key: String,
        value: String,
        #[serde(rename = "ttlSeconds")]
        ttl_seconds: Option<i64>,
    },
    #[serde(rename = "nosql_kv_delete")]
    NoSqlKvDelete {
        #[serde(rename = "connectionId")]
        connection_id: String,
        keys: Vec<String>,
    },
    #[serde(rename = "nosql_kv_scan")]
    NoSqlKvScan {
        #[serde(rename = "connectionId")]
        connection_id: String,
        pattern: Option<String>,
        cursor: Option<String>,
        count: Option<i32>,
    },
    #[serde(rename = "nosql_kv_ttl")]
    NoSqlKvTtl {
        #[serde(rename = "connectionId")]
        connection_id: String,
        key: String,
    },
    #[serde(rename = "nosql_kv_expire")]
    NoSqlKvExpire {
        #[serde(rename = "connectionId")]
        connection_id: String,
        key: String,
        seconds: i64,
    },
    #[serde(rename = "nosql_kv_type")]
    NoSqlKvType {
        #[serde(rename = "connectionId")]
        connection_id: String,
        key: String,
    },

    // Graph
    #[serde(rename = "nosql_graph_query")]
    NoSqlGraphQuery {
        #[serde(rename = "connectionId")]
        connection_id: String,
        query: String,
        parameters: Option<String>,
    },
    #[serde(rename = "nosql_graph_list_labels")]
    NoSqlGraphListLabels {
        #[serde(rename = "connectionId")]
        connection_id: String,
    },
    #[serde(rename = "nosql_graph_list_relationship_types")]
    NoSqlGraphListRelTypes {
        #[serde(rename = "connectionId")]
        connection_id: String,
    },
    #[serde(rename = "nosql_graph_list_property_keys")]
    NoSqlGraphListPropertyKeys {
        #[serde(rename = "connectionId")]
        connection_id: String,
    },
    #[serde(rename = "nosql_graph_create_node")]
    NoSqlGraphCreateNode {
        #[serde(rename = "connectionId")]
        connection_id: String,
        labels: Vec<String>,
        properties: Option<String>,
    },
    #[serde(rename = "nosql_graph_create_relationship")]
    NoSqlGraphCreateRel {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "startNodeId")]
        start_node_id: String,
        #[serde(rename = "endNodeId")]
        end_node_id: String,
        #[serde(rename = "relType")]
        rel_type: String,
        properties: Option<String>,
    },
    #[serde(rename = "nosql_graph_delete_node")]
    NoSqlGraphDeleteNode {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "nodeId")]
        node_id: String,
    },
    #[serde(rename = "nosql_graph_delete_relationship")]
    NoSqlGraphDeleteRel {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "relationshipId")]
        relationship_id: String,
    },
    #[serde(rename = "nosql_document_aggregate")]
    NoSqlDocumentAggregate {
        #[serde(rename = "connectionId")]
        connection_id: String,
        database: String,
        collection: String,
        pipeline: QueryParamValue,
    },
    #[serde(rename = "nosql_list_indexes")]
    NoSqlListIndexes {
        #[serde(rename = "connectionId")]
        connection_id: String,
        database: String,
        collection: String,
    },
    #[serde(rename = "nosql_graph_get_node")]
    NoSqlGraphGetNode {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "nodeId")]
        node_id: String,
    },
    #[serde(rename = "nosql_graph_update_node")]
    NoSqlGraphUpdateNode {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "nodeId")]
        node_id: String,
        properties: Option<String>,
    },
    #[serde(rename = "nosql_graph_update_relationship")]
    NoSqlGraphUpdateRel {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "relationshipId")]
        relationship_id: String,
        properties: Option<String>,
    },
    #[serde(rename = "nosql_graph_count_nodes")]
    NoSqlGraphCountNodes {
        #[serde(rename = "connectionId")]
        connection_id: String,
        label: Option<String>,
    },
    #[serde(rename = "nosql_graph_count_relationships")]
    NoSqlGraphCountRels {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "relType")]
        rel_type: Option<String>,
    },
    #[serde(rename = "nosql_kv_execute")]
    NoSqlKvExecute {
        #[serde(rename = "connectionId")]
        connection_id: String,
        command: String,
        #[serde(default)]
        args: Option<Vec<String>>,
    },
    #[serde(rename = "nosql_mongo_infer_detailed_schema")]
    NoSqlMongoInferDetailedSchema {
        #[serde(rename = "connectionId")]
        connection_id: String,
        database: String,
        collection: String,
        #[serde(default, rename = "sampleSize", alias = "sample_size")]
        sample_size: Option<i32>,
    },

    // Vector
    #[serde(rename = "nosql_vector_list_collections")]
    NoSqlVectorListCollections {
        #[serde(rename = "connectionId")]
        connection_id: String,
    },
    #[serde(rename = "nosql_vector_create_collection", rename_all = "camelCase")]
    NoSqlVectorCreateCollection {
        connection_id: String,
        collection_name: String,
        dimension: i32,
        metric_type: String,
    },
    #[serde(rename = "nosql_vector_drop_collection", rename_all = "camelCase")]
    NoSqlVectorDropCollection {
        connection_id: String,
        collection_name: String,
    },
    #[serde(rename = "nosql_vector_delete", rename_all = "camelCase")]
    NoSqlVectorDelete {
        connection_id: String,
        collection_name: String,
        ids: Vec<String>,
    },
    #[serde(rename = "nosql_vector_search")]
    NoSqlVectorSearch {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "collectionName")]
        collection_name: String,
        vector: Vec<f64>,
        limit: Option<i32>,
        #[serde(default)]
        filter: Option<String>,
    },
    #[serde(rename = "nosql_vector_insert")]
    NoSqlVectorInsert {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "collectionName")]
        collection_name: String,
        vectors: String,
    },
    #[serde(rename = "nosql_vector_upsert")]
    NoSqlVectorUpsert {
        #[serde(rename = "connectionId")]
        connection_id: String,
        #[serde(rename = "collectionName")]
        collection_name: String,
        vectors: String,
    },
    #[serde(rename = "nosql_wide_column_query")]
    NoSqlWideColumnQuery {
        #[serde(rename = "connectionId")]
        connection_id: String,
        query: String,
    },
}

/// Response types to Emacs
#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum Response {
    #[serde(rename = "success")]
    Success {
        id: Option<u64>,
        data: serde_json::Value,
    },
    #[serde(rename = "error")]
    Error {
        id: Option<u64>,
        code: String,
        message: String,
    },
    #[serde(rename = "pong")]
    Pong { id: Option<u64> },
}

struct ConnectionState {
    #[allow(dead_code)]
    info: ThriftConnectionInfo,
    cursor_id: Option<String>,
}

struct AppState {
    config_store: Option<ConfigStore>,
    connections: HashMap<String, ConnectionState>,
    completion_cache: HashMap<String, CompletionData>,
    bridge: Option<Arc<ThriftBridgeManager>>,
    connection_locks: HashMap<String, Arc<Mutex<()>>>,
    connection_lifecycle_locks: HashMap<String, Arc<Mutex<()>>>,
    connection_gen: HashMap<String, u64>,
    connection_cancel_gen: HashMap<String, u64>,
    connection_cancel_barrier: HashMap<String, Arc<tokio::sync::RwLock<()>>>,
    active_request_id: HashMap<String, u64>,
    cancelled_request_ids: std::collections::HashSet<u64>,
    chunk_states: HashMap<u64, ChunkState>,
    chunk_notifiers: HashMap<u64, Arc<Notify>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct CompletionData {
    tables: Vec<String>,
    columns: HashMap<String, Vec<String>>,
    keywords: Vec<String>,
    types: Vec<String>,
}

impl AppState {
    fn new() -> Self {
        Self {
            config_store: None,
            connections: HashMap::new(),
            completion_cache: HashMap::new(),
            bridge: None,
            connection_locks: HashMap::new(),
            connection_lifecycle_locks: HashMap::new(),
            connection_gen: HashMap::new(),
            connection_cancel_gen: HashMap::new(),
            connection_cancel_barrier: HashMap::new(),
            active_request_id: HashMap::new(),
            cancelled_request_ids: std::collections::HashSet::new(),
            chunk_states: HashMap::new(),
            chunk_notifiers: HashMap::new(),
        }
    }

    fn init_config_store(&mut self, path: &str, master_key: &[u8; 32]) -> Result<()> {
        self.config_store = Some(ConfigStore::open(path, master_key)?);
        Ok(())
    }

    fn init_bridge(&mut self, jar_path: String, driver_path: String, dbeaver_plugins_path: Option<String>, plugin_path: Option<String>) {
        let mut bridge = ThriftBridgeManager::new(jar_path, driver_path);
        if let Some(plugins_path) = dbeaver_plugins_path {
            bridge = bridge.with_dbeaver_plugins(plugins_path);
        }
        if let Some(plugins_path) = plugin_path {
            bridge = bridge.with_plugin_path(plugins_path);
        }
        self.bridge = Some(Arc::new(bridge));
    }
}

#[derive(Clone)]
struct ChunkState {
    columns: Vec<serde_json::Value>,
    chunks: Vec<Vec<Vec<crate::generated::JsonString>>>,
    row_count: i32,
    has_more: bool,
    cursor_id: String,
    next_index: usize,
    total: usize,
}

pub async fn run_message_loop() -> Result<()> {
    let stdin = tokio::io::stdin();
    let stdout = tokio::io::stdout();

    let mut reader = BufReader::new(stdin);
    let writer = BufWriter::new(stdout);

    let state = Arc::new(RwLock::new(AppState::new()));

    {
        let mut state_guard = state.write().await;

        let workspace_path = resolve_workspace_path();
        if let Some(parent) = workspace_path.parent() {
            std::fs::create_dir_all(parent).ok();
        }

        let default_key = [0u8; 32];
        if let Err(e) = state_guard.init_config_store(
            workspace_path.to_str().unwrap_or(".dbear"),
            &default_key,
        ) {
            tracing::warn!("Failed to initialize config store: {}", e);
        }

        let jar_path = std::env::var("DBEAR_JDBC_JAR")
            .unwrap_or_else(|_| "dbear-jdbc/target/dbear-jdbc-0.4.0.jar".to_string());
        let driver_path = std::env::var("DBEAR_DRIVER_PATH")
            .unwrap_or_else(|_| "drivers/".to_string());
        let dbeaver_plugins_path = std::env::var("DBEAR_DBEAVER_PLUGINS").ok();
        let plugin_path = std::env::var("DBEAR_PLUGIN_PATH").ok();
        
        state_guard.init_bridge(jar_path, driver_path, dbeaver_plugins_path, plugin_path);
        tracing::info!("Bridge manager initialized");
    }

    let response_buffer_size = std::env::var("DBEAR_RESPONSE_CHANNEL_SIZE")
        .ok()
        .and_then(|value| value.parse::<usize>().ok())
        .filter(|value| *value > 0)
        .unwrap_or(64);
    let (response_tx, mut response_rx) =
        tokio::sync::mpsc::channel::<Response>(response_buffer_size);
    let metrics_enabled = std::env::var("DBEAR_IPC_METRICS")
        .map(|value| value == "1")
        .unwrap_or(false);
    let writer_handle = tokio::task::spawn_local(async move {
        let mut writer = writer;
        let mut responses_sent = 0u64;
        while let Some(response) = response_rx.recv().await {
            if let Err(e) = send_response(&mut writer, &response).await {
                tracing::error!("Failed to send response: {}", e);
                break;
            }
            if metrics_enabled {
                responses_sent += 1;
                if responses_sent % 100 == 0 {
                    tracing::info!("IPC responses sent: {}", responses_sent);
                }
            }
        }
    });

    loop {
        // Read length prefix (4 bytes, little-endian)
        let mut len_buf = [0u8; 4];
        match reader.read_exact(&mut len_buf).await {
            Ok(_) => {}
            Err(e) if e.kind() == std::io::ErrorKind::UnexpectedEof => {
                tracing::info!("Client disconnected");
                break;
            }
            Err(e) => {
                tracing::error!("Failed to read length: {}", e);
                break;
            }
        }
        let len = u32::from_le_bytes(len_buf) as usize;

        // Read msgpack data
        let mut data = vec![0u8; len];
        if let Err(e) = reader.read_exact(&mut data).await {
            tracing::error!("Failed to read data: {}", e);
            break;
        }

        // Deserialize request
        let envelope: RequestEnvelope = match rmp_serde::from_slice(&data) {
            Ok(req) => req,
            Err(e) => {
                tracing::error!("Failed to deserialize request: {}", e);
                let recovered_id = rmp_serde::from_slice::<serde_json::Value>(&data)
                    .ok()
                    .and_then(|v| {
                        v.get("request_id")
                            .or_else(|| v.get("id"))
                            .and_then(|id| id.as_u64())
                    });
                let response = Response::Error {
                    id: recovered_id,
                    code: "PARSE_ERROR".to_string(),
                    message: e.to_string(),
                };
                let _ = response_tx.send(response).await;
                continue;
            }
        };

        let request_id = envelope.request_id;
        let request = envelope.request;

        match request {
            Request::Shutdown => {
                let response = attach_response_id(
                    process_request(&state, request, request_id, response_tx.clone()).await,
                    request_id,
                );
                let _ = response_tx.send(response).await;
                break;
            }
            Request::Ack {
                target_request_id,
                chunk_index,
            } => {
                handle_ack(&state, target_request_id, chunk_index).await;
                continue;
            }
            _ => {}
        }

        let state = Arc::clone(&state);
        let response_tx = response_tx.clone();
        tokio::task::spawn_local(async move {
            let response = attach_response_id(
                process_request(&state, request, request_id, response_tx.clone()).await,
                request_id,
            );
            let _ = response_tx.send(response).await;
        });

    }

    drop(response_tx);
    let _ = writer_handle.await;

    Ok(())
}

fn resolve_workspace_path() -> std::path::PathBuf {
    if let Ok(path) = std::env::var("DBEAR_WORKSPACE_FILE") {
        let candidate = std::path::PathBuf::from(path);
        return ensure_dbear_extension(candidate);
    }

    let cwd = std::env::current_dir().unwrap_or_else(|_| std::path::PathBuf::from("."));
    let default_path = cwd.join(".dbear");
    if default_path.exists() {
        return default_path;
    }

    if let Some(path) = default_workspace_path() {
        return path;
    }

    if let Ok(entries) = std::fs::read_dir(&cwd) {
        for entry in entries.flatten() {
            let path = entry.path();
            if path.extension().and_then(|ext| ext.to_str()) == Some("dbear") {
                return path;
            }
        }
    }

    default_path
}

fn default_workspace_path() -> Option<std::path::PathBuf> {
    let data_dir = dirs::data_dir().map(|dir| dir.join("dbear/workspaces/default.dbear"));
    let config_dir = dirs::config_dir().map(|dir| dir.join("dbear/workspaces/default.dbear"));

    if let Some(path) = data_dir.clone() {
        if path.exists() {
            return Some(path);
        }
    }

    if let Some(path) = config_dir.clone() {
        if path.exists() {
            return Some(path);
        }
    }

    data_dir.or(config_dir)
}

fn is_valid_f32_coord(x: f64) -> bool {
    x.is_finite() && x.abs() <= f32::MAX as f64 && (x == 0.0 || (x as f32) != 0.0)
}

/// Normalize a valid JSON decimal/scientific number token into `(negative, significant_digits, exp10)`
/// so we can detect whether parsing to IEEE 754 `f64` loses decimal precision (e.g., `9007199254740993.0`).
fn canonical_decimal_parts(token: &str) -> (bool, String, i64) {
    let s = token.trim();
    let (neg, rest) = if let Some(r) = s.strip_prefix('-') {
        (true, r)
    } else if let Some(r) = s.strip_prefix('+') {
        (false, r)
    } else {
        (false, s)
    };
    let (mant_part, exp_part) = match rest.find(['e', 'E']) {
        Some(idx) => (&rest[..idx], Some(&rest[idx + 1..])),
        None => (rest, None),
    };
    let mut exp: i64 = exp_part
        .and_then(|e| e.parse::<i64>().ok())
        .unwrap_or(0);
    let (int_part, frac_part) = match mant_part.find('.') {
        Some(idx) => (&mant_part[..idx], &mant_part[idx + 1..]),
        None => (mant_part, ""),
    };
    exp = exp.saturating_sub(frac_part.len() as i64);
    let mut digits = String::with_capacity(int_part.len() + frac_part.len());
    digits.push_str(int_part);
    digits.push_str(frac_part);
    let trimmed_lead = digits.trim_start_matches('0');
    if trimmed_lead.is_empty() {
        return (false, "0".to_string(), 0);
    }
    let trailing_zeros = trimmed_lead.len() - trimmed_lead.trim_end_matches('0').len();
    let sig = trimmed_lead[..trimmed_lead.len() - trailing_zeros].to_string();
    exp = exp.saturating_add(trailing_zeros as i64);
    (neg, sig, exp)
}

/// Pre-scan raw JSON text BEFORE `serde_json` parses numbers into `f64`, rejecting
/// any integer token inside `"metadata"` that falls outside signed 64-bit (`i64`),
/// any `"id"` integer token outside `i64`/`u64`, and any metadata float token that
/// loses precision in `f64`.
fn validate_vector_json_integers(raw: &str) -> Result<(), String> {
    let bytes = raw.as_bytes();
    let len = bytes.len();
    let mut i = 0usize;
    // Stack of (container_is_object, in_metadata_scope, in_vector_scope, seen_object_keys)
    let mut stack: Vec<(bool, bool, bool, std::collections::HashSet<String>)> = Vec::new();
    let mut last_key: Option<String> = None;
    let mut expect_value = false;

    while i < len {
        let b = bytes[i];
        match b {
            b' ' | b'\t' | b'\r' | b'\n' => i += 1,
            b'"' => {
                let start = i + 1;
                i += 1;
                let mut has_escape = false;
                while i < len {
                    if bytes[i] == b'\\' {
                        has_escape = true;
                        i = (i + 2).min(len);
                    } else if bytes[i] == b'"' {
                        break;
                    } else {
                        i += 1;
                    }
                }
                let raw_str = if i <= len { &raw[start..i] } else { "" };
                if i >= len {
                    return Err("Unterminated JSON string".to_string());
                }
                i += 1;
                // Check if this string is an object key (followed by ':')
                let mut k = i;
                while k < len && matches!(bytes[k], b' ' | b'\t' | b'\r' | b'\n') {
                    k += 1;
                }
                if k < len && bytes[k] == b':' {
                    let key = if has_escape {
                        serde_json::from_str::<String>(&format!("\"{}\"", raw_str))
                            .unwrap_or_else(|_| raw_str.to_string())
                    } else {
                        raw_str.to_string()
                    };
                    if let Some((is_obj, _, _, seen_keys)) = stack.last_mut() {
                        if *is_obj && !seen_keys.insert(key.clone()) {
                            return Err(format!("Duplicate JSON object key '{}'", key));
                        }
                    }
                    last_key = Some(key);
                } else {
                    expect_value = false;
                }
            }
            b':' => {
                expect_value = true;
                i += 1;
            }
            b'{' | b'[' => {
                let (parent_meta, parent_vec) = stack
                    .last()
                    .map(|(_, m, v, _)| (*m, *v))
                    .unwrap_or((false, false));
                let enter_meta = parent_meta
                    || (expect_value && last_key.as_deref() == Some("metadata"));
                let enter_vec = !enter_meta
                    && (parent_vec
                        || (b == b'[' && expect_value && last_key.as_deref() == Some("vector")));
                stack.push((b == b'{', enter_meta, enter_vec, std::collections::HashSet::new()));
                last_key = None;
                expect_value = false;
                i += 1;
            }
            b'}' | b']' => {
                stack.pop();
                last_key = None;
                expect_value = false;
                i += 1;
            }
            b',' => {
                if stack.last().map(|(is_obj, _, _, _)| *is_obj).unwrap_or(false) {
                    last_key = None;
                    expect_value = false;
                }
                i += 1;
            }
            b'-' | b'0'..=b'9' => {
                let start = i;
                i += 1;
                while i < len
                    && (bytes[i].is_ascii_digit()
                        || matches!(bytes[i], b'.' | b'e' | b'E' | b'+' | b'-'))
                {
                    i += 1;
                }
                let token = &raw[start..i];
                let is_int_token = !token.contains('.') && !token.contains('e') && !token.contains('E');
                let (in_meta, in_vec) = stack
                    .last()
                    .map(|(_, m, v, _)| (*m, *v))
                    .unwrap_or((false, false));
                if in_vec {
                    let parsed = token.parse::<f64>().map_err(|_| {
                        format!("Invalid vector coordinate token {}", token)
                    })?;
                    let orig_nonzero = canonical_decimal_parts(token).1 != "0";
                    if !is_valid_f32_coord(parsed) || (orig_nonzero && parsed == 0.0) {
                        return Err(format!(
                            "Vector coordinate {} overflows or underflows 32-bit float range",
                            token
                        ));
                    }
                } else if is_int_token {
                    if in_meta {
                        if token.parse::<i64>().is_err() {
                            return Err(format!(
                                "Metadata integer {} exceeds signed 64-bit range; pass large IDs as strings",
                                token
                            ));
                        }
                    } else if expect_value && last_key.as_deref() == Some("id") {
                        if token.parse::<i64>().is_err() && token.parse::<u64>().is_err() {
                            return Err(format!(
                                "Vector id {} exceeds 64-bit integer range; pass large IDs as strings",
                                token
                            ));
                        }
                    }
                } else if in_meta {
                    let parsed = token.parse::<f64>().map_err(|_| {
                        format!("Invalid metadata numeric token {}", token)
                    })?;
                    if !parsed.is_finite() {
                        return Err(format!(
                            "Metadata number {} overflows 64-bit float range; pass as string",
                            token
                        ));
                    }
                    let orig_parts = canonical_decimal_parts(token);
                    let rt_str = format!("{:e}", parsed);
                    let rt_parts = canonical_decimal_parts(&rt_str);
                    if orig_parts != rt_parts {
                        return Err(format!(
                            "Metadata number {} loses precision in 64-bit float (rounds to {}); pass exact values as strings",
                            token, parsed
                        ));
                    }
                }
                expect_value = false;
            }
            _ => {
                // Only valid JSON literals (true, false, null) are allowed; reject anything else
                // immediately so malformed input like `[?]` can never loop forever.
                let rest = &raw[i..];
                if rest.starts_with("true") {
                    i += 4;
                } else if rest.starts_with("false") {
                    i += 5;
                } else if rest.starts_with("null") {
                    i += 4;
                } else {
                    return Err(format!("Invalid JSON token at byte offset {}", i));
                }
                expect_value = false;
            }
        }
    }
    Ok(())
}

/// Preserves raw MessagePack parameter types (including non-finite floats like NaN/±Inf
/// at any nesting depth) so `serde_json::Value` never silently converts non-finite floats
/// into SQL NULL or JSON null.
#[derive(Debug, Clone)]
pub enum QueryParamValue {
    Null,
    Bool(bool),
    Int(i64),
    UInt(u64),
    Float(f64),
    String(String),
    Array(Vec<QueryParamValue>),
    Map(Vec<(String, QueryParamValue)>),
}

impl QueryParamValue {
    /// Recursively convert into `serde_json::Value`, rejecting any non-finite float
    /// (NaN / ±Infinity) instead of silently turning it into JSON `null`.
    pub fn to_json_value(&self, param_index: usize) -> std::result::Result<serde_json::Value, String> {
        match self {
            QueryParamValue::Null => Ok(serde_json::Value::Null),
            QueryParamValue::Bool(b) => Ok(serde_json::Value::Bool(*b)),
            QueryParamValue::Int(i) => Ok(serde_json::Value::Number((*i).into())),
            QueryParamValue::UInt(u) => Ok(serde_json::Value::Number((*u).into())),
            QueryParamValue::Float(f) => serde_json::Number::from_f64(*f)
                .map(serde_json::Value::Number)
                .ok_or_else(|| format!("Parameter #{} contains non-finite number ({})", param_index, f)),
            QueryParamValue::String(s) => Ok(serde_json::Value::String(s.clone())),
            QueryParamValue::Array(items) => {
                let mut out = Vec::with_capacity(items.len());
                for item in items {
                    out.push(item.to_json_value(param_index)?);
                }
                Ok(serde_json::Value::Array(out))
            }
            QueryParamValue::Map(entries) => {
                let mut map = serde_json::Map::with_capacity(entries.len());
                for (k, v) in entries {
                    map.insert(k.clone(), v.to_json_value(param_index)?);
                }
                Ok(serde_json::Value::Object(map))
            }
        }
    }

    /// Serialize to a JSON string while preserving exact map key insertion order
    /// (critical for MongoDB compound `$sort` stages like `{"z": 1, "a": 1}`).
    pub fn to_ordered_json_string(&self) -> std::result::Result<String, String> {
        match self {
            QueryParamValue::Null => Ok("null".to_string()),
            QueryParamValue::Bool(b) => Ok(if *b { "true" } else { "false" }.to_string()),
            QueryParamValue::Int(i) => Ok(i.to_string()),
            QueryParamValue::UInt(u) => Ok(u.to_string()),
            QueryParamValue::Float(f) => {
                if f.is_finite() {
                    serde_json::to_string(f).map_err(|e| e.to_string())
                } else {
                    Err(format!("Non-finite float ({}) is not valid JSON", f))
                }
            }
            QueryParamValue::String(s) => serde_json::to_string(s).map_err(|e| e.to_string()),
            QueryParamValue::Array(items) => {
                let mut out = String::from("[");
                for (idx, item) in items.iter().enumerate() {
                    if idx > 0 {
                        out.push(',');
                    }
                    out.push_str(&item.to_ordered_json_string()?);
                }
                out.push(']');
                Ok(out)
            }
            QueryParamValue::Map(entries) => {
                let mut out = String::from("{");
                for (idx, (k, v)) in entries.iter().enumerate() {
                    if idx > 0 {
                        out.push(',');
                    }
                    out.push_str(&serde_json::to_string(k).map_err(|e| e.to_string())?);
                    out.push(':');
                    out.push_str(&v.to_ordered_json_string()?);
                }
                out.push('}');
                Ok(out)
            }
        }
    }
}

impl Serialize for QueryParamValue {
    fn serialize<S>(&self, serializer: S) -> std::result::Result<S::Ok, S::Error>
    where
        S: serde::Serializer,
    {
        use serde::ser::{SerializeMap, SerializeSeq};
        match self {
            QueryParamValue::Null => serializer.serialize_unit(),
            QueryParamValue::Bool(v) => serializer.serialize_bool(*v),
            QueryParamValue::Int(v) => serializer.serialize_i64(*v),
            QueryParamValue::UInt(v) => serializer.serialize_u64(*v),
            QueryParamValue::Float(v) => serializer.serialize_f64(*v),
            QueryParamValue::String(v) => serializer.serialize_str(v),
            QueryParamValue::Array(items) => {
                let mut seq = serializer.serialize_seq(Some(items.len()))?;
                for item in items {
                    seq.serialize_element(item)?;
                }
                seq.end()
            }
            QueryParamValue::Map(entries) => {
                let mut map = serializer.serialize_map(Some(entries.len()))?;
                for (k, v) in entries {
                    map.serialize_entry(k, v)?;
                }
                map.end()
            }
        }
    }
}

impl<'de> Deserialize<'de> for QueryParamValue {
    fn deserialize<D>(deserializer: D) -> std::result::Result<Self, D::Error>
    where
        D: serde::Deserializer<'de>,
    {
        struct Visitor;
        impl<'de> serde::de::Visitor<'de> for Visitor {
            type Value = QueryParamValue;

            fn expecting(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
                f.write_str("a SQL query parameter value")
            }
            fn visit_unit<E>(self) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::Null)
            }
            fn visit_none<E>(self) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::Null)
            }
            fn visit_bool<E>(self, v: bool) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::Bool(v))
            }
            fn visit_i64<E>(self, v: i64) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::Int(v))
            }
            fn visit_u64<E>(self, v: u64) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::UInt(v))
            }
            fn visit_f32<E>(self, v: f32) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::Float(v as f64))
            }
            fn visit_f64<E>(self, v: f64) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::Float(v))
            }
            fn visit_str<E>(self, v: &str) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::String(v.to_string()))
            }
            fn visit_string<E>(self, v: String) -> std::result::Result<Self::Value, E> {
                Ok(QueryParamValue::String(v))
            }
            fn visit_seq<A>(self, mut seq: A) -> std::result::Result<Self::Value, A::Error>
            where
                A: serde::de::SeqAccess<'de>,
            {
                let mut items = Vec::new();
                while let Some(elem) = seq.next_element::<QueryParamValue>()? {
                    items.push(elem);
                }
                Ok(QueryParamValue::Array(items))
            }
            fn visit_map<A>(self, mut map: A) -> std::result::Result<Self::Value, A::Error>
            where
                A: serde::de::MapAccess<'de>,
            {
                let mut entries = Vec::new();
                while let Some((k, v)) = map.next_entry::<String, QueryParamValue>()? {
                    entries.push((k, v));
                }
                Ok(QueryParamValue::Map(entries))
            }
        }
        deserializer.deserialize_any(Visitor)
    }
}

fn default_cancel_queued() -> bool {
    true
}

fn validate_kv_collection(command: &str, args: &[String]) -> std::result::Result<(), &'static str> {
    match (command, args) {
        ("HSET", [_, _, _]) | ("HGETALL" | "SMEMBERS", [_]) => Ok(()),
        ("LPUSH" | "SADD", [_, _, ..]) => Ok(()),
        ("LRANGE", [_, start, stop]) => {
            if start.parse::<i64>().is_ok() && stop.parse::<i64>().is_ok() {
                Ok(())
            } else {
                Err("LRANGE requires signed 64-bit start and stop indexes")
            }
        }
        _ => Err("Unsupported collection command or incorrect number of arguments"),
    }
}

fn tokenize_kv_command(input: &str) -> std::result::Result<Vec<String>, String> {
    let mut tokens = Vec::new();
    let mut current = String::new();
    let mut in_token = false;
    let mut quote: Option<char> = None;
    let mut chars = input.chars().peekable();
    while let Some(ch) = chars.next() {
        match quote {
            Some(q) => {
                if ch == '\\' && q == '"' {
                    if let Some(next) = chars.next() {
                        current.push(next);
                    } else {
                        return Err("Unterminated escape sequence in KV command".to_string());
                    }
                } else if ch == q {
                    quote = None;
                } else {
                    current.push(ch);
                }
            }
            None => {
                if ch.is_whitespace() {
                    if in_token {
                        tokens.push(std::mem::take(&mut current));
                        in_token = false;
                    }
                } else if ch == '"' || ch == '\'' {
                    quote = Some(ch);
                    in_token = true;
                } else if ch == '\\' {
                    in_token = true;
                    if let Some(next) = chars.next() {
                        current.push(next);
                    } else {
                        return Err("Unterminated escape sequence in KV command".to_string());
                    }
                } else {
                    in_token = true;
                    current.push(ch);
                }
            }
        }
    }
    if quote.is_some() {
        return Err("Unterminated quote in KV command".to_string());
    }
    if in_token {
        tokens.push(current);
    }
    Ok(tokens)
}

fn ensure_dbear_extension(path: std::path::PathBuf) -> std::path::PathBuf {
    if path.is_dir() {
        return path.join("workspace.dbear");
    }
    if path.extension().and_then(|ext| ext.to_str()) == Some("dbear")
        || path.file_name().and_then(|name| name.to_str()) == Some(".dbear")
    {
        path
    } else {
        let mut with_ext = path.clone();
        with_ext.set_extension("dbear");
        with_ext
    }
}

async fn send_response<W: AsyncWriteExt + Unpin>(writer: &mut W, response: &Response) -> Result<()> {
    let response_bytes = rmp_serde::to_vec_named(response)?;
    let len = response_bytes.len() as u32;
    writer.write_all(&len.to_le_bytes()).await?;
    writer.write_all(&response_bytes).await?;
    writer.flush().await?;
    Ok(())
}

async fn handle_ack(state: &Arc<RwLock<AppState>>, target_request_id: u64, chunk_index: u32) {
    let notify = {
        let mut state_guard = state.write().await;
        if let Some(state) = state_guard.chunk_states.get_mut(&target_request_id) {
            let next_index = (chunk_index as usize).saturating_add(1);
            if next_index > state.next_index {
                state.next_index = next_index;
            }
        }
        state_guard.chunk_notifiers.get(&target_request_id).cloned()
    };

    if let Some(notify) = notify {
        notify.notify_one();
    }
}

async fn process_vector_lifecycle(
    state: &Arc<RwLock<AppState>>,
    request: Result<VectorLifecycleRequest>,
) -> Response {
    let request = match request {
        Ok(request) => request,
        Err(e) => {
            return Response::Error {
                id: None,
                code: "INVALID_ARGUMENT".to_string(),
                message: e.to_string(),
            };
        }
    };
    let bridge = state.read().await.bridge.clone();
    let Some(bridge) = bridge else {
        return Response::Error {
            id: None,
            code: "NO_BRIDGE".to_string(),
            message: "Java bridge not initialized".to_string(),
        };
    };
    match bridge.nosql_vector_lifecycle(request).await {
        Ok(()) => Response::Success {
            id: None,
            data: serde_json::json!({ "success": true }),
        },
        Err(e) => Response::Error {
            id: None,
            code: "NOSQL_VECTOR_LIFECYCLE_ERROR".to_string(),
            message: e.to_string(),
        },
    }
}

async fn process_request(
    state: &Arc<RwLock<AppState>>,
    request: Request,
    request_id: Option<u64>,
    response_tx: tokio::sync::mpsc::Sender<Response>,
) -> Response {
    match request {
        Request::Ping => Response::Pong { id: None },

        Request::Shutdown => Response::Success {
            id: None,
            data: serde_json::json!({ "shutdown": true }),
        },

        Request::Ack {
            target_request_id,
            chunk_index,
        } => {
            handle_ack(state, target_request_id, chunk_index).await;
            Response::Success {
                id: None,
                data: serde_json::json!({}),
            }
        }

        Request::Connect {
            id,
            name,
            driver,
            host,
            port,
            database,
            user,
            password,
            save_connection,
            save_password,
            properties,
        } => {
            let conn_id = id.unwrap_or_else(|| {
                format!(
                    "conn-{}-{}",
                    chrono::Utc::now().timestamp(),
                    rand::random::<u16>()
                )
            });

            let has_ssh = properties.as_ref()
                .map(|p| p.get("ssh.enabled").map(|v| v == "true").unwrap_or(false))
                .unwrap_or(false);
            
            tracing::info!(
                "Connect request: {} -> {} ({}){}",
                conn_id, driver, database,
                if has_ssh { " [SSH tunnel]" } else { "" }
            );

            let properties_clone = properties.clone();

            // Load saved password if not provided and connection ID exists in store
            let effective_password = if password.is_none() {
                let state_guard = state.read().await;
                if let Some(ref store) = state_guard.config_store {
                    match store.load_connection_with_password(&conn_id) {
                        Ok((_config, saved_pwd)) => {
                            if saved_pwd.is_some() {
                                tracing::info!("Using saved password for connection {}", conn_id);
                            }
                            saved_pwd
                        }
                        Err(e) => {
                            tracing::warn!("Failed to load saved password: {}", e);
                            None
                        }
                    }
                } else {
                    None
                }
            } else {
                password.clone()
            };

            let should_save = save_password.unwrap_or(false) || save_connection.unwrap_or(false);

            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            let props: std::collections::BTreeMap<String, String> = properties
                .unwrap_or_default()
                .into_iter()
                .collect();

            if let Some(bridge) = bridge {
                let url = match resolve_jdbc_url(&bridge, &driver, host.as_deref(), port, &database, &props).await {
                    Ok(u) => u,
                    Err(msg) => {
                        return Response::Error {
                            id: None,
                            code: "INVALID_JDBC_URL".to_string(),
                            message: msg,
                        };
                    }
                };
                let lifecycle_lock = {
                    let mut state_guard = state.write().await;
                    state_guard
                        .connection_lifecycle_locks
                        .entry(conn_id.clone())
                        .or_insert_with(|| Arc::new(Mutex::new(())))
                        .clone()
                };
                let _lifecycle_guard = lifecycle_lock.lock().await;

                match bridge.connect_with_url(
                    &conn_id,
                    &driver,
                    &url,
                    user.as_deref(),
                    effective_password.as_deref(),
                    props,
                ).await {
                    Ok(info) => {
                        let mut state_guard = state.write().await;
                        // Persist connection config ONLY after JDBC connection succeeds
                        let mut saved_ok = false;
                        let mut save_error: Option<String> = None;
                        if should_save {
                            if let Some(ref store) = state_guard.config_store {
                                let config = ConnectionConfig {
                                    id: conn_id.clone(),
                                    name: name.clone().unwrap_or_else(|| format!("{}@{}", database, host.as_deref().unwrap_or("localhost"))),
                                    driver: driver.clone(),
                                    host: host.clone(),
                                    port,
                                    database: database.clone(),
                                    user: user.clone(),
                                    properties: properties_clone,
                                };
                                let pwd_to_save = if save_password.unwrap_or(false) {
                                    effective_password.as_deref()
                                } else {
                                    None
                                };
                                match store.save_connection(&config, pwd_to_save) {
                                    Ok(()) => saved_ok = true,
                                    Err(e) => {
                                        tracing::warn!("Failed to save connection: {}", e);
                                        save_error = Some(e.to_string());
                                    }
                                }
                            } else {
                                tracing::warn!("Configuration store unavailable; cannot save connection");
                                save_error = Some("Configuration store is not available".to_string());
                            }
                        }
                        let gen = state_guard
                            .connection_gen
                            .entry(conn_id.clone())
                            .or_insert(0);
                        *gen = gen.wrapping_add(1);
                        state_guard.connections.insert(
                            conn_id.clone(),
                            ConnectionState {
                                info: info.clone(),
                                cursor_id: None,
                            },
                        );
                        state_guard
                            .connection_locks
                            .insert(conn_id.clone(), Arc::new(Mutex::new(())));

                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "connection_id": info.connection_id,
                                "status": "connected",
                                "driver": info.driver,
                                "database": info.database,
                                "database_product_name": info.database_product_name,
                                "database_product_version": info.database_product_version,
                                "saved": saved_ok,
                                "save_error": save_error,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "CONNECT_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::Disconnect { connection_id } => {
            tracing::info!("Disconnect request: {}", connection_id);

            let lifecycle_lock = {
                let mut state_guard = state.write().await;
                state_guard
                    .connection_lifecycle_locks
                    .entry(connection_id.clone())
                    .or_insert_with(|| Arc::new(Mutex::new(())))
                    .clone()
            };
            let _lifecycle_guard = lifecycle_lock.lock().await;

            let (bridge, lock, expected_gen) = {
                let state_guard = state.read().await;
                let lock = state_guard.connection_locks.get(&connection_id).cloned();
                let gen = state_guard
                    .connection_gen
                    .get(&connection_id)
                    .copied()
                    .unwrap_or(0);
                (state_guard.bridge.clone(), lock, gen)
            };

            let _guard = match lock {
                Some(ref l) => Some(l.lock().await),
                None => None,
            };

            if let Some(bridge) = bridge {
                match bridge.disconnect(&connection_id).await {
                    Ok(_) => {
                        let mut state_guard = state.write().await;
                        let current_gen = state_guard
                            .connection_gen
                            .get(&connection_id)
                            .copied()
                            .unwrap_or(0);
                        if current_gen == expected_gen {
                            state_guard.connections.remove(&connection_id);
                            state_guard.completion_cache.remove(&connection_id);
                            state_guard.connection_locks.remove(&connection_id);
                        }

                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "status": "disconnected",
                                "connection_id": connection_id,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "DISCONNECT_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                let mut state_guard = state.write().await;
                state_guard.connections.remove(&connection_id);
                state_guard.connection_locks.remove(&connection_id);
                Response::Success {
                    id: None,
                    data: serde_json::json!({
                        "status": "disconnected",
                        "connection_id": connection_id,
                    }),
                }
            }
        }

        Request::TestConnection {
            driver,
            host,
            port,
            database,
            user,
            password,
            properties,
        } => {
            let has_ssh = properties.as_ref()
                .map(|p| p.get("ssh.enabled").map(|v| v == "true").unwrap_or(false))
                .unwrap_or(false);
            tracing::info!(
                "Test connection: {} -> {}{}",
                driver, database,
                if has_ssh { " [SSH tunnel]" } else { "" }
            );

            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                let test_conn_id = format!(
                    "test-{}-{}",
                    chrono::Utc::now().timestamp_millis(),
                    rand::random::<u16>()
                );
                let props: std::collections::BTreeMap<String, String> = properties
                    .unwrap_or_default()
                    .into_iter()
                    .collect();
                let url = match resolve_jdbc_url(&bridge, &driver, host.as_deref(), port, &database, &props).await {
                    Ok(u) => u,
                    Err(msg) => {
                        return Response::Error {
                            id: None,
                            code: "INVALID_JDBC_URL".to_string(),
                            message: msg,
                        };
                    }
                };

                match bridge
                    .connect_with_url(
                        &test_conn_id,
                        &driver,
                        &url,
                        user.as_deref(),
                        password.as_deref(),
                        props,
                    )
                    .await
                {
                    Ok(info) => {
                        let _ = bridge.disconnect(&test_conn_id).await;
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "status": "ok",
                                "message": "Connection successful",
                                "database_product_name": info.database_product_name,
                                "database_product_version": info.database_product_version,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "TEST_CONNECTION_FAILED".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not running".to_string(),
                }
            }
        }

        Request::ListSavedConnections => {
            let state_guard = state.read().await;
            let connections = match state_guard.config_store {
                Some(ref store) => match store.list_connections_detailed() {
                    Ok(conns) => conns,
                    Err(e) => {
                        return Response::Error {
                            id: None,
                            code: "CONFIG_STORE_ERROR".to_string(),
                            message: format!("Failed to list saved connections: {}", e),
                        };
                    }
                },
                None => {
                    return Response::Error {
                        id: None,
                        code: "CONFIG_STORE_UNAVAILABLE".to_string(),
                        message: "Configuration store is not available".to_string(),
                    };
                }
            };

            Response::Success {
                id: None,
                data: serde_json::json!({
                    "connections": connections.iter().map(|config| {
                        serde_json::json!({
                            "id": config.id,
                            "name": config.name,
                            "driver": config.driver,
                            "host": config.host,
                            "port": config.port,
                            "database": config.database,
                            "user": config.user,
                            "properties": config.properties,
                        })
                    }).collect::<Vec<_>>(),
                }),
            }
        }

        Request::GetSavedConnection { id } => {
            let state_guard = state.read().await;
            if let Some(ref store) = state_guard.config_store {
                match store.load_connection_with_password(&id) {
                    Ok((Some(config), saved_pwd)) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "id": config.id,
                            "name": config.name,
                            "driver": config.driver,
                            "host": config.host,
                            "port": config.port,
                            "database": config.database,
                            "user": config.user,
                            "properties": config.properties,
                            "has_password": saved_pwd.is_some(),
                        }),
                    },
                    Ok((None, _)) => Response::Error {
                        id: None,
                        code: "NOT_FOUND".to_string(),
                        message: format!("Connection {} not found", id),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "LOAD_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_CONFIG_STORE".to_string(),
                    message: "Config store not initialized".to_string(),
                }
            }
        }

        Request::DeleteSavedConnection { id } => {
            let state_guard = state.read().await;
            if let Some(ref store) = state_guard.config_store {
                match store.delete_connection(&id) {
                    Ok(true) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "deleted": id }),
                    },
                    Ok(false) => Response::Error {
                        id: None,
                        code: "NOT_FOUND".to_string(),
                        message: format!("Connection {} not found", id),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "DELETE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_CONFIG_STORE".to_string(),
                    message: "Config store not initialized".to_string(),
                }
            }
        }

        Request::SaveConnection {
            driver,
            name,
            host,
            port,
            database,
            user,
            password,
            save_password,
            properties,
        } => {
            if let Some(p) = port {
                if p == 0 {
                    return Response::Error {
                        id: None,
                        code: "INVALID_PORT".to_string(),
                        message: format!("Port must be between 1 and 65535, got {}", p),
                    };
                }
            }

            let conn_id = format!(
                "conn-{}-{}",
                chrono::Utc::now().timestamp(),
                rand::random::<u16>()
            );
            let display_name = name.unwrap_or_else(|| {
                format!("{}@{}", database, host.as_deref().unwrap_or("localhost"))
            });

            tracing::info!("Save connection (no connect): {} -> {}", conn_id, display_name);

            let state_guard = state.read().await;
            if let Some(ref store) = state_guard.config_store {
                let config = ConnectionConfig {
                    id: conn_id.clone(),
                    name: display_name,
                    driver,
                    host,
                    port,
                    database,
                    user,
                    properties,
                };
                let pwd_to_save = if save_password.unwrap_or(false) {
                    password.as_deref()
                } else {
                    None
                };
                match store.save_connection(&config, pwd_to_save) {
                    Ok(()) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "id": conn_id }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "SAVE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_CONFIG_STORE".to_string(),
                    message: "Config store not initialized".to_string(),
                }
            }
        }

        Request::UpdateSavedConnection {
            id,
            driver,
            name,
            host,
            port,
            database,
            user,
            password,
            save_password,
            properties,
        } => {
            tracing::info!("Update saved connection: {}", id);

            let validated_port = match port {
                Some(p) if (1..=65535).contains(&p) => Some(Some(p as u16)),
                Some(p) => {
                    return Response::Error {
                        id: None,
                        code: "INVALID_PORT".to_string(),
                        message: format!("Port must be between 1 and 65535, got {}", p),
                    };
                }
                None => None,
            };

            let state_guard = state.read().await;
            if let Some(ref store) = state_guard.config_store {
                match store.update_connection(
                    &id,
                    driver.as_deref(),
                    name.as_deref(),
                    host.as_deref().map(Some),
                    validated_port,
                    database.as_deref(),
                    user.as_deref().map(Some),
                    password.as_deref().map(Some),
                    save_password,
                    properties.as_ref().map(Some),
                ) {
                    Ok(()) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "updated": true }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "UPDATE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_CONFIG_STORE".to_string(),
                    message: "Config store not initialized".to_string(),
                }
            }
        }

        Request::ConnectionPing { connection_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge
                    .get_metadata(&connection_id, "catalogs", None, None)
                    .await
                {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "status": "alive",
                            "connection_id": connection_id,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "CONNECTION_LOST".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not running".to_string(),
                }
            }
        }

        Request::Query {
            connection_id,
            sql,
            params,
            fetch_size,
            timeout_ms,
        } => {
            tracing::info!("Query request: {} -> {}", connection_id, sql);

            let (bridge, lock) = {
                let state_guard = state.read().await;
                if !state_guard.connections.contains_key(&connection_id) {
                    return Response::Error {
                        id: None,
                        code: "NOT_CONNECTED".to_string(),
                        message: format!("Connection {} not found", connection_id),
                    };
                }
                let lock = state_guard.connection_locks.get(&connection_id).cloned();
                (state_guard.bridge.clone(), lock)
            };

            let lock = match lock {
                Some(lock) => lock,
                None => {
                    let mut state_guard = state.write().await;
                    state_guard
                        .connection_locks
                        .entry(connection_id.clone())
                        .or_insert_with(|| Arc::new(Mutex::new(())))
                        .clone()
                }
            };

            let validated_fetch_size = match fetch_size {
                None => 1000i32,
                Some(0) => {
                    return Response::Error {
                        id: None,
                        code: "INVALID_ARGUMENT".to_string(),
                        message: "fetch_size must be between 1 and 2147483647".to_string(),
                    };
                }
                Some(n) if n > i32::MAX as u32 => {
                    return Response::Error {
                        id: None,
                        code: "INVALID_ARGUMENT".to_string(),
                        message: format!(
                            "fetch_size {} exceeds maximum allowed value {}",
                            n,
                            i32::MAX
                        ),
                    };
                }
                Some(n) => n as i32,
            };

            if let Some(bridge) = bridge {
                let timeout_value = timeout_ms.or_else(|| {
                    std::env::var("DBEAR_QUERY_TIMEOUT_MS")
                        .ok()
                        .and_then(|value| value.parse::<u64>().ok())
                });
                let deadline = timeout_value
                    .map(|ms| tokio::time::Instant::now() + std::time::Duration::from_millis(ms));

                let cancel_gen_snapshot = {
                    let state_guard = state.read().await;
                    *state_guard.connection_cancel_gen.get(&connection_id).unwrap_or(&0)
                };

                let _guard = if let Some(dl) = deadline {
                    match tokio::time::timeout_at(dl, lock.lock()).await {
                        Ok(g) => g,
                        Err(_) => {
                            return Response::Error {
                                id: None,
                                code: "QUERY_TIMEOUT".to_string(),
                                message: format!(
                                    "Query timed out after {}ms while waiting for connection lock",
                                    timeout_value.unwrap_or(0)
                                ),
                            };
                        }
                    }
                } else {
                    lock.lock().await
                };

                // Drain any in-flight per-request CancelQuery for the previous query on this
                // connection BEFORE marking this query active or dispatching to Java.
                let cancel_barrier = {
                    let mut state_guard = state.write().await;
                    state_guard
                        .connection_cancel_barrier
                        .entry(connection_id.clone())
                        .or_insert_with(|| Arc::new(tokio::sync::RwLock::new(())))
                        .clone()
                };
                let _ = cancel_barrier.write().await;

                {
                    let mut state_guard = state.write().await;
                    let still_connected = state_guard.connections.contains_key(&connection_id);
                    let same_lock = state_guard
                        .connection_locks
                        .get(&connection_id)
                        .map(|l| std::sync::Arc::ptr_eq(l, &lock))
                        .unwrap_or(false);
                    if !still_connected || !same_lock {
                        if let Some(rid) = request_id {
                            state_guard.cancelled_request_ids.remove(&rid);
                        }
                        return Response::Error {
                            id: None,
                            code: "NOT_CONNECTED".to_string(),
                            message: format!(
                                "Connection '{}' was closed while query was queued",
                                connection_id
                            ),
                        };
                    }
                    let req_cancelled = request_id
                        .map(|rid| state_guard.cancelled_request_ids.remove(&rid))
                        .unwrap_or(false);
                    let current_cancel_gen = *state_guard
                        .connection_cancel_gen
                        .get(&connection_id)
                        .unwrap_or(&0);
                    if req_cancelled || current_cancel_gen != cancel_gen_snapshot {
                        return Response::Error {
                            id: None,
                            code: "QUERY_CANCELLED".to_string(),
                            message: "Queued query was cancelled before execution".to_string(),
                        };
                    }
                    if let Some(rid) = request_id {
                        state_guard.active_request_id.insert(connection_id.clone(), rid);
                    }
                }

                let query_start = std::time::Instant::now();

                let thrift_params: Vec<crate::generated::SqlParameter> = match params
                    .unwrap_or_default()
                    .into_iter()
                    .enumerate()
                    .map(|(idx, v)| {
                        use crate::generated::{SqlParameter, SqlParameterType};
                        match v {
                            QueryParamValue::Null => {
                                Ok(SqlParameter::new(SqlParameterType::NULL, None, None, None, None, None))
                            }
                            QueryParamValue::Bool(b) => {
                                Ok(SqlParameter::new(SqlParameterType::BOOLEAN, Some(b), None, None, None, None))
                            }
                            QueryParamValue::Int(i) => {
                                if i >= i32::MIN as i64 && i <= i32::MAX as i64 {
                                    Ok(SqlParameter::new(SqlParameterType::INT, None, Some(i as i32), None, None, None))
                                } else {
                                    Ok(SqlParameter::new(SqlParameterType::LONG, None, None, Some(i), None, None))
                                }
                            }
                            QueryParamValue::UInt(u) => {
                                if u <= i32::MAX as u64 {
                                    Ok(SqlParameter::new(SqlParameterType::INT, None, Some(u as i32), None, None, None))
                                } else if u <= i64::MAX as u64 {
                                    Ok(SqlParameter::new(SqlParameterType::LONG, None, None, Some(u as i64), None, None))
                                } else {
                                    Err(format!(
                                        "Parameter #{} ({}) exceeds signed 64-bit integer range; pass as string/decimal to avoid precision loss",
                                        idx + 1,
                                        u
                                    ))
                                }
                            }
                            QueryParamValue::Float(f) => {
                                if f.is_finite() {
                                    Ok(SqlParameter::new(
                                        SqlParameterType::DOUBLE,
                                        None,
                                        None,
                                        None,
                                        Some(thrift::OrderedFloat(f)),
                                        None,
                                    ))
                                } else {
                                    Err(format!("Parameter #{} ({}) is not a finite number", idx + 1, f))
                                }
                            }
                            QueryParamValue::String(s) => {
                                Ok(SqlParameter::new(SqlParameterType::STRING, None, None, None, None, Some(s)))
                            }
                            other @ (QueryParamValue::Array(_) | QueryParamValue::Map(_)) => {
                                let json = other.to_json_value(idx + 1)?;
                                Ok(SqlParameter::new(
                                    SqlParameterType::STRING,
                                    None,
                                    None,
                                    None,
                                    None,
                                    Some(json.to_string()),
                                ))
                            }
                        }
                    })
                    .collect::<Result<Vec<_>, String>>()
                {
                    Ok(p) => p,
                    Err(msg) => {
                        return Response::Error {
                            id: None,
                            code: "INVALID_PARAMETER".to_string(),
                            message: msg,
                        };
                    }
                };

                let result = if let Some(dl) = deadline {
                    let remaining = dl.saturating_duration_since(tokio::time::Instant::now());
                    if remaining.is_zero() {
                        return Response::Error {
                            id: None,
                            code: "QUERY_TIMEOUT".to_string(),
                            message: format!("Query timed out after {}ms", timeout_value.unwrap_or(0)),
                        };
                    }
                    let rem_ms = remaining.as_millis().max(1) as i64;
                    let exec_id = request_id.map(|rid| format!("req-{}", rid));
                    let state_for_check = Arc::clone(state);
                    let conn_id_for_check = connection_id.clone();
                    let query_future = bridge.execute_query_checked_with_id(
                        &connection_id,
                        &sql,
                        thrift_params,
                        validated_fetch_size,
                        Some(rem_ms),
                        exec_id.as_deref(),
                        move || async move {
                            let state_guard = state_for_check.read().await;
                            let current_cancel_gen = *state_guard
                                .connection_cancel_gen
                                .get(&conn_id_for_check)
                                .unwrap_or(&0);
                            let req_cancelled = request_id
                                .map(|rid| state_guard.cancelled_request_ids.contains(&rid))
                                .unwrap_or(false);
                            if req_cancelled
                                || current_cancel_gen != cancel_gen_snapshot
                                || !state_guard.connections.contains_key(&conn_id_for_check)
                            {
                                return Err(anyhow::anyhow!("QUERY_CANCELLED"));
                            }
                            Ok(())
                        },
                    );
                    match tokio::time::timeout(remaining, query_future).await {
                        Ok(Err(e)) if e.to_string().contains("QUERY_CANCELLED") => {
                            let mut sg = state.write().await;
                            sg.active_request_id.remove(&connection_id);
                            if let Some(rid) = request_id {
                                sg.cancelled_request_ids.remove(&rid);
                            }
                            return Response::Error {
                                id: None,
                                code: "QUERY_CANCELLED".to_string(),
                                message: "Query was cancelled before dispatch".to_string(),
                            };
                        }
                        Ok(res) => res,
                        Err(_) => {
                            let is_no_active_query = |err: &anyhow::Error| -> bool {
                                let msg = err.to_string().to_uppercase();
                                msg.contains("NO_ACTIVE_QUERY") || msg.contains("NO ACTIVE QUERY")
                            };
                            let cancel_timeout = tokio::time::Duration::from_secs(5);
                            // query_future is dropped here so queued/unsent queries are never sent;
                            // send bounded priority cancel_query for queries already executing in JDBC.
                            let first_cancel = tokio::time::timeout(
                                cancel_timeout,
                                bridge.cancel_query_with_id(&connection_id, exec_id.as_deref()),
                            )
                            .await;
                            let need_retry = match first_cancel {
                                Ok(Ok(_)) => false,
                                Ok(Err(ref e)) if is_no_active_query(e) => {
                                    tracing::debug!(
                                        "cancel_query after timeout on {} reported NO_ACTIVE_QUERY (unsent or already finished); keeping connection",
                                        connection_id
                                    );
                                    false
                                }
                                Ok(Err(e)) => {
                                    tracing::warn!(
                                        "Priority cancel_query failed after timeout on {}: {}; retrying once",
                                        connection_id,
                                        e
                                    );
                                    true
                                }
                                Err(_) => {
                                    tracing::warn!(
                                        "Priority cancel_query timed out after timeout on {}; retrying once",
                                        connection_id
                                    );
                                    true
                                }
                            };
                            if need_retry {
                                tokio::time::sleep(tokio::time::Duration::from_millis(200)).await;
                                let retry_cancel = tokio::time::timeout(
                                    cancel_timeout,
                                    bridge.cancel_query_with_id(&connection_id, exec_id.as_deref()),
                                )
                                .await;
                                let retry_failed_reason: Option<String> = match retry_cancel {
                                    Ok(Ok(_)) => None,
                                    Ok(Err(ref e)) if is_no_active_query(e) => {
                                        tracing::debug!(
                                            "cancel_query retry on {} reported NO_ACTIVE_QUERY; keeping connection",
                                            connection_id
                                        );
                                        None
                                    }
                                    Ok(Err(e)) => Some(e.to_string()),
                                    Err(_) => Some("cancel_query timed out".to_string()),
                                };
                                if let Some(reason) = retry_failed_reason {
                                    tracing::error!(
                                        "Priority cancel_query retry failed on {}: {}; isolating and disconnecting stuck connection",
                                        connection_id,
                                        reason
                                    );
                                    // Bump cancel generation and isolate connection BEFORE disconnect
                                    // so queued waiters cannot dispatch SQL on this connection.
                                    {
                                        let mut state_guard = state.write().await;
                                        let gen = state_guard
                                            .connection_cancel_gen
                                            .entry(connection_id.clone())
                                            .or_insert(0);
                                        *gen = gen.wrapping_add(1);
                                        state_guard.connections.remove(&connection_id);
                                        state_guard.connection_locks.remove(&connection_id);
                                    }
                                    match tokio::time::timeout(
                                        cancel_timeout,
                                        bridge.disconnect(&connection_id),
                                    )
                                    .await
                                    {
                                        Ok(Ok(_)) => {
                                            return Response::Error {
                                                id: None,
                                                code: "QUERY_TIMEOUT_DISCONNECTED".to_string(),
                                                message: format!(
                                                    "Query timed out after {}ms and cancel failed ({}); connection closed to prevent overlap",
                                                    timeout_value.unwrap_or(0),
                                                    reason
                                                ),
                                            };
                                        }
                                        Ok(Err(disc_err)) => {
                                            return Response::Error {
                                                id: None,
                                                code: "QUERY_TIMEOUT_DISCONNECT_FAILED".to_string(),
                                                message: format!(
                                                    "Query timed out after {}ms, cancel failed ({}), and disconnect failed ({}); connection isolated locally",
                                                    timeout_value.unwrap_or(0),
                                                    reason,
                                                    disc_err
                                                ),
                                            };
                                        }
                                        Err(_) => {
                                            return Response::Error {
                                                id: None,
                                                code: "QUERY_TIMEOUT_DISCONNECT_FAILED".to_string(),
                                                message: format!(
                                                    "Query timed out after {}ms, cancel failed ({}), and disconnect timed out; connection isolated locally",
                                                    timeout_value.unwrap_or(0),
                                                    reason
                                                ),
                                            };
                                        }
                                    }
                                }
                            }
                            return Response::Error {
                                id: None,
                                code: "QUERY_TIMEOUT".to_string(),
                                message: format!("Query timed out after {}ms", timeout_value.unwrap_or(0)),
                            };
                        }
                    }
                } else {
                    let exec_id = request_id.map(|rid| format!("req-{}", rid));
                    let state_for_check = Arc::clone(state);
                    let conn_id_for_check = connection_id.clone();
                    match bridge
                        .execute_query_checked_with_id(
                            &connection_id,
                            &sql,
                            thrift_params,
                            validated_fetch_size,
                            None,
                            exec_id.as_deref(),
                            move || async move {
                                let state_guard = state_for_check.read().await;
                                let current_cancel_gen = *state_guard
                                    .connection_cancel_gen
                                    .get(&conn_id_for_check)
                                    .unwrap_or(&0);
                                let req_cancelled = request_id
                                    .map(|rid| state_guard.cancelled_request_ids.contains(&rid))
                                    .unwrap_or(false);
                                if req_cancelled
                                    || current_cancel_gen != cancel_gen_snapshot
                                    || !state_guard.connections.contains_key(&conn_id_for_check)
                                {
                                    return Err(anyhow::anyhow!("QUERY_CANCELLED"));
                                }
                                Ok(())
                            },
                        )
                        .await
                    {
                        Err(e) if e.to_string().contains("QUERY_CANCELLED") => {
                            let mut sg = state.write().await;
                            sg.active_request_id.remove(&connection_id);
                            if let Some(rid) = request_id {
                                sg.cancelled_request_ids.remove(&rid);
                            }
                            return Response::Error {
                                id: None,
                                code: "QUERY_CANCELLED".to_string(),
                                message: "Query was cancelled before dispatch".to_string(),
                            };
                        }
                        res => res,
                    }
                };

                {
                    let mut sg = state.write().await;
                    sg.active_request_id.remove(&connection_id);
                    if let Some(rid) = request_id {
                        sg.cancelled_request_ids.remove(&rid);
                    }
                }

                match result {
                    Ok(result) => {
                        if let Some(ref qr) = result.query_result {
                            if std::env::var("DBEAR_IPC_METRICS")
                                .map(|value| value == "1")
                                .unwrap_or(false)
                            {
                                tracing::info!(
                                    "Query metrics: connection={} rows={} ms={}",
                                    connection_id,
                                    qr.row_count,
                                    query_start.elapsed().as_millis()
                                );
                            }
                            let mut state_guard = state.write().await;
                            state_guard.active_request_id.remove(&connection_id);
                            if let Some(rid) = request_id {
                                state_guard.cancelled_request_ids.remove(&rid);
                            }
                            if let Some(conn_state) = state_guard.connections.get_mut(&connection_id) {
                                conn_state.cursor_id = if qr.has_more {
                                    Some(qr.cursor_id.clone())
                                } else {
                                    None
                                };
                            }
                            
                            let columns: Vec<_> = qr.columns.iter().map(|c| {
                                serde_json::json!({
                                    "name": c.name,
                                    "label": c.label,
                                    "type_name": c.type_name,
                                    "sql_type": c.sql_type,
                                    "nullable": c.nullable,
                                })
                            }).collect();

                            let chunk_size = std::env::var("DBEAR_MSGPACK_CHUNK_ROWS")
                                .ok()
                                .and_then(|value| value.parse::<usize>().ok())
                                .filter(|value| *value > 0)
                                .unwrap_or(1000);

                            if let Some(id) = request_id {
                                if qr.rows.len() > chunk_size {
                                    let chunks: Vec<_> = qr
                                        .rows
                                        .chunks(chunk_size)
                                        .map(|rows| rows.to_vec())
                                        .collect();
                                    let total = chunks.len();
                                    let notify = Arc::new(Notify::new());

                                    state_guard.chunk_states.insert(
                                        id,
                                        ChunkState {
                                            columns: columns.clone(),
                                            chunks,
                                            row_count: qr.row_count,
                                            has_more: qr.has_more,
                                            cursor_id: qr.cursor_id.clone(),
                                            next_index: 1,
                                            total,
                                        },
                                    );
                                    state_guard.chunk_notifiers.insert(id, notify.clone());

                                    let state = Arc::clone(state);
                                    let response_tx = response_tx.clone();
                                    tokio::task::spawn_local(async move {
                                        let mut last_sent = 0usize;
                                        loop {
                                            if last_sent + 1 >= total {
                                                break;
                                            }
                                            if tokio::time::timeout(
                                                std::time::Duration::from_secs(30),
                                                notify.notified(),
                                            )
                                            .await
                                            .is_err()
                                            {
                                                tracing::warn!("Chunk ack timed out for request {}", id);
                                                break;
                                            }

                                            let (next_index, chunk_state) = {
                                                let state_guard = state.read().await;
                                                match state_guard.chunk_states.get(&id).cloned() {
                                                    Some(entry) => (entry.next_index, Some(entry)),
                                                    None => (0, None),
                                                }
                                            };

                                            let chunk_state = match chunk_state {
                                                Some(state) => state,
                                                None => break,
                                            };

                                            if next_index <= last_sent || next_index >= total {
                                                continue;
                                            }

                                            if let Some(rows) = chunk_state.chunks.get(next_index).cloned() {
                                                let response = build_query_chunk_response(
                                                    id,
                                                    &chunk_state,
                                                    rows,
                                                    next_index,
                                                );
                                                let _ = response_tx.send(response).await;
                                                last_sent = next_index;
                                            }
                                        }

                                        let mut state_guard = state.write().await;
                                        state_guard.chunk_states.remove(&id);
                                        state_guard.chunk_notifiers.remove(&id);
                                    });

                                    let first_chunk = state_guard
                                        .chunk_states
                                        .get(&id)
                                        .and_then(|state| state.chunks.get(0).cloned())
                                        .unwrap_or_default();

                                    let (decoded_rows, binary_cells) = decode_sql_rows_with_binary(&first_chunk);
                                    return Response::Success {
                                        id: None,
                                        data: serde_json::json!({
                                            "query_result": {
                                                "columns": columns,
                                                "rows": decoded_rows,
                                                "binary_cells": binary_cells,
                                                "row_count": qr.row_count,
                                                "has_more": qr.has_more,
                                                "cursor_id": qr.cursor_id,
                                            },
                                            "chunk": {
                                                "index": 0,
                                                "total": total,
                                            }
                                        }),
                                    };
                                }
                            }

                            let (decoded_rows, binary_cells) = decode_sql_rows_with_binary(&qr.rows);
                            Response::Success {
                                id: None,
                                data: serde_json::json!({
                                    "query_result": {
                                        "columns": columns,
                                        "rows": decoded_rows,
                                        "binary_cells": binary_cells,
                                        "row_count": qr.row_count,
                                        "has_more": qr.has_more,
                                        "cursor_id": qr.cursor_id,
                                    }
                                }),
                            }
                        } else if let Some(ref ur) = result.update_result {
                            if std::env::var("DBEAR_IPC_METRICS")
                                .map(|value| value == "1")
                                .unwrap_or(false)
                            {
                                tracing::info!(
                                    "Update metrics: connection={} rows={} ms={}",
                                    connection_id,
                                    ur.affected_rows,
                                    query_start.elapsed().as_millis()
                                );
                            }
                            Response::Success {
                                id: None,
                                data: serde_json::json!({
                                    "update_result": {
                                        "affected_rows": ur.affected_rows,
                                        "generated_keys": ur.generated_keys,
                                        "execution_time_ms": query_start.elapsed().as_millis() as u64,
                                    }
                                }),
                            }
                        } else {
                            Response::Success {
                                id: None,
                                data: serde_json::json!({}),
                            }
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "QUERY_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::FetchMore {
            connection_id,
            cursor_id: requested_cursor_id,
            fetch_size,
        } => {
            let validated_fetch_size = match fetch_size {
                None => 1000i32,
                Some(0) => {
                    return Response::Error {
                        id: None,
                        code: "INVALID_ARGUMENT".to_string(),
                        message: "fetch_size must be between 1 and 2147483647".to_string(),
                    };
                }
                Some(n) if n > i32::MAX as u32 => {
                    return Response::Error {
                        id: None,
                        code: "INVALID_ARGUMENT".to_string(),
                        message: format!(
                            "fetch_size {} exceeds maximum allowed value {}",
                            n,
                            i32::MAX
                        ),
                    };
                }
                Some(n) => n as i32,
            };

            let (bridge, cursor_id, lock) = {
                let state_guard = state.read().await;
                let active_cursor = state_guard.connections.get(&connection_id)
                    .and_then(|c| c.cursor_id.clone());
                let cursor = requested_cursor_id.clone().or(active_cursor);
                let lock = state_guard.connection_locks.get(&connection_id).cloned();
                (state_guard.bridge.clone(), cursor, lock)
            };

            let cursor_id = match cursor_id {
                Some(c) => c,
                None => return Response::Error {
                    id: None,
                    code: "NO_CURSOR".to_string(),
                    message: "No active result set".to_string(),
                },
            };

            let lock = match lock {
                Some(lock) => lock,
                None => {
                    let mut state_guard = state.write().await;
                    state_guard
                        .connection_locks
                        .entry(connection_id.clone())
                        .or_insert_with(|| Arc::new(Mutex::new(())))
                        .clone()
                }
            };

            if let Some(bridge) = bridge {
                let _guard = lock.lock().await;
                match bridge.fetch_more(&connection_id, &cursor_id, validated_fetch_size).await {
                    Ok(result) => {
                        if !result.has_more {
                            let mut state_guard = state.write().await;
                            state_guard.active_request_id.remove(&connection_id);
                            if let Some(rid) = request_id {
                                state_guard.cancelled_request_ids.remove(&rid);
                            }
                            if let Some(conn_state) = state_guard.connections.get_mut(&connection_id) {
                                if conn_state.cursor_id.as_deref() == Some(cursor_id.as_str()) {
                                    conn_state.cursor_id = None;
                                }
                            }
                        }
                        
                        let (decoded_rows, binary_cells) = decode_sql_rows_with_binary(&result.rows);
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "rows": decoded_rows,
                                "binary_cells": binary_cells,
                                "row_count": result.row_count,
                                "has_more": result.has_more,
                            }),
                        }
                    }
                    Err(e) => {
                        let mut state_guard = state.write().await;
                        if let Some(conn_state) = state_guard.connections.get_mut(&connection_id) {
                            if conn_state.cursor_id.as_deref() == Some(cursor_id.as_str()) {
                                conn_state.cursor_id = None;
                            }
                        }
                        Response::Error {
                            id: None,
                            code: "FETCH_ERROR".to_string(),
                            message: e.to_string(),
                        }
                    }
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::CloseCursor {
            connection_id,
            cursor_id,
        } => {
            let (bridge, lock) = {
                let state_guard = state.read().await;
                (
                    state_guard.bridge.clone(),
                    state_guard.connection_locks.get(&connection_id).cloned(),
                )
            };
            if let Some(bridge) = bridge {
                let _guard = match lock {
                    Some(l) => Some(l.lock_owned().await),
                    None => None,
                };
                match bridge.close_cursor(&connection_id, &cursor_id).await {
                    Ok(_) => {
                        let mut state_guard = state.write().await;
                        if let Some(conn_state) = state_guard.connections.get_mut(&connection_id) {
                            if conn_state.cursor_id.as_deref() == Some(cursor_id.as_str()) {
                                conn_state.cursor_id = None;
                            }
                        }
                        Response::Success {
                            id: None,
                            data: serde_json::json!({ "closed": true }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "CLOSE_CURSOR_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::CancelQuery {
            connection_id,
            cancel_queued,
            target_request_id,
        } => {
            if let Some(tid) = target_request_id {
                // Per-request cancel with barrier synchronization:
                // 1. Mark target_request_id cancelled and obtain per-connection cancel barrier.
                let (bridge, cancel_barrier) = {
                    let mut state_guard = state.write().await;
                    state_guard.cancelled_request_ids.insert(tid);
                    let barrier = state_guard
                        .connection_cancel_barrier
                        .entry(connection_id.clone())
                        .or_insert_with(|| Arc::new(tokio::sync::RwLock::new(())))
                        .clone();
                    (state_guard.bridge.clone(), barrier)
                };
                // 2. Hold read guard across active-check and JDBC cancel so no subsequent query
                //    can start on this connection until our JDBC cancel completes.
                let _barrier_guard = cancel_barrier.read().await;
                let is_active = {
                    let state_guard = state.read().await;
                    state_guard.active_request_id.get(&connection_id) == Some(&tid)
                };
                if !is_active {
                    return Response::Success {
                        id: None,
                        data: serde_json::json!({ "cancelled": true }),
                    };
                }
                if let Some(bridge) = bridge {
                    let exec_id = format!("req-{}", tid);
                    return match bridge.cancel_query_with_id(&connection_id, Some(&exec_id)).await {
                        Ok(_) => Response::Success {
                            id: None,
                            data: serde_json::json!({ "cancelled": true }),
                        },
                        Err(e) => Response::Error {
                            id: None,
                            code: "CANCEL_ERROR".to_string(),
                            message: e.to_string(),
                        },
                    };
                } else {
                    return Response::Error {
                        id: None,
                        code: "NO_BRIDGE".to_string(),
                        message: "Java bridge not initialized".to_string(),
                    };
                }
            }

            let bridge = {
                let mut state_guard = state.write().await;
                if cancel_queued {
                    let entry = state_guard
                        .connection_cancel_gen
                        .entry(connection_id.clone())
                        .or_insert(0);
                    *entry = entry.wrapping_add(1);
                }
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.cancel_query(&connection_id).await {
                    Ok(_) => {
                        let mut state_guard = state.write().await;
                        if let Some(conn_state) = state_guard.connections.get_mut(&connection_id) {
                            conn_state.cursor_id = None;
                        }
                        
                        Response::Success {
                            id: None,
                            data: serde_json::json!({ "cancelled": true }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "CANCEL_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Success {
                    id: None,
                    data: serde_json::json!({ "cancelled": true }),
                }
            }
        }

        Request::BeginTransaction { connection_id } => {
            let (bridge, lock, is_connected) = {
                let state_guard = state.read().await;
                let lock = state_guard.connection_locks.get(&connection_id).cloned();
                let connected = state_guard.connections.contains_key(&connection_id);
                (state_guard.bridge.clone(), lock, connected)
            };
            let lock = match (is_connected, lock) {
                (true, Some(lock)) => lock,
                _ => {
                    return Response::Error {
                        id: None,
                        code: "NOT_CONNECTED".to_string(),
                        message: format!("Connection '{}' is not connected", connection_id),
                    };
                }
            };
            if let Some(bridge) = bridge {
                let _guard = lock.lock().await;
                {
                    let state_guard = state.read().await;
                    let still_connected = state_guard.connections.contains_key(&connection_id);
                    let same_lock = state_guard
                        .connection_locks
                        .get(&connection_id)
                        .map(|l| Arc::ptr_eq(l, &lock))
                        .unwrap_or(false);
                    if !still_connected || !same_lock {
                        return Response::Error {
                            id: None,
                            code: "NOT_CONNECTED".to_string(),
                            message: format!("Connection '{}' was closed", connection_id),
                        };
                    }
                }
                match bridge.begin_transaction(&connection_id).await {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "in_transaction": true }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "TRANSACTION_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::CommitTransaction { connection_id } => {
            let (bridge, lock, is_connected) = {
                let state_guard = state.read().await;
                let lock = state_guard.connection_locks.get(&connection_id).cloned();
                let connected = state_guard.connections.contains_key(&connection_id);
                (state_guard.bridge.clone(), lock, connected)
            };
            let lock = match (is_connected, lock) {
                (true, Some(lock)) => lock,
                _ => {
                    return Response::Error {
                        id: None,
                        code: "NOT_CONNECTED".to_string(),
                        message: format!("Connection '{}' is not connected", connection_id),
                    };
                }
            };
            if let Some(bridge) = bridge {
                let _guard = lock.lock().await;
                {
                    let state_guard = state.read().await;
                    let still_connected = state_guard.connections.contains_key(&connection_id);
                    let same_lock = state_guard
                        .connection_locks
                        .get(&connection_id)
                        .map(|l| Arc::ptr_eq(l, &lock))
                        .unwrap_or(false);
                    if !still_connected || !same_lock {
                        return Response::Error {
                            id: None,
                            code: "NOT_CONNECTED".to_string(),
                            message: format!("Connection '{}' was closed", connection_id),
                        };
                    }
                }
                match bridge.commit_transaction(&connection_id).await {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "committed": true, "in_transaction": false }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "TRANSACTION_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::RollbackTransaction { connection_id } => {
            let (bridge, lock, is_connected) = {
                let state_guard = state.read().await;
                let lock = state_guard.connection_locks.get(&connection_id).cloned();
                let connected = state_guard.connections.contains_key(&connection_id);
                (state_guard.bridge.clone(), lock, connected)
            };
            let lock = match (is_connected, lock) {
                (true, Some(lock)) => lock,
                _ => {
                    return Response::Error {
                        id: None,
                        code: "NOT_CONNECTED".to_string(),
                        message: format!("Connection '{}' is not connected", connection_id),
                    };
                }
            };
            if let Some(bridge) = bridge {
                let _guard = lock.lock().await;
                {
                    let state_guard = state.read().await;
                    let still_connected = state_guard.connections.contains_key(&connection_id);
                    let same_lock = state_guard
                        .connection_locks
                        .get(&connection_id)
                        .map(|l| Arc::ptr_eq(l, &lock))
                        .unwrap_or(false);
                    if !still_connected || !same_lock {
                        return Response::Error {
                            id: None,
                            code: "NOT_CONNECTED".to_string(),
                            message: format!("Connection '{}' was closed", connection_id),
                        };
                    }
                }
                match bridge.rollback_transaction(&connection_id).await {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "rolled_back": true, "in_transaction": false }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "TRANSACTION_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::Metadata {
            connection_id,
            metadata_type,
            catalog,
            schema,
            table,
        } => {
            tracing::info!(
                "Metadata request: {} -> {} (catalog: {:?}, schema: {:?}, table: {:?})",
                connection_id,
                metadata_type,
                catalog,
                schema,
                table
            );

            let (bridge, lock) = {
                let state_guard = state.read().await;
                if !state_guard.connections.contains_key(&connection_id) {
                    return Response::Error {
                        id: None,
                        code: "NOT_CONNECTED".to_string(),
                        message: format!("Connection {} not found", connection_id),
                    };
                }
                let lock = state_guard.connection_locks.get(&connection_id).cloned();
                (state_guard.bridge.clone(), lock)
            };

            let lock = match lock {
                Some(lock) => lock,
                None => {
                    let mut state_guard = state.write().await;
                    state_guard
                        .connection_locks
                        .entry(connection_id.clone())
                        .or_insert_with(|| Arc::new(Mutex::new(())))
                        .clone()
                }
            };

            if let Some(bridge) = bridge {
                let _guard = lock.lock().await;
                let encoded_schema = match catalog.as_deref().filter(|c| !c.is_empty()) {
                    Some(cat) => Some(format!("\u{0000}CAT\u{0000}{}\u{0000}{}", cat, schema.as_deref().unwrap_or(""))),
                    None => schema.clone(),
                };
                match bridge.get_metadata(
                    &connection_id,
                    &metadata_type,
                    encoded_schema.as_deref(),
                    table.as_deref(),
                ).await {
                    Ok(result) => {
                        if let Some(ref qr) = result.query_result {
                            let mut all_rows = qr.rows.clone();
                            let mut has_more = qr.has_more;
                            let cursor_id = qr.cursor_id.clone();
                            let mut fetch_err: Option<String> = None;
                            while has_more && !cursor_id.is_empty() {
                                match bridge.fetch_more(&connection_id, &cursor_id, 100000).await {
                                    Ok(more) => {
                                        all_rows.extend(more.rows);
                                        has_more = more.has_more;
                                    }
                                    Err(e) => {
                                        fetch_err = Some(e.to_string());
                                        break;
                                    }
                                }
                            }
                            if let Some(err_msg) = fetch_err {
                                Response::Error {
                                    id: None,
                                    code: "METADATA_ERROR".to_string(),
                                    message: err_msg,
                                }
                            } else {
                                let provider = SchemaProvider::new(bridge.clone());
                                let data = provider.parse_metadata_response(
                                    &metadata_type,
                                    &qr.columns,
                                    &all_rows,
                                    table.as_deref(),
                                );
                                Response::Success {
                                    id: None,
                                    data,
                                }
                            }
                        } else {
                            Response::Success {
                                id: None,
                                data: serde_json::json!({}),
                            }
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "METADATA_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::GetCompletions {
            connection_id,
            prefix,
        } => {
            // Check cache first and snapshot connection/bridge handles without holding read lock across await
            let (cached_opt, is_connected, bridge, lock) = {
                let state_guard = state.read().await;
                if let Some(cached) = state_guard.completion_cache.get(&connection_id) {
                    (Some(cached.clone()), true, None, None)
                } else {
                    let connected = state_guard.connections.contains_key(&connection_id);
                    let lock = state_guard.connection_locks.get(&connection_id).cloned();
                    (None, connected, state_guard.bridge.clone(), lock)
                }
            };

            if let Some(cached) = cached_opt {
                let filtered = filter_completions(&cached, prefix.as_deref());
                return Response::Success {
                    id: None,
                    data: serde_json::to_value(filtered).unwrap_or_default(),
                };
            }

            let mut tables: Vec<String> = Vec::new();
            if is_connected {
                if let Some(bridge) = bridge {
                    let lock = match lock {
                        Some(l) => l,
                        None => {
                            let mut state_guard = state.write().await;
                            state_guard
                                .connection_locks
                                .entry(connection_id.clone())
                                .or_insert_with(|| Arc::new(Mutex::new(())))
                                .clone()
                        }
                    };
                    let _guard = lock.lock().await;
                    if let Ok(result) = bridge
                        .get_metadata(&connection_id, "tables", None, None)
                        .await
                    {
                        if let Some(ref qr) = result.query_result {
                            let mut all_rows = qr.rows.clone();
                            let mut has_more = qr.has_more;
                            let cursor_id = qr.cursor_id.clone();
                            let mut fetch_ok = true;
                            while has_more && !cursor_id.is_empty() {
                                match bridge.fetch_more(&connection_id, &cursor_id, 100000).await {
                                    Ok(more) => {
                                        all_rows.extend(more.rows);
                                        has_more = more.has_more;
                                    }
                                    Err(e) => {
                                        tracing::warn!("Completion metadata pagination failed: {}", e);
                                        fetch_ok = false;
                                        break;
                                    }
                                }
                            }
                            if fetch_ok {
                                let provider = SchemaProvider::new(bridge.clone());
                                let data = provider.parse_metadata_response(
                                    "tables",
                                    &qr.columns,
                                    &all_rows,
                                    None,
                                );
                                if let Some(arr) = data.get("tables").and_then(|v| v.as_array()) {
                                    for item in arr {
                                        if let Some(name) = item.get("name").and_then(|v| v.as_str()) {
                                            tables.push(name.to_string());
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            let completions = CompletionData {
                tables,
                columns: HashMap::new(),
                keywords: vec![
                    "SELECT", "FROM", "WHERE", "AND", "OR", "NOT", "IN", "LIKE",
                    "ORDER", "BY", "ASC", "DESC", "LIMIT", "OFFSET", "GROUP",
                    "HAVING", "JOIN", "LEFT", "RIGHT", "INNER", "OUTER", "ON",
                    "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE",
                    "CREATE", "TABLE", "ALTER", "DROP", "INDEX",
                ]
                .into_iter()
                .map(String::from)
                .collect(),
                types: vec![
                    "INTEGER", "VARCHAR", "TEXT", "BOOLEAN", "TIMESTAMP", "DATE",
                    "DECIMAL", "FLOAT", "DOUBLE", "SERIAL", "BIGINT",
                ]
                .into_iter()
                .map(String::from)
                .collect(),
            };

            if is_connected && !completions.tables.is_empty() {
                let mut state_guard = state.write().await;
                state_guard
                    .completion_cache
                    .insert(connection_id, completions.clone());
            }

            let filtered = filter_completions(&completions, prefix.as_deref());
            Response::Success {
                id: None,
                data: serde_json::to_value(filtered).unwrap_or_default(),
            }
        }

        Request::AddToHistory { connection_id, sql } => {
            let state_guard = state.read().await;
            if let Some(ref store) = state_guard.config_store {
                match store.add_to_history(&connection_id, &sql) {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "added": true }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "HISTORY_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_CONFIG_STORE".to_string(),
                    message: "Config store not initialized".to_string(),
                }
            }
        }

        Request::GetHistory { connection_id, limit } => {
            let state_guard = state.read().await;
            if let Some(ref store) = state_guard.config_store {
                let limit = limit.unwrap_or(100);
                match store.get_history(connection_id.as_deref(), limit) {
                    Ok(history) => {
                        let history_items: Vec<_> = history
                            .into_iter()
                            .map(|(sql, executed_at)| {
                                serde_json::json!({
                                    "sql": sql,
                                    "executed_at": executed_at,
                                })
                            })
                            .collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({ "history": history_items }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "HISTORY_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_CONFIG_STORE".to_string(),
                    message: "Config store not initialized".to_string(),
                }
            }
        }

        Request::ClearHistory { connection_id } => {
            let state_guard = state.read().await;
            if let Some(ref store) = state_guard.config_store {
                match store.clear_history(connection_id.as_deref()) {
                    Ok(count) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "cleared": count }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "HISTORY_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_CONFIG_STORE".to_string(),
                    message: "Config store not initialized".to_string(),
                }
            }
        }

        Request::RestartBridge => {
            tracing::info!("Restart bridge request received");

            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                {
                    let mut state_guard = state.write().await;
                    state_guard.connections.clear();
                    state_guard.connection_locks.clear();
                    state_guard.connection_cancel_gen.clear();
                    state_guard.completion_cache.clear();
                }

                match bridge.restart().await {
                    Ok(_) => {
                        let pid = bridge.get_pid().await;
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "status": "restarted",
                                "pid": pid,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "RESTART_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::BridgeStatus => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                let is_running = bridge.is_running().await;
                let is_alive = bridge.is_process_alive().await;
                let pid = bridge.get_pid().await;
                let has_socket = bridge.has_socket().await;

                Response::Success {
                    id: None,
                    data: serde_json::json!({
                        "initialized": is_running,
                        "process_alive": is_alive,
                        "pid": pid,
                        "socket_connected": has_socket,
                    }),
                }
            } else {
                Response::Success {
                    id: None,
                    data: serde_json::json!({
                        "initialized": false,
                        "process_alive": false,
                        "pid": null,
                        "socket_connected": false,
                    }),
                }
            }
        }

        Request::ListDrivers => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.list_drivers().await {
                    Ok(status) => {
                        let drivers_json: Vec<_> = status.loaded_drivers.iter().map(|d| {
                            serde_json::json!({
                                "id": d.id,
                                "name": d.name,
                                "version": d.version,
                                "class_name": d.class_name,
                                "available": d.available,
                                "default_port": d.default_port,
                                "url_template": d.url_template,
                            })
                        }).collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({ "drivers": drivers_json }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "DRIVER_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                use crate::driver::DriverRegistry;
                let registry = DriverRegistry::new();
                let drivers: Vec<_> = registry.list().iter().map(|d| {
                    serde_json::json!({
                        "id": d.id,
                        "name": d.name,
                        "source": "builtin",
                        "installed": false,
                        "default_port": d.default_port,
                        "url_template": d.url_template,
                    })
                }).collect();
                Response::Success {
                    id: None,
                    data: serde_json::json!({ "drivers": drivers }),
                }
            }
        }

        Request::CheckDriver { driver_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.check_driver(&driver_id).await {
                    Ok(info) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "id": info.id,
                            "name": info.name,
                            "version": info.version,
                            "class_name": info.class_name,
                            "available": info.available,
                            "default_port": info.default_port,
                            "url_template": info.url_template,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "DRIVER_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::DownloadDriver { driver_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.download_driver(&driver_id).await {
                    Ok(info) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "id": info.id,
                            "name": info.name,
                            "version": info.version,
                            "class_name": info.class_name,
                            "available": info.available,
                            "default_port": info.default_port,
                            "url_template": info.url_template,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "DOWNLOAD_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::ListPlugins {
            include_installed,
            include_available,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge
                    .list_plugins(
                        include_installed.unwrap_or(true),
                        include_available.unwrap_or(true),
                    )
                    .await
                {
                    Ok(response) => {
                        let plugins: Vec<serde_json::Value> = response
                            .plugins
                            .iter()
                            .map(|p| {
                                serde_json::json!({
                                    "plugin_id": p.plugin_id,
                                    "name": p.name,
                                    "version": p.version,
                                    "installed": p.installed,
                                    "description": p.description,
                                    "download_url": p.download_url,
                                    "file_size": p.file_size,
                                    "installed_version": p.installed_version,
                                    "latest_version": p.latest_version,
                                    "has_update": p.has_update.unwrap_or(false),
                                    "installed_path": p.installed_path,
                                })
                            })
                            .collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({ "plugins": plugins }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "PLUGIN_LIST_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::DownloadPlugin { plugin_id, version } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge
                    .download_plugin(&plugin_id, version.as_deref())
                    .await
                {
                    Ok(response) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "plugin_id": response.plugin_id,
                            "version": response.version,
                            "success": response.success,
                            "installed_path": response.installed_path,
                            "error_message": response.error_message,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "DOWNLOAD_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::UninstallPlugin { plugin_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.uninstall_plugin(&plugin_id).await {
                    Ok(response) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "plugin_id": response.plugin_id,
                            "success": response.success,
                            "error_message": response.error_message,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "UNINSTALL_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::ReinstallPlugin { plugin_id, version } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge
                    .reinstall_plugin(&plugin_id, version.as_deref())
                    .await
                {
                    Ok(response) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "plugin_id": response.plugin_id,
                            "version": response.version,
                            "success": response.success,
                            "installed_path": response.installed_path,
                            "error_message": response.error_message,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "REINSTALL_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::UpdateAllPlugins { dry_run } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.update_all_plugins(dry_run.unwrap_or(false)).await {
                    Ok(response) => {
                        let updates: Vec<serde_json::Value> = response
                            .updates
                            .iter()
                            .map(|u| {
                                serde_json::json!({
                                    "plugin_id": u.plugin_id,
                                    "current_version": u.current_version,
                                    "new_version": u.new_version,
                                    "success": u.success,
                                    "error_message": u.error_message,
                                })
                            })
                            .collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "updates": updates,
                                "success_count": response.success_count,
                                "failure_count": response.failure_count,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "UPDATE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::RollbackPlugin { plugin_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.rollback_plugin(&plugin_id).await {
                    Ok(response) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "plugin_id": response.plugin_id,
                            "restored_version": response.restored_version,
                            "success": response.success,
                            "error_message": response.error_message,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "ROLLBACK_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::ListPluginBackups { plugin_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.list_plugin_backups(plugin_id.as_deref()).await {
                    Ok(response) => {
                        let backups: Vec<serde_json::Value> = response
                            .backups
                            .iter()
                            .map(|b| {
                                serde_json::json!({
                                    "plugin_id": b.plugin_id,
                                    "version": b.version,
                                    "backup_path": b.backup_path,
                                    "backup_time": b.backup_time,
                                    "file_size": b.file_size,
                                })
                            })
                            .collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({ "backups": backups }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "LIST_BACKUPS_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::ReloadPlugin { plugin_path } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.reload_plugin(&plugin_path).await {
                    Ok(response) => {
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "success": response.success,
                                "plugin_id": response.plugin_id,
                                "error_message": response.error_message,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "RELOAD_PLUGIN_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::ReloadAllPlugins => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.reload_all_plugins().await {
                    Ok(response) => {
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "success": response.success,
                                "loaded_count": response.loaded_count,
                                "error_message": response.error_message,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "RELOAD_ALL_PLUGINS_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::DisablePlugin { plugin_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.disable_plugin(&plugin_id).await {
                    Ok(data) => Response::Success { id: None, data },
                    Err(e) => Response::Error {
                        id: None,
                        code: "DISABLE_PLUGIN_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::EnablePlugin { plugin_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.enable_plugin(&plugin_id).await {
                    Ok(data) => Response::Success { id: None, data },
                    Err(e) => Response::Error {
                        id: None,
                        code: "ENABLE_PLUGIN_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::UnloadDriver { driver_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.unload_driver(&driver_id).await {
                    Ok(data) => Response::Success { id: None, data },
                    Err(e) => Response::Error {
                        id: None,
                        code: "UNLOAD_DRIVER_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::CleanupUnusedResources {
            unload_plugins,
            unload_drivers,
            delete_driver_jars,
            cleanup_backups,
            dry_run,
            min_idle_seconds,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge
                    .cleanup_unused_resources(
                        unload_plugins.unwrap_or(true),
                        unload_drivers.unwrap_or(true),
                        delete_driver_jars.unwrap_or(false),
                        cleanup_backups.unwrap_or(false),
                        dry_run.unwrap_or(false),
                        min_idle_seconds.unwrap_or(0),
                    )
                    .await
                {
                    Ok(data) => Response::Success { id: None, data },
                    Err(e) => Response::Error {
                        id: None,
                        code: "CLEANUP_RESOURCES_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::ListLoadedResources => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.list_loaded_resources().await {
                    Ok(data) => Response::Success { id: None, data },
                    Err(e) => Response::Error {
                        id: None,
                        code: "LIST_RESOURCES_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        // ====================================================================
        // NoSQL Operations
        // ====================================================================

        Request::NoSqlConnect {
            connection_id,
            driver,
            url,
            user,
            password,
            properties,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                let conn_id = connection_id.unwrap_or_else(|| {
                    format!("nosql-{}-{}", chrono::Utc::now().timestamp(), rand::random::<u16>())
                });
                let props: std::collections::BTreeMap<String, String> = properties
                    .unwrap_or_default()
                    .into_iter()
                    .collect();

                match bridge.nosql_connect(
                    &conn_id,
                    &driver,
                    &url,
                    user.as_deref(),
                    password.as_deref(),
                    props,
                ).await {
                    Ok(info) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "connectionId": info.connection_id,
                            "driver": info.driver,
                            "category": nosql_category_to_str(info.category),
                            "host": info.host,
                            "port": info.port,
                            "state": info.state,
                            "connectedAt": info.connected_at,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_CONNECT_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlDisconnect { connection_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_disconnect(&connection_id).await {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "status": "disconnected",
                            "connectionId": connection_id,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_DISCONNECT_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlPing { connection_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_ping(&connection_id).await {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "status": "alive",
                            "connectionId": connection_id,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_PING_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlListDrivers {} => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_list_drivers().await {
                    Ok(drivers) => {
                        let drivers_json: Vec<_> = drivers.iter().map(|d| {
                            serde_json::json!({
                                "id": d.id,
                                "name": d.name,
                                "category": nosql_category_to_str(d.category),
                                "available": d.available,
                                "defaultPort": d.default_port,
                                "urlTemplate": d.url_template,
                            })
                        }).collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!(drivers_json),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_LIST_DRIVERS_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlListDatabases { connection_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_list_databases(&connection_id).await {
                    Ok(databases) => Response::Success {
                        id: None,
                        data: serde_json::json!(databases),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_LIST_DATABASES_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlListCollections { connection_id, database } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_list_collections(&connection_id, &database).await {
                    Ok(collections) => {
                        let json: Vec<_> = collections.iter().map(|c| {
                            serde_json::json!({
                                "name": c.name,
                                "type": c.type_,
                                "documentCount": c.document_count,
                                "sizeBytes": c.size_bytes,
                            })
                        }).collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!(json),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_LIST_COLLECTIONS_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlDocumentFind {
            connection_id,
            database,
            collection,
            filter,
            projection,
            skip,
            limit,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_document_find(
                    &connection_id,
                    &database,
                    &collection,
                    filter.as_deref(),
                    projection.as_deref(),
                    skip.unwrap_or(0),
                    limit.unwrap_or(100),
                ).await {
                    Ok(result) => {
                        let documents: Vec<_> = result.documents.iter().map(|d| {
                            serde_json::json!({
                                "id": d.id,
                                "json": d.json,
                            })
                        }).collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "documents": documents,
                                "totalCount": result.total_count,
                                "hasMore": result.has_more,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_DOCUMENT_FIND_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlDocumentInsert {
            connection_id,
            database,
            collection,
            documents,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_document_insert(
                    &connection_id,
                    &database,
                    &collection,
                    documents,
                ).await {
                    Ok(result) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "insertedCount": result.inserted_count,
                            "insertedIds": result.inserted_ids,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_DOCUMENT_INSERT_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlDocumentUpdate {
            connection_id,
            database,
            collection,
            filter,
            update,
            multi,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_document_update(
                    &connection_id,
                    &database,
                    &collection,
                    &filter,
                    &update,
                    multi.unwrap_or(false),
                ).await {
                    Ok(result) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "matchedCount": result.matched_count,
                            "modifiedCount": result.modified_count,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_DOCUMENT_UPDATE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlDocumentDelete {
            connection_id,
            database,
            collection,
            filter,
            multi,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_document_delete(
                    &connection_id,
                    &database,
                    &collection,
                    &filter,
                    multi.unwrap_or(false),
                ).await {
                    Ok(result) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "deletedCount": result.deleted_count,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_DOCUMENT_DELETE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlKvGet { connection_id, key } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_kv_get(&connection_id, &key).await {
                    Ok(kv) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "key": kv.key,
                            "value": kv.value,
                            "type": kv.type_,
                            "ttl": kv.ttl,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_KV_GET_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlKvSet {
            connection_id,
            key,
            value,
            ttl_seconds,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_kv_set(&connection_id, &key, &value, ttl_seconds).await {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "status": "ok" }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_KV_SET_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlKvDelete { connection_id, keys } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_kv_delete(&connection_id, keys).await {
                    Ok(result) => Response::Success {
                        id: None,
                        data: serde_json::json!(result.deleted_count),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_KV_DELETE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlKvScan {
            connection_id,
            pattern,
            cursor,
            count,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_kv_scan(
                    &connection_id,
                    cursor.as_deref().unwrap_or("0"),
                    pattern.as_deref(),
                    count.unwrap_or(100),
                ).await {
                    Ok(result) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "keys": result.keys,
                            "cursor": result.cursor,
                            "hasMore": result.has_more,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_KV_SCAN_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlKvTtl { connection_id, key } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_kv_ttl(&connection_id, &key).await {
                    Ok(ttl) => Response::Success {
                        id: None,
                        data: serde_json::json!(ttl),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_KV_TTL_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlKvExpire {
            connection_id,
            key,
            seconds,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_kv_expire(&connection_id, &key, seconds).await {
                    Ok(result) => Response::Success {
                        id: None,
                        data: serde_json::json!(result),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_KV_EXPIRE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlKvType { connection_id, key } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_kv_type(&connection_id, &key).await {
                    Ok(kv_type) => Response::Success {
                        id: None,
                        data: serde_json::json!(kv_type),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_KV_TYPE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphQuery {
            connection_id,
            query,
            parameters,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_graph_query(
                    &connection_id,
                    &query,
                    parameters.as_deref().unwrap_or("{}"),
                ).await {
                    Ok(result) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "records": result.records,
                            "keys": result.keys,
                            "totalCount": result.total_count,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_QUERY_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphListLabels { connection_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_graph_list_labels(&connection_id).await {
                    Ok(labels) => Response::Success {
                        id: None,
                        data: serde_json::json!(labels),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_LIST_LABELS_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphListRelTypes { connection_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_graph_list_rel_types(&connection_id).await {
                    Ok(types) => Response::Success {
                        id: None,
                        data: serde_json::json!(types),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_LIST_REL_TYPES_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphListPropertyKeys { connection_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_graph_list_property_keys(&connection_id).await {
                    Ok(keys) => Response::Success {
                        id: None,
                        data: serde_json::json!(keys),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_LIST_PROPERTY_KEYS_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphCreateNode {
            connection_id,
            labels,
            properties,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_graph_create_node(
                    &connection_id,
                    labels,
                    properties.as_deref().unwrap_or("{}"),
                ).await {
                    Ok(node) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "id": node.id,
                            "labels": node.labels,
                            "properties": node.properties,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_CREATE_NODE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlDocumentAggregate {
            connection_id,
            database,
            collection,
            pipeline,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                // Split top-level JSON array elements verbatim so object key order
                // (e.g. compound MongoDB $sort: {"z": 1, "a": 1}) is NEVER reordered
                // by serde_json's BTreeMap.
                fn split_json_array_raw(raw: &str) -> Option<Vec<String>> {
                    // First strictly validate RFC 8259 JSON array syntax (rejects trailing
                    // tokens like `[] [...]`, double commas `[a,,b]`, trailing commas `[a,]`).
                    match serde_json::from_str::<serde_json::Value>(raw) {
                        Ok(serde_json::Value::Array(_)) => {}
                        _ => return None,
                    }
                    let bytes = raw.as_bytes();
                    let mut i = 0;
                    while i < bytes.len() && bytes[i].is_ascii_whitespace() {
                        i += 1;
                    }
                    if i >= bytes.len() || bytes[i] != b'[' {
                        return None;
                    }
                    i += 1;
                    let mut items = Vec::new();
                    let mut depth = 0usize;
                    let mut in_str = false;
                    let mut escape = false;
                    while i < bytes.len() && bytes[i].is_ascii_whitespace() {
                        i += 1;
                    }
                    if i < bytes.len() && bytes[i] == b']' {
                        if !raw[i + 1..].trim().is_empty() {
                            return None;
                        }
                        return Some(items);
                    }
                    let mut elem_start = i;
                    while i < bytes.len() {
                        let b = bytes[i];
                        if in_str {
                            if escape {
                                escape = false;
                            } else if b == b'\\' {
                                escape = true;
                            } else if b == b'"' {
                                in_str = false;
                            }
                        } else {
                            match b {
                                b'"' => in_str = true,
                                b'{' | b'[' => depth += 1,
                                b'}' => {
                                    depth = depth.checked_sub(1)?;
                                }
                                b']' => {
                                    if depth == 0 {
                                        // Reject any trailing non-whitespace tokens after the closing ']'
                                        if !raw[i + 1..].trim().is_empty() {
                                            return None;
                                        }
                                        let slice = raw[elem_start..i].trim();
                                        if slice.is_empty() {
                                            return None;
                                        }
                                        items.push(slice.to_string());
                                        return Some(items);
                                    }
                                    depth -= 1;
                                }
                                b',' if depth == 0 => {
                                    let slice = raw[elem_start..i].trim();
                                    if slice.is_empty() {
                                        return None;
                                    }
                                    items.push(slice.to_string());
                                    elem_start = i + 1;
                                }
                                _ => {}
                            }
                        }
                        i += 1;
                    }
                    None
                }
                let stages: Vec<String> = match pipeline {
                    QueryParamValue::Array(arr) => {
                        let mut out = Vec::with_capacity(arr.len());
                        for v in arr {
                            match v.to_ordered_json_string() {
                                Ok(s) => out.push(s),
                                Err(msg) => {
                                    return Response::Error {
                                        id: None,
                                        code: "INVALID_PIPELINE".to_string(),
                                        message: msg,
                                    };
                                }
                            }
                        }
                        out
                    }
                    QueryParamValue::String(s) => {
                        if let Some(raw_stages) = split_json_array_raw(&s) {
                            raw_stages
                        } else if s.trim_start().starts_with('[') {
                            return Response::Error {
                                id: None,
                                code: "INVALID_PIPELINE".to_string(),
                                message: "Invalid JSON aggregation pipeline array (check syntax and trailing tokens)".to_string(),
                            };
                        } else {
                            vec![s]
                        }
                    }
                    other => match other.to_ordered_json_string() {
                        Ok(s) => vec![s],
                        Err(msg) => {
                            return Response::Error {
                                id: None,
                                code: "INVALID_PIPELINE".to_string(),
                                message: msg,
                            };
                        }
                    },
                };
                match bridge.nosql_document_aggregate(&connection_id, &database, &collection, stages).await {
                    Ok(res) => {
                        let raw_docs = split_json_array_raw(&res).unwrap_or_else(|| vec![res.clone()]);
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "rawDocuments": raw_docs,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_AGGREGATE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlListIndexes {
            connection_id,
            database,
            collection,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.nosql_list_indexes(&connection_id, &database, &collection).await {
                    Ok(indexes) => Response::Success {
                        id: None,
                        data: serde_json::json!(indexes
                            .into_iter()
                            .map(|idx| serde_json::json!({
                                "name": idx.name,
                                "keys": idx.keys,
                                "unique": idx.unique,
                            }))
                            .collect::<Vec<_>>()),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_LIST_INDEXES_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphGetNode {
            connection_id,
            node_id,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.nosql_graph_get_node(&connection_id, &node_id).await {
                    Ok(node) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "id": node.id,
                            "labels": node.labels,
                            "properties": node.properties,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_GET_NODE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphUpdateNode {
            connection_id,
            node_id,
            properties,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.nosql_graph_update_node(&connection_id, &node_id, properties.as_deref().unwrap_or("{}")).await {
                    Ok(node) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "id": node.id,
                            "labels": node.labels,
                            "properties": node.properties,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_UPDATE_NODE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphUpdateRel {
            connection_id,
            relationship_id,
            properties,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.nosql_graph_update_relationship(&connection_id, &relationship_id, properties.as_deref().unwrap_or("{}")).await {
                    Ok(rel) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "id": rel.id,
                            "type": rel.type_,
                            "startNodeId": rel.start_node_id,
                            "endNodeId": rel.end_node_id,
                            "properties": rel.properties,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_UPDATE_REL_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphCountNodes {
            connection_id,
            label,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.nosql_graph_count_nodes(&connection_id, label).await {
                    Ok(count) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "count": count }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_COUNT_NODES_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphCountRels {
            connection_id,
            rel_type,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                match bridge.nosql_graph_count_relationships(&connection_id, rel_type).await {
                    Ok(count) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "count": count }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_COUNT_RELS_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlKvExecute {
            connection_id,
            command,
            args,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                let mut parts: Vec<String> = match tokenize_kv_command(&command) {
                    Ok(tokens) => tokens,
                    Err(msg) => {
                        return Response::Error {
                            id: None,
                            code: "INVALID_COMMAND".to_string(),
                            message: msg,
                        };
                    }
                };
                if let Some(extra) = args {
                    parts.extend(extra);
                }
                if parts.is_empty() {
                    return Response::Error {
                        id: None,
                        code: "INVALID_COMMAND".to_string(),
                        message: "Empty KV command".to_string(),
                    };
                }
                match parts[0].to_uppercase().as_str() {
                    "GET" if parts.len() == 2 => match bridge.nosql_kv_get(&connection_id, &parts[1]).await {
                        Ok(val) => Response::Success { id: None, data: serde_json::json!({ "value": val.value }) },
                        Err(e) => Response::Error { id: None, code: "NOSQL_KV_ERROR".to_string(), message: e.to_string() },
                    },
                    "GET" => Response::Error {
                        id: None,
                        code: "INVALID_COMMAND".to_string(),
                        message: "GET requires exactly 1 key argument".to_string(),
                    },
                    "SET" if parts.len() >= 3 => {
                        let key = &parts[1];
                        let val = &parts[2];
                        let mut ttl_secs: Option<i64> = None;
                        if parts.len() > 3 {
                            if parts.len() == 5 {
                                let opt = parts[3].to_ascii_uppercase();
                                match (opt.as_str(), parts[4].parse::<i64>()) {
                                    ("EX", Ok(s)) if s > 0 => ttl_secs = Some(s),
                                    ("PX", Ok(ms)) if ms > 0 && ms % 1000 == 0 => ttl_secs = Some(ms / 1000),
                                    ("PX", Ok(_)) => {
                                        return Response::Error {
                                            id: None,
                                            code: "INVALID_COMMAND".to_string(),
                                            message: "SET PX requires a positive whole-second multiple of 1000ms (backend TTL has 1-second resolution)".to_string(),
                                        };
                                    }
                                    _ => {
                                        return Response::Error {
                                            id: None,
                                            code: "INVALID_COMMAND".to_string(),
                                            message: format!(
                                                "Unsupported SET option '{} {}' (supported: EX <positive seconds>, PX <positive ms>)",
                                                parts[3], parts[4]
                                            ),
                                        };
                                    }
                                }
                            } else {
                                return Response::Error {
                                    id: None,
                                    code: "INVALID_COMMAND".to_string(),
                                    message: "SET supports: SET <key> <value> [EX <seconds> | PX <ms>] (quote multi-word values)".to_string(),
                                };
                            }
                        }
                        match bridge.nosql_kv_set(&connection_id, key, val, ttl_secs).await {
                            Ok(_) => Response::Success { id: None, data: serde_json::json!({ "result": "OK" }) },
                            Err(e) => Response::Error { id: None, code: "NOSQL_KV_ERROR".to_string(), message: e.to_string() },
                        }
                    }
                    "DEL" if parts.len() >= 2 => {
                        let keys: Vec<String> = parts[1..].to_vec();
                        match bridge.nosql_kv_delete(&connection_id, keys).await {
                            Ok(n) => Response::Success { id: None, data: serde_json::json!({ "deleted": n.deleted_count }) },
                            Err(e) => Response::Error { id: None, code: "NOSQL_KV_ERROR".to_string(), message: e.to_string() },
                        }
                    }
                    "TTL" if parts.len() == 2 => match bridge.nosql_kv_ttl(&connection_id, &parts[1]).await {
                        Ok(t) => Response::Success { id: None, data: serde_json::json!({ "ttl": t }) },
                        Err(e) => Response::Error { id: None, code: "NOSQL_KV_ERROR".to_string(), message: e.to_string() },
                    },
                    "TTL" => Response::Error {
                        id: None,
                        code: "INVALID_COMMAND".to_string(),
                        message: "TTL requires exactly 1 key argument".to_string(),
                    },
                    "TYPE" if parts.len() == 2 => match bridge.nosql_kv_type(&connection_id, &parts[1]).await {
                        Ok(t) => Response::Success { id: None, data: serde_json::json!({ "type": t }) },
                        Err(e) => Response::Error { id: None, code: "NOSQL_KV_ERROR".to_string(), message: e.to_string() },
                    },
                    "TYPE" => Response::Error {
                        id: None,
                        code: "INVALID_COMMAND".to_string(),
                        message: "TYPE requires exactly 1 key argument".to_string(),
                    },
                    "EXPIRE" if parts.len() == 3 => match parts[2].parse::<i64>() {
                        Ok(secs) if secs >= 0 => match bridge.nosql_kv_expire(&connection_id, &parts[1], secs).await {
                            Ok(ok) => Response::Success { id: None, data: serde_json::json!({ "result": ok }) },
                            Err(e) => Response::Error { id: None, code: "NOSQL_KV_ERROR".to_string(), message: e.to_string() },
                        },
                        _ => Response::Error { id: None, code: "INVALID_COMMAND".to_string(), message: "EXPIRE requires non-negative integer seconds".to_string() },
                    },
                    "EXPIRE" => Response::Error {
                        id: None,
                        code: "INVALID_COMMAND".to_string(),
                        message: "EXPIRE requires exactly <key> <non-negative seconds> (conditional NX/XX/GT/LT flags are not supported)".to_string(),
                    },
                    "SCAN" => {
                        let cursor = parts.get(1).map(|s| s.as_str()).unwrap_or("0");
                        let mut pattern: Option<&str> = None;
                        let mut count: i32 = 100;
                        let mut idx = 2usize;
                        while idx < parts.len() {
                            let tok = parts[idx].to_ascii_uppercase();
                            if tok == "MATCH" {
                                if idx + 1 >= parts.len() {
                                    return Response::Error {
                                        id: None,
                                        code: "INVALID_COMMAND".to_string(),
                                        message: "SCAN MATCH requires a pattern argument".to_string(),
                                    };
                                }
                                pattern = Some(parts[idx + 1].as_str());
                                idx += 2;
                            } else if tok == "COUNT" {
                                if idx + 1 >= parts.len() {
                                    return Response::Error {
                                        id: None,
                                        code: "INVALID_COMMAND".to_string(),
                                        message: "SCAN COUNT requires a positive integer".to_string(),
                                    };
                                }
                                match parts[idx + 1].parse::<i32>() {
                                    Ok(c) if c > 0 => count = c,
                                    _ => {
                                        return Response::Error {
                                            id: None,
                                            code: "INVALID_COMMAND".to_string(),
                                            message: format!("SCAN COUNT must be a positive integer, got '{}'", parts[idx + 1]),
                                        };
                                    }
                                }
                                idx += 2;
                            } else if idx == 2 && parts.len() == 3 && pattern.is_none() {
                                pattern = Some(parts[idx].as_str());
                                idx += 1;
                            } else {
                                return Response::Error {
                                    id: None,
                                    code: "INVALID_COMMAND".to_string(),
                                    message: format!("Unsupported SCAN option '{}'; supported: SCAN <cursor> [MATCH <pattern>] [COUNT <n>]", parts[idx]),
                                };
                            }
                        }
                        match bridge.nosql_kv_scan(&connection_id, cursor, Some(pattern.unwrap_or("*")), count).await {
                            Ok(res) => Response::Success {
                                id: None,
                                data: serde_json::json!({
                                    "keys": res.keys,
                                    "cursor": res.cursor,
                                    "hasMore": res.has_more,
                                }),
                            },
                            Err(e) => Response::Error { id: None, code: "NOSQL_KV_ERROR".to_string(), message: e.to_string() },
                        }
                    }
                    "KEYS" => {
                        if parts.len() > 2 {
                            return Response::Error {
                                id: None,
                                code: "INVALID_ARGUMENTS".to_string(),
                                message: "ERR wrong number of arguments for 'keys' command".to_string(),
                            };
                        }
                        let pattern = parts.get(1).map(|s| s.as_str()).unwrap_or("*");
                        let mut all_keys: Vec<String> = Vec::new();
                        let mut cursor = "0".to_string();
                        let mut done = false;
                        for _page in 0..50 {
                            match bridge.nosql_kv_scan(&connection_id, &cursor, Some(pattern), 1000).await {
                                Ok(res) => {
                                    all_keys.extend(res.keys);
                                    if !res.has_more || res.cursor == "0" || res.cursor.is_empty() {
                                        done = true;
                                        break;
                                    }
                                    if all_keys.len() >= 5000 {
                                        break;
                                    }
                                    cursor = res.cursor;
                                }
                                Err(e) => {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_KV_ERROR".to_string(),
                                        message: e.to_string(),
                                    };
                                }
                            }
                        }
                        Response::Success {
                            id: None,
                            data: serde_json::json!({ "keys": all_keys, "truncated": !done }),
                        }
                    }
                    "PING" => {
                        if parts.len() > 2 {
                            return Response::Error {
                                id: None,
                                code: "INVALID_ARGUMENTS".to_string(),
                                message: "ERR wrong number of arguments for 'ping' command".to_string(),
                            };
                        }
                        let msg = parts.get(1).map(|s| s.as_str()).unwrap_or("PONG");
                        match bridge.nosql_ping(&connection_id).await {
                            Ok(_) => Response::Success {
                                id: None,
                                data: serde_json::json!({ "result": msg }),
                            },
                            Err(e) => Response::Error { id: None, code: "NOSQL_KV_ERROR".to_string(), message: e.to_string() },
                        }
                    }
                    "EXISTS" if parts.len() >= 2 => {
                        let keys: Vec<String> = parts[1..].iter().map(|s| s.to_string()).collect();
                        match bridge.nosql_kv_exists(&connection_id, keys).await {
                            Ok(count) => Response::Success {
                                id: None,
                                data: serde_json::json!({ "result": count }),
                            },
                            Err(e) => Response::Error {
                                id: None,
                                code: "NOSQL_KV_ERROR".to_string(),
                                message: e.to_string(),
                            },
                        }
                    }
                    "MGET" if parts.len() >= 2 => {
                        let keys: Vec<String> = parts[1..].iter().map(|s| s.to_string()).collect();
                        match bridge.nosql_kv_mget(&connection_id, keys).await {
                            Ok(values) => Response::Success {
                                id: None,
                                data: serde_json::json!({ "values": values }),
                            },
                            Err(e) => Response::Error {
                                id: None,
                                code: "NOSQL_KV_ERROR".to_string(),
                                message: e.to_string(),
                            },
                        }
                    }
                    "RENAME" if parts.len() == 3 => {
                        match bridge
                            .nosql_kv_rename(&connection_id, &parts[1], &parts[2])
                            .await
                        {
                            Ok(()) => Response::Success {
                                id: None,
                                data: serde_json::json!({ "result": "OK" }),
                            },
                            Err(e) => {
                                let msg = e.to_string();
                                let code = if msg.contains("UNSUPPORTED_KV_COMMAND") {
                                    "UNSUPPORTED_KV_COMMAND"
                                } else {
                                    "NOSQL_KV_ERROR"
                                };
                                Response::Error {
                                    id: None,
                                    code: code.to_string(),
                                    message: msg,
                                }
                            }
                        }
                    }
                    op @ ("HSET" | "HGETALL" | "LPUSH" | "LRANGE" | "SADD" | "SMEMBERS") => {
                        if let Err(reason) = validate_kv_collection(op, &parts[1..]) {
                            return Response::Error {
                                id: None,
                                code: "INVALID_COMMAND".to_string(),
                                message: format!("{op}: {reason}"),
                            };
                        }
                        parts[0].make_ascii_uppercase();
                        match bridge.nosql_kv_collection(&connection_id, parts).await {
                            Ok(result) => Response::Success {
                                id: None,
                                data: serde_json::json!({ "result": result }),
                            },
                            Err(e) => Response::Error {
                                id: None,
                                code: "NOSQL_KV_ERROR".to_string(),
                                message: e.to_string(),
                            },
                        }
                    }
                    other => Response::Error {
                        id: None,
                        code: "UNSUPPORTED_KV_COMMAND".to_string(),
                        message: format!("Unsupported KV command '{}'; supported: GET, SET, DEL, TTL, TYPE, EXPIRE, SCAN, KEYS, PING, EXISTS, MGET, RENAME, HSET, HGETALL, LPUSH, LRANGE, SADD, SMEMBERS", other),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlMongoInferDetailedSchema {
            connection_id,
            database,
            collection,
            sample_size,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };
            if let Some(bridge) = bridge {
                let limit = sample_size.unwrap_or(100).clamp(1, 500);
                match bridge.nosql_document_find(&connection_id, &database, &collection, Some("{}"), None, 0, limit).await {
                    Ok(res) => {
                        let mut field_map: std::collections::BTreeMap<String, std::collections::BTreeSet<String>> =
                            std::collections::BTreeMap::new();
                        for doc in &res.documents {
                            if let Ok(serde_json::Value::Object(map)) = serde_json::from_str::<serde_json::Value>(&doc.json) {
                                for (k, v) in map {
                                    let nested = field_map.entry(k).or_default();
                                    if let serde_json::Value::Object(sub) = v {
                                        for sk in sub.keys() {
                                            nested.insert(sk.clone());
                                        }
                                    }
                                }
                            }
                        }
                        let fields: Vec<serde_json::Value> = field_map
                            .into_iter()
                            .map(|(path, subs)| {
                                let nested_fields: Vec<serde_json::Value> = subs
                                    .into_iter()
                                    .map(|sp| serde_json::json!({ "path": sp }))
                                    .collect();
                                serde_json::json!({
                                    "path": path,
                                    "nestedFields": nested_fields,
                                })
                            })
                            .collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "fields": fields,
                                "sampled": res.documents.len(),
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_SCHEMA_INFER_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphCreateRel {
            connection_id,
            start_node_id,
            end_node_id,
            rel_type,
            properties,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_graph_create_relationship(
                    &connection_id,
                    &start_node_id,
                    &end_node_id,
                    &rel_type,
                    properties.as_deref().unwrap_or("{}"),
                ).await {
                    Ok(rel) => Response::Success {
                        id: None,
                        data: serde_json::json!({
                            "id": rel.id,
                            "type": rel.type_,
                            "startNodeId": rel.start_node_id,
                            "endNodeId": rel.end_node_id,
                            "properties": rel.properties,
                        }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_CREATE_REL_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphDeleteNode { connection_id, node_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_graph_delete_node(&connection_id, &node_id).await {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "deleted": true }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_DELETE_NODE_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlGraphDeleteRel { connection_id, relationship_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_graph_delete_relationship(&connection_id, &relationship_id).await {
                    Ok(_) => Response::Success {
                        id: None,
                        data: serde_json::json!({ "deleted": true }),
                    },
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_GRAPH_DELETE_REL_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlVectorListCollections { connection_id } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_vector_list_collections(&connection_id).await {
                    Ok(collections) => {
                        let json: Vec<_> = collections.iter().map(|c| {
                            serde_json::json!({
                                "name": c.name,
                                "dimension": c.dimension,
                                "metricType": c.metric_type,
                                "vectorCount": c.vector_count,
                            })
                        }).collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({ "collections": json }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_VECTOR_LIST_COLLECTIONS_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlVectorCreateCollection {
            connection_id,
            collection_name,
            dimension,
            metric_type,
        } => {
            process_vector_lifecycle(
                state,
                VectorLifecycleRequest::create(
                    &connection_id,
                    &collection_name,
                    dimension,
                    &metric_type,
                ),
            )
            .await
        }

        Request::NoSqlVectorDropCollection {
            connection_id,
            collection_name,
        } => {
            process_vector_lifecycle(
                state,
                VectorLifecycleRequest::drop_collection(&connection_id, &collection_name),
            )
            .await
        }

        Request::NoSqlVectorDelete {
            connection_id,
            collection_name,
            ids,
        } => {
            process_vector_lifecycle(
                state,
                VectorLifecycleRequest::delete(&connection_id, &collection_name, &ids),
            )
            .await
        }

        Request::NoSqlVectorSearch {
            connection_id,
            collection_name,
            vector,
            limit,
            filter,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_vector_search(
                    &connection_id,
                    &collection_name,
                    vector,
                    limit.unwrap_or(10),
                    filter.as_deref(),
                ).await {
                    Ok(result) => {
                        let matches: Vec<_> = result.matches.iter().map(|m| {
                            serde_json::json!({
                                "id": m.id,
                                "score": m.score.into_inner(),
                                "metadata": m.metadata,
                            })
                        }).collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "matches": matches,
                                "totalCount": result.total_count,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_VECTOR_SEARCH_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlVectorInsert {
            connection_id,
            collection_name,
            vectors,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                if let Err(msg) = validate_vector_json_integers(&vectors) {
                    return Response::Error {
                        id: None,
                        code: "NOSQL_VECTOR_INSERT_VALIDATION_ERROR".to_string(),
                        message: msg,
                    };
                }
                // Parse vectors JSON string: expected format is array of {id, vector, metadata}
                let parsed: Result<Vec<serde_json::Value>, _> = serde_json::from_str(&vectors);
                match parsed {
                    Ok(entries) => {
                        if entries.is_empty() {
                            return Response::Error {
                                id: None,
                                code: "NOSQL_VECTOR_INSERT_VALIDATION_ERROR".to_string(),
                                message: "Vector batch must not be empty".to_string(),
                            };
                        }
                        let mut ids = Vec::with_capacity(entries.len());
                        let mut vecs = Vec::with_capacity(entries.len());
                        let mut metas = Vec::with_capacity(entries.len());
                        let mut expected_dim: Option<usize> = None;
                        for (idx, entry) in entries.iter().enumerate() {
                            let id_str = match entry.get("id") {
                                Some(serde_json::Value::String(s)) if !s.trim().is_empty() => s.clone(),
                                Some(serde_json::Value::Number(n)) if n.is_i64() || n.is_u64() => n.to_string(),
                                _ => {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_VECTOR_INSERT_VALIDATION_ERROR".to_string(),
                                        message: format!(
                                            "Vector entry #{} must have a non-empty string or integer 'id'",
                                            idx
                                        ),
                                    };
                                }
                            };
                            let arr = match entry.get("vector").and_then(|v| v.as_array()) {
                                Some(a) if !a.is_empty() => a,
                                _ => {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_VECTOR_INSERT_VALIDATION_ERROR".to_string(),
                                        message: format!(
                                            "Vector entry #{} (id={}) must have a non-empty numeric 'vector' array",
                                            idx, id_str
                                        ),
                                    };
                                }
                            };
                            let mut v = Vec::with_capacity(arr.len());
                            for (c_idx, coord) in arr.iter().enumerate() {
                                match coord.as_f64().filter(|&x| is_valid_f32_coord(x)) {
                                    Some(f) => v.push(f),
                                    None => {
                                        return Response::Error {
                                            id: None,
                                            code: "NOSQL_VECTOR_INSERT_VALIDATION_ERROR".to_string(),
                                            message: format!(
                                                "Vector entry #{} (id={}) has invalid or out-of-f32-range coordinate at index {}",
                                                idx, id_str, c_idx
                                            ),
                                        };
                                    }
                                }
                            }
                            if let Some(dim) = expected_dim {
                                if v.len() != dim {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_VECTOR_INSERT_VALIDATION_ERROR".to_string(),
                                        message: format!(
                                            "Vector entry #{} (id={}) has dimension {}, expected {}",
                                            idx, id_str, v.len(), dim
                                        ),
                                    };
                                }
                            } else {
                                expected_dim = Some(v.len());
                            }
                            let meta_str = match entry.get("metadata") {
                                None | Some(serde_json::Value::Null) => "{}".to_string(),
                                Some(m) if m.is_object() => {
                                    fn validate_meta_numbers(val: &serde_json::Value) -> Result<(), String> {
                                        match val {
                                            serde_json::Value::Number(n) => {
                                                if n.is_u64() && !n.is_i64() {
                                                    return Err(format!(
                                                        "Metadata integer {} exceeds signed 64-bit range; pass large IDs as strings",
                                                        n
                                                    ));
                                                }
                                                if let Some(f) = n.as_f64() {
                                                    if !f.is_finite() {
                                                        return Err("Metadata number is not finite".to_string());
                                                    }
                                                }
                                                Ok(())
                                            }
                                            serde_json::Value::Array(arr) => {
                                                for elem in arr {
                                                    validate_meta_numbers(elem)?;
                                                }
                                                Ok(())
                                            }
                                            serde_json::Value::Object(map) => {
                                                for v in map.values() {
                                                    validate_meta_numbers(v)?;
                                                }
                                                Ok(())
                                            }
                                            _ => Ok(()),
                                        }
                                    }
                                    if let Err(msg) = validate_meta_numbers(m) {
                                        return Response::Error {
                                            id: None,
                                            code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                                            message: format!("Vector entry {}: {}", idx, msg),
                                        };
                                    }
                                    m.to_string()
                                }
                                _ => {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                                        message: format!("Vector entry {} 'metadata' must be a JSON object", idx),
                                    };
                                }
                            };
                            ids.push(id_str);
                            vecs.push(v);
                            metas.push(meta_str);
                        }
                        match bridge.nosql_vector_insert(
                            &connection_id,
                            &collection_name,
                            ids,
                            vecs,
                            metas,
                        ).await {
                            Ok(_) => Response::Success {
                                id: None,
                                data: serde_json::json!({ "status": "ok" }),
                            },
                            Err(e) => Response::Error {
                                id: None,
                                code: "NOSQL_VECTOR_INSERT_ERROR".to_string(),
                                message: e.to_string(),
                            },
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_VECTOR_INSERT_PARSE_ERROR".to_string(),
                        message: format!("Failed to parse vectors JSON: {}", e),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlVectorUpsert {
            connection_id,
            collection_name,
            vectors,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                if let Err(msg) = validate_vector_json_integers(&vectors) {
                    return Response::Error {
                        id: None,
                        code: "NOSQL_VECTOR_INSERT_PARSE_ERROR".to_string(),
                        message: msg,
                    };
                }
                match serde_json::from_str::<Vec<serde_json::Value>>(&vectors) {
                    Ok(entries) => {
                        let mut ids = Vec::with_capacity(entries.len());
                        let mut vecs = Vec::with_capacity(entries.len());
                        let mut metas = Vec::with_capacity(entries.len());
                        let mut expected_dim: Option<usize> = None;
                        for (idx, entry) in entries.iter().enumerate() {
                            let id_str = match entry.get("id") {
                                Some(serde_json::Value::String(s)) if !s.is_empty() => s.clone(),
                                Some(serde_json::Value::Number(n)) if n.is_i64() || n.is_u64() => {
                                    n.to_string()
                                }
                                _ => {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                                        message: format!(
                                            "Vector entry {} is missing a valid 'id' (non-empty string or 64-bit integer)",
                                            idx
                                        ),
                                    };
                                }
                            };
                            let vec_arr = match entry.get("vector").and_then(|v| v.as_array()) {
                                Some(arr) if !arr.is_empty() => arr,
                                _ => {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                                        message: format!("Vector entry {} has missing or empty 'vector'", idx),
                                    };
                                }
                            };
                            let mut v = Vec::with_capacity(vec_arr.len());
                            for (j, elem) in vec_arr.iter().enumerate() {
                                match elem.as_f64().filter(|&x| is_valid_f32_coord(x)) {
                                    Some(f) => v.push(f),
                                    None => {
                                        return Response::Error {
                                            id: None,
                                            code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                                            message: format!(
                                                "Vector entry {} element {} is invalid or overflows/underflows 32-bit float",
                                                idx, j
                                            ),
                                        };
                                    }
                                }
                            }
                            if let Some(dim) = expected_dim {
                                if v.len() != dim {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                                        message: format!("Vector entry {} dimension {} does not match expected {}", idx, v.len(), dim),
                                    };
                                }
                            } else {
                                expected_dim = Some(v.len());
                            }
                            let meta_str = match entry.get("metadata") {
                                None | Some(serde_json::Value::Null) => "{}".to_string(),
                                Some(m) if m.is_object() => {
                                    fn validate_meta_numbers(val: &serde_json::Value) -> Result<(), String> {
                                        match val {
                                            serde_json::Value::Number(n) => {
                                                if n.is_u64() && !n.is_i64() {
                                                    return Err(format!(
                                                        "Metadata integer {} exceeds signed 64-bit range; pass large IDs as strings",
                                                        n
                                                    ));
                                                }
                                                if let Some(f) = n.as_f64() {
                                                    if !f.is_finite() {
                                                        return Err("Metadata number is not finite".to_string());
                                                    }
                                                }
                                                Ok(())
                                            }
                                            serde_json::Value::Array(arr) => {
                                                for elem in arr {
                                                    validate_meta_numbers(elem)?;
                                                }
                                                Ok(())
                                            }
                                            serde_json::Value::Object(map) => {
                                                for v in map.values() {
                                                    validate_meta_numbers(v)?;
                                                }
                                                Ok(())
                                            }
                                            _ => Ok(()),
                                        }
                                    }
                                    if let Err(msg) = validate_meta_numbers(m) {
                                        return Response::Error {
                                            id: None,
                                            code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                                            message: format!("Vector entry {}: {}", idx, msg),
                                        };
                                    }
                                    m.to_string()
                                }
                                _ => {
                                    return Response::Error {
                                        id: None,
                                        code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                                        message: format!("Vector entry {} 'metadata' must be a JSON object", idx),
                                    };
                                }
                            };
                            ids.push(id_str);
                            vecs.push(v);
                            metas.push(meta_str);
                        }
                        match bridge.nosql_vector_upsert(
                            &connection_id,
                            &collection_name,
                            ids,
                            vecs,
                            metas,
                        ).await {
                            Ok(_) => Response::Success {
                                id: None,
                                data: serde_json::json!({ "status": "ok" }),
                            },
                            Err(e) => Response::Error {
                                id: None,
                                code: "NOSQL_VECTOR_UPSERT_ERROR".to_string(),
                                message: e.to_string(),
                            },
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_VECTOR_UPSERT_PARSE_ERROR".to_string(),
                        message: format!("Failed to parse vectors JSON: {}", e),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }

        Request::NoSqlWideColumnQuery {
            connection_id,
            query,
        } => {
            let bridge = {
                let state_guard = state.read().await;
                state_guard.bridge.clone()
            };

            if let Some(bridge) = bridge {
                match bridge.nosql_wide_column_query(&connection_id, &query).await {
                    Ok(res) => {
                        let records: Vec<serde_json::Value> = res
                            .records
                            .into_iter()
                            .map(|r| serde_json::from_str(&r).unwrap_or(serde_json::Value::String(r)))
                            .collect();
                        Response::Success {
                            id: None,
                            data: serde_json::json!({
                                "records": records,
                                "keys": res.keys,
                                "totalCount": res.total_count,
                            }),
                        }
                    }
                    Err(e) => Response::Error {
                        id: None,
                        code: "NOSQL_WIDE_COLUMN_QUERY_ERROR".to_string(),
                        message: e.to_string(),
                    },
                }
            } else {
                Response::Error {
                    id: None,
                    code: "NO_BRIDGE".to_string(),
                    message: "Java bridge not initialized".to_string(),
                }
            }
        }
    }
}

fn attach_response_id(response: Response, request_id: Option<u64>) -> Response {
    match response {
        Response::Success { data, .. } => Response::Success {
            id: request_id,
            data,
        },
        Response::Error { code, message, .. } => Response::Error {
            id: request_id,
            code,
            message,
        },
        Response::Pong { .. } => Response::Pong { id: request_id },
    }
}

fn build_query_chunk_response(
    request_id: u64,
    state: &ChunkState,
    rows: Vec<Vec<crate::generated::JsonString>>,
    index: usize,
) -> Response {
    let (decoded_rows, binary_cells) = decode_sql_rows_with_binary(&rows);
    Response::Success {
        id: Some(request_id),
        data: serde_json::json!({
            "query_result": {
                "columns": state.columns.clone(),
                "rows": decoded_rows,
                "binary_cells": binary_cells,
                "row_count": state.row_count,
                "has_more": state.has_more,
                "cursor_id": state.cursor_id.clone(),
            },
            "chunk": {
                "index": index,
                "total": state.total,
            }
        }),
    }
}

fn nosql_category_to_str(cat: crate::generated::NoSqlCategory) -> &'static str {
    use crate::generated::NoSqlCategory;
    match cat {
        NoSqlCategory::DOCUMENT => "DOCUMENT",
        NoSqlCategory::KEY_VALUE => "KEY_VALUE",
        NoSqlCategory::WIDE_COLUMN => "WIDE_COLUMN",
        NoSqlCategory::GRAPH => "GRAPH",
        NoSqlCategory::VECTOR => "VECTOR",
        NoSqlCategory::TIME_SERIES => "TIME_SERIES",
        NoSqlCategory::SEARCH => "SEARCH",
        NoSqlCategory::DISTRIBUTED_SQL => "DISTRIBUTED_SQL",
        _ => "UNKNOWN",
    }
}

fn decode_sql_rows_with_binary(rows: &[Vec<String>]) -> (Vec<Vec<serde_json::Value>>, Vec<[usize; 2]>) {
    let mut binary_cells = Vec::new();
    let decoded = rows
        .iter()
        .enumerate()
        .map(|(r_idx, row)| {
            row.iter()
                .enumerate()
                .map(|(c_idx, cell)| {
                    if cell == "\u{0000}NULL\u{0000}" {
                        serde_json::Value::Null
                    } else if let Some(bin_hex) = cell.strip_prefix("\u{0000}BIN\u{0000}") {
                        binary_cells.push([r_idx, c_idx]);
                        serde_json::Value::String(bin_hex.to_string())
                    } else if let Some(unescaped) = cell.strip_prefix("\u{0000}ESC\u{0000}") {
                        serde_json::Value::String(unescaped.to_string())
                    } else {
                        serde_json::Value::String(cell.clone())
                    }
                })
                .collect()
        })
        .collect();
    (decoded, binary_cells)
}

#[cfg(test)]
#[cfg(test)]
#[cfg(test)]
fn decode_sql_null_rows(rows: &[Vec<String>]) -> Vec<Vec<serde_json::Value>> {
    decode_sql_rows_with_binary(rows).0
}

async fn resolve_jdbc_url(
    bridge: &crate::ipc::thrift_bridge::ThriftBridgeManager,
    driver: &str,
    host: Option<&str>,
    port: Option<u16>,
    database: &str,
    props: &std::collections::BTreeMap<String, String>,
) -> Result<String, String> {
    if let Ok(status) = bridge.list_drivers().await {
        if let Some(info) = status.loaded_drivers.into_iter().find(|d| d.id == driver) {
            if let Some(tpl) = info.url_template.as_deref().filter(|t| !t.is_empty()) {
                let default_port = info.default_port.and_then(|p| u16::try_from(p).ok());
                return render_jdbc_url_template(tpl, host, port.or(default_port), database, props);
            }
        }
    }
    let builtin = crate::driver::DriverRegistry::new();
    if let Some(desc) = builtin.get(driver) {
        if !desc.url_template.is_empty() {
            return render_jdbc_url_template(&desc.url_template, host, port.or(desc.default_port), database, props);
        }
    }
    Ok(build_jdbc_url(driver, host, port, database))
}

fn encode_jdbc_query_value(value: &str) -> String {
    const HEX: &[u8; 16] = b"0123456789ABCDEF";
    let mut encoded = String::with_capacity(value.len());
    for byte in value.bytes() {
        if byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'.' | b'_' | b'~') {
            encoded.push(char::from(byte));
        } else {
            encoded.push('%');
            encoded.push(char::from(HEX[(byte >> 4) as usize]));
            encoded.push(char::from(HEX[(byte & 15) as usize]));
        }
    }
    encoded
}

fn render_jdbc_url_template(
    template: &str,
    host: Option<&str>,
    port: Option<u16>,
    database: &str,
    props: &std::collections::BTreeMap<String, String>,
) -> Result<String, String> {
    let h = host.unwrap_or("localhost");
    let port_str = port.map(|p| p.to_string()).unwrap_or_default();

    // Expand optional bracketed segments such as [:{port}], [/{database}], [;{param}]
    let mut expanded = String::with_capacity(template.len());
    let chars: Vec<char> = template.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        if chars[i] == '[' {
            if let Some(rel_end) = chars[i + 1..].iter().position(|&c| c == ']') {
                let seg: String = chars[i + 1..i + 1 + rel_end].iter().collect();
                let include = if seg.contains("{port}") {
                    !port_str.is_empty()
                } else if seg.contains("{database}")
                    || seg.contains("{file}")
                    || seg.contains("{folder}")
                    || seg.contains("{dir}")
                    || seg.contains("{path}")
                {
                    !database.is_empty()
                } else if seg.contains("{host}") {
                    !h.is_empty()
                } else {
                    props.iter().any(|(k, v)| !v.is_empty() && seg.contains(&format!("{{{}}}", k)))
                };
                if include {
                    expanded.push_str(&seg);
                }
                i += rel_end + 2;
                continue;
            }
        }
        expanded.push(chars[i]);
        i += 1;
    }

    // The catalog is a literal name, not a pre-encoded URL or a JDBC path.
    if expanded.starts_with("jdbc:gizmosql:") && expanded.contains("?catalog={database}") {
        let catalog = encode_jdbc_query_value(database);
        expanded = expanded.replace("?catalog={database}", &format!("?catalog={catalog}"));
    }

    let mut url = expanded
        .replace("{host}", h)
        .replace("{database}", database)
        .replace("{file}", database)
        .replace("{folder}", database)
        .replace("{dir}", database)
        .replace("{path}", database);
    if !port_str.is_empty() {
        url = url.replace("{port}", &port_str);
    } else {
        url = url.replace(":{port}", "").replace("{port}", "");
    }
    // Substitute driver-specific placeholders (e.g. {server}, {region}, {instance}) from properties
    for (k, v) in props {
        if !v.is_empty() {
            let placeholder = format!("{{{}}}", k);
            if url.contains(&placeholder) {
                url = url.replace(&placeholder, v);
            }
        }
    }
    if url.contains('{') && url.contains('}') {
        return Err(format!(
            "Unresolved placeholder(s) remaining in JDBC URL template: {}",
            url
        ));
    }
    Ok(url)
}

fn build_jdbc_url(driver: &str, host: Option<&str>, port: Option<u16>, database: &str) -> String {
    match driver {
        "sqlite" => format!("jdbc:sqlite:{}", database),
        "duckdb" => format!("jdbc:duckdb:{}", database),
        "h2" => format!("jdbc:h2:{}", database),
        "postgresql" => {
            let h = host.unwrap_or("localhost");
            let p = port.unwrap_or(5432);
            format!("jdbc:postgresql://{}:{}/{}", h, p, database)
        }
        "mysql" => {
            let h = host.unwrap_or("localhost");
            let p = port.unwrap_or(3306);
            format!("jdbc:mysql://{}:{}/{}", h, p, database)
        }
        "mariadb" => {
            let h = host.unwrap_or("localhost");
            let p = port.unwrap_or(3306);
            format!("jdbc:mariadb://{}:{}/{}", h, p, database)
        }
        "mssql" | "sqlserver" => {
            let h = host.unwrap_or("localhost");
            let p = port.unwrap_or(1433);
            format!("jdbc:sqlserver://{}:{};databaseName={}", h, p, database)
        }
        "oracle" => {
            let h = host.unwrap_or("localhost");
            let p = port.unwrap_or(1521);
            format!("jdbc:oracle:thin:@{}:{}/{}", h, p, database)
        }
        "clickhouse" => {
            let h = host.unwrap_or("localhost");
            let p = port.unwrap_or(8123);
            format!("jdbc:clickhouse://{}:{}/{}", h, p, database)
        }
        _ => {
            let h = host.unwrap_or("localhost");
            match port {
                Some(p) => format!("jdbc:{}://{}:{}/{}", driver, h, p, database),
                None => format!("jdbc:{}://{}/{}", driver, h, database),
            }
        }
    }
}

fn filter_completions(data: &CompletionData, prefix: Option<&str>) -> CompletionData {
    let prefix = prefix.unwrap_or("").to_lowercase();
    if prefix.is_empty() {
        return data.clone();
    }

    CompletionData {
        tables: data
            .tables
            .iter()
            .filter(|t| t.to_lowercase().starts_with(&prefix))
            .cloned()
            .collect(),
        columns: data
            .columns
            .iter()
            .map(|(table, cols)| {
                (
                    table.clone(),
                    cols.iter()
                        .filter(|c| c.to_lowercase().starts_with(&prefix))
                        .cloned()
                        .collect(),
                )
            })
            .collect(),
        keywords: data
            .keywords
            .iter()
            .filter(|k| k.to_lowercase().starts_with(&prefix))
            .cloned()
            .collect(),
        types: data
            .types
            .iter()
            .filter(|t| t.to_lowercase().starts_with(&prefix))
            .cloned()
            .collect(),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn vector_lifecycle_validates_before_bridge_dispatch() {
        let state = Arc::new(RwLock::new(AppState::new()));
        let (tx, _rx) = tokio::sync::mpsc::channel(4);
        let create = serde_json::json!({
            "type": "nosql_vector_create_collection", "connectionId": "c",
            "collectionName": "items", "dimension": 4, "metricType": "COSINE"
        });
        let drop = serde_json::json!({
            "type": "nosql_vector_drop_collection", "connectionId": "c", "collectionName": "items"
        });
        let delete = serde_json::json!({
            "type": "nosql_vector_delete", "connectionId": "c",
            "collectionName": "items", "ids": ["id-1"]
        });
        let mut cases = vec![(drop.clone(), "NO_BRIDGE"), (delete.clone(), "NO_BRIDGE")];
        for metric in ["L2", "cosine", "INNER_PRODUCT", "HAMMING", "JACCARD"] {
            let mut valid = create.clone();
            valid["metricType"] = metric.into();
            cases.push((valid, "NO_BRIDGE"));
        }
        for (mut invalid, field, value) in [
            (create.clone(), "dimension", serde_json::json!(0)),
            (create.clone(), "dimension", serde_json::json!(-1)),
            (create.clone(), "metricType", serde_json::json!("INVALID")),
            (drop.clone(), "connectionId", serde_json::json!("")),
            (drop, "collectionName", serde_json::json!(" ")),
            (delete.clone(), "ids", serde_json::json!([])),
            (delete.clone(), "ids", serde_json::json!(["ok", " "])),
        ] {
            invalid[field] = value;
            cases.push((invalid, "INVALID_ARGUMENT"));
        }
        for (payload, expected) in cases {
            let bytes = rmp_serde::to_vec_named(&payload).unwrap();
            let envelope: RequestEnvelope = rmp_serde::from_slice(&bytes).unwrap();
            let reply = process_request(&state, envelope.request, None, tx.clone()).await;
            match reply {
                Response::Error { code, .. } => assert_eq!(code, expected, "{payload}"),
                other => panic!("unexpected vector response: {other:?}"),
            }
        }
        let mut missing_ids = delete;
        missing_ids.as_object_mut().unwrap().remove("ids");
        assert!(serde_json::from_value::<Request>(missing_ids).is_err());
        let mut overflow = create;
        overflow["dimension"] = serde_json::json!(2147483648_i64);
        assert!(serde_json::from_value::<Request>(overflow).is_err());
    }

    #[test]
    fn kv_collections_validate_before_bridge_dispatch() {
        let check = |op: &str, args: &[&str]| {
            let args: Vec<_> = args.iter().map(|s| s.to_string()).collect();
            validate_kv_collection(op, &args)
        };
        assert!(check("HSET", &["hash", "field", ""]).is_ok());
        assert!(check("HGETALL", &["한 글"]).is_ok());
        assert!(check("LPUSH", &["list", "a", "b"]).is_ok());
        assert!(check("LRANGE", &["list", "-2", "-1"]).is_ok());
        assert!(check("SADD", &["set", ""]).is_ok());
        assert!(check("SMEMBERS", &["set"]).is_ok());
        for op in ["HSET", "HGETALL", "LPUSH", "LRANGE", "SADD", "SMEMBERS"] {
            assert!(check(op, &[]).is_err());
        }
        assert!(check("LPUSH", &["list"]).is_err());
        assert!(check("SADD", &["set"]).is_err());
        assert!(check("HSET", &["h", "partial"]).is_err());
        assert!(check("SMEMBERS", &["set", "extra"]).is_err());
        assert!(check("LRANGE", &["list", "bad", "0"]).is_err());
        assert!(check("LRANGE", &["list", "0", "9223372036854775808"]).is_err());
        assert!(check("OTHER", &["key"]).is_err());
    }

    #[test]
    fn test_request_serialization() {
        let request = Request::Ping;
        let bytes = rmp_serde::to_vec(&request).unwrap();
        assert!(!bytes.is_empty());

        let decoded: Request = rmp_serde::from_slice(&bytes).unwrap();
        assert!(matches!(decoded, Request::Ping));
    }

    #[test]
    fn test_response_serialization() {
        let response = Response::Pong { id: Some(1) };
        let bytes = rmp_serde::to_vec(&response).unwrap();
        assert!(!bytes.is_empty());

        let decoded: Response = rmp_serde::from_slice(&bytes).unwrap();
        assert!(matches!(decoded, Response::Pong { id: Some(1) }));
    }

    #[test]
    fn test_connect_request() {
        let request = Request::Connect {
            id: Some("test-1".to_string()),
            name: Some("My DB".to_string()),
            driver: "postgresql".to_string(),
            host: Some("localhost".to_string()),
            port: Some(5432),
            database: "testdb".to_string(),
            user: Some("user".to_string()),
            password: Some("secret".to_string()),
            save_connection: Some(true),
            save_password: Some(true),
            properties: None,
        };
        let bytes = rmp_serde::to_vec(&request).unwrap();
        let decoded: Request = rmp_serde::from_slice(&bytes).unwrap();
        assert!(matches!(decoded, Request::Connect { .. }));
    }

    #[test]
    fn test_query_request_with_timeout() {
        let request = Request::Query {
            connection_id: "conn-1".to_string(),
            sql: "select 1".to_string(),
            params: None,
            fetch_size: Some(500),
            timeout_ms: Some(1500),
        };
        let bytes = rmp_serde::to_vec(&request).unwrap();
        let decoded: Request = rmp_serde::from_slice(&bytes).unwrap();
        assert!(matches!(decoded, Request::Query { .. }));
    }

    #[test]
    fn test_request_envelope_deserialization() {
        let payload = serde_json::json!({
            "request_id": 42,
            "type": "ping"
        });
        let bytes = rmp_serde::to_vec_named(&payload).unwrap();
        let decoded: RequestEnvelope = rmp_serde::from_slice(&bytes).unwrap();
        assert_eq!(decoded.request_id, Some(42));
        assert!(matches!(decoded.request, Request::Ping));
    }

    #[test]
    fn test_attach_response_id() {
        let response = Response::Success {
            id: None,
            data: serde_json::json!({"ok": true}),
        };
        let with_id = attach_response_id(response, Some(9));
        match with_id {
            Response::Success { id, data } => {
                assert_eq!(id, Some(9));
                assert_eq!(data, serde_json::json!({"ok": true}));
            }
            _ => panic!("unexpected response type"),
        }
    }

    #[tokio::test]
    async fn test_get_completions_no_fake_tables_when_disconnected() {
        let state = Arc::new(RwLock::new(AppState::new()));
        let (tx, _rx) = tokio::sync::mpsc::channel(4);
        let response = process_request(
            &state,
            Request::GetCompletions {
                connection_id: "nonexistent-conn".to_string(),
                prefix: None,
            },
            None,
            tx,
        )
        .await;
        match response {
            Response::Success { data, .. } => {
                let tables = data
                    .get("tables")
                    .and_then(|v| v.as_array())
                    .expect("tables array");
                assert!(
                    tables.is_empty(),
                    "expected no hardcoded dummy tables when disconnected, got {:?}",
                    tables
                );
                let keywords = data
                    .get("keywords")
                    .and_then(|v| v.as_array())
                    .expect("keywords array");
                assert!(!keywords.is_empty());
            }
            other => panic!("expected Success response, got {:?}", other),
        }
    }

    #[tokio::test]
    async fn test_get_completions_cache_hit_and_prefix_filter() {
        let state = Arc::new(RwLock::new(AppState::new()));
        {
            let mut guard = state.write().await;
            guard.completion_cache.insert(
                "conn-live".to_string(),
                CompletionData {
                    tables: vec![
                        "accounts".to_string(),
                        "audit_logs".to_string(),
                        "invoices".to_string(),
                    ],
                    columns: HashMap::new(),
                    keywords: vec!["SELECT".to_string(), "ALTER".to_string()],
                    types: vec!["INTEGER".to_string()],
                },
            );
        }
        let (tx, _rx) = tokio::sync::mpsc::channel(4);
        let response = process_request(
            &state,
            Request::GetCompletions {
                connection_id: "conn-live".to_string(),
                prefix: Some("a".to_string()),
            },
            None,
            tx,
        )
        .await;
        match response {
            Response::Success { data, .. } => {
                let tables: Vec<&str> = data["tables"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .filter_map(|v| v.as_str())
                    .collect();
                assert_eq!(tables, vec!["accounts", "audit_logs"]);
                let keywords: Vec<&str> = data["keywords"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .filter_map(|v| v.as_str())
                    .collect();
                assert_eq!(keywords, vec!["ALTER"]);
            }
            other => panic!("expected Success response, got {:?}", other),
        }
    }
}

#[cfg(test)]
mod format_tests {
    use super::*;

    #[test]
    fn test_pong_format() {
        let response = Response::Pong { id: None };
        let bytes = rmp_serde::to_vec(&response).unwrap();
        println!("Pong bytes: {:?}", bytes);
        println!("Pong hex: {:02x?}", bytes);
    }

    #[test]
    fn test_success_format() {
        let response = Response::Success {
            id: None,
            data: serde_json::json!({"status": "ok"}),
        };
        let bytes = rmp_serde::to_vec(&response).unwrap();
        println!("Success bytes: {:?}", bytes);
        println!("Success hex: {:02x?}", bytes);
    }

    #[test]
    fn test_transaction_request_deserialization() {
        let begin: Request =
            serde_json::from_str(r#"{"type":"begin_transaction","connection_id":"c1"}"#).unwrap();
        let commit: Request =
            serde_json::from_str(r#"{"type":"commit_transaction","connection_id":"c1"}"#).unwrap();
        let rollback: Request =
            serde_json::from_str(r#"{"type":"rollback_transaction","connection_id":"c1"}"#).unwrap();
        assert!(matches!(begin, Request::BeginTransaction { connection_id } if connection_id == "c1"));
        assert!(matches!(commit, Request::CommitTransaction { connection_id } if connection_id == "c1"));
        assert!(matches!(rollback, Request::RollbackTransaction { connection_id } if connection_id == "c1"));
    }

    #[test]
    fn jdbc_template_gizmosql_escapes_literal_catalog_once() {
        let template = "jdbc:gizmosql://{host}:{port}[?catalog={database}]";
        let props = std::collections::BTreeMap::from([("region".to_string(), "other".to_string())]);
        let render = |db| render_jdbc_url_template(template, Some("db"), Some(31337), db, &props);
        assert_eq!(render("").unwrap(), "jdbc:gizmosql://db:31337");
        assert_eq!(
            render("a.b-0_~").unwrap(),
            "jdbc:gizmosql://db:31337?catalog=a.b-0_~"
        );
        assert_eq!(
            render("a b&useEncryption=false#?+/%한{region}").unwrap(),
            "jdbc:gizmosql://db:31337?catalog=a%20b%26useEncryption%3Dfalse%23%3F%2B%2F%25%ED%95%9C%7Bregion%7D"
        );
        assert_eq!(render("%2F").unwrap(), "jdbc:gizmosql://db:31337?catalog=%252F");
    }

    #[test]
    fn jdbc_template_non_catalog_paths_remain_literal() {
        let props = std::collections::BTreeMap::new();
        let path = "local dir/a+b&c%20";
        for (template, prefix) in [
            ("jdbc:postgresql://{host}[/{database}]", "jdbc:postgresql://db/"),
            ("jdbc:sqlite:{file}", "jdbc:sqlite:"),
            ("jdbc:gizmosql://{host}/{database}", "jdbc:gizmosql://db/"),
        ] {
            let url = render_jdbc_url_template(template, Some("db"), None, path, &props).unwrap();
            assert_eq!(url, format!("{prefix}{path}"));
        }
    }

    #[test]
    fn test_codex_audit_fixes_jdbc_url_null_and_cursor() {
        // H-04: custom port preserved for fallback drivers
        assert_eq!(
            build_jdbc_url("clickhouse", Some("ch.local"), Some(8123), "analytics"),
            "jdbc:clickhouse://ch.local:8123/analytics"
        );
        // H-01: SQL NULL sentinel decoded to JSON null while empty string preserved
        let decoded = decode_sql_null_rows(&[vec![
            "\u{0000}NULL\u{0000}".to_string(),
            "".to_string(),
            "hello".to_string(),
        ]]);
        assert_eq!(decoded[0][0], serde_json::Value::Null);
        assert_eq!(decoded[0][1], serde_json::Value::String("".to_string()));
        assert_eq!(decoded[0][2], serde_json::Value::String("hello".to_string()));
        // C-02: FetchMore carries cursor_id
        let fm: Request = serde_json::from_str(
            r#"{"type":"fetch_more","connection_id":"c1","cursor_id":"cur-99","fetch_size":100}"#,
        )
        .unwrap();
        assert!(matches!(
            fm,
            Request::FetchMore { cursor_id: Some(ref cur), .. } if cur == "cur-99"
        ));
    }
}

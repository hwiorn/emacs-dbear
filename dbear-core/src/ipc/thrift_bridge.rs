use anyhow::Result;
use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::Arc;
use thrift::protocol::{
    TBinaryOutputProtocol, TFieldIdentifier, TListIdentifier, TOutputProtocol, TSerializable,
    TStructIdentifier, TType,
};
use tokio::sync::{Mutex, RwLock, Semaphore};

use super::process::JavaBridge;
use super::socket::SocketClient;
use super::thrift_transport::{deserialize_thrift, serialize_thrift_with_type};
use crate::generated::{
    BeginTransactionRequest, BridgeStatus, CancelQueryRequest, CheckDriverRequest, CommitRequest,
    ConnectRequest, ConnectionInfo, DBearError, DisconnectRequest, DownloadDriverRequest,
    DownloadPluginRequest, DownloadPluginResponse, DriverInfo, ExecuteQueryRequest,
    FetchMoreRequest, FetchMoreResult, GetMetadataRequest, ListDriversRequest,
    ListPluginBackupsRequest, ListPluginBackupsResponse, ListPluginsRequest, ListPluginsResponse,
    QueryResult, ReinstallPluginRequest, ReinstallPluginResponse, ReloadAllPluginsRequest,
    ReloadAllPluginsResponse, ReloadPluginRequest, ReloadPluginResponse, RollbackPluginRequest,
    RollbackPluginResponse, RollbackRequest, SqlParameter, UninstallPluginRequest,
    UninstallPluginResponse, UpdateAllPluginsRequest, UpdateAllPluginsResponse,
};

/// Validated frames matching the private generated NoSqlService vector *_args types.
pub(crate) struct VectorLifecycleRequest(Vec<u8>);

impl VectorLifecycleRequest {
    fn encode(
        opcode: u8,
        connection_id: &str,
        collection: &str,
        write_fields: impl FnOnce(&mut dyn TOutputProtocol) -> thrift::Result<()>,
    ) -> Result<Self> {
        anyhow::ensure!(!connection_id.trim().is_empty(), "connectionId is required");
        anyhow::ensure!(!collection.trim().is_empty(), "collectionName is required");
        let mut bytes = vec![opcode];
        let mut out = TBinaryOutputProtocol::new(&mut bytes, true);
        out.write_struct_begin(&TStructIdentifier::new("vector_args"))?;
        out.write_field_begin(&TFieldIdentifier::new("connectionId", TType::String, 1))?;
        out.write_string(connection_id)?;
        out.write_field_end()?;
        out.write_field_begin(&TFieldIdentifier::new("collection", TType::String, 2))?;
        out.write_string(collection)?;
        out.write_field_end()?;
        write_fields(&mut out)?;
        out.write_field_stop()?;
        out.write_struct_end()?;
        Ok(Self(bytes))
    }

    pub(crate) fn create(
        connection_id: &str,
        collection: &str,
        dimension: i32,
        metric_type: &str,
    ) -> Result<Self> {
        anyhow::ensure!(dimension > 0, "dimension must be a positive i32");
        let metric = metric_type.to_ascii_uppercase();
        anyhow::ensure!(
            matches!(metric.as_str(), "L2" | "COSINE" | "INNER_PRODUCT" | "HAMMING" | "JACCARD"),
            "metricType must be L2, COSINE, INNER_PRODUCT, HAMMING or JACCARD"
        );
        Self::encode(151, connection_id, collection, |out| {
            out.write_field_begin(&TFieldIdentifier::new("dimension", TType::I32, 3))?;
            out.write_i32(dimension)?;
            out.write_field_end()?;
            out.write_field_begin(&TFieldIdentifier::new("metricType", TType::String, 4))?;
            out.write_string(&metric)?;
            out.write_field_end()
        })
    }

    pub(crate) fn drop_collection(connection_id: &str, collection: &str) -> Result<Self> {
        Self::encode(152, connection_id, collection, |_| Ok(()))
    }

    pub(crate) fn delete(connection_id: &str, collection: &str, ids: &[String]) -> Result<Self> {
        anyhow::ensure!(
            !ids.is_empty() && ids.iter().all(|id| !id.trim().is_empty()),
            "ids must contain one or more non-blank vector IDs"
        );
        let count = i32::try_from(ids.len())?;
        Self::encode(155, connection_id, collection, |out| {
            out.write_field_begin(&TFieldIdentifier::new("ids", TType::List, 3))?;
            out.write_list_begin(&TListIdentifier::new(TType::String, count))?;
            for id in ids {
                out.write_string(id)?;
            }
            out.write_list_end()?;
            out.write_field_end()
        })
    }
}

pub struct ThriftBridgeManager {
    bridge: Arc<RwLock<Option<JavaBridge>>>,
    jar_path: String,
    driver_path: String,
    dbeaver_plugins_path: Option<String>,
    plugin_path: Option<String>,
    socket_path: PathBuf,
    socket_semaphore: Arc<Semaphore>,
    socket_pool: Arc<Mutex<Vec<SocketClient>>>,
    ipc_metrics: bool,
}

impl ThriftBridgeManager {
    const DEFAULT_SOCKET_POOL_SIZE: usize = 8;
    const DEFAULT_SOCKET_CONCURRENCY: usize = 8;

    pub fn new(jar_path: String, driver_path: String) -> Self {
        let socket_path = std::env::temp_dir().join(format!("dbear-{}.sock", std::process::id()));

        let pool_size = std::env::var("DBEAR_SOCKET_POOL_SIZE")
            .ok()
            .and_then(|value| value.parse::<usize>().ok())
            .filter(|value| *value > 0)
            .unwrap_or(Self::DEFAULT_SOCKET_POOL_SIZE);
        let concurrency = std::env::var("DBEAR_SOCKET_CONCURRENCY")
            .ok()
            .and_then(|value| value.parse::<usize>().ok())
            .filter(|value| *value > 0)
            .unwrap_or(Self::DEFAULT_SOCKET_CONCURRENCY);

        let ipc_metrics = std::env::var("DBEAR_IPC_METRICS")
            .map(|value| value == "1")
            .unwrap_or(false);
        if ipc_metrics {
            tracing::info!(
                "Socket pool initialized (size: {}, concurrency: {})",
                pool_size,
                concurrency
            );
        }

        Self {
            bridge: Arc::new(RwLock::new(None)),
            jar_path,
            driver_path,
            dbeaver_plugins_path: None,
            plugin_path: None,
            socket_path,
            socket_semaphore: Arc::new(Semaphore::new(concurrency)),
            socket_pool: Arc::new(Mutex::new(Vec::with_capacity(pool_size))),
            ipc_metrics,
        }
    }

    pub fn with_dbeaver_plugins(mut self, path: String) -> Self {
        self.dbeaver_plugins_path = Some(path);
        self
    }

    pub fn with_plugin_path(mut self, path: String) -> Self {
        self.plugin_path = Some(path);
        self
    }

    #[allow(dead_code)]
    pub fn socket_path(&self) -> &PathBuf {
        &self.socket_path
    }

    pub async fn ensure_started(&self) -> Result<()> {
        let mut bridge_guard = self.bridge.write().await;
        if let Some(ref mut existing) = *bridge_guard {
            if !existing.is_running() {
                tracing::warn!("Java bridge process exited unexpectedly; respawning...");
                *bridge_guard = None;
                self.socket_pool.lock().await.clear();
                if self.socket_path.exists() {
                    let _ = std::fs::remove_file(&self.socket_path);
                }
            }
        }
        if bridge_guard.is_none() {
            tracing::info!("Starting Java bridge: {}", self.jar_path);

            let mut bridge = JavaBridge::spawn(
                &self.jar_path,
                &self.driver_path,
                &self.socket_path,
                self.dbeaver_plugins_path.as_deref(),
                self.plugin_path.as_deref(),
            )
            .await?;

            // Keep write lock held until IPC socket is ready so concurrent callers
            // wait for initialization instead of racing against an unready socket.
            let mut connected = false;
            let mut last_err: Option<anyhow::Error> = None;
            for attempt in 1..=40 {
                if !bridge.is_running() {
                    last_err = Some(anyhow::anyhow!(
                        "Java bridge process exited prematurely during startup"
                    ));
                    break;
                }
                let mut client = SocketClient::new();
                match client.connect(&self.socket_path).await {
                    Ok(_) => {
                        tracing::info!("Connected to Java IPC socket on attempt {}", attempt);
                        connected = true;
                        break;
                    }
                    Err(e) => {
                        last_err = Some(e);
                        tokio::time::sleep(tokio::time::Duration::from_millis(250)).await;
                    }
                }
            }
            if !connected {
                let _ = bridge.shutdown().await;
                if self.socket_path.exists() {
                    let _ = std::fs::remove_file(&self.socket_path);
                }
                return Err(last_err.unwrap_or_else(|| {
                    anyhow::anyhow!("Failed to connect to Java IPC socket after 10s")
                }));
            }

            *bridge_guard = Some(bridge);
            tracing::info!("Java bridge started and IPC socket verified");
        }
        Ok(())
    }

    #[allow(dead_code)]
    pub async fn connect(
        &self,
        connection_id: &str,
        driver: &str,
        host: &str,
        port: i32,
        database: &str,
        user: Option<&str>,
        password: Option<&str>,
    ) -> Result<ConnectionInfo> {
        let url = build_jdbc_url(driver, host, port, database);
        self.connect_with_url(connection_id, driver, &url, user, password, BTreeMap::new())
            .await
    }

    pub async fn connect_with_url(
        &self,
        connection_id: &str,
        driver: &str,
        url: &str,
        user: Option<&str>,
        password: Option<&str>,
        properties: BTreeMap<String, String>,
    ) -> Result<ConnectionInfo> {
        self.ensure_started().await?;

        let request = ConnectRequest::new(
            connection_id.to_string(),
            driver.to_string(),
            url.to_string(),
            user.map(|s| s.to_string()),
            password.map(|s| s.to_string()),
            properties,
        );

        let request_bytes = serialize_thrift_with_type(1, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn disconnect(&self, connection_id: &str) -> Result<()> {
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(2, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn execute_query(
        &self,
        connection_id: &str,
        sql: &str,
        params: Vec<SqlParameter>,
        fetch_size: i32,
        timeout_ms: Option<i64>,
    ) -> Result<QueryResult> {
        self.ensure_started().await?;

        let request = ExecuteQueryRequest::new(
            connection_id.to_string(),
            sql.to_string(),
            params,
            fetch_size,
            timeout_ms,
        );

        let request_bytes = serialize_thrift_with_type(4, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn execute_query_checked<F, Fut>(
        &self,
        connection_id: &str,
        sql: &str,
        parameters: Vec<SqlParameter>,
        fetch_size: i32,
        timeout_ms: Option<i64>,
        pre_send_check: F,
    ) -> Result<QueryResult>
    where
        F: FnOnce() -> Fut,
        Fut: std::future::Future<Output = Result<()>>,
    {
        self.ensure_started().await?;

        let request = ExecuteQueryRequest::new(
            connection_id.to_string(),
            sql.to_string(),
            parameters,
            fetch_size,
            timeout_ms,
        );

        let request_bytes = serialize_thrift_with_type(4, &request)?;
        let response_bytes = self
            .send_database_request_checked(&request_bytes, pre_send_check)
            .await?;
        parse_response(&response_bytes)
    }

    pub async fn execute_query_checked_with_id<F, Fut>(
        &self,
        connection_id: &str,
        sql: &str,
        parameters: Vec<SqlParameter>,
        fetch_size: i32,
        timeout_ms: Option<i64>,
        execution_id: Option<&str>,
        pre_send_check: F,
    ) -> Result<QueryResult>
    where
        F: FnOnce() -> Fut,
        Fut: std::future::Future<Output = Result<()>>,
    {
        let Some(exec_id) = execution_id else {
            return self
                .execute_query_checked(
                    connection_id,
                    sql,
                    parameters,
                    fetch_size,
                    timeout_ms,
                    pre_send_check,
                )
                .await;
        };
        self.ensure_started().await?;

        let request = ExecuteQueryRequest::new(
            connection_id.to_string(),
            sql.to_string(),
            parameters,
            fetch_size,
            timeout_ms,
        );
        let typed_payload = serialize_thrift_with_type(4, &request)?;
        let thrift_payload = &typed_payload[1..];
        let id_bytes = exec_id.as_bytes();
        let mut framed = Vec::with_capacity(1 + 4 + id_bytes.len() + thrift_payload.len());
        framed.push(24u8);
        framed.extend_from_slice(&(id_bytes.len() as u32).to_be_bytes());
        framed.extend_from_slice(id_bytes);
        framed.extend_from_slice(thrift_payload);

        let response_bytes = self
            .send_database_request_checked(&framed, pre_send_check)
            .await?;
        parse_response(&response_bytes)
    }

    pub async fn close_cursor(&self, connection_id: &str, cursor_id: &str) -> Result<()> {
        let req = FetchMoreRequest::new(
            connection_id.to_string(),
            cursor_id.to_string(),
            0,
        );
        let request_bytes = serialize_thrift_with_type(23, &req)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        if response_bytes.is_empty() {
            return Err(anyhow::anyhow!("Empty response from close_cursor"));
        }
        if response_bytes[0] != 0 {
            let err: DBearError = deserialize_thrift(&response_bytes[1..])?;
            return Err(anyhow::anyhow!("{}: {}", err.code, err.message));
        }
        Ok(())
    }

    pub async fn fetch_more(
        &self,
        connection_id: &str,
        cursor_id: &str,
        fetch_size: i32,
    ) -> Result<FetchMoreResult> {
        self.ensure_started().await?;

        let request = FetchMoreRequest::new(
            connection_id.to_string(),
            cursor_id.to_string(),
            fetch_size,
        );

        let request_bytes = serialize_thrift_with_type(5, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn cancel_query(&self, connection_id: &str) -> Result<()> {
        self.ensure_started().await?;

        let request = CancelQueryRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(6, &request)?;
        let response_bytes = self.send_priority_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn cancel_query_with_id(
        &self,
        connection_id: &str,
        execution_id: Option<&str>,
    ) -> Result<()> {
        let Some(exec_id) = execution_id else {
            return self.cancel_query(connection_id).await;
        };
        self.ensure_started().await?;

        let request = CancelQueryRequest::new(connection_id.to_string());
        let typed_payload = serialize_thrift_with_type(6, &request)?;
        let thrift_payload = &typed_payload[1..];
        let id_bytes = exec_id.as_bytes();
        let mut framed = Vec::with_capacity(1 + 4 + id_bytes.len() + thrift_payload.len());
        framed.push(25u8);
        framed.extend_from_slice(&(id_bytes.len() as u32).to_be_bytes());
        framed.extend_from_slice(id_bytes);
        framed.extend_from_slice(thrift_payload);

        let response_bytes = self.send_priority_database_request(&framed).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn begin_transaction(&self, connection_id: &str) -> Result<()> {
        self.ensure_started().await?;

        let request = BeginTransactionRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(7, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn commit_transaction(&self, connection_id: &str) -> Result<()> {
        self.ensure_started().await?;

        let request = CommitRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(8, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn rollback_transaction(&self, connection_id: &str) -> Result<()> {
        self.ensure_started().await?;

        let request = RollbackRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(9, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn check_driver(&self, driver_id: &str) -> Result<DriverInfo> {
        self.ensure_started().await?;

        let request = CheckDriverRequest::new(driver_id.to_string());
        let request_bytes = serialize_thrift_with_type(10, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn download_driver(&self, driver_id: &str) -> Result<DriverInfo> {
        self.ensure_started().await?;

        let request = DownloadDriverRequest::new(driver_id.to_string());
        let request_bytes = serialize_thrift_with_type(11, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn list_drivers(&self) -> Result<BridgeStatus> {
        self.ensure_started().await?;

        let request = ListDriversRequest::default();
        let request_bytes = serialize_thrift_with_type(12, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn get_metadata(
        &self,
        connection_id: &str,
        metadata_type: &str,
        schema: Option<&str>,
        table: Option<&str>,
    ) -> Result<QueryResult> {
        self.ensure_started().await?;

        let request = GetMetadataRequest::new(
            connection_id.to_string(),
            Some(metadata_type.to_string()),
            schema.map(|s| s.to_string()),
            table.map(|s| s.to_string()),
        );

        let request_bytes = serialize_thrift_with_type(13, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn list_plugins(
        &self,
        include_installed: bool,
        include_available: bool,
    ) -> Result<ListPluginsResponse> {
        self.ensure_started().await?;

        let request = ListPluginsRequest::new(Some(include_installed), Some(include_available));
        let request_bytes = serialize_thrift_with_type(14, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn download_plugin(
        &self,
        plugin_id: &str,
        version: Option<&str>,
    ) -> Result<DownloadPluginResponse> {
        self.ensure_started().await?;

        let request = DownloadPluginRequest::new(plugin_id.to_string(), version.map(|v| v.to_string()));
        let request_bytes = serialize_thrift_with_type(15, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn uninstall_plugin(&self, plugin_id: &str) -> Result<UninstallPluginResponse> {
        self.ensure_started().await?;

        let request = UninstallPluginRequest::new(plugin_id.to_string());
        let request_bytes = serialize_thrift_with_type(16, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn reinstall_plugin(
        &self,
        plugin_id: &str,
        version: Option<&str>,
    ) -> Result<ReinstallPluginResponse> {
        self.ensure_started().await?;

        let request = ReinstallPluginRequest::new(plugin_id.to_string(), version.map(|v| v.to_string()));
        let request_bytes = serialize_thrift_with_type(17, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn update_all_plugins(&self, dry_run: bool) -> Result<UpdateAllPluginsResponse> {
        self.ensure_started().await?;

        let request = UpdateAllPluginsRequest::new(Some(dry_run));
        let request_bytes = serialize_thrift_with_type(18, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn rollback_plugin(&self, plugin_id: &str) -> Result<RollbackPluginResponse> {
        self.ensure_started().await?;

        let request = RollbackPluginRequest::new(plugin_id.to_string());
        let request_bytes = serialize_thrift_with_type(19, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn list_plugin_backups(
        &self,
        plugin_id: Option<&str>,
    ) -> Result<ListPluginBackupsResponse> {
        self.ensure_started().await?;

        let request = ListPluginBackupsRequest::new(plugin_id.map(|s| s.to_string()));
        let request_bytes = serialize_thrift_with_type(20, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn reload_plugin(&self, plugin_path: &str) -> Result<ReloadPluginResponse> {
        self.ensure_started().await?;

        let request = ReloadPluginRequest::new(plugin_path.to_string());
        let request_bytes = serialize_thrift_with_type(21, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn reload_all_plugins(&self) -> Result<ReloadAllPluginsResponse> {
        self.ensure_started().await?;

        let request = ReloadAllPluginsRequest::default();
        let request_bytes = serialize_thrift_with_type(22, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    async fn send_json_request(
        &self,
        request_type: u8,
        payload: &serde_json::Value,
    ) -> Result<serde_json::Value> {
        self.ensure_started().await?;
        let body = serde_json::to_vec(payload)?;
        let mut request_bytes = Vec::with_capacity(1 + body.len());
        request_bytes.push(request_type);
        request_bytes.extend_from_slice(&body);
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_json_response(&response_bytes)
    }

    pub async fn disable_plugin(&self, plugin_id: &str) -> Result<serde_json::Value> {
        self.send_json_request(26, &serde_json::json!({ "plugin_id": plugin_id }))
            .await
    }

    pub async fn enable_plugin(&self, plugin_id: &str) -> Result<serde_json::Value> {
        self.send_json_request(27, &serde_json::json!({ "plugin_id": plugin_id }))
            .await
    }

    pub async fn unload_driver(&self, driver_id: &str) -> Result<serde_json::Value> {
        self.send_json_request(28, &serde_json::json!({ "driver_id": driver_id }))
            .await
    }

    pub async fn cleanup_unused_resources(
        &self,
        unload_plugins: bool,
        unload_drivers: bool,
        delete_driver_jars: bool,
        cleanup_backups: bool,
        dry_run: bool,
        min_idle_seconds: u64,
    ) -> Result<serde_json::Value> {
        self.send_json_request(
            29,
            &serde_json::json!({
                "unload_plugins": unload_plugins,
                "unload_drivers": unload_drivers,
                "delete_driver_jars": delete_driver_jars,
                "cleanup_backups": cleanup_backups,
                "dry_run": dry_run,
                "min_idle_seconds": min_idle_seconds,
            }),
        )
        .await
    }

    pub async fn list_loaded_resources(&self) -> Result<serde_json::Value> {
        self.send_json_request(30, &serde_json::json!({})).await
    }

    // ========================================================================
    // NoSQL Operations (type codes 100-199)
    // ========================================================================

    pub async fn nosql_connect(
        &self,
        connection_id: &str,
        driver: &str,
        url: &str,
        user: Option<&str>,
        password: Option<&str>,
        properties: BTreeMap<String, String>,
    ) -> Result<crate::generated::NoSqlConnectionInfo> {
        self.ensure_started().await?;

        let request = crate::generated::NoSqlConnectRequest::new(
            connection_id.to_string(),
            driver.to_string(),
            url.to_string(),
            user.map(|s| s.to_string()),
            password.map(|s| s.to_string()),
            properties,
            None::<bool>,
            None::<String>,
            None::<String>,
            None::<i32>,
            None::<i32>,
            None::<String>,
        );

        let request_bytes = serialize_thrift_with_type(100, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_disconnect(&self, connection_id: &str) -> Result<()> {
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(101, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn nosql_ping(&self, connection_id: &str) -> Result<()> {
        use super::nosql_thrift_helpers::parse_nosql_response_with;
        use super::nosql_thrift_helpers::parse_void_result;
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(102, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_void_result)
    }

    pub async fn nosql_list_drivers(&self) -> Result<Vec<crate::generated::NoSqlDriverInfo>> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_struct_list_result};
        self.ensure_started().await?;

        // listDrivers_args has no fields — use an empty struct
        let request_bytes = serialize_thrift_with_type(103, &crate::generated::ListDriversRequest::default())?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_list_result)
    }

    pub async fn nosql_list_databases(&self, connection_id: &str) -> Result<Vec<String>> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_string_list_result};
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(110, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_string_list_result)
    }

    pub async fn nosql_list_collections(
        &self,
        connection_id: &str,
        database: &str,
    ) -> Result<Vec<crate::generated::CollectionInfo>> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_struct_list_result, ConnIdDatabaseRequest};
        self.ensure_started().await?;

        let request = ConnIdDatabaseRequest {
            connection_id: connection_id.to_string(),
            database: database.to_string(),
        };
        let request_bytes = serialize_thrift_with_type(111, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_list_result)
    }

    pub async fn nosql_document_find(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        filter: Option<&str>,
        projection: Option<&str>,
        skip: i32,
        limit: i32,
    ) -> Result<crate::generated::DocumentResult> {
        self.ensure_started().await?;

        let request = crate::generated::DocumentFindRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            filter.map(|s| s.to_string()),
            projection.map(|s| s.to_string()),
            skip,
            limit,
        );

        let request_bytes = serialize_thrift_with_type(120, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_document_insert(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        documents: Vec<String>,
    ) -> Result<crate::generated::InsertResult> {
        self.ensure_started().await?;

        let request = crate::generated::DocumentInsertRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            documents,
        );

        let request_bytes = serialize_thrift_with_type(121, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_document_update(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        filter: &str,
        update: &str,
        multi: bool,
    ) -> Result<crate::generated::NoSqlUpdateResult> {
        self.ensure_started().await?;

        let request = crate::generated::DocumentUpdateRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            filter.to_string(),
            update.to_string(),
            multi,
        );

        let request_bytes = serialize_thrift_with_type(122, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_document_delete(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        filter: &str,
        multi: bool,
    ) -> Result<crate::generated::DeleteResult> {
        self.ensure_started().await?;

        let request = crate::generated::DocumentDeleteRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            filter.to_string(),
            multi,
        );

        let request_bytes = serialize_thrift_with_type(123, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_kv_get(
        &self,
        connection_id: &str,
        key: &str,
    ) -> Result<crate::generated::KeyValue> {
        self.ensure_started().await?;

        let request = crate::generated::KeyValueGetRequest::new(
            connection_id.to_string(),
            key.to_string(),
        );

        let request_bytes = serialize_thrift_with_type(130, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_kv_set(
        &self,
        connection_id: &str,
        key: &str,
        value: &str,
        ttl_seconds: Option<i64>,
    ) -> Result<()> {
        self.ensure_started().await?;

        let request = crate::generated::KeyValueSetRequest::new(
            connection_id.to_string(),
            key.to_string(),
            value.to_string(),
            ttl_seconds,
        );

        let request_bytes = serialize_thrift_with_type(131, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn nosql_kv_delete(
        &self,
        connection_id: &str,
        keys: Vec<String>,
    ) -> Result<crate::generated::DeleteResult> {
        self.ensure_started().await?;

        let request = crate::generated::KeyValueDeleteRequest::new(
            connection_id.to_string(),
            keys,
        );

        let request_bytes = serialize_thrift_with_type(132, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_kv_mget(
        &self,
        connection_id: &str,
        keys: Vec<String>,
    ) -> Result<Vec<Option<String>>> {
        self.ensure_started().await?;

        let request = crate::generated::KeyValueDeleteRequest::new(
            connection_id.to_string(),
            keys,
        );

        let request_bytes = serialize_thrift_with_type(138, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        let kv: crate::generated::KeyValue = parse_response(&response_bytes)?;
        let values: Vec<Option<String>> = serde_json::from_str(&kv.value)?;
        Ok(values)
    }

    pub async fn nosql_kv_exists(
        &self,
        connection_id: &str,
        keys: Vec<String>,
    ) -> Result<i64> {
        self.ensure_started().await?;

        let request = crate::generated::KeyValueDeleteRequest::new(
            connection_id.to_string(),
            keys,
        );

        let request_bytes = serialize_thrift_with_type(139, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        let kv: crate::generated::KeyValue = parse_response(&response_bytes)?;
        let count: i64 = kv.value.parse()?;
        Ok(count)
    }

    pub async fn nosql_kv_rename(
        &self,
        connection_id: &str,
        old_key: &str,
        new_key: &str,
    ) -> Result<()> {
        self.ensure_started().await?;

        let request = crate::generated::KeyValueDeleteRequest::new(
            connection_id.to_string(),
            vec![old_key.to_string(), new_key.to_string()],
        );

        let request_bytes = serialize_thrift_with_type(129, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    /// Send a validated collection operation as [OP, key, ...args], using
    /// the same list-of-strings envelope as MGET (no command-line re-parsing).
    pub(crate) async fn nosql_kv_collection(
        &self,
        connection_id: &str,
        parts: Vec<String>,
    ) -> Result<serde_json::Value> {
        self.ensure_started().await?;
        let request = crate::generated::KeyValueDeleteRequest::new(connection_id.to_string(), parts);
        let bytes = serialize_thrift_with_type(137, &request)?;
        let response = self.send_database_request(&bytes).await?;
        let value: crate::generated::KeyValue = parse_response(&response)?;
        Ok(serde_json::from_str(&value.value)?)
    }

    pub async fn nosql_kv_scan(
        &self,
        connection_id: &str,
        cursor: &str,
        pattern: Option<&str>,
        count: i32,
    ) -> Result<crate::generated::ScanResult> {
        self.ensure_started().await?;

        let request = crate::generated::KeyValueScanRequest::new(
            connection_id.to_string(),
            cursor.to_string(),
            pattern.map(|s| s.to_string()),
            count,
        );

        let request_bytes = serialize_thrift_with_type(133, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_kv_ttl(
        &self,
        connection_id: &str,
        key: &str,
    ) -> Result<i64> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_i64_result};
        self.ensure_started().await?;

        // KeyValueGetRequest has (field1: connection_id, field2: key) — binary compatible
        let request = crate::generated::KeyValueGetRequest::new(
            connection_id.to_string(),
            key.to_string(),
        );

        let request_bytes = serialize_thrift_with_type(134, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_i64_result)
    }

    pub async fn nosql_kv_expire(
        &self,
        connection_id: &str,
        key: &str,
        seconds: i64,
    ) -> Result<bool> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_bool_result, KvExpireRequest};
        self.ensure_started().await?;

        let request = KvExpireRequest {
            connection_id: connection_id.to_string(),
            key: key.to_string(),
            seconds,
        };

        let request_bytes = serialize_thrift_with_type(135, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_bool_result)
    }

    pub async fn nosql_kv_type(
        &self,
        connection_id: &str,
        key: &str,
    ) -> Result<String> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_string_result};
        self.ensure_started().await?;

        let request = crate::generated::KeyValueGetRequest::new(
            connection_id.to_string(),
            key.to_string(),
        );

        let request_bytes = serialize_thrift_with_type(136, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_string_result)
    }

    pub async fn nosql_graph_query(
        &self,
        connection_id: &str,
        query: &str,
        parameters: &str,
    ) -> Result<crate::generated::GraphResult> {
        self.ensure_started().await?;

        let request = crate::generated::GraphQueryRequest::new(
            connection_id.to_string(),
            query.to_string(),
            parameters.to_string(),
        );

        let request_bytes = serialize_thrift_with_type(142, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_graph_list_labels(&self, connection_id: &str) -> Result<Vec<String>> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_string_list_result};
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(140, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_string_list_result)
    }

    pub async fn nosql_graph_list_rel_types(&self, connection_id: &str) -> Result<Vec<String>> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_string_list_result};
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(141, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_string_list_result)
    }

    pub async fn nosql_graph_list_property_keys(&self, connection_id: &str) -> Result<Vec<String>> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_string_list_result};
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(147, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_string_list_result)
    }

    pub async fn nosql_graph_create_node(
        &self,
        connection_id: &str,
        labels: Vec<String>,
        properties: &str,
    ) -> Result<crate::generated::GraphNode> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_struct_result, GraphCreateNodeRequest};
        self.ensure_started().await?;

        let request = GraphCreateNodeRequest {
            connection_id: connection_id.to_string(),
            labels,
            properties: properties.to_string(),
        };

        let request_bytes = serialize_thrift_with_type(143, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_result)
    }

    pub async fn nosql_graph_create_relationship(
        &self,
        connection_id: &str,
        start_node_id: &str,
        end_node_id: &str,
        rel_type: &str,
        properties: &str,
    ) -> Result<crate::generated::GraphRelationship> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_struct_result, GraphCreateRelRequest};
        self.ensure_started().await?;

        let request = GraphCreateRelRequest {
            connection_id: connection_id.to_string(),
            start_node_id: start_node_id.to_string(),
            end_node_id: end_node_id.to_string(),
            rel_type: rel_type.to_string(),
            properties: properties.to_string(),
        };

        let request_bytes = serialize_thrift_with_type(144, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_result)
    }

    pub async fn nosql_graph_delete_node(
        &self,
        connection_id: &str,
        node_id: &str,
    ) -> Result<()> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_void_result};
        self.ensure_started().await?;

        // (field1: connection_id, field2: node_id) — same layout as KeyValueGetRequest
        let request = crate::generated::KeyValueGetRequest::new(
            connection_id.to_string(),
            node_id.to_string(),
        );

        let request_bytes = serialize_thrift_with_type(145, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_void_result)
    }

    pub async fn nosql_graph_delete_relationship(
        &self,
        connection_id: &str,
        relationship_id: &str,
    ) -> Result<()> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_void_result};
        self.ensure_started().await?;

        let request = crate::generated::KeyValueGetRequest::new(
            connection_id.to_string(),
            relationship_id.to_string(),
        );

        let request_bytes = serialize_thrift_with_type(146, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_void_result)
    }

    pub async fn nosql_document_aggregate(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        pipeline: Vec<String>,
    ) -> Result<String> {
        use super::nosql_thrift_helpers::{
            parse_nosql_response_with, parse_string_result, SingleStructArgs,
        };
        self.ensure_started().await?;
        let req = crate::generated::DocumentAggregateRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            pipeline,
        );
        let args = SingleStructArgs { request: req };
        let request_bytes = serialize_thrift_with_type(124, &args)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_string_result)
    }

    pub async fn nosql_list_indexes(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
    ) -> Result<Vec<crate::generated::MongoIndexInfo>> {
        use super::nosql_thrift_helpers::{
            parse_nosql_response_with, parse_struct_list_result, ThreeStringArgs,
        };
        self.ensure_started().await?;
        let args = ThreeStringArgs {
            f1: connection_id.to_string(),
            f2: database.to_string(),
            f3: collection.to_string(),
        };
        let request_bytes = serialize_thrift_with_type(125, &args)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_list_result)
    }

    pub async fn nosql_graph_get_node(
        &self,
        connection_id: &str,
        node_id: &str,
    ) -> Result<crate::generated::GraphNode> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_struct_result};
        self.ensure_started().await?;
        let request = crate::generated::KeyValueGetRequest::new(
            connection_id.to_string(),
            node_id.to_string(),
        );
        let request_bytes = serialize_thrift_with_type(148, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_result)
    }

    pub async fn nosql_graph_update_node(
        &self,
        connection_id: &str,
        node_id: &str,
        properties: &str,
    ) -> Result<crate::generated::GraphNode> {
        use super::nosql_thrift_helpers::{
            parse_nosql_response_with, parse_struct_result, ThreeStringArgs,
        };
        self.ensure_started().await?;
        let args = ThreeStringArgs {
            f1: connection_id.to_string(),
            f2: node_id.to_string(),
            f3: properties.to_string(),
        };
        let request_bytes = serialize_thrift_with_type(156, &args)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_result)
    }

    pub async fn nosql_graph_update_relationship(
        &self,
        connection_id: &str,
        relationship_id: &str,
        properties: &str,
    ) -> Result<crate::generated::GraphRelationship> {
        use super::nosql_thrift_helpers::{
            parse_nosql_response_with, parse_struct_result, ThreeStringArgs,
        };
        self.ensure_started().await?;
        let args = ThreeStringArgs {
            f1: connection_id.to_string(),
            f2: relationship_id.to_string(),
            f3: properties.to_string(),
        };
        let request_bytes = serialize_thrift_with_type(157, &args)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_result)
    }

    pub async fn nosql_graph_count_nodes(
        &self,
        connection_id: &str,
        label: Option<String>,
    ) -> Result<i64> {
        use super::nosql_thrift_helpers::{
            parse_i64_result, parse_nosql_response_with, ConnIdOptionalStringArgs,
        };
        self.ensure_started().await?;
        let args = ConnIdOptionalStringArgs {
            connection_id: connection_id.to_string(),
            optional_arg: label,
        };
        let request_bytes = serialize_thrift_with_type(158, &args)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_i64_result)
    }

    pub async fn nosql_graph_count_relationships(
        &self,
        connection_id: &str,
        rel_type: Option<String>,
    ) -> Result<i64> {
        use super::nosql_thrift_helpers::{
            parse_i64_result, parse_nosql_response_with, ConnIdOptionalStringArgs,
        };
        self.ensure_started().await?;
        let args = ConnIdOptionalStringArgs {
            connection_id: connection_id.to_string(),
            optional_arg: rel_type,
        };
        let request_bytes = serialize_thrift_with_type(159, &args)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_i64_result)
    }

    pub async fn nosql_vector_list_collections(
        &self,
        connection_id: &str,
    ) -> Result<Vec<crate::generated::VectorCollectionInfo>> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_struct_list_result};
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(150, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_nosql_response_with(&response_bytes, parse_struct_list_result)
    }

    pub(crate) async fn nosql_vector_lifecycle(&self, request: VectorLifecycleRequest) -> Result<()> {
        use super::nosql_thrift_helpers::{parse_nosql_response_with, parse_void_result};
        self.ensure_started().await?;
        let response = self.send_database_request(&request.0).await?;
        parse_nosql_response_with(&response, parse_void_result)
    }

    pub async fn nosql_vector_search(
        &self,
        connection_id: &str,
        collection: &str,
        query_vector: Vec<f64>,
        top_k: i32,
        filter: Option<&str>,
    ) -> Result<crate::generated::VectorSearchResult> {
        use thrift::OrderedFloat;
        self.ensure_started().await?;

        let ordered_vector: Vec<OrderedFloat<f64>> =
            query_vector.into_iter().map(OrderedFloat::from).collect();

        let request = crate::generated::VectorSearchRequest::new(
            connection_id.to_string(),
            collection.to_string(),
            ordered_vector,
            top_k,
            filter.map(|s| s.to_string()),
        );

        let request_bytes = serialize_thrift_with_type(154, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    pub async fn nosql_vector_insert(
        &self,
        connection_id: &str,
        collection: &str,
        ids: Vec<String>,
        vectors: Vec<Vec<f64>>,
        metadata: Vec<String>,
    ) -> Result<()> {
        use thrift::OrderedFloat;
        self.ensure_started().await?;

        let ordered_vectors: Vec<Vec<OrderedFloat<f64>>> = vectors
            .into_iter()
            .map(|v| v.into_iter().map(OrderedFloat::from).collect())
            .collect();

        let request = crate::generated::VectorInsertRequest::new(
            connection_id.to_string(),
            collection.to_string(),
            ids,
            ordered_vectors,
            metadata,
        );

        let request_bytes = serialize_thrift_with_type(153, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn nosql_vector_upsert(
        &self,
        connection_id: &str,
        collection: &str,
        ids: Vec<String>,
        vectors: Vec<Vec<f64>>,
        metadata: Vec<String>,
    ) -> Result<()> {
        use thrift::OrderedFloat;
        self.ensure_started().await?;

        let ordered_vectors: Vec<Vec<OrderedFloat<f64>>> = vectors
            .into_iter()
            .map(|v| v.into_iter().map(OrderedFloat::from).collect())
            .collect();

        let request = crate::generated::VectorInsertRequest::new(
            connection_id.to_string(),
            collection.to_string(),
            ids,
            ordered_vectors,
            metadata,
        );

        let request_bytes = serialize_thrift_with_type(161, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_void_response(&response_bytes)
    }

    pub async fn nosql_wide_column_query(
        &self,
        connection_id: &str,
        query: &str,
    ) -> Result<crate::generated::GraphResult> {
        self.ensure_started().await?;

        let request = crate::generated::GraphQueryRequest::new(
            connection_id.to_string(),
            query.to_string(),
            "{}".to_string(),
        );

        let request_bytes = serialize_thrift_with_type(162, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
    }

    /// Send a high-priority control request (such as query cancellation) over a
    /// dedicated socket without waiting on the regular query semaphore.
    pub async fn send_priority_database_request(&self, request_bytes: &[u8]) -> Result<Vec<u8>> {
        let mut client = SocketClient::new();
        client.ensure_connected(&self.socket_path).await?;
        client.send_raw(request_bytes).await?;
        client.receive_raw().await
    }

    pub async fn send_database_request(&self, request_bytes: &[u8]) -> Result<Vec<u8>> {
        self.send_database_request_checked(request_bytes, || async { Ok(()) })
            .await
    }

    pub async fn send_database_request_checked<F, Fut>(
        &self,
        request_bytes: &[u8],
        pre_send_check: F,
    ) -> Result<Vec<u8>>
    where
        F: FnOnce() -> Fut,
        Fut: std::future::Future<Output = Result<()>>,
    {
        let _permit = self.socket_semaphore.acquire().await?;
        let mut client = {
            let mut pool = self.socket_pool.lock().await;
            pool.pop()
        }
        .unwrap_or_else(SocketClient::new);

        if client.ensure_connected(&self.socket_path).await.is_err() {
            client = SocketClient::new();
            client.ensure_connected(&self.socket_path).await?;
        }

        if let Err(e) = pre_send_check().await {
            let mut pool = self.socket_pool.lock().await;
            if pool.len() < pool.capacity() {
                pool.push(client);
            }
            return Err(e);
        }

        let response = match client.send_raw(request_bytes).await {
            Ok(_) => client.receive_raw().await,
            Err(e) => Err(e),
        };

        match response {
            Ok(response_bytes) => {
                let mut pool = self.socket_pool.lock().await;
                let max_size = pool.capacity();
                if pool.len() < max_size {
                    pool.push(client);
                    if self.ipc_metrics {
                        tracing::debug!(
                            "Returned socket to pool (size: {}/{})",
                            pool.len(),
                            max_size
                        );
                    }
                }
                Ok(response_bytes)
            }
            Err(e) => Err(e),
        }
    }

    #[allow(dead_code)]
    pub async fn shutdown(&self) -> Result<()> {
        let mut bridge_guard = self.bridge.write().await;
        if let Some(bridge) = bridge_guard.take() {
            let _ = bridge.shutdown().await;
        }

        if self.socket_path.exists() {
            let _ = std::fs::remove_file(&self.socket_path);
        }

        self.socket_pool.lock().await.clear();

        Ok(())
    }

    pub async fn restart(&self) -> Result<()> {
        tracing::info!("Restarting Java bridge...");

        {
            let mut bridge_guard = self.bridge.write().await;
            if let Some(bridge) = bridge_guard.take() {
                tracing::info!("Shutting down existing Java bridge (pid: {})", bridge.pid());
                let _ = bridge.shutdown().await;
            }
            if self.socket_path.exists() {
                let _ = std::fs::remove_file(&self.socket_path);
            }
            self.socket_pool.lock().await.clear();
        }

        tokio::time::sleep(tokio::time::Duration::from_millis(100)).await;

        self.ensure_started().await?;

        tracing::info!("Java bridge restarted successfully");
        Ok(())
    }

    pub async fn is_running(&self) -> bool {
        let bridge_guard = self.bridge.read().await;
        bridge_guard.is_some()
    }

    pub async fn is_process_alive(&self) -> bool {
        let mut bridge_guard = self.bridge.write().await;
        if let Some(ref mut bridge) = *bridge_guard {
            bridge.is_running()
        } else {
            false
        }
    }

    pub async fn get_pid(&self) -> Option<u32> {
        let bridge_guard = self.bridge.read().await;
        bridge_guard.as_ref().map(|b| b.pid())
    }

    pub async fn has_socket(&self) -> bool {
        self.socket_path.exists()
    }
}

#[derive(Debug, Clone)]
pub struct BridgeError {
    pub code: String,
    pub message: String,
    pub sql_state: Option<String>,
}

impl std::fmt::Display for BridgeError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self.sql_state.as_deref() {
            Some(state) if !state.is_empty() => {
                write!(f, "{}: {} [SQLSTATE {}]", self.code, self.message, state)
            }
            _ => write!(f, "{}: {}", self.code, self.message),
        }
    }
}

impl std::error::Error for BridgeError {}

fn parse_response<T: TSerializable>(response_bytes: &[u8]) -> Result<T> {
    if response_bytes.is_empty() {
        return Err(anyhow::anyhow!("Empty response from Java bridge"));
    }

    let status = response_bytes[0];
    let payload = &response_bytes[1..];

    if status == 0 {
        deserialize_thrift(payload)
    } else {
        let error: DBearError = deserialize_thrift(payload)?;
        Err(BridgeError {
            code: error.code,
            message: error.message,
            sql_state: error.sql_state,
        }
        .into())
    }
}

fn parse_json_response(response_bytes: &[u8]) -> Result<serde_json::Value> {
    if response_bytes.is_empty() {
        return Err(anyhow::anyhow!("Empty response from Java bridge"));
    }

    let status = response_bytes[0];
    let payload = &response_bytes[1..];

    if status == 0 {
        let val: serde_json::Value = serde_json::from_slice(payload)?;
        Ok(val)
    } else {
        let error: DBearError = deserialize_thrift(payload)?;
        Err(BridgeError {
            code: error.code,
            message: error.message,
            sql_state: error.sql_state,
        }
        .into())
    }
}

fn parse_void_response(response_bytes: &[u8]) -> Result<()> {
    if response_bytes.is_empty() {
        return Err(anyhow::anyhow!("Empty response from Java bridge"));
    }

    let status = response_bytes[0];
    if status == 0 {
        Ok(())
    } else {
        let payload = &response_bytes[1..];
        if payload.is_empty() {
            return Err(anyhow::anyhow!("Unknown error from Java bridge"));
        }
        let error: DBearError = deserialize_thrift(payload)?;
        Err(BridgeError {
            code: error.code,
            message: error.message,
            sql_state: error.sql_state,
        }
        .into())
    }
}

fn build_jdbc_url(driver: &str, host: &str, port: i32, database: &str) -> String {
    match driver {
        "sqlite" => format!("jdbc:sqlite:{}", database),
        "h2" => format!("jdbc:h2:{}", database),
        "duckdb" => format!("jdbc:duckdb:{}", database),
        "postgresql" => {
            let p = if port > 0 { port } else { 5432 };
            format!("jdbc:postgresql://{}:{}/{}", host, p, database)
        }
        "mysql" => {
            let p = if port > 0 { port } else { 3306 };
            format!("jdbc:mysql://{}:{}/{}", host, p, database)
        }
        "mariadb" => {
            let p = if port > 0 { port } else { 3306 };
            format!("jdbc:mariadb://{}:{}/{}", host, p, database)
        }
        "clickhouse" => {
            let p = if port > 0 { port } else { 8123 };
            format!("jdbc:clickhouse://{}:{}/{}?compress=0", host, p, database)
        }
        "mssql" => {
            let p = if port > 0 { port } else { 1433 };
            format!("jdbc:sqlserver://{}:{};databaseName={};encrypt=false;trustServerCertificate=true", host, p, database)
        }
        "oracle" => {
            let p = if port > 0 { port } else { 1521 };
            format!("jdbc:oracle:thin:@{}:{}/{}", host, p, database)
        }
        _ => format!("jdbc:{}://{}:{}/{}", driver, host, port, database),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn vector_lifecycle_matches_java_argument_fields() {
        // Binary protocol: string fields 1 = connectionId and 2 = name/collection.
        let names = b"\x0b\x00\x01\x00\x00\x00\x01c\x0b\x00\x02\x00\x00\x00\x01v";
        let create = VectorLifecycleRequest::create("c", "v", 256, "cosine").unwrap();
        let dimension = b"\x08\x00\x03\x00\x00\x01\x00";
        let metric = b"\x0b\x00\x04\x00\x00\x00\x06COSINE\x00";
        assert_eq!(create.0, [&[151][..], names, dimension, metric].concat());

        let drop = VectorLifecycleRequest::drop_collection("c", "v").unwrap();
        assert_eq!(drop.0, [&[152][..], names, &[0]].concat());

        let ids = ["a b".to_string(), "한".to_string()];
        let delete = VectorLifecycleRequest::delete("c", "v", &ids).unwrap();
        let list = b"\x0f\x00\x03\x0b\x00\x00\x00\x02";
        let items = b"\x00\x00\x00\x03a b\x00\x00\x00\x03\xed\x95\x9c\x00";
        assert_eq!(delete.0, [&[155][..], names, list, items].concat());
    }

    #[tokio::test]
    #[ignore]
    async fn test_thrift_bridge_manager() {
        let manager = ThriftBridgeManager::new(
            "target/dbear-jdbc.jar".to_string(),
            "drivers/".to_string(),
        );

        assert!(!manager.is_running().await);
    }
}

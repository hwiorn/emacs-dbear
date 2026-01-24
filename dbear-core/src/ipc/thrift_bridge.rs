use anyhow::Result;
use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::Arc;
use thrift::protocol::TSerializable;
use tokio::sync::{Mutex, RwLock, Semaphore};

use super::process::JavaBridge;
use super::socket::SocketClient;
use super::thrift_transport::{deserialize_thrift, serialize_thrift_with_type};
use crate::generated::{
    BridgeStatus, CancelQueryRequest, CheckDriverRequest, ConnectRequest, ConnectionInfo,
    DBearError, DisconnectRequest, DownloadDriverRequest, DownloadPluginRequest,
    DownloadPluginResponse, DriverInfo, ExecuteQueryRequest, FetchMoreRequest, FetchMoreResult,
    GetMetadataRequest, ListDriversRequest, ListPluginsRequest, ListPluginsResponse, QueryResult,
    UninstallPluginRequest, UninstallPluginResponse, ReinstallPluginRequest, ReinstallPluginResponse,
    UpdateAllPluginsRequest, UpdateAllPluginsResponse, RollbackPluginRequest, RollbackPluginResponse,
    ListPluginBackupsRequest, ListPluginBackupsResponse, ReloadPluginRequest, ReloadPluginResponse,
    ReloadAllPluginsRequest, ReloadAllPluginsResponse,
};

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
        if bridge_guard.is_none() {
            tracing::info!("Starting Java bridge: {}", self.jar_path);

            let bridge = JavaBridge::spawn(
                &self.jar_path,
                &self.driver_path,
                &self.socket_path,
                self.dbeaver_plugins_path.as_deref(),
                self.plugin_path.as_deref(),
            )
            .await?;

            *bridge_guard = Some(bridge);
            tracing::info!("Java bridge started successfully");

            drop(bridge_guard);

            tokio::time::sleep(tokio::time::Duration::from_millis(500)).await;

            for attempt in 1..=5 {
                let mut client = SocketClient::new();
                match client.connect(&self.socket_path).await {
                    Ok(_) => {
                        tracing::info!("Connected to Java Unix socket");
                        break;
                    }
                    Err(e) => {
                        if attempt == 5 {
                            tracing::warn!(
                                "Failed to connect to Unix socket after 5 attempts: {}",
                                e
                            );
                        } else {
                            tracing::debug!(
                                "Socket connection attempt {} failed, retrying...",
                                attempt
                            );
                            tokio::time::sleep(tokio::time::Duration::from_millis(200)).await;
                        }
                    }
                }
            }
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
        fetch_size: i32,
        timeout_ms: Option<i64>,
    ) -> Result<QueryResult> {
        self.ensure_started().await?;

        let request = ExecuteQueryRequest::new(
            connection_id.to_string(),
            sql.to_string(),
            vec![],
            fetch_size,
            timeout_ms,
        );

        let request_bytes = serialize_thrift_with_type(4, &request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        parse_response(&response_bytes)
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

    async fn send_database_request(&self, request_bytes: &[u8]) -> Result<Vec<u8>> {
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
        }

        if self.socket_path.exists() {
            let _ = std::fs::remove_file(&self.socket_path);
        }

        self.socket_pool.lock().await.clear();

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
        Err(anyhow::anyhow!("{}: {}", error.code, error.message))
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
        Err(anyhow::anyhow!("{}: {}", error.code, error.message))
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

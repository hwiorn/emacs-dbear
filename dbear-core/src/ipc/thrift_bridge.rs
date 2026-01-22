use anyhow::Result;
use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::Arc;
use tokio::sync::RwLock;

use super::process::JavaBridge;
use super::socket::SocketClient;
use super::thrift_transport::{deserialize_thrift, serialize_thrift};
use crate::generated::{
    BridgeStatus, ConnectRequest, ConnectionInfo, DisconnectRequest, DriverInfo,
    ExecuteQueryRequest, FetchMoreRequest, FetchMoreResult, QueryResult, SqlParameter,
    CheckDriverRequest, DownloadDriverRequest, GetMetadataRequest,
};

#[derive(Debug, Clone)]
pub enum ThriftControlRequest {
    Ping,
    Shutdown { force: bool },
    GetBridgeStatus,
    ListDrivers,
}

#[derive(Debug, Clone)]
pub enum ThriftControlResponse {
    Pong { timestamp: i64 },
    BridgeStatus(BridgeStatus),
    Drivers(Vec<DriverInfo>),
    Success,
    Error { code: String, message: String },
}

pub struct ThriftBridgeManager {
    bridge: Arc<RwLock<Option<JavaBridge>>>,
    socket_client: Arc<RwLock<Option<SocketClient>>>,
    jar_path: String,
    driver_path: String,
    dbeaver_plugins_path: Option<String>,
    socket_path: PathBuf,
    use_thrift: bool,
}

impl ThriftBridgeManager {
    pub fn new(jar_path: String, driver_path: String) -> Self {
        let socket_path = std::env::temp_dir().join(format!("dbear-thrift-{}.sock", std::process::id()));

        Self {
            bridge: Arc::new(RwLock::new(None)),
            socket_client: Arc::new(RwLock::new(None)),
            jar_path,
            driver_path,
            dbeaver_plugins_path: None,
            socket_path,
            use_thrift: true,
        }
    }

    pub fn with_dbeaver_plugins(mut self, path: String) -> Self {
        self.dbeaver_plugins_path = Some(path);
        self
    }

    pub fn socket_path(&self) -> &PathBuf {
        &self.socket_path
    }

    pub async fn ensure_started(&self) -> Result<()> {
        let mut bridge_guard = self.bridge.write().await;
        if bridge_guard.is_none() {
            tracing::info!("Starting Java bridge (Thrift mode): {}", self.jar_path);

            let bridge = JavaBridge::spawn(
                &self.jar_path,
                &self.driver_path,
                &self.socket_path,
                self.dbeaver_plugins_path.as_deref(),
            )
            .await?;

            *bridge_guard = Some(bridge);
            tracing::info!("Java bridge started successfully (Thrift mode)");

            tokio::time::sleep(tokio::time::Duration::from_millis(500)).await;

            let mut socket_guard = self.socket_client.write().await;
            let mut client = SocketClient::new();
            match client.connect(&self.socket_path).await {
                Ok(_) => {
                    tracing::info!("Connected to Java Unix socket (Thrift mode)");
                    *socket_guard = Some(client);
                }
                Err(e) => {
                    tracing::warn!("Failed to connect to Unix socket: {}", e);
                }
            }
        }
        Ok(())
    }

    pub async fn connect(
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

        let request_bytes = serialize_thrift(&request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        let response: ConnectionInfo = deserialize_thrift(&response_bytes)?;
        Ok(response)
    }

    pub async fn disconnect(&self, connection_id: &str) -> Result<()> {
        self.ensure_started().await?;

        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift(&request)?;
        let _ = self.send_database_request(&request_bytes).await?;
        Ok(())
    }

    pub async fn execute_query(
        &self,
        connection_id: &str,
        sql: &str,
        parameters: Vec<SqlParameter>,
        fetch_size: i32,
    ) -> Result<QueryResult> {
        self.ensure_started().await?;

        let request = ExecuteQueryRequest::new(
            connection_id.to_string(),
            sql.to_string(),
            parameters,
            fetch_size,
        );

        let request_bytes = serialize_thrift(&request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        let response: QueryResult = deserialize_thrift(&response_bytes)?;
        Ok(response)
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

        let request_bytes = serialize_thrift(&request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        let response: FetchMoreResult = deserialize_thrift(&response_bytes)?;
        Ok(response)
    }

    pub async fn check_driver(&self, driver_id: &str) -> Result<DriverInfo> {
        self.ensure_started().await?;

        let request = CheckDriverRequest::new(driver_id.to_string());
        let request_bytes = serialize_thrift(&request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        let response: DriverInfo = deserialize_thrift(&response_bytes)?;
        Ok(response)
    }

    pub async fn download_driver(&self, driver_id: &str) -> Result<DriverInfo> {
        self.ensure_started().await?;

        let request = DownloadDriverRequest::new(driver_id.to_string());
        let request_bytes = serialize_thrift(&request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        let response: DriverInfo = deserialize_thrift(&response_bytes)?;
        Ok(response)
    }

    pub async fn get_metadata(
        &self,
        connection_id: &str,
        catalog: Option<&str>,
        schema: Option<&str>,
        table: Option<&str>,
    ) -> Result<Vec<u8>> {
        self.ensure_started().await?;

        let request = GetMetadataRequest::new(
            connection_id.to_string(),
            catalog.map(|s| s.to_string()),
            schema.map(|s| s.to_string()),
            table.map(|s| s.to_string()),
        );

        let request_bytes = serialize_thrift(&request)?;
        let response_bytes = self.send_database_request(&request_bytes).await?;
        Ok(response_bytes)
    }

    async fn send_database_request(&self, request_bytes: &[u8]) -> Result<Vec<u8>> {
        let mut socket_guard = self.socket_client.write().await;
        if let Some(ref mut client) = *socket_guard {
            client.send_raw(request_bytes).await?;
            let response_bytes = client.receive_raw().await?;
            Ok(response_bytes)
        } else {
            Err(anyhow::anyhow!(
                "Socket not connected. Database operations require socket connection."
            ))
        }
    }

    pub async fn shutdown(&self) -> Result<()> {
        let mut bridge_guard = self.bridge.write().await;
        if let Some(bridge) = bridge_guard.take() {
            let _ = bridge.shutdown().await;
        }

        let mut socket_guard = self.socket_client.write().await;
        *socket_guard = None;

        if self.socket_path.exists() {
            let _ = std::fs::remove_file(&self.socket_path);
        }

        Ok(())
    }

    pub async fn is_running(&self) -> bool {
        let bridge_guard = self.bridge.read().await;
        bridge_guard.is_some()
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

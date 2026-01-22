use anyhow::Result;
use std::path::PathBuf;
use std::sync::Arc;
use tokio::sync::RwLock;

use super::messages::{
    BridgeStatus, ConnectionInfo, ConnectionSummary, ControlRequest, ControlResponse,
    DriverInfo, SocketError, SocketRequest, SocketResponse,
};
use super::process::JavaBridge;
use super::socket::SocketClient;

pub struct BridgeManager {
    bridge: Arc<RwLock<Option<JavaBridge>>>,
    socket_client: Arc<RwLock<Option<SocketClient>>>,
    jar_path: String,
    driver_path: String,
    dbeaver_plugins_path: Option<String>,
    socket_path: PathBuf,
    request_counter: Arc<RwLock<u64>>,
}

impl BridgeManager {
    pub fn new(jar_path: String, driver_path: String) -> Self {
        let socket_path = std::env::temp_dir().join(format!("dbear-{}.sock", std::process::id()));

        Self {
            bridge: Arc::new(RwLock::new(None)),
            socket_client: Arc::new(RwLock::new(None)),
            jar_path,
            driver_path,
            dbeaver_plugins_path: None,
            socket_path,
            request_counter: Arc::new(RwLock::new(0)),
        }
    }
    
    pub fn with_dbeaver_plugins(mut self, path: String) -> Self {
        self.dbeaver_plugins_path = Some(path);
        self
    }

    pub fn socket_path(&self) -> &PathBuf {
        &self.socket_path
    }

    async fn next_request_id(&self) -> u64 {
        let mut counter = self.request_counter.write().await;
        *counter += 1;
        *counter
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
            ).await?;

            *bridge_guard = Some(bridge);
            tracing::info!("Java bridge started successfully");

            tokio::time::sleep(tokio::time::Duration::from_millis(500)).await;

            let mut socket_guard = self.socket_client.write().await;
            let mut client = SocketClient::new();
            match client.connect(&self.socket_path).await {
                Ok(_) => {
                    tracing::info!("Connected to Java Unix socket");
                    *socket_guard = Some(client);
                }
                Err(e) => {
                    tracing::warn!("Failed to connect to Unix socket: {}", e);
                }
            }
        }
        Ok(())
    }

    pub async fn control_request(&self, request: ControlRequest) -> Result<ControlResponse> {
        self.ensure_started().await?;

        let mut bridge_guard = self.bridge.write().await;
        if let Some(ref mut bridge) = *bridge_guard {
            let msgpack = rmp_serde::to_vec_named(&request)?;
            bridge.send_raw(&msgpack).await?;
            let response_bytes = bridge.receive_raw().await?;
            let response: ControlResponse = rmp_serde::from_slice(&response_bytes)?;
            Ok(response)
        } else {
            Err(anyhow::anyhow!("Java bridge not started"))
        }
    }

    pub async fn database_request(
        &self,
        request_type: &str,
        data: serde_json::Value,
    ) -> Result<SocketResponse> {
        self.ensure_started().await?;

        let mut socket_guard = self.socket_client.write().await;
        if let Some(ref mut client) = *socket_guard {
            let request_id = self.next_request_id().await;
            let request = SocketRequest {
                id: request_id,
                request_type: request_type.to_string(),
                data,
            };

            let msgpack = rmp_serde::to_vec_named(&request)?;
            client.send_raw(&msgpack).await?;
            let response_bytes = client.receive_raw().await?;
            let response: SocketResponse = rmp_serde::from_slice(&response_bytes)?;

            if response.id != request_id {
                tracing::warn!(
                    "Response ID mismatch: expected {}, got {}",
                    request_id,
                    response.id
                );
            }

            Ok(response)
        } else {
            Err(anyhow::anyhow!(
                "Socket not connected. Database operations require socket connection."
            ))
        }
    }

    pub async fn get_bridge_status(&self) -> Result<BridgeStatus> {
        let response = self.control_request(ControlRequest::GetBridgeStatus).await?;
        match response {
            ControlResponse::Success { data } => {
                let status: BridgeStatus = serde_json::from_value(data)?;
                Ok(status)
            }
            ControlResponse::Error { code, message } => {
                Err(anyhow::anyhow!("{}: {}", code, message))
            }
            _ => Err(anyhow::anyhow!("Unexpected response type")),
        }
    }

    pub async fn list_drivers(&self) -> Result<Vec<DriverInfo>> {
        let response = self.control_request(ControlRequest::ListDrivers).await?;
        match response {
            ControlResponse::Success { data } => {
                let drivers: Vec<DriverInfo> =
                    serde_json::from_value(data.get("drivers").cloned().unwrap_or_default())?;
                Ok(drivers)
            }
            ControlResponse::Error { code, message } => {
                Err(anyhow::anyhow!("{}: {}", code, message))
            }
            _ => Err(anyhow::anyhow!("Unexpected response type")),
        }
    }

    pub async fn check_driver(&self, driver_id: &str) -> Result<serde_json::Value> {
        let data = serde_json::json!({ "driver_id": driver_id });
        let response = self.database_request("check_driver", data).await?;
        
        if let Some(error) = response.error {
            return Err(anyhow::anyhow!("{}: {}", error.code, error.message));
        }
        
        Ok(response.data.unwrap_or(serde_json::json!({})))
    }

    pub async fn download_driver(&self, driver_id: &str) -> Result<serde_json::Value> {
        let data = serde_json::json!({ "driver_id": driver_id });
        let response = self.database_request("download_driver", data).await?;
        
        if let Some(error) = response.error {
            return Err(anyhow::anyhow!("{}: {}", error.code, error.message));
        }
        
        Ok(response.data.unwrap_or(serde_json::json!({})))
    }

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
        let data = serde_json::json!({
            "connection_id": connection_id,
            "driver": driver,
            "host": host,
            "port": port,
            "database": database,
            "user": user,
            "password": password,
        });

        let response = self.database_request("connect", data).await?;
        if let Some(error) = response.error {
            return Err(anyhow::anyhow!("{}: {}", error.code, error.message));
        }

        let data = response.data.ok_or_else(|| anyhow::anyhow!("No data in response"))?;
        let info: ConnectionInfo = serde_json::from_value(data.get("info").cloned().unwrap_or(data))?;
        Ok(info)
    }

    pub async fn disconnect(&self, connection_id: &str) -> Result<()> {
        let data = serde_json::json!({
            "connection_id": connection_id,
        });

        let response = self.database_request("disconnect", data).await?;
        if let Some(error) = response.error {
            return Err(anyhow::anyhow!("{}: {}", error.code, error.message));
        }
        Ok(())
    }

    pub async fn execute_query(
        &self,
        connection_id: &str,
        sql: &str,
        fetch_size: i32,
    ) -> Result<SocketResponse> {
        let data = serde_json::json!({
            "connection_id": connection_id,
            "sql": sql,
            "fetch_size": fetch_size,
        });

        self.database_request("execute_query", data).await
    }

    pub async fn fetch_more(
        &self,
        connection_id: &str,
        cursor_id: &str,
        fetch_size: i32,
    ) -> Result<SocketResponse> {
        let data = serde_json::json!({
            "connection_id": connection_id,
            "cursor_id": cursor_id,
            "fetch_size": fetch_size,
        });

        self.database_request("fetch_more", data).await
    }

    pub async fn get_metadata(
        &self,
        connection_id: &str,
        metadata_type: &str,
        schema: Option<&str>,
        table: Option<&str>,
    ) -> Result<SocketResponse> {
        let data = serde_json::json!({
            "connection_id": connection_id,
            "metadata_type": metadata_type,
            "schema": schema,
            "table": table,
        });

        self.database_request("get_metadata", data).await
    }

    pub async fn has_socket(&self) -> bool {
        let socket_guard = self.socket_client.read().await;
        socket_guard.is_some()
    }

    pub async fn shutdown(&self) -> Result<()> {
        let response = self
            .control_request(ControlRequest::Shutdown { force: Some(true) })
            .await;

        let mut bridge_guard = self.bridge.write().await;
        if let Some(bridge) = bridge_guard.take() {
            let _ = bridge.shutdown().await;
        }

        let mut socket_guard = self.socket_client.write().await;
        *socket_guard = None;

        if self.socket_path.exists() {
            let _ = std::fs::remove_file(&self.socket_path);
        }

        response.map(|_| ())
    }

    pub async fn restart(&self) -> Result<()> {
        tracing::info!("Restarting Java bridge...");

        {
            let mut socket_guard = self.socket_client.write().await;
            *socket_guard = None;
        }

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
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    #[ignore]
    async fn test_bridge_manager() {
        let manager = BridgeManager::new(
            "target/dbear-jdbc.jar".to_string(),
            "drivers/".to_string(),
        );

        assert!(!manager.is_running().await);
    }
}

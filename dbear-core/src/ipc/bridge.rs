use anyhow::Result;
use std::path::PathBuf;
use std::sync::Arc;
use tokio::sync::RwLock;

use super::messages::{JavaRequest, JavaResponse};
use super::process::JavaBridge;
use super::socket::{SocketClient, SocketMessage};

/// Manages the Java bridge process and Unix socket communication
pub struct BridgeManager {
    bridge: Arc<RwLock<Option<JavaBridge>>>,
    socket_client: Arc<RwLock<Option<SocketClient>>>,
    jar_path: String,
    driver_path: String,
    socket_path: PathBuf,
}

impl BridgeManager {
    pub fn new(jar_path: String, driver_path: String) -> Self {
        let socket_path = std::env::temp_dir().join(format!("dbear-{}.sock", std::process::id()));
        
        Self {
            bridge: Arc::new(RwLock::new(None)),
            socket_client: Arc::new(RwLock::new(None)),
            jar_path,
            driver_path,
            socket_path,
        }
    }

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
                    tracing::warn!("Failed to connect to Unix socket (will use stdio): {}", e);
                }
            }
        }
        Ok(())
    }

    pub async fn request(&self, request: JavaRequest) -> Result<JavaResponse> {
        self.ensure_started().await?;

        let mut bridge_guard = self.bridge.write().await;
        if let Some(ref mut bridge) = *bridge_guard {
            bridge.request(&request).await
        } else {
            Err(anyhow::anyhow!("Java bridge not started"))
        }
    }

    pub async fn socket_request(&self, msg_type: &str, data: Option<serde_json::Value>) -> Result<SocketMessage> {
        self.ensure_started().await?;

        let mut socket_guard = self.socket_client.write().await;
        if let Some(ref mut client) = *socket_guard {
            client.send_request(msg_type, data).await
        } else {
            Err(anyhow::anyhow!("Socket client not connected"))
        }
    }

    pub async fn has_socket(&self) -> bool {
        let socket_guard = self.socket_client.read().await;
        socket_guard.is_some()
    }

    pub async fn shutdown(&self) -> Result<()> {
        let mut bridge_guard = self.bridge.write().await;
        if let Some(bridge) = bridge_guard.take() {
            tracing::info!("Shutting down Java bridge");
            bridge.shutdown().await?;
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

    /// Restart the Java bridge process
    /// This will:
    /// 1. Disconnect the socket client
    /// 2. Shutdown the existing Java process
    /// 3. Clean up the socket file
    /// 4. Start a new Java process
    /// 5. Reconnect the socket client
    pub async fn restart(&self) -> Result<()> {
        tracing::info!("Restarting Java bridge...");

        // Step 1: Disconnect socket client
        {
            let mut socket_guard = self.socket_client.write().await;
            if socket_guard.is_some() {
                tracing::info!("Disconnecting socket client");
                *socket_guard = None;
            }
        }

        // Step 2: Shutdown existing bridge (this will kill the Java process via Drop)
        {
            let mut bridge_guard = self.bridge.write().await;
            if let Some(bridge) = bridge_guard.take() {
                tracing::info!("Shutting down existing Java bridge (pid: {})", bridge.pid());
                // Send shutdown command first for graceful termination
                let _ = bridge.shutdown().await;
            }
        }

        // Step 3: Clean up socket file
        if self.socket_path.exists() {
            tracing::info!("Removing socket file: {:?}", self.socket_path);
            if let Err(e) = std::fs::remove_file(&self.socket_path) {
                tracing::warn!("Failed to remove socket file: {}", e);
            }
        }

        // Small delay to ensure cleanup is complete
        tokio::time::sleep(tokio::time::Duration::from_millis(100)).await;

        // Step 4 & 5: Start new bridge and connect socket (via ensure_started)
        self.ensure_started().await?;

        tracing::info!("Java bridge restarted successfully");
        Ok(())
    }

    /// Check if the Java process is still alive
    pub async fn is_process_alive(&self) -> bool {
        let mut bridge_guard = self.bridge.write().await;
        if let Some(ref mut bridge) = *bridge_guard {
            bridge.is_running()
        } else {
            false
        }
    }

    /// Get the PID of the Java process (if running)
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

        let result = manager.ensure_started().await;
        assert!(result.is_ok());
        assert!(manager.is_running().await);

        manager.shutdown().await.unwrap();
        assert!(!manager.is_running().await);
    }
}

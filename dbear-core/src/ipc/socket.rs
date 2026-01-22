use anyhow::Result;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Arc;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use tokio::net::{UnixListener, UnixStream};
use tokio::sync::{oneshot, RwLock};
use rmp_serde;

#[derive(Debug, Serialize, Deserialize)]
pub struct SocketMessage {
    pub id: u64,
    #[serde(rename = "type")]
    pub msg_type: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub data: Option<serde_json::Value>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<SocketError>,
}

#[derive(Debug, Serialize, Deserialize)]
pub struct SocketError {
    pub code: String,
    pub message: String,
}

pub struct SocketServer {
    socket_path: PathBuf,
    pending_requests: Arc<RwLock<HashMap<u64, oneshot::Sender<SocketMessage>>>>,
}

impl SocketServer {
    pub fn new(socket_path: PathBuf) -> Self {
        Self {
            socket_path,
            pending_requests: Arc::new(RwLock::new(HashMap::new())),
        }
    }

    pub async fn start<F>(&self, handler: F) -> Result<()>
    where
        F: Fn(SocketMessage) -> SocketMessage + Send + Sync + Clone + 'static,
    {
        if self.socket_path.exists() {
            std::fs::remove_file(&self.socket_path)?;
        }

        let listener = UnixListener::bind(&self.socket_path)?;
        tracing::info!("Unix socket server listening on {:?}", self.socket_path);

        loop {
            match listener.accept().await {
                Ok((stream, _)) => {
                    let handler = handler.clone();
                    tokio::spawn(async move {
                        if let Err(e) = handle_connection(stream, handler).await {
                            tracing::error!("Connection error: {}", e);
                        }
                    });
                }
                Err(e) => {
                    tracing::error!("Accept error: {}", e);
                }
            }
        }
    }

    pub fn socket_path(&self) -> &PathBuf {
        &self.socket_path
    }
}

async fn handle_connection<F>(mut stream: UnixStream, handler: F) -> Result<()>
where
    F: Fn(SocketMessage) -> SocketMessage + Send + Sync,
{
    let (mut reader, mut writer) = stream.split();

    loop {
        let mut len_buf = [0u8; 4];
        match reader.read_exact(&mut len_buf).await {
            Ok(_) => {}
            Err(e) if e.kind() == std::io::ErrorKind::UnexpectedEof => {
                tracing::info!("Client disconnected");
                break;
            }
            Err(e) => return Err(e.into()),
        }

        let len = u32::from_le_bytes(len_buf) as usize;
        let mut data = vec![0u8; len];
        reader.read_exact(&mut data).await?;

        let request: SocketMessage = rmp_serde::from_slice(&data)?;
        tracing::debug!("Received request {}: {}", request.id, request.msg_type);

        let response = handler(request);

        let response_bytes = rmp_serde::to_vec_named(&response)?;
        let len = response_bytes.len() as u32;
        writer.write_all(&len.to_le_bytes()).await?;
        writer.write_all(&response_bytes).await?;
        writer.flush().await?;

        tracing::debug!("Sent response {}", response.id);
    }

    Ok(())
}

pub struct SocketClient {
    stream: Option<UnixStream>,
    next_request_id: Arc<RwLock<u64>>,
}

impl SocketClient {
    pub fn new() -> Self {
        Self {
            stream: None,
            next_request_id: Arc::new(RwLock::new(1)),
        }
    }

    pub async fn connect(&mut self, socket_path: &PathBuf) -> Result<()> {
        let stream = UnixStream::connect(socket_path).await?;
        self.stream = Some(stream);
        tracing::info!("Connected to Unix socket: {:?}", socket_path);
        Ok(())
    }

    pub async fn send_request(&mut self, msg_type: &str, data: Option<serde_json::Value>) -> Result<SocketMessage> {
        let stream = self.stream.as_mut().ok_or_else(|| anyhow::anyhow!("Not connected"))?;

        let request_id = {
            let mut id = self.next_request_id.write().await;
            let current = *id;
            *id += 1;
            current
        };

        let request = SocketMessage {
            id: request_id,
            msg_type: msg_type.to_string(),
            data,
            error: None,
        };

        let request_bytes = rmp_serde::to_vec_named(&request)?;
        let len = request_bytes.len() as u32;
        stream.write_all(&len.to_le_bytes()).await?;
        stream.write_all(&request_bytes).await?;
        stream.flush().await?;

        let mut len_buf = [0u8; 4];
        stream.read_exact(&mut len_buf).await?;
        let len = u32::from_le_bytes(len_buf) as usize;

        let mut response_bytes = vec![0u8; len];
        stream.read_exact(&mut response_bytes).await?;

        let response: SocketMessage = rmp_serde::from_slice(&response_bytes)?;
        Ok(response)
    }

    pub async fn ping(&mut self) -> Result<SocketMessage> {
        self.send_request("ping", None).await
    }

    pub async fn send_raw(&mut self, data: &[u8]) -> Result<()> {
        let stream = self
            .stream
            .as_mut()
            .ok_or_else(|| anyhow::anyhow!("Not connected"))?;

        let len = data.len() as u32;
        stream.write_all(&len.to_le_bytes()).await?;
        stream.write_all(data).await?;
        stream.flush().await?;
        Ok(())
    }

    pub async fn receive_raw(&mut self) -> Result<Vec<u8>> {
        let stream = self
            .stream
            .as_mut()
            .ok_or_else(|| anyhow::anyhow!("Not connected"))?;

        let mut len_buf = [0u8; 4];
        stream.read_exact(&mut len_buf).await?;
        let len = u32::from_le_bytes(len_buf) as usize;

        let mut data = vec![0u8; len];
        stream.read_exact(&mut data).await?;
        Ok(data)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_handler(request: SocketMessage) -> SocketMessage {
        match request.msg_type.as_str() {
            "ping" => SocketMessage {
                id: request.id,
                msg_type: "pong".to_string(),
                data: None,
                error: None,
            },
            "connect" => SocketMessage {
                id: request.id,
                msg_type: "connected".to_string(),
                data: Some(serde_json::json!({
                    "status": "ok",
                    "connection_id": request.data.as_ref()
                        .and_then(|d| d.get("connection_id"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("unknown")
                })),
                error: None,
            },
            _ => SocketMessage {
                id: request.id,
                msg_type: "error".to_string(),
                data: None,
                error: Some(SocketError {
                    code: "UNKNOWN_REQUEST".to_string(),
                    message: format!("Unknown request type: {}", request.msg_type),
                }),
            },
        }
    }

    #[tokio::test]
    async fn test_socket_ping() {
        let socket_path = PathBuf::from("/tmp/dbear-test-ping.sock");
        let _ = std::fs::remove_file(&socket_path);

        let server = SocketServer::new(socket_path.clone());
        let server_handle = tokio::spawn(async move {
            let _ = server.start(test_handler).await;
        });

        tokio::time::sleep(tokio::time::Duration::from_millis(100)).await;

        let mut client = SocketClient::new();
        client.connect(&socket_path).await.unwrap();

        let response = client.ping().await.unwrap();
        assert_eq!(response.msg_type, "pong");
        assert_eq!(response.id, 1);

        server_handle.abort();
        let _ = std::fs::remove_file(&socket_path);
    }

    #[tokio::test]
    async fn test_socket_connect() {
        let socket_path = PathBuf::from("/tmp/dbear-test-connect.sock");
        let _ = std::fs::remove_file(&socket_path);

        let server = SocketServer::new(socket_path.clone());
        let server_handle = tokio::spawn(async move {
            let _ = server.start(test_handler).await;
        });

        tokio::time::sleep(tokio::time::Duration::from_millis(100)).await;

        let mut client = SocketClient::new();
        client.connect(&socket_path).await.unwrap();

        let response = client.send_request("connect", Some(serde_json::json!({
            "connection_id": "test-conn-1",
            "driver": "sqlite",
            "database": ":memory:"
        }))).await.unwrap();

        assert_eq!(response.msg_type, "connected");
        assert!(response.data.is_some());

        server_handle.abort();
        let _ = std::fs::remove_file(&socket_path);
    }
}

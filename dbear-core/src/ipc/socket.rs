use anyhow::Result;
use std::path::PathBuf;
use tokio::io::{AsyncReadExt, AsyncWriteExt};
#[cfg(unix)]
use tokio::net::UnixStream;
#[cfg(windows)]
use tokio::net::TcpStream;

#[cfg(unix)]
type IpcStream = UnixStream;
#[cfg(windows)]
type IpcStream = TcpStream;

/// Local IPC socket client for Thrift communication with Java bridge.
/// Uses Unix domain sockets on Unix and loopback TCP (via endpoint file) on Windows.
/// Uses length-prefixed binary protocol: [4-byte LE length][payload]
pub struct SocketClient {
    stream: Option<IpcStream>,
}

impl SocketClient {
    pub fn new() -> Self {
        Self { stream: None }
    }

    pub async fn ensure_connected(&mut self, socket_path: &PathBuf) -> Result<()> {
        if self.stream.is_none() {
            self.connect(socket_path).await?;
        }
        Ok(())
    }

    #[cfg(unix)]
    pub async fn connect(&mut self, socket_path: &PathBuf) -> Result<()> {
        let stream = UnixStream::connect(socket_path).await?;
        self.stream = Some(stream);
        tracing::info!("Connected to Unix socket: {:?}", socket_path);
        Ok(())
    }

    #[cfg(windows)]
    pub async fn connect(&mut self, socket_path: &PathBuf) -> Result<()> {
        let addr = std::fs::read_to_string(socket_path)?.trim().to_string();
        let stream = TcpStream::connect(&addr).await?;
        let _ = stream.set_nodelay(true);
        self.stream = Some(stream);
        tracing::info!("Connected to loopback IPC socket {} ({:?})", addr, socket_path);
        Ok(())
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

impl Default for SocketClient {
    fn default() -> Self {
        Self::new()
    }
}

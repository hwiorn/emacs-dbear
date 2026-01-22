use anyhow::Result;
use std::path::PathBuf;
use tokio::io::{AsyncBufReadExt, AsyncReadExt, AsyncWriteExt, BufReader, BufWriter};
use tokio::process::{Child, Command};

use super::messages::{JavaRequest, JavaResponse};

pub struct JavaBridge {
    child: Child,
    stdin: BufWriter<tokio::process::ChildStdin>,
    stdout: BufReader<tokio::process::ChildStdout>,
    pid: u32,
}

impl Drop for JavaBridge {
    fn drop(&mut self) {
        if let Ok(None) = self.child.try_wait() {
            tracing::info!("Killing Java bridge process (pid: {})", self.pid);
            let _ = self.child.start_kill();
        }
    }
}

impl JavaBridge {
    pub async fn spawn(
        jar_path: &str, 
        driver_path: &str, 
        socket_path: &PathBuf,
        dbeaver_plugins_path: Option<&str>,
    ) -> Result<Self> {
        tracing::info!("Spawning Java bridge with JAR: {}", jar_path);
        tracing::info!("Driver path: {}", driver_path);
        tracing::info!("Socket path: {:?}", socket_path);
        if let Some(plugins) = dbeaver_plugins_path {
            tracing::info!("DBeaver plugins path: {}", plugins);
        }
        
        if !std::path::Path::new(jar_path).exists() {
            return Err(anyhow::anyhow!("JAR file not found: {}", jar_path));
        }
        
        let socket_path_str = socket_path.to_str()
            .ok_or_else(|| anyhow::anyhow!("Invalid socket path"))?;
        
        let mut args = vec![
            "-jar".to_string(), jar_path.to_string(), 
            "--driver-path".to_string(), driver_path.to_string(),
            "--socket-path".to_string(), socket_path_str.to_string(),
        ];
        
        if let Some(plugins) = dbeaver_plugins_path {
            args.push("--dbeaver-plugins".to_string());
            args.push(plugins.to_string());
        }
        
        let mut child = Command::new("java")
            .args(&args)
            .stdin(std::process::Stdio::piped())
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .spawn()
            .map_err(|e| anyhow::anyhow!("Failed to spawn Java process: {}", e))?;

        let stdin = BufWriter::new(child.stdin.take().expect("stdin not captured"));
        let stdout = BufReader::new(child.stdout.take().expect("stdout not captured"));
        
        if let Some(stderr) = child.stderr.take() {
            tokio::spawn(async move {
                let mut reader = BufReader::new(stderr);
                let mut line = String::new();
                loop {
                    line.clear();
                    match reader.read_line(&mut line).await {
                        Ok(0) => break,
                        Ok(_) => tracing::debug!("[Java] {}", line.trim()),
                        Err(_) => break,
                    }
                }
            });
        }
        
        tokio::time::sleep(tokio::time::Duration::from_millis(500)).await;
        
        let pid = child.id().unwrap_or(0);
        
        match child.try_wait() {
            Ok(Some(status)) => {
                return Err(anyhow::anyhow!("Java process exited immediately with status: {}", status));
            }
            Ok(None) => {
                tracing::info!("Java bridge process started successfully (pid: {})", pid);
            }
            Err(e) => {
                return Err(anyhow::anyhow!("Failed to check Java process status: {}", e));
            }
        }

        Ok(Self { child, stdin, stdout, pid })
    }
    
    pub fn pid(&self) -> u32 {
        self.pid
    }
    
    pub fn is_running(&mut self) -> bool {
        matches!(self.child.try_wait(), Ok(None))
    }

    pub async fn send_request(&mut self, request: &JavaRequest) -> Result<()> {
        let msgpack = rmp_serde::to_vec_named(request)?;
        let len = msgpack.len() as u32;
        self.stdin.write_all(&len.to_le_bytes()).await?;
        self.stdin.write_all(&msgpack).await?;
        self.stdin.flush().await?;
        Ok(())
    }

    pub async fn receive_response(&mut self) -> Result<JavaResponse> {
        let mut len_buf = [0u8; 4];
        self.stdout.read_exact(&mut len_buf).await?;
        let len = u32::from_le_bytes(len_buf) as usize;

        let mut buffer = vec![0u8; len];
        self.stdout.read_exact(&mut buffer).await?;
        
        let response: JavaResponse = rmp_serde::from_slice(&buffer)?;
        Ok(response)
    }

    pub async fn request(&mut self, request: &JavaRequest) -> Result<JavaResponse> {
        self.send_request(request).await?;
        self.receive_response().await
    }

    pub async fn send_raw(&mut self, data: &[u8]) -> Result<()> {
        let len = data.len() as u32;
        self.stdin.write_all(&len.to_le_bytes()).await?;
        self.stdin.write_all(data).await?;
        self.stdin.flush().await?;
        Ok(())
    }

    pub async fn receive_raw(&mut self) -> Result<Vec<u8>> {
        let mut len_buf = [0u8; 4];
        self.stdout.read_exact(&mut len_buf).await?;
        let len = u32::from_le_bytes(len_buf) as usize;

        let mut buffer = vec![0u8; len];
        self.stdout.read_exact(&mut buffer).await?;
        Ok(buffer)
    }

    pub async fn shutdown(mut self) -> Result<()> {
        let _ = self.send_request(&JavaRequest::Shutdown).await;
        self.child.kill().await?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    #[ignore]
    async fn test_java_bridge_spawn() {
        let socket_path = std::env::temp_dir().join("test.sock");
        let result = JavaBridge::spawn("target/dbear-jdbc.jar", "drivers/", &socket_path, None).await;
        assert!(result.is_err());
    }
}

use anyhow::Result;
use std::path::PathBuf;
use tokio::io::{AsyncBufReadExt, BufReader};
use tokio::process::{Child, Command};

pub struct JavaBridge {
    child: Child,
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
        plugin_path: Option<&str>,
    ) -> Result<Self> {
        tracing::info!("Spawning Java bridge with JAR: {}", jar_path);
        tracing::info!("Driver path: {}", driver_path);
        tracing::info!("Socket path: {:?}", socket_path);
        if let Some(plugins) = dbeaver_plugins_path {
            tracing::info!("DBeaver plugins path: {}", plugins);
        }
        if let Some(plugins) = plugin_path {
            tracing::info!("Plugin path: {}", plugins);
        }

        if !std::path::Path::new(jar_path).exists() {
            return Err(anyhow::anyhow!("JAR file not found: {}", jar_path));
        }

        let socket_path_str = socket_path
            .to_str()
            .ok_or_else(|| anyhow::anyhow!("Invalid socket path"))?;

        let mut args = vec![
            "-jar".to_string(),
            jar_path.to_string(),
            "--driver-path".to_string(),
            driver_path.to_string(),
            "--socket-path".to_string(),
            socket_path_str.to_string(),
        ];

        if let Some(plugins) = dbeaver_plugins_path {
            args.push("--dbeaver-plugins".to_string());
            args.push(plugins.to_string());
        }

        if let Some(plugins) = plugin_path {
            args.push("--plugin-path".to_string());
            args.push(plugins.to_string());
        }

        let mut child = Command::new("java")
            .args(&args)
            .stdin(std::process::Stdio::piped())
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .spawn()
            .map_err(|e| anyhow::anyhow!("Failed to spawn Java process: {}", e))?;

        if let Some(stdout) = child.stdout.take() {
            tokio::spawn(async move {
                let mut reader = BufReader::new(stdout);
                let mut buf = Vec::new();
                loop {
                    buf.clear();
                    match reader.read_until(b'\n', &mut buf).await {
                        Ok(0) => break,
                        Ok(_) => {
                            let line = String::from_utf8_lossy(&buf);
                            let trimmed = line.trim();
                            if !trimmed.is_empty() {
                                tracing::debug!("[Java stdout] {}", trimmed);
                            }
                        }
                        Err(_) => break,
                    }
                }
            });
        }

        if let Some(stderr) = child.stderr.take() {
            tokio::spawn(async move {
                let mut reader = BufReader::new(stderr);
                let mut buf = Vec::new();
                loop {
                    buf.clear();
                    match reader.read_until(b'\n', &mut buf).await {
                        Ok(0) => break,
                        Ok(_) => tracing::debug!("[Java] {}", String::from_utf8_lossy(&buf).trim()),
                        Err(_) => break,
                    }
                }
            });
        }

        tokio::time::sleep(tokio::time::Duration::from_millis(500)).await;

        let pid = child.id().unwrap_or(0);

        match child.try_wait() {
            Ok(Some(status)) => {
                return Err(anyhow::anyhow!(
                    "Java process exited immediately with status: {}",
                    status
                ));
            }
            Ok(None) => {
                tracing::info!("Java bridge process started successfully (pid: {})", pid);
            }
            Err(e) => {
                return Err(anyhow::anyhow!(
                    "Failed to check Java process status: {}",
                    e
                ));
            }
        }

        Ok(Self { child, pid })
    }

    pub fn pid(&self) -> u32 {
        self.pid
    }

    pub fn is_running(&mut self) -> bool {
        matches!(self.child.try_wait(), Ok(None))
    }

    pub async fn shutdown(mut self) -> Result<()> {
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
        let result = JavaBridge::spawn("target/dbear-jdbc.jar", "drivers/", &socket_path, None, None).await;
        assert!(result.is_err());
    }
}

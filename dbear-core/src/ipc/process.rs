use anyhow::Result;
use tokio::io::{AsyncReadExt, AsyncWriteExt, BufReader, BufWriter};
use tokio::process::{Child, Command};

pub struct JavaBridge {
    child: Child,
    stdin: BufWriter<tokio::process::ChildStdin>,
    stdout: BufReader<tokio::process::ChildStdout>,
}

impl JavaBridge {
    pub async fn spawn(jar_path: &str, driver_path: &str) -> Result<Self> {
        let mut child = Command::new("java")
            .args(["-jar", jar_path, "--driver-path", driver_path])
            .stdin(std::process::Stdio::piped())
            .stdout(std::process::Stdio::piped())
            .stderr(std::process::Stdio::piped())
            .spawn()?;

        let stdin = BufWriter::new(child.stdin.take().expect("stdin not captured"));
        let stdout = BufReader::new(child.stdout.take().expect("stdout not captured"));

        Ok(Self { child, stdin, stdout })
    }

    pub async fn send(&mut self, data: &[u8]) -> Result<()> {
        let len = data.len() as u32;
        self.stdin.write_all(&len.to_le_bytes()).await?;
        self.stdin.write_all(data).await?;
        self.stdin.flush().await?;
        Ok(())
    }

    pub async fn receive(&mut self) -> Result<Vec<u8>> {
        let mut len_buf = [0u8; 4];
        self.stdout.read_exact(&mut len_buf).await?;
        let len = u32::from_le_bytes(len_buf) as usize;

        let mut buffer = vec![0u8; len];
        self.stdout.read_exact(&mut buffer).await?;
        Ok(buffer)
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
        let result = JavaBridge::spawn("target/dbear-jdbc.jar", "drivers/").await;
        assert!(result.is_err());
    }
}

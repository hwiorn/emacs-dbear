use anyhow::Result;
use serde::{Deserialize, Serialize};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader, BufWriter};

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum Request {
    #[serde(rename = "connect")]
    Connect {
        id: String,
        driver: String,
        host: Option<String>,
        port: Option<u16>,
        database: String,
        user: Option<String>,
        password: Option<String>,
    },
    #[serde(rename = "disconnect")]
    Disconnect { connection_id: String },
    #[serde(rename = "query")]
    Query {
        connection_id: String,
        sql: String,
        params: Option<Vec<serde_json::Value>>,
    },
    #[serde(rename = "metadata")]
    Metadata {
        connection_id: String,
        metadata_type: String,
    },
    #[serde(rename = "ping")]
    Ping,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum Response {
    #[serde(rename = "success")]
    Success { data: serde_json::Value },
    #[serde(rename = "error")]
    Error { code: String, message: String },
    #[serde(rename = "pong")]
    Pong,
}

pub async fn run_message_loop() -> Result<()> {
    let stdin = tokio::io::stdin();
    let stdout = tokio::io::stdout();
    
    let mut reader = BufReader::new(stdin);
    let mut writer = BufWriter::new(stdout);
    
    let mut line = String::new();
    
    loop {
        line.clear();
        let bytes_read = reader.read_line(&mut line).await?;
        
        if bytes_read == 0 {
            break;
        }
        
        let response = match process_request(&line).await {
            Ok(resp) => resp,
            Err(e) => Response::Error {
                code: "INTERNAL_ERROR".to_string(),
                message: e.to_string(),
            },
        };
        
        let response_bytes = rmp_serde::to_vec(&response)?;
        let len = response_bytes.len() as u32;
        writer.write_all(&len.to_le_bytes()).await?;
        writer.write_all(&response_bytes).await?;
        writer.flush().await?;
    }
    
    Ok(())
}

async fn process_request(line: &str) -> Result<Response> {
    let request: Request = serde_json::from_str(line.trim())?;
    
    match request {
        Request::Ping => Ok(Response::Pong),
        Request::Connect { id, driver, host, port, database, user, password } => {
            tracing::info!("Connect request: {} -> {}", id, driver);
            Ok(Response::Success {
                data: serde_json::json!({
                    "connection_id": id,
                    "status": "connected"
                }),
            })
        }
        Request::Disconnect { connection_id } => {
            tracing::info!("Disconnect request: {}", connection_id);
            Ok(Response::Success {
                data: serde_json::json!({ "status": "disconnected" }),
            })
        }
        Request::Query { connection_id, sql, params } => {
            tracing::info!("Query request: {} -> {}", connection_id, sql);
            Ok(Response::Success {
                data: serde_json::json!({
                    "columns": [],
                    "rows": [],
                    "row_count": 0
                }),
            })
        }
        Request::Metadata { connection_id, metadata_type } => {
            tracing::info!("Metadata request: {} -> {}", connection_id, metadata_type);
            Ok(Response::Success {
                data: serde_json::json!({ "metadata": {} }),
            })
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_request_serialization() {
        let request = Request::Ping;
        let json = serde_json::to_string(&request).unwrap();
        assert!(json.contains("ping"));
    }

    #[test]
    fn test_response_serialization() {
        let response = Response::Pong;
        let bytes = rmp_serde::to_vec(&response).unwrap();
        assert!(!bytes.is_empty());
    }
}

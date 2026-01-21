use serde::{Deserialize, Serialize};
use std::collections::HashMap;

// ============================================================================
// Control Messages (Stdio - process lifecycle)
// ============================================================================

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum ControlRequest {
    #[serde(rename = "ping")]
    Ping,
    #[serde(rename = "shutdown")]
    Shutdown { force: Option<bool> },
    #[serde(rename = "get_bridge_status")]
    GetBridgeStatus,
    #[serde(rename = "list_drivers")]
    ListDrivers,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum ControlResponse {
    #[serde(rename = "pong")]
    Pong { timestamp: i64 },
    #[serde(rename = "success")]
    Success { data: serde_json::Value },
    #[serde(rename = "error")]
    Error { code: String, message: String },
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct BridgeStatus {
    pub pid: i64,
    pub uptime_seconds: i64,
    pub memory_used_bytes: i64,
    pub loaded_drivers: Vec<DriverInfo>,
    pub active_connections: Vec<ConnectionSummary>,
    pub socket_listening: bool,
    pub socket_path: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DriverInfo {
    pub id: String,
    pub name: String,
    pub version: String,
    pub class_name: String,
    pub available: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ConnectionSummary {
    pub connection_id: String,
    pub driver: String,
    pub database: String,
    pub state: String,
    pub connected_at: i64,
    pub last_used_at: i64,
}

// ============================================================================
// Database Messages (Socket - all DB operations)
// ============================================================================

#[derive(Debug, Serialize, Deserialize)]
pub struct SocketRequest {
    pub id: u64,
    #[serde(rename = "type")]
    pub request_type: String,
    pub data: serde_json::Value,
}

#[derive(Debug, Serialize, Deserialize)]
pub struct SocketResponse {
    pub id: u64,
    #[serde(rename = "type")]
    pub response_type: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub data: Option<serde_json::Value>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<SocketError>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SocketError {
    pub code: String,
    pub message: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub sql_state: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ConnectionInfo {
    pub connection_id: String,
    pub driver: String,
    pub database: String,
    pub host: String,
    pub port: i32,
    pub user: Option<String>,
    pub state: String,
    pub connected_at: i64,
    pub last_used_at: i64,
    pub database_product_name: Option<String>,
    pub database_product_version: Option<String>,
    pub auto_commit: bool,
    pub transaction_isolation: String,
    pub active_statements: i32,
    pub has_result_set: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QueryResult {
    pub connection_id: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub query_result: Option<QueryResultData>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub update_result: Option<UpdateResult>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct QueryResultData {
    pub columns: Vec<ColumnMeta>,
    pub rows: Vec<Vec<serde_json::Value>>,
    pub row_count: i32,
    pub has_more: bool,
    pub cursor_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct UpdateResult {
    pub affected_rows: i64,
    #[serde(default)]
    pub generated_keys: Vec<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ColumnMeta {
    pub name: String,
    pub label: String,
    pub type_name: String,
    pub sql_type: i32,
    pub nullable: bool,
    pub precision: i32,
    pub scale: i32,
    pub auto_increment: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FetchMoreResult {
    pub connection_id: String,
    pub rows: Vec<Vec<serde_json::Value>>,
    pub row_count: i32,
    pub has_more: bool,
}

// ============================================================================
// Legacy types (for backward compatibility during migration)
// ============================================================================

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum JavaRequest {
    #[serde(rename = "connect")]
    Connect {
        connection_id: String,
        driver: String,
        url: String,
        user: Option<String>,
        password: Option<String>,
        properties: HashMap<String, String>,
    },
    #[serde(rename = "disconnect")]
    Disconnect { connection_id: String },
    #[serde(rename = "execute_query")]
    ExecuteQuery {
        connection_id: String,
        sql: String,
        parameters: Vec<SqlParameter>,
        fetch_size: u32,
    },
    #[serde(rename = "ping")]
    Ping,
    #[serde(rename = "shutdown")]
    Shutdown,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum JavaResponse {
    #[serde(rename = "success")]
    Success { data: serde_json::Value },
    #[serde(rename = "error")]
    Error {
        code: String,
        message: String,
        sql_state: Option<String>,
    },
    #[serde(rename = "pong")]
    Pong,
}

#[derive(Debug, Serialize, Deserialize)]
#[serde(tag = "type")]
pub enum SqlParameter {
    #[serde(rename = "null")]
    Null,
    #[serde(rename = "boolean")]
    Boolean { value: bool },
    #[serde(rename = "int")]
    Int { value: i32 },
    #[serde(rename = "long")]
    Long { value: i64 },
    #[serde(rename = "double")]
    Double { value: f64 },
    #[serde(rename = "string")]
    String { value: String },
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_control_request_serialization() {
        let request = ControlRequest::Ping;
        let json = serde_json::to_string(&request).unwrap();
        assert!(json.contains("\"type\":\"ping\""));
    }

    #[test]
    fn test_socket_request_serialization() {
        let request = SocketRequest {
            id: 1,
            request_type: "connect".to_string(),
            data: serde_json::json!({
                "connection_id": "test-1",
                "driver": "sqlite",
                "database": ":memory:"
            }),
        };
        let json = serde_json::to_string(&request).unwrap();
        assert!(json.contains("\"id\":1"));
        assert!(json.contains("\"type\":\"connect\""));
    }
}

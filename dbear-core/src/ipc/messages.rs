//! JSON message types for Rust <-> Java communication

use serde::{Deserialize, Serialize};
use std::collections::HashMap;

/// Request from Rust to Java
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
    #[serde(rename = "test_connection")]
    TestConnection {
        driver: String,
        url: String,
        user: Option<String>,
        password: Option<String>,
        properties: HashMap<String, String>,
    },
    #[serde(rename = "execute_query")]
    ExecuteQuery {
        connection_id: String,
        sql: String,
        parameters: Vec<SqlParameter>,
        fetch_size: u32,
    },
    #[serde(rename = "fetch_more")]
    FetchMore {
        connection_id: String,
        fetch_size: u32,
    },
    #[serde(rename = "execute_update")]
    ExecuteUpdate {
        connection_id: String,
        sql: String,
        parameters: Vec<SqlParameter>,
    },
    #[serde(rename = "cancel_query")]
    CancelQuery { connection_id: String },
    #[serde(rename = "get_metadata")]
    GetMetadata {
        connection_id: String,
        metadata_type: MetadataType,
        catalog: Option<String>,
        schema: Option<String>,
        table: Option<String>,
    },
    #[serde(rename = "get_completions")]
    GetCompletions {
        connection_id: String,
        catalog: Option<String>,
        schema: Option<String>,
    },
    #[serde(rename = "ping")]
    Ping,
    #[serde(rename = "shutdown")]
    Shutdown,
}

/// Response from Java to Rust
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
pub enum MetadataType {
    #[serde(rename = "catalogs")]
    Catalogs,
    #[serde(rename = "schemas")]
    Schemas,
    #[serde(rename = "tables")]
    Tables,
    #[serde(rename = "columns")]
    Columns,
    #[serde(rename = "primary_keys")]
    PrimaryKeys,
    #[serde(rename = "foreign_keys")]
    ForeignKeys,
    #[serde(rename = "indexes")]
    Indexes,
    #[serde(rename = "procedures")]
    Procedures,
    #[serde(rename = "functions")]
    Functions,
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
    #[serde(rename = "float")]
    Float { value: f32 },
    #[serde(rename = "double")]
    Double { value: f64 },
    #[serde(rename = "string")]
    String { value: String },
    #[serde(rename = "bytes")]
    Bytes { value: Vec<u8> },
    #[serde(rename = "date")]
    Date { value: String }, // ISO 8601 format
    #[serde(rename = "time")]
    Time { value: String }, // ISO 8601 format
    #[serde(rename = "timestamp")]
    Timestamp { value: String }, // ISO 8601 format
}

/// Query result data
#[derive(Debug, Serialize, Deserialize)]
pub struct QueryResult {
    pub columns: Vec<ColumnMetadata>,
    pub rows: Vec<Vec<serde_json::Value>>,
    pub row_count: usize,
    pub has_more: bool,
    pub update_count: Option<i64>,
}

#[derive(Debug, Serialize, Deserialize)]
pub struct ColumnMetadata {
    pub name: String,
    pub label: Option<String>,
    pub type_name: String,
    pub sql_type: i32,
    pub nullable: bool,
    pub precision: Option<i32>,
    pub scale: Option<i32>,
    pub auto_increment: bool,
}

/// Completion data
#[derive(Debug, Serialize, Deserialize)]
pub struct CompletionData {
    pub tables: Vec<TableInfo>,
    pub keywords: Vec<String>,
    pub functions: Vec<String>,
    pub types: Vec<String>,
}

#[derive(Debug, Serialize, Deserialize)]
pub struct TableInfo {
    pub catalog: Option<String>,
    pub schema: Option<String>,
    pub name: String,
    pub table_type: String,
    pub columns: Vec<ColumnInfo>,
}

#[derive(Debug, Serialize, Deserialize)]
pub struct ColumnInfo {
    pub name: String,
    pub type_name: String,
    pub nullable: bool,
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_connect_request_serialization() {
        let request = JavaRequest::Connect {
            connection_id: "conn-1".to_string(),
            driver: "org.sqlite.JDBC".to_string(),
            url: "jdbc:sqlite::memory:".to_string(),
            user: None,
            password: None,
            properties: HashMap::new(),
        };

        let json = serde_json::to_string(&request).unwrap();
        assert!(json.contains("\"type\":\"connect\""));
        assert!(json.contains("\"connection_id\":\"conn-1\""));

        let decoded: JavaRequest = serde_json::from_str(&json).unwrap();
        assert!(matches!(decoded, JavaRequest::Connect { .. }));
    }

    #[test]
    fn test_response_serialization() {
        let response = JavaResponse::Success {
            data: serde_json::json!({
                "status": "connected",
                "connection_id": "conn-1"
            }),
        };

        let json = serde_json::to_string(&response).unwrap();
        let decoded: JavaResponse = serde_json::from_str(&json).unwrap();
        assert!(matches!(decoded, JavaResponse::Success { .. }));
    }

    #[test]
    fn test_query_result() {
        let result = QueryResult {
            columns: vec![ColumnMetadata {
                name: "id".to_string(),
                label: None,
                type_name: "INTEGER".to_string(),
                sql_type: 4,
                nullable: false,
                precision: None,
                scale: None,
                auto_increment: true,
            }],
            rows: vec![vec![serde_json::json!(1), serde_json::json!("test")]],
            row_count: 1,
            has_more: false,
            update_count: None,
        };

        let json = serde_json::to_value(&result).unwrap();
        assert!(json["columns"].is_array());
        assert!(json["rows"].is_array());
    }
}

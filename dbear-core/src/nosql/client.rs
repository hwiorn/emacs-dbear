//! NoSQL client for communicating with the Java bridge via Thrift IPC.
//!
//! This module provides a high-level async API for NoSQL database operations
//! including document stores (MongoDB), key-value stores (Redis), graph databases
//! (Neo4j), and vector databases (Milvus, Qdrant).
//!
//! NOTE: The Java bridge NoSQL handler integration is pending. These methods
//! will return "not implemented" errors until the Java side is complete.

use anyhow::Result;
use std::collections::BTreeMap;
use std::sync::Arc;
use thrift::OrderedFloat;
use tokio::sync::RwLock;

use crate::generated::{
    CheckDriverRequest, DBearError, DeleteResult, DisconnectRequest, DocumentDeleteRequest,
    DocumentFindRequest, DocumentInsertRequest, DocumentResult, DocumentUpdateRequest,
    DownloadDependenciesRequest, DownloadDependenciesResponse, GraphQueryRequest, GraphResult,
    InsertResult, KeyValue, KeyValueDeleteRequest, KeyValueGetRequest, KeyValueScanRequest,
    KeyValueSetRequest, NoSqlConnectRequest, NoSqlConnectionInfo, NoSqlDriverInfo,
    NoSqlUpdateResult, ScanResult, VectorInsertRequest, VectorSearchRequest, VectorSearchResult,
};
use crate::ipc::socket::SocketClient;
use crate::ipc::thrift_transport::{deserialize_thrift, serialize_thrift_with_type};

// NoSQL request type codes (must match Java handler when implemented)
// These are reserved for future NoSQL operations in ThriftUnixSocketHandler
#[allow(dead_code)]
mod request_types {
    pub const CONNECT: u8 = 100;
    pub const DISCONNECT: u8 = 101;
    pub const PING: u8 = 102;
    pub const LIST_DRIVERS: u8 = 103;
    pub const CHECK_DRIVER: u8 = 104;
    pub const START_DOWNLOAD: u8 = 105;
    pub const GET_DOWNLOAD_PROGRESS: u8 = 106;
    pub const CANCEL_DOWNLOAD: u8 = 107;
    pub const LIST_DATABASES: u8 = 110;
    pub const LIST_COLLECTIONS: u8 = 111;
    pub const DOCUMENT_FIND: u8 = 120;
    pub const DOCUMENT_INSERT: u8 = 121;
    pub const DOCUMENT_UPDATE: u8 = 122;
    pub const DOCUMENT_DELETE: u8 = 123;
    pub const KV_GET: u8 = 130;
    pub const KV_SET: u8 = 131;
    pub const KV_DELETE: u8 = 132;
    pub const KV_SCAN: u8 = 133;
    pub const KV_TTL: u8 = 134;
    pub const KV_EXPIRE: u8 = 135;
    pub const KV_TYPE: u8 = 136;
    pub const GRAPH_LIST_LABELS: u8 = 140;
    pub const GRAPH_LIST_REL_TYPES: u8 = 141;
    pub const GRAPH_QUERY: u8 = 142;
    pub const GRAPH_CREATE_NODE: u8 = 143;
    pub const GRAPH_CREATE_REL: u8 = 144;
    pub const GRAPH_DELETE_NODE: u8 = 145;
    pub const GRAPH_DELETE_REL: u8 = 146;
    pub const DOCUMENT_AGGREGATE: u8 = 124;
    pub const LIST_INDEXES: u8 = 125;
    pub const KV_EXECUTE: u8 = 137;
    pub const GRAPH_LIST_PROPERTY_KEYS: u8 = 147;
    pub const GRAPH_GET_NODE: u8 = 148;
    pub const GRAPH_GET_RELATIONSHIP: u8 = 149;
    pub const VECTOR_LIST_COLLECTIONS: u8 = 150;
    pub const VECTOR_CREATE_COLLECTION: u8 = 151;
    pub const VECTOR_DROP_COLLECTION: u8 = 152;
    pub const VECTOR_INSERT: u8 = 153;
    pub const VECTOR_SEARCH: u8 = 154;
    pub const VECTOR_DELETE: u8 = 155;
    pub const GRAPH_UPDATE_NODE: u8 = 156;
    pub const GRAPH_UPDATE_RELATIONSHIP: u8 = 157;
    pub const GRAPH_COUNT_NODES: u8 = 158;
    pub const GRAPH_COUNT_RELATIONSHIPS: u8 = 159;
}
use request_types as rt;

pub struct NoSqlClient {
    socket_client: Arc<RwLock<SocketClient>>,
}

impl NoSqlClient {
    pub fn new(socket_client: Arc<RwLock<SocketClient>>) -> Self {
        Self { socket_client }
    }

    async fn send_request(&self, request_bytes: &[u8]) -> Result<Vec<u8>> {
        let mut client = self.socket_client.write().await;
        client.send_raw(request_bytes).await?;
        client.receive_raw().await
    }

    fn parse_response<T: thrift::protocol::TSerializable>(response_bytes: &[u8]) -> Result<T> {
        if response_bytes.is_empty() {
            return Err(anyhow::anyhow!("Empty response from Java bridge"));
        }

        let status = response_bytes[0];
        let payload = &response_bytes[1..];

        if status == 0 {
            deserialize_thrift(payload)
        } else {
            let error: DBearError = deserialize_thrift(payload)?;
            Err(anyhow::anyhow!("{}: {}", error.code, error.message))
        }
    }

    fn parse_void_response(response_bytes: &[u8]) -> Result<()> {
        if response_bytes.is_empty() {
            return Err(anyhow::anyhow!("Empty response from Java bridge"));
        }

        let status = response_bytes[0];
        if status == 0 {
            Ok(())
        } else {
            let payload = &response_bytes[1..];
            if payload.is_empty() {
                return Err(anyhow::anyhow!("Unknown error from Java bridge"));
            }
            let error: DBearError = deserialize_thrift(payload)?;
            Err(anyhow::anyhow!("{}: {}", error.code, error.message))
        }
    }

    // ========================================================================
    // Connection Management
    // ========================================================================

    pub async fn connect(
        &self,
        connection_id: &str,
        driver: &str,
        url: &str,
        user: Option<&str>,
        password: Option<&str>,
        properties: BTreeMap<String, String>,
    ) -> Result<NoSqlConnectionInfo> {
        let request = NoSqlConnectRequest::new(
            connection_id.to_string(),
            driver.to_string(),
            url.to_string(),
            user.map(|s| s.to_string()),
            password.map(|s| s.to_string()),
            properties,
            None::<bool>,
            None::<String>,
            None::<String>,
            None::<i32>,
            None::<i32>,
            None::<String>,
        );

        let request_bytes = serialize_thrift_with_type(rt::CONNECT, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    pub async fn disconnect(&self, connection_id: &str) -> Result<()> {
        let request = DisconnectRequest::new(connection_id.to_string());
        let request_bytes = serialize_thrift_with_type(rt::DISCONNECT, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_void_response(&response_bytes)
    }

    pub async fn check_driver(&self, driver_id: &str) -> Result<NoSqlDriverInfo> {
        let request = CheckDriverRequest::new(driver_id.to_string());
        let request_bytes = serialize_thrift_with_type(rt::CHECK_DRIVER, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    pub async fn start_download(
        &self,
        driver_id: &str,
        download_id: &str,
        max_concurrent: Option<i32>,
    ) -> Result<DownloadDependenciesResponse> {
        let request = DownloadDependenciesRequest::new(
            driver_id.to_string(),
            download_id.to_string(),
            max_concurrent,
        );
        let request_bytes = serialize_thrift_with_type(rt::START_DOWNLOAD, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    // NOTE: get_download_progress and cancel_download require simple string parameters
    // which don't have TSerializable wrappers. These will be added when the Java
    // bridge NoSQL handler is implemented with proper request structs.

    // ========================================================================
    // Document Operations (MongoDB, etc.)
    // ========================================================================

    pub async fn document_find(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        filter: Option<&str>,
        projection: Option<&str>,
        skip: i32,
        limit: i32,
    ) -> Result<DocumentResult> {
        let request = DocumentFindRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            filter.map(|s| s.to_string()),
            projection.map(|s| s.to_string()),
            skip,
            limit,
        );

        let request_bytes = serialize_thrift_with_type(rt::DOCUMENT_FIND, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    pub async fn document_insert(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        documents: Vec<String>,
    ) -> Result<InsertResult> {
        let request = DocumentInsertRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            documents,
        );

        let request_bytes = serialize_thrift_with_type(rt::DOCUMENT_INSERT, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    pub async fn document_update(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        filter: &str,
        update: &str,
        multi: bool,
    ) -> Result<NoSqlUpdateResult> {
        let request = DocumentUpdateRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            filter.to_string(),
            update.to_string(),
            multi,
        );

        let request_bytes = serialize_thrift_with_type(rt::DOCUMENT_UPDATE, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    pub async fn document_delete(
        &self,
        connection_id: &str,
        database: &str,
        collection: &str,
        filter: &str,
        multi: bool,
    ) -> Result<DeleteResult> {
        let request = DocumentDeleteRequest::new(
            connection_id.to_string(),
            database.to_string(),
            collection.to_string(),
            filter.to_string(),
            multi,
        );

        let request_bytes = serialize_thrift_with_type(rt::DOCUMENT_DELETE, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    // ========================================================================
    // Key-Value Operations (Redis, etc.)
    // ========================================================================

    pub async fn kv_get(&self, connection_id: &str, key: &str) -> Result<KeyValue> {
        let request = KeyValueGetRequest::new(connection_id.to_string(), key.to_string());

        let request_bytes = serialize_thrift_with_type(rt::KV_GET, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    pub async fn kv_set(
        &self,
        connection_id: &str,
        key: &str,
        value: &str,
        ttl_seconds: Option<i64>,
    ) -> Result<()> {
        let request = KeyValueSetRequest::new(
            connection_id.to_string(),
            key.to_string(),
            value.to_string(),
            ttl_seconds,
        );

        let request_bytes = serialize_thrift_with_type(rt::KV_SET, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_void_response(&response_bytes)
    }

    pub async fn kv_delete(&self, connection_id: &str, keys: Vec<String>) -> Result<DeleteResult> {
        let request = KeyValueDeleteRequest::new(connection_id.to_string(), keys);

        let request_bytes = serialize_thrift_with_type(rt::KV_DELETE, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    pub async fn kv_scan(
        &self,
        connection_id: &str,
        cursor: &str,
        pattern: Option<&str>,
        count: i32,
    ) -> Result<ScanResult> {
        let request = KeyValueScanRequest::new(
            connection_id.to_string(),
            cursor.to_string(),
            pattern.map(|s| s.to_string()),
            count,
        );

        let request_bytes = serialize_thrift_with_type(rt::KV_SCAN, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    // ========================================================================
    // Graph Operations (Neo4j, etc.)
    // ========================================================================

    pub async fn graph_query(
        &self,
        connection_id: &str,
        query: &str,
        parameters: &str,
    ) -> Result<GraphResult> {
        let request = GraphQueryRequest::new(
            connection_id.to_string(),
            query.to_string(),
            parameters.to_string(),
        );

        let request_bytes = serialize_thrift_with_type(rt::GRAPH_QUERY, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }

    // ========================================================================
    // Vector Operations (Milvus, Qdrant, etc.)
    // ========================================================================

    pub async fn vector_insert(
        &self,
        connection_id: &str,
        collection: &str,
        ids: Vec<String>,
        vectors: Vec<Vec<f64>>,
        metadata: Vec<String>,
    ) -> Result<()> {
        let ordered_vectors: Vec<Vec<OrderedFloat<f64>>> = vectors
            .into_iter()
            .map(|v| v.into_iter().map(OrderedFloat::from).collect())
            .collect();

        let request = VectorInsertRequest::new(
            connection_id.to_string(),
            collection.to_string(),
            ids,
            ordered_vectors,
            metadata,
        );

        let request_bytes = serialize_thrift_with_type(rt::VECTOR_INSERT, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_void_response(&response_bytes)
    }

    pub async fn vector_search(
        &self,
        connection_id: &str,
        collection: &str,
        query_vector: Vec<f64>,
        top_k: i32,
        filter: Option<&str>,
    ) -> Result<VectorSearchResult> {
        let ordered_vector: Vec<OrderedFloat<f64>> =
            query_vector.into_iter().map(OrderedFloat::from).collect();

        let request = VectorSearchRequest::new(
            connection_id.to_string(),
            collection.to_string(),
            ordered_vector,
            top_k,
            filter.map(|s| s.to_string()),
        );

        let request_bytes = serialize_thrift_with_type(rt::VECTOR_SEARCH, &request)?;
        let response_bytes = self.send_request(&request_bytes).await?;
        Self::parse_response(&response_bytes)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_request_type_codes_are_in_nosql_range() {
        assert!(rt::CONNECT >= 100);
        assert!(rt::VECTOR_DELETE < 200);
    }
}

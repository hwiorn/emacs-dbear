#![allow(dead_code)]

use std::collections::HashMap;
use std::sync::Arc;
use std::time::{Duration, Instant};
use tokio::sync::RwLock;

use super::types::{ColumnInfo, SchemaInfo, TableInfo};

const DEFAULT_TTL_SECS: u64 = 300;

#[derive(Debug)]
struct CacheEntry<T> {
    data: T,
    created_at: Instant,
    ttl: Duration,
}

impl<T> CacheEntry<T> {
    fn new(data: T, ttl: Duration) -> Self {
        Self {
            data,
            created_at: Instant::now(),
            ttl,
        }
    }

    fn is_expired(&self) -> bool {
        self.created_at.elapsed() > self.ttl
    }
}

#[derive(Debug)]
pub struct SchemaCache {
    schemas: Arc<RwLock<HashMap<String, CacheEntry<Vec<SchemaInfo>>>>>,
    tables: Arc<RwLock<HashMap<String, CacheEntry<Vec<TableInfo>>>>>,
    columns: Arc<RwLock<HashMap<String, CacheEntry<Vec<ColumnInfo>>>>>,
    ttl: Duration,
}

impl Default for SchemaCache {
    fn default() -> Self {
        Self::new()
    }
}

impl SchemaCache {
    pub fn new() -> Self {
        Self {
            schemas: Arc::new(RwLock::new(HashMap::new())),
            tables: Arc::new(RwLock::new(HashMap::new())),
            columns: Arc::new(RwLock::new(HashMap::new())),
            ttl: Duration::from_secs(DEFAULT_TTL_SECS),
        }
    }

    pub fn with_ttl(mut self, ttl_secs: u64) -> Self {
        self.ttl = Duration::from_secs(ttl_secs);
        self
    }

    fn make_key(connection_id: &str, schema: Option<&str>, table: Option<&str>) -> String {
        match (schema, table) {
            (Some(s), Some(t)) => format!("{}:{}:{}", connection_id, s, t),
            (Some(s), None) => format!("{}:{}", connection_id, s),
            (None, Some(t)) => format!("{}::{}", connection_id, t),
            (None, None) => connection_id.to_string(),
        }
    }

    pub async fn get_schemas(&self, connection_id: &str) -> Option<Vec<SchemaInfo>> {
        let key = Self::make_key(connection_id, None, None);
        let cache = self.schemas.read().await;
        cache.get(&key).and_then(|entry| {
            if entry.is_expired() {
                None
            } else {
                Some(entry.data.clone())
            }
        })
    }

    pub async fn set_schemas(&self, connection_id: &str, schemas: Vec<SchemaInfo>) {
        let key = Self::make_key(connection_id, None, None);
        let mut cache = self.schemas.write().await;
        cache.insert(key, CacheEntry::new(schemas, self.ttl));
    }

    pub async fn get_tables(&self, connection_id: &str, schema: Option<&str>) -> Option<Vec<TableInfo>> {
        let key = Self::make_key(connection_id, schema, None);
        let cache = self.tables.read().await;
        cache.get(&key).and_then(|entry| {
            if entry.is_expired() {
                None
            } else {
                Some(entry.data.clone())
            }
        })
    }

    pub async fn set_tables(&self, connection_id: &str, schema: Option<&str>, tables: Vec<TableInfo>) {
        let key = Self::make_key(connection_id, schema, None);
        let mut cache = self.tables.write().await;
        cache.insert(key, CacheEntry::new(tables, self.ttl));
    }

    pub async fn get_columns(
        &self,
        connection_id: &str,
        schema: Option<&str>,
        table: &str,
    ) -> Option<Vec<ColumnInfo>> {
        let key = Self::make_key(connection_id, schema, Some(table));
        let cache = self.columns.read().await;
        cache.get(&key).and_then(|entry| {
            if entry.is_expired() {
                None
            } else {
                Some(entry.data.clone())
            }
        })
    }

    pub async fn set_columns(
        &self,
        connection_id: &str,
        schema: Option<&str>,
        table: &str,
        columns: Vec<ColumnInfo>,
    ) {
        let key = Self::make_key(connection_id, schema, Some(table));
        let mut cache = self.columns.write().await;
        cache.insert(key, CacheEntry::new(columns, self.ttl));
    }

    pub async fn invalidate_connection(&self, connection_id: &str) {
        let prefix = format!("{}:", connection_id);
        
        {
            let mut cache = self.schemas.write().await;
            cache.retain(|k, _| !k.starts_with(&prefix) && k != connection_id);
        }
        {
            let mut cache = self.tables.write().await;
            cache.retain(|k, _| !k.starts_with(&prefix) && k != connection_id);
        }
        {
            let mut cache = self.columns.write().await;
            cache.retain(|k, _| !k.starts_with(&prefix) && k != connection_id);
        }
    }

    pub async fn invalidate_all(&self) {
        self.schemas.write().await.clear();
        self.tables.write().await.clear();
        self.columns.write().await.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::schema::types::TableType;

    #[tokio::test]
    async fn test_cache_tables() {
        let cache = SchemaCache::new();
        let conn_id = "test-conn";
        
        let tables = vec![
            TableInfo {
                name: "users".to_string(),
                schema: Some("public".to_string()),
                catalog: None,
                table_type: TableType::Table,
                columns: vec![],
                comment: None,
            },
        ];
        
        cache.set_tables(conn_id, Some("public"), tables.clone()).await;
        
        let cached = cache.get_tables(conn_id, Some("public")).await;
        assert!(cached.is_some());
        assert_eq!(cached.unwrap().len(), 1);
        
        let not_cached = cache.get_tables(conn_id, Some("other")).await;
        assert!(not_cached.is_none());
    }

    #[tokio::test]
    async fn test_cache_invalidation() {
        let cache = SchemaCache::new();
        let conn_id = "test-conn";
        
        let tables = vec![
            TableInfo {
                name: "users".to_string(),
                schema: Some("public".to_string()),
                catalog: None,
                table_type: TableType::Table,
                columns: vec![],
                comment: None,
            },
        ];
        
        cache.set_tables(conn_id, Some("public"), tables).await;
        assert!(cache.get_tables(conn_id, Some("public")).await.is_some());
        
        cache.invalidate_connection(conn_id).await;
        assert!(cache.get_tables(conn_id, Some("public")).await.is_none());
    }

    #[tokio::test]
    async fn test_cache_expiration() {
        let cache = SchemaCache::new().with_ttl(0);
        let conn_id = "test-conn";
        
        let tables = vec![
            TableInfo {
                name: "users".to_string(),
                schema: None,
                catalog: None,
                table_type: TableType::Table,
                columns: vec![],
                comment: None,
            },
        ];
        
        cache.set_tables(conn_id, None, tables).await;
        
        tokio::time::sleep(Duration::from_millis(10)).await;
        
        let cached = cache.get_tables(conn_id, None).await;
        assert!(cached.is_none());
    }
}

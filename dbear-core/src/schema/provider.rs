use std::sync::Arc;
use anyhow::Result;

use super::cache::SchemaCache;
use super::types::{ColumnInfo, SchemaInfo, TableInfo, TableType};
use crate::ipc::thrift_bridge::ThriftBridgeManager;

pub struct SchemaProvider {
    bridge: Arc<ThriftBridgeManager>,
    cache: SchemaCache,
}

impl SchemaProvider {
    pub fn new(bridge: Arc<ThriftBridgeManager>) -> Self {
        Self {
            bridge,
            cache: SchemaCache::new(),
        }
    }

    pub fn with_cache_ttl(bridge: Arc<ThriftBridgeManager>, ttl_secs: u64) -> Self {
        Self {
            bridge,
            cache: SchemaCache::new().with_ttl(ttl_secs),
        }
    }

    pub async fn get_schemas(&self, connection_id: &str) -> Result<Vec<SchemaInfo>> {
        if let Some(schemas) = self.cache.get_schemas(connection_id).await {
            return Ok(schemas);
        }

        let result = self.bridge.get_metadata(connection_id, "schemas", None, None).await?;
        
        let schemas = if let Some(query_result) = result.query_result {
            self.parse_schemas(&query_result.rows)
        } else {
            vec![]
        };

        self.cache.set_schemas(connection_id, schemas.clone()).await;
        Ok(schemas)
    }

    pub async fn get_tables(
        &self,
        connection_id: &str,
        schema: Option<&str>,
    ) -> Result<Vec<TableInfo>> {
        if let Some(tables) = self.cache.get_tables(connection_id, schema).await {
            return Ok(tables);
        }

        let result = self.bridge.get_metadata(connection_id, "tables", schema, None).await?;
        
        let tables = if let Some(query_result) = result.query_result {
            self.parse_tables(&query_result.columns, &query_result.rows)
        } else {
            vec![]
        };

        self.cache.set_tables(connection_id, schema, tables.clone()).await;
        Ok(tables)
    }

    pub async fn get_columns(
        &self,
        connection_id: &str,
        schema: Option<&str>,
        table: &str,
    ) -> Result<Vec<ColumnInfo>> {
        if let Some(columns) = self.cache.get_columns(connection_id, schema, table).await {
            return Ok(columns);
        }

        let result = self.bridge.get_metadata(connection_id, "columns", schema, Some(table)).await?;
        
        let columns = if let Some(query_result) = result.query_result {
            self.parse_columns(&query_result.columns, &query_result.rows)
        } else {
            vec![]
        };

        self.cache.set_columns(connection_id, schema, table, columns.clone()).await;
        Ok(columns)
    }

    pub async fn get_table_with_columns(
        &self,
        connection_id: &str,
        schema: Option<&str>,
        table_name: &str,
    ) -> Result<Option<TableInfo>> {
        let tables = self.get_tables(connection_id, schema).await?;
        
        if let Some(mut table) = tables.into_iter().find(|t| t.name.eq_ignore_ascii_case(table_name)) {
            let columns = self.get_columns(connection_id, schema, table_name).await?;
            table.columns = columns;
            Ok(Some(table))
        } else {
            Ok(None)
        }
    }

    pub async fn invalidate(&self, connection_id: &str) {
        self.cache.invalidate_connection(connection_id).await;
    }

    pub async fn invalidate_all(&self) {
        self.cache.invalidate_all().await;
    }

    // JDBC getSchemas() columns: TABLE_SCHEM, TABLE_CATALOG
    fn parse_schemas(&self, rows: &[Vec<String>]) -> Vec<SchemaInfo> {
        rows.iter()
            .filter_map(|row| {
                let name = row.first()?.clone();
                if name.is_empty() {
                    return None;
                }
                let catalog = row.get(1).and_then(|s| {
                    if s.is_empty() { None } else { Some(s.clone()) }
                });
                Some(SchemaInfo {
                    name,
                    catalog,
                    tables: vec![],
                })
            })
            .collect()
    }

    // JDBC getTables() columns: TABLE_CAT, TABLE_SCHEM, TABLE_NAME, TABLE_TYPE, REMARKS
    fn parse_tables(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<TableInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "TABLE_CAT", "TABLE_SCHEM", "TABLE_NAME", "TABLE_TYPE", "REMARKS"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell(row, col_indices.get("TABLE_NAME")?)?;
                if name.is_empty() {
                    return None;
                }

                let catalog = self.get_cell_opt(row, col_indices.get("TABLE_CAT"));
                let schema = self.get_cell_opt(row, col_indices.get("TABLE_SCHEM"));
                let table_type_str = self.get_cell_opt(row, col_indices.get("TABLE_TYPE"))
                    .unwrap_or_else(|| "TABLE".to_string());
                let comment = self.get_cell_opt(row, col_indices.get("REMARKS"));

                Some(TableInfo {
                    name,
                    schema,
                    catalog,
                    table_type: TableType::from_str(&table_type_str),
                    columns: vec![],
                    comment,
                })
            })
            .collect()
    }

    // JDBC getColumns() columns: COLUMN_NAME, TYPE_NAME, NULLABLE, ORDINAL_POSITION, COLUMN_DEF, REMARKS, COLUMN_SIZE, DECIMAL_DIGITS
    fn parse_columns(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<ColumnInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "COLUMN_NAME", "TYPE_NAME", "NULLABLE", "ORDINAL_POSITION",
            "COLUMN_DEF", "REMARKS", "COLUMN_SIZE", "DECIMAL_DIGITS"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell(row, col_indices.get("COLUMN_NAME")?)?;
                if name.is_empty() {
                    return None;
                }

                let type_name = self.get_cell_opt(row, col_indices.get("TYPE_NAME"))
                    .unwrap_or_else(|| "UNKNOWN".to_string());
                let data_type = self.build_data_type(
                    &type_name,
                    self.get_cell_opt(row, col_indices.get("COLUMN_SIZE")),
                    self.get_cell_opt(row, col_indices.get("DECIMAL_DIGITS")),
                );

                let nullable = self.get_cell_opt(row, col_indices.get("NULLABLE"))
                    .map(|s| s != "0" && s.to_uppercase() != "NO")
                    .unwrap_or(true);

                let ordinal = self.get_cell_opt(row, col_indices.get("ORDINAL_POSITION"))
                    .and_then(|s| s.parse().ok())
                    .unwrap_or(0);

                let default_value = self.get_cell_opt(row, col_indices.get("COLUMN_DEF"));
                let comment = self.get_cell_opt(row, col_indices.get("REMARKS"));

                Some(ColumnInfo {
                    name,
                    data_type,
                    nullable,
                    ordinal_position: ordinal,
                    default_value,
                    is_primary_key: false,
                    is_foreign_key: false,
                    comment,
                })
            })
            .collect()
    }

    fn find_column_indices<'a>(
        &self,
        columns: &[crate::generated::ColumnMeta],
        names: &[&'a str],
    ) -> std::collections::HashMap<&'a str, usize> {
        let mut indices = std::collections::HashMap::new();
        for name in names {
            for (i, col) in columns.iter().enumerate() {
                if col.name.eq_ignore_ascii_case(name) {
                    indices.insert(*name, i);
                    break;
                }
            }
        }
        indices
    }

    fn get_cell(&self, row: &[String], idx: &usize) -> Option<String> {
        row.get(*idx).cloned().filter(|s| !s.is_empty() && s != "null")
    }

    fn get_cell_opt(&self, row: &[String], idx: Option<&usize>) -> Option<String> {
        idx.and_then(|i| self.get_cell(row, i))
    }

    fn build_data_type(
        &self,
        type_name: &str,
        size: Option<String>,
        scale: Option<String>,
    ) -> String {
        match (size, scale) {
            (Some(s), Some(d)) if !d.is_empty() && d != "0" => {
                format!("{}({},{})", type_name, s, d)
            }
            (Some(s), _) if self.type_needs_size(type_name) => {
                format!("{}({})", type_name, s)
            }
            _ => type_name.to_string(),
        }
    }

    fn type_needs_size(&self, type_name: &str) -> bool {
        let upper = type_name.to_uppercase();
        upper.contains("CHAR") || upper.contains("BINARY") || 
        upper.contains("DECIMAL") || upper.contains("NUMERIC")
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::generated::ColumnMeta;

    fn make_column_meta(name: &str) -> ColumnMeta {
        ColumnMeta::new(
            name.to_string(),
            name.to_string(),
            "VARCHAR".to_string(),
            12,
            true,
            255,
            0,
            false,
        )
    }

    #[test]
    fn test_parse_tables() {
        let columns = vec![
            make_column_meta("TABLE_CAT"),
            make_column_meta("TABLE_SCHEM"),
            make_column_meta("TABLE_NAME"),
            make_column_meta("TABLE_TYPE"),
            make_column_meta("REMARKS"),
        ];

        let rows = vec![
            vec!["mydb".to_string(), "public".to_string(), "users".to_string(), "TABLE".to_string(), "User table".to_string()],
            vec!["mydb".to_string(), "public".to_string(), "orders".to_string(), "TABLE".to_string(), "".to_string()],
            vec!["mydb".to_string(), "public".to_string(), "user_view".to_string(), "VIEW".to_string(), "User view".to_string()],
        ];

        let bridge = Arc::new(ThriftBridgeManager::new(
            "fake.jar".to_string(),
            "drivers/".to_string(),
        ));
        let provider = SchemaProvider::new(bridge);

        let tables = provider.parse_tables(&columns, &rows);
        
        assert_eq!(tables.len(), 3);
        assert_eq!(tables[0].name, "users");
        assert_eq!(tables[0].schema, Some("public".to_string()));
        assert_eq!(tables[0].table_type, TableType::Table);
        assert_eq!(tables[0].comment, Some("User table".to_string()));
        
        assert_eq!(tables[2].name, "user_view");
        assert_eq!(tables[2].table_type, TableType::View);
    }

    #[test]
    fn test_parse_columns() {
        let columns = vec![
            make_column_meta("COLUMN_NAME"),
            make_column_meta("TYPE_NAME"),
            make_column_meta("NULLABLE"),
            make_column_meta("ORDINAL_POSITION"),
            make_column_meta("COLUMN_DEF"),
            make_column_meta("REMARKS"),
            make_column_meta("COLUMN_SIZE"),
            make_column_meta("DECIMAL_DIGITS"),
        ];

        let rows = vec![
            vec!["id".to_string(), "INTEGER".to_string(), "0".to_string(), "1".to_string(), "".to_string(), "Primary key".to_string(), "10".to_string(), "0".to_string()],
            vec!["name".to_string(), "VARCHAR".to_string(), "1".to_string(), "2".to_string(), "".to_string(), "".to_string(), "255".to_string(), "0".to_string()],
            vec!["price".to_string(), "DECIMAL".to_string(), "1".to_string(), "3".to_string(), "0.00".to_string(), "".to_string(), "10".to_string(), "2".to_string()],
        ];

        let bridge = Arc::new(ThriftBridgeManager::new(
            "fake.jar".to_string(),
            "drivers/".to_string(),
        ));
        let provider = SchemaProvider::new(bridge);

        let cols = provider.parse_columns(&columns, &rows);
        
        assert_eq!(cols.len(), 3);
        
        assert_eq!(cols[0].name, "id");
        assert_eq!(cols[0].data_type, "INTEGER");
        assert!(!cols[0].nullable);
        assert_eq!(cols[0].ordinal_position, 1);
        
        assert_eq!(cols[1].name, "name");
        assert_eq!(cols[1].data_type, "VARCHAR(255)");
        assert!(cols[1].nullable);
        
        assert_eq!(cols[2].name, "price");
        assert_eq!(cols[2].data_type, "DECIMAL(10,2)");
        assert_eq!(cols[2].default_value, Some("0.00".to_string()));
    }

    #[test]
    fn test_build_data_type() {
        let bridge = Arc::new(ThriftBridgeManager::new(
            "fake.jar".to_string(),
            "drivers/".to_string(),
        ));
        let provider = SchemaProvider::new(bridge);

        assert_eq!(
            provider.build_data_type("VARCHAR", Some("255".to_string()), None),
            "VARCHAR(255)"
        );
        assert_eq!(
            provider.build_data_type("DECIMAL", Some("10".to_string()), Some("2".to_string())),
            "DECIMAL(10,2)"
        );
        assert_eq!(
            provider.build_data_type("INTEGER", Some("10".to_string()), None),
            "INTEGER"
        );
        assert_eq!(
            provider.build_data_type("TIMESTAMP", None, None),
            "TIMESTAMP"
        );
    }
}

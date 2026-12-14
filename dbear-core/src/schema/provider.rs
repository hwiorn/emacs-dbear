#![allow(dead_code)]
use std::sync::Arc;
use std::collections::HashMap;

use anyhow::Result;

use super::cache::SchemaCache;
use super::types::{
    ColumnInfo, SchemaInfo, TableInfo, TableType,
    IndexInfo, ConstraintInfo, ConstraintType,
    TriggerInfo, ProcedureInfo, ProcedureType, SequenceInfo,
    ExtensionInfo, RoleInfo, TablespaceInfo, SessionInfo, LockInfo,
};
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
        
        let mut columns = if let Some(query_result) = result.query_result {
            self.parse_columns(&query_result.columns, &query_result.rows)
        } else {
            vec![]
        };

        if !columns.is_empty() {
            let pks = self
                .get_primary_keys(connection_id, schema, table)
                .await
                .unwrap_or_default();
            let fks = self
                .get_foreign_keys(connection_id, schema, table)
                .await
                .unwrap_or_default();
            Self::hydrate_column_keys(&mut columns, &pks, &fks);
        }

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
                if name.is_empty() || name == "\u{0000}NULL\u{0000}" {
                    return None;
                }
                let catalog = row.get(1).and_then(|s| {
                    if s.is_empty() || s == "\u{0000}NULL\u{0000}" {
                        None
                    } else {
                        Some(s.clone())
                    }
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

    /// Hydrate `is_primary_key` and `is_foreign_key` flags onto parsed columns
    /// using primary-key and foreign-key constraints fetched for the same table.
    pub fn hydrate_column_keys(
        columns: &mut [ColumnInfo],
        primary_keys: &[ConstraintInfo],
        foreign_keys: &[ConstraintInfo],
    ) {
        let pk_set: std::collections::HashSet<String> = primary_keys
            .iter()
            .flat_map(|pk| pk.columns.iter().map(|c| c.to_lowercase()))
            .collect();
        let fk_set: std::collections::HashSet<String> = foreign_keys
            .iter()
            .flat_map(|fk| fk.columns.iter().map(|c| c.to_lowercase()))
            .collect();
        for col in columns.iter_mut() {
            let lower = col.name.to_lowercase();
            if pk_set.contains(&lower) {
                col.is_primary_key = true;
            }
            if fk_set.contains(&lower) {
                col.is_foreign_key = true;
            }
        }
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
        row.get(*idx)
            .cloned()
            .filter(|s| !s.is_empty() && s != "\u{0000}NULL\u{0000}")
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
        let upper = type_name.to_uppercase();
        let is_decimal = upper.contains("DECIMAL") || upper.contains("NUMERIC") || upper == "NUMBER";
        match (size, scale) {
            (Some(s), Some(d)) if is_decimal && !d.is_empty() && d != "0" => {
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
        upper.contains("DECIMAL") || upper.contains("NUMERIC") ||
        upper == "NUMBER"
    }

    pub async fn get_indexes(
        &self,
        connection_id: &str,
        schema: Option<&str>,
        table: &str,
    ) -> Result<Vec<IndexInfo>> {
        let result = self.bridge.get_metadata(connection_id, "indexes", schema, Some(table)).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_indexes(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_primary_keys(
        &self,
        connection_id: &str,
        schema: Option<&str>,
        table: &str,
    ) -> Result<Vec<ConstraintInfo>> {
        let result = self.bridge.get_metadata(connection_id, "primary_keys", schema, Some(table)).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_primary_keys(&query_result.columns, &query_result.rows, table))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_foreign_keys(
        &self,
        connection_id: &str,
        schema: Option<&str>,
        table: &str,
    ) -> Result<Vec<ConstraintInfo>> {
        let result = self.bridge.get_metadata(connection_id, "foreign_keys", schema, Some(table)).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_foreign_keys(&query_result.columns, &query_result.rows, table))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_triggers(
        &self,
        connection_id: &str,
        schema: Option<&str>,
        table: Option<&str>,
    ) -> Result<Vec<TriggerInfo>> {
        let result = self.bridge.get_metadata(connection_id, "triggers", schema, table).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_triggers(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_procedures(
        &self,
        connection_id: &str,
        schema: Option<&str>,
    ) -> Result<Vec<ProcedureInfo>> {
        let result = self.bridge.get_metadata(connection_id, "procedures", schema, None).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_procedures(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_functions(
        &self,
        connection_id: &str,
        schema: Option<&str>,
    ) -> Result<Vec<ProcedureInfo>> {
        let result = self.bridge.get_metadata(connection_id, "functions", schema, None).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_functions(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_sequences(
        &self,
        connection_id: &str,
        schema: Option<&str>,
    ) -> Result<Vec<SequenceInfo>> {
        let result = self.bridge.get_metadata(connection_id, "sequences", schema, None).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_sequences(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_extensions(&self, connection_id: &str) -> Result<Vec<ExtensionInfo>> {
        let result = self.bridge.get_metadata(connection_id, "extensions", None, None).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_extensions(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_roles(&self, connection_id: &str) -> Result<Vec<RoleInfo>> {
        let result = self.bridge.get_metadata(connection_id, "roles", None, None).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_roles(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_tablespaces(&self, connection_id: &str) -> Result<Vec<TablespaceInfo>> {
        let result = self.bridge.get_metadata(connection_id, "tablespaces", None, None).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_tablespaces(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_sessions(&self, connection_id: &str) -> Result<Vec<SessionInfo>> {
        let result = self.bridge.get_metadata(connection_id, "sessions", None, None).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_sessions(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    pub async fn get_locks(&self, connection_id: &str) -> Result<Vec<LockInfo>> {
        let result = self.bridge.get_metadata(connection_id, "locks", None, None).await?;
        
        if let Some(query_result) = result.query_result {
            Ok(self.parse_locks(&query_result.columns, &query_result.rows))
        } else {
            Ok(vec![])
        }
    }

    fn parse_indexes(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<IndexInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "INDEX_NAME", "TABLE_NAME", "TABLE_SCHEM", "NON_UNIQUE", "TYPE", "COLUMN_NAME", "ORDINAL_POSITION"
        ]);

        let mut index_map: HashMap<String, IndexInfo> = HashMap::new();

        for row in rows {
            let name = match self.get_cell_opt(row, col_indices.get("INDEX_NAME")) {
                Some(n) if !n.is_empty() => n,
                _ => continue,
            };

            let table_name = self.get_cell_opt(row, col_indices.get("TABLE_NAME"))
                .unwrap_or_default();
            let schema = self.get_cell_opt(row, col_indices.get("TABLE_SCHEM"));
            let is_unique = self.get_cell_opt(row, col_indices.get("NON_UNIQUE"))
                .map(|s| s == "0" || s.to_uppercase() == "FALSE")
                .unwrap_or(false);
            let index_type = self.get_cell_opt(row, col_indices.get("TYPE"));
            let column_name = self.get_cell_opt(row, col_indices.get("COLUMN_NAME"))
                .unwrap_or_default();

            let key = format!("{}.{}", table_name, name);
            
            index_map.entry(key)
                .and_modify(|idx| {
                    if !column_name.is_empty() {
                        idx.columns.push(column_name.clone());
                    }
                })
                .or_insert_with(|| IndexInfo {
                    name: name.clone(),
                    table_name: table_name.clone(),
                    schema,
                    is_unique,
                    is_primary: false,
                    index_type,
                    columns: if column_name.is_empty() { vec![] } else { vec![column_name] },
                });
        }

        index_map.into_values().collect()
    }

    fn parse_primary_keys(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
        table: &str,
    ) -> Vec<ConstraintInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "PK_NAME", "COLUMN_NAME", "KEY_SEQ", "TABLE_SCHEM"
        ]);

        let mut pk_columns: Vec<(i32, String)> = vec![];
        let mut pk_name = None;
        let mut schema = None;

        for row in rows {
            let col_name = match self.get_cell_opt(row, col_indices.get("COLUMN_NAME")) {
                Some(n) => n,
                None => continue,
            };
            
            if pk_name.is_none() {
                pk_name = self.get_cell_opt(row, col_indices.get("PK_NAME"));
                schema = self.get_cell_opt(row, col_indices.get("TABLE_SCHEM"));
            }

            let seq = self.get_cell_opt(row, col_indices.get("KEY_SEQ"))
                .and_then(|s| s.parse().ok())
                .unwrap_or(pk_columns.len() as i32);

            pk_columns.push((seq, col_name));
        }

        if pk_columns.is_empty() {
            return vec![];
        }

        pk_columns.sort_by_key(|(seq, _)| *seq);
        let columns: Vec<String> = pk_columns.into_iter().map(|(_, c)| c).collect();

        vec![ConstraintInfo {
            name: pk_name.unwrap_or_else(|| format!("{}_pkey", table)),
            table_name: table.to_string(),
            catalog: None,
            schema,
            constraint_type: ConstraintType::PrimaryKey,
            columns,
            ref_table: None,
            ref_catalog: None,
            ref_schema: None,
            ref_columns: vec![],
            check_clause: None,
        }]
    }

    fn parse_foreign_keys(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
        table: &str,
    ) -> Vec<ConstraintInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "FK_NAME", "FKCOLUMN_NAME", "PKTABLE_NAME", "PKCOLUMN_NAME", "KEY_SEQ",
            "FKTABLE_CAT", "FKTABLE_SCHEM", "FKTABLE_NAME", "PKTABLE_CAT", "PKTABLE_SCHEM"
        ]);

        let mut existing_names: std::collections::HashSet<(Option<String>, Option<String>, String, String)> = rows
            .iter()
            .filter_map(|row| {
                let name = self.get_cell_opt(row, col_indices.get("FK_NAME"))
                    .filter(|n| !n.is_empty())?;
                let fk_cat = self.get_cell_opt(row, col_indices.get("FKTABLE_CAT"));
                let fk_schema = self.get_cell_opt(row, col_indices.get("FKTABLE_SCHEM"));
                let fk_table = self.get_cell_opt(row, col_indices.get("FKTABLE_NAME"))
                    .filter(|t| !t.is_empty())
                    .unwrap_or_else(|| table.to_string());
                Some((fk_cat, fk_schema, fk_table, name))
            })
            .collect();

        type FkGroupKey = (bool, Option<String>, Option<String>, String, String);
        let mut fk_map: HashMap<FkGroupKey, (ConstraintInfo, Vec<(u32, String, String)>)> = HashMap::new();
        let mut unnamed_counter: usize = 0;
        type UnnamedState = (String, Option<String>, Option<String>, String, Option<String>, Option<String>, Option<String>, u32);
        let mut current_unnamed: Option<UnnamedState> = None;

        for row in rows {
            let fk_cat = self.get_cell_opt(row, col_indices.get("FKTABLE_CAT"));
            let schema = self.get_cell_opt(row, col_indices.get("FKTABLE_SCHEM"));
            let fk_table = self.get_cell_opt(row, col_indices.get("FKTABLE_NAME"))
                .filter(|t| !t.is_empty())
                .unwrap_or_else(|| table.to_string());
            let fk_column = self.get_cell_opt(row, col_indices.get("FKCOLUMN_NAME"))
                .unwrap_or_default();
            let pk_cat = self.get_cell_opt(row, col_indices.get("PKTABLE_CAT"));
            let pk_schema = self.get_cell_opt(row, col_indices.get("PKTABLE_SCHEM"));
            let pk_table = self.get_cell_opt(row, col_indices.get("PKTABLE_NAME"));
            let pk_column = self.get_cell_opt(row, col_indices.get("PKCOLUMN_NAME"))
                .unwrap_or_default();
            let key_seq: u32 = self.get_cell_opt(row, col_indices.get("KEY_SEQ"))
                .and_then(|s| s.parse().ok())
                .unwrap_or(1);
            let (is_named, fk_name) = match self.get_cell_opt(row, col_indices.get("FK_NAME"))
                .filter(|n| !n.is_empty())
            {
                Some(n) => {
                    current_unnamed = None;
                    (true, n)
                }
                None => {
                    let can_continue = match &current_unnamed {
                        Some((_, cur_fk_cat, cur_fk_schem, cur_fk_table, cur_pk_cat, cur_pk_schem, cur_pk, last_seq)) => {
                            key_seq > *last_seq
                                && fk_cat == *cur_fk_cat
                                && schema == *cur_fk_schem
                                && fk_table == *cur_fk_table
                                && pk_cat == *cur_pk_cat
                                && pk_schema == *cur_pk_schem
                                && pk_table == *cur_pk
                        }
                        None => false,
                    };
                    if can_continue {
                        let (cur_name, cur_fk_cat, cur_fk_schem, cur_fk_table, cur_pk_cat, cur_pk_schem, cur_pk, _) =
                            current_unnamed.take().unwrap();
                        current_unnamed = Some((
                            cur_name.clone(),
                            cur_fk_cat,
                            cur_fk_schem,
                            cur_fk_table,
                            cur_pk_cat,
                            cur_pk_schem,
                            cur_pk,
                            key_seq,
                        ));
                        (false, cur_name)
                    } else {
                        let base = pk_table.as_deref().unwrap_or("ref");
                        let name = loop {
                            unnamed_counter += 1;
                            let candidate = format!("fk_{}_{}", base, unnamed_counter);
                            if existing_names.insert((fk_cat.clone(), schema.clone(), fk_table.clone(), candidate.clone())) {
                                break candidate;
                            }
                        };
                        current_unnamed = Some((
                            name.clone(),
                            fk_cat.clone(),
                            schema.clone(),
                            fk_table.clone(),
                            pk_cat.clone(),
                            pk_schema.clone(),
                            pk_table.clone(),
                            key_seq,
                        ));
                        (false, name)
                    }
                }
            };

            fk_map.entry((is_named, fk_cat.clone(), schema.clone(), fk_table.clone(), fk_name.clone()))
                .and_modify(|(_, cols)| {
                    cols.push((key_seq, fk_column.clone(), pk_column.clone()));
                })
                .or_insert_with(|| (
                    ConstraintInfo {
                        name: fk_name,
                        table_name: fk_table,
                        catalog: fk_cat,
                        schema,
                        constraint_type: ConstraintType::ForeignKey,
                        columns: Vec::new(),
                        ref_table: pk_table,
                        ref_catalog: pk_cat,
                        ref_schema: pk_schema,
                        ref_columns: Vec::new(),
                        check_clause: None,
                    },
                    vec![(key_seq, fk_column, pk_column)],
                ));
        }

        fk_map.into_values().map(|(mut fk, mut cols)| {
            cols.sort_by_key(|(seq, _, _)| *seq);
            for (_, fk_col, pk_col) in cols {
                if !fk_col.is_empty() {
                    fk.columns.push(fk_col);
                }
                if !pk_col.is_empty() {
                    fk.ref_columns.push(pk_col);
                }
            }
            fk
        }).collect()
    }

    fn parse_triggers(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<TriggerInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "TRIGGER_NAME", "TABLE_NAME", "EVENT_OBJECT_TABLE",
            "TABLE_SCHEMA", "EVENT_OBJECT_SCHEMA",
            "EVENT_MANIPULATION", "ACTION_TIMING", "ACTION_STATEMENT"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell_opt(row, col_indices.get("TRIGGER_NAME"))?;
                if name.is_empty() {
                    return None;
                }

                Some(TriggerInfo {
                    name,
                    table_name: self.get_cell_opt(row, col_indices.get("EVENT_OBJECT_TABLE"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("TABLE_NAME")))
                        .unwrap_or_default(),
                    schema: self.get_cell_opt(row, col_indices.get("EVENT_OBJECT_SCHEMA"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("TABLE_SCHEMA"))),
                    event: self.get_cell_opt(row, col_indices.get("EVENT_MANIPULATION"))
                        .unwrap_or_else(|| "UNKNOWN".to_string()),
                    timing: self.get_cell_opt(row, col_indices.get("ACTION_TIMING"))
                        .unwrap_or_else(|| "BEFORE".to_string()),
                    definition: self.get_cell_opt(row, col_indices.get("ACTION_STATEMENT")),
                })
            })
            .collect()
    }

    fn parse_procedures(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<ProcedureInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "PROCEDURE_NAME", "PROCEDURE_SCHEM", "PROCEDURE_TYPE", "REMARKS"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell_opt(row, col_indices.get("PROCEDURE_NAME"))?;
                if name.is_empty() {
                    return None;
                }

                let proc_type = self.get_cell_opt(row, col_indices.get("PROCEDURE_TYPE"))
                    .map(|s| {
                        if s == "1" || s.to_uppercase() == "PROCEDURE" {
                            ProcedureType::Procedure
                        } else if s == "2" || s.to_uppercase() == "FUNCTION" {
                            ProcedureType::Function
                        } else {
                            ProcedureType::Unknown
                        }
                    })
                    .unwrap_or(ProcedureType::Procedure);

                Some(ProcedureInfo {
                    name,
                    schema: self.get_cell_opt(row, col_indices.get("PROCEDURE_SCHEM")),
                    procedure_type: proc_type,
                    return_type: None,
                    definition: self.get_cell_opt(row, col_indices.get("REMARKS")),
                    parameters: vec![],
                })
            })
            .collect()
    }

    fn parse_functions(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<ProcedureInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "FUNCTION_NAME", "FUNCTION_SCHEM", "FUNCTION_TYPE", "REMARKS"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell_opt(row, col_indices.get("FUNCTION_NAME"))?;
                if name.is_empty() {
                    return None;
                }

                Some(ProcedureInfo {
                    name,
                    schema: self.get_cell_opt(row, col_indices.get("FUNCTION_SCHEM")),
                    procedure_type: ProcedureType::Function,
                    return_type: None,
                    definition: self.get_cell_opt(row, col_indices.get("REMARKS")),
                    parameters: vec![],
                })
            })
            .collect()
    }

    fn parse_sequences(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<SequenceInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "SEQUENCE_NAME", "SEQUENCE_SCHEMA", "DATA_TYPE", "START_VALUE",
            "MINIMUM_VALUE", "MAXIMUM_VALUE", "INCREMENT", "CYCLE_OPTION"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell_opt(row, col_indices.get("SEQUENCE_NAME"))?;
                if name.is_empty() {
                    return None;
                }

                Some(SequenceInfo {
                    name,
                    schema: self.get_cell_opt(row, col_indices.get("SEQUENCE_SCHEMA")),
                    data_type: self.get_cell_opt(row, col_indices.get("DATA_TYPE")),
                    start_value: self.get_cell_opt(row, col_indices.get("START_VALUE"))
                        .and_then(|s| s.parse().ok()),
                    min_value: self.get_cell_opt(row, col_indices.get("MINIMUM_VALUE"))
                        .and_then(|s| s.parse().ok()),
                    max_value: self.get_cell_opt(row, col_indices.get("MAXIMUM_VALUE"))
                        .and_then(|s| s.parse().ok()),
                    increment: self.get_cell_opt(row, col_indices.get("INCREMENT"))
                        .and_then(|s| s.parse().ok()),
                    is_cyclic: self.get_cell_opt(row, col_indices.get("CYCLE_OPTION"))
                        .map(|s| matches!(s.trim().to_uppercase().as_str(), "YES" | "Y" | "TRUE" | "T" | "1"))
                        .unwrap_or(false),
                    current_value: None,
                })
            })
            .collect()
    }

    fn parse_extensions(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<ExtensionInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "EXTENSION_NAME", "EXTNAME", "VERSION", "EXTVERSION",
            "SCHEMA_NAME", "NSPNAME", "RELOCATABLE", "EXTRELOCATABLE"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell_opt(row, col_indices.get("EXTENSION_NAME"))
                    .or_else(|| self.get_cell_opt(row, col_indices.get("EXTNAME")))?;
                if name.is_empty() {
                    return None;
                }

                Some(ExtensionInfo {
                    name,
                    version: self.get_cell_opt(row, col_indices.get("VERSION"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("EXTVERSION"))),
                    schema: self.get_cell_opt(row, col_indices.get("SCHEMA_NAME"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("NSPNAME"))),
                    relocatable: self.get_cell_opt(row, col_indices.get("RELOCATABLE"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("EXTRELOCATABLE")))
                        .map(|s| matches!(s.trim().to_uppercase().as_str(), "TRUE" | "T" | "1" | "YES" | "Y"))
                        .unwrap_or(false),
                })
            })
            .collect()
    }

    fn parse_roles(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<RoleInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "ROLE_NAME", "ROLNAME",
            "IS_SUPERUSER", "ROLSUPER",
            "CAN_CREATE_DB", "ROLCREATEDB",
            "CAN_CREATE_ROLE", "ROLCREATEROLE",
            "CAN_LOGIN", "ROLCANLOGIN",
            "IS_REPLICATION", "ROLREPLICATION",
            "CONNECTION_LIMIT", "ROLCONNLIMIT"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell_opt(row, col_indices.get("ROLE_NAME"))
                    .or_else(|| self.get_cell_opt(row, col_indices.get("ROLNAME")))?;
                if name.is_empty() {
                    return None;
                }

                let parse_bool = |s: Option<String>| -> bool {
                    s.map(|v| matches!(v.trim().to_uppercase().as_str(), "TRUE" | "T" | "1" | "YES" | "Y"))
                        .unwrap_or(false)
                };

                Some(RoleInfo {
                    name,
                    is_superuser: parse_bool(
                        self.get_cell_opt(row, col_indices.get("IS_SUPERUSER"))
                            .or_else(|| self.get_cell_opt(row, col_indices.get("ROLSUPER"))),
                    ),
                    can_create_db: parse_bool(
                        self.get_cell_opt(row, col_indices.get("CAN_CREATE_DB"))
                            .or_else(|| self.get_cell_opt(row, col_indices.get("ROLCREATEDB"))),
                    ),
                    can_create_role: parse_bool(
                        self.get_cell_opt(row, col_indices.get("CAN_CREATE_ROLE"))
                            .or_else(|| self.get_cell_opt(row, col_indices.get("ROLCREATEROLE"))),
                    ),
                    can_login: parse_bool(
                        self.get_cell_opt(row, col_indices.get("CAN_LOGIN"))
                            .or_else(|| self.get_cell_opt(row, col_indices.get("ROLCANLOGIN"))),
                    ),
                    is_replication: parse_bool(
                        self.get_cell_opt(row, col_indices.get("IS_REPLICATION"))
                            .or_else(|| self.get_cell_opt(row, col_indices.get("ROLREPLICATION"))),
                    ),
                    connection_limit: self.get_cell_opt(row, col_indices.get("CONNECTION_LIMIT"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("ROLCONNLIMIT")))
                        .and_then(|s| s.parse().ok()),
                })
            })
            .collect()
    }

    fn parse_tablespaces(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<TablespaceInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "TABLESPACE_NAME", "SPCNAME",
            "LOCATION", "SPCLOCATION",
            "OWNER", "SPCOWNER",
            "SIZE"
        ]);

        rows.iter()
            .filter_map(|row| {
                let name = self.get_cell_opt(row, col_indices.get("TABLESPACE_NAME"))
                    .or_else(|| self.get_cell_opt(row, col_indices.get("SPCNAME")))?;
                if name.is_empty() {
                    return None;
                }

                Some(TablespaceInfo {
                    name,
                    location: self.get_cell_opt(row, col_indices.get("LOCATION"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("SPCLOCATION"))),
                    owner: self.get_cell_opt(row, col_indices.get("OWNER"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("SPCOWNER"))),
                    size: self.get_cell_opt(row, col_indices.get("SIZE")),
                })
            })
            .collect()
    }

    fn parse_sessions(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<SessionInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "PID", "ID", "SESSION_ID",
            "USERNAME", "USENAME", "USER", "LOGIN_NAME",
            "DATABASE_NAME", "DATNAME", "DB",
            "CLIENT_ADDR", "HOST", "HOST_NAME",
            "STATE", "STATUS", "COMMAND",
            "QUERY", "INFO",
            "BACKEND_START", "LOGIN_TIME"
        ]);

        rows.iter()
            .filter_map(|row| {
                let pid = self.get_cell_opt(row, col_indices.get("PID"))
                    .or_else(|| self.get_cell_opt(row, col_indices.get("ID")))
                    .or_else(|| self.get_cell_opt(row, col_indices.get("SESSION_ID")))
                    .and_then(|s| s.parse().ok())?;

                Some(SessionInfo {
                    pid,
                    username: self.get_cell_opt(row, col_indices.get("USERNAME"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("USENAME")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("USER")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("LOGIN_NAME"))),
                    database: self.get_cell_opt(row, col_indices.get("DATABASE_NAME"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("DATNAME")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("DB"))),
                    client_addr: self.get_cell_opt(row, col_indices.get("CLIENT_ADDR"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("HOST")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("HOST_NAME"))),
                    state: self.get_cell_opt(row, col_indices.get("STATE"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("STATUS")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("COMMAND"))),
                    query: self.get_cell_opt(row, col_indices.get("QUERY"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("INFO"))),
                    backend_start: self.get_cell_opt(row, col_indices.get("BACKEND_START"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("LOGIN_TIME"))),
                })
            })
            .collect()
    }

    fn parse_locks(
        &self,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
    ) -> Vec<LockInfo> {
        let col_indices = self.find_column_indices(columns, &[
            "PID",
            "LOCKTYPE", "LOCK_TYPE", "RESOURCE_TYPE", "TRX_STATE",
            "MODE", "LOCK_MODE", "REQUEST_MODE",
            "GRANTED", "LOCK_STATUS", "REQUEST_STATUS",
            "RELATION_NAME", "RELATION", "OBJECT_NAME",
            "DATABASE_NAME", "DATABASE", "OBJECT_SCHEMA", "RESOURCE_DATABASE_ID"
        ]);

        rows.iter()
            .filter_map(|row| {
                let pid = self.get_cell_opt(row, col_indices.get("PID"))
                    .and_then(|s| s.parse().ok())?;

                Some(LockInfo {
                    pid,
                    lock_type: self.get_cell_opt(row, col_indices.get("LOCKTYPE"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("LOCK_TYPE")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("RESOURCE_TYPE")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("TRX_STATE"))),
                    mode: self.get_cell_opt(row, col_indices.get("MODE"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("LOCK_MODE")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("REQUEST_MODE"))),
                    granted: self.get_cell_opt(row, col_indices.get("GRANTED"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("LOCK_STATUS")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("REQUEST_STATUS")))
                        .map(|s| matches!(s.trim().to_uppercase().as_str(), "TRUE" | "T" | "1" | "GRANT" | "GRANTED"))
                        .unwrap_or(false),
                    relation_name: self.get_cell_opt(row, col_indices.get("RELATION_NAME"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("RELATION")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("OBJECT_NAME"))),
                    database: self.get_cell_opt(row, col_indices.get("DATABASE_NAME"))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("DATABASE")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("OBJECT_SCHEMA")))
                        .or_else(|| self.get_cell_opt(row, col_indices.get("RESOURCE_DATABASE_ID"))),
                })
            })
            .collect()
    }

    pub fn parse_metadata_response(
        &self,
        metadata_type: &str,
        columns: &[crate::generated::ColumnMeta],
        rows: &[Vec<String>],
        table: Option<&str>,
    ) -> serde_json::Value {
        match metadata_type {
            "catalogs" => {
                let catalogs: Vec<_> = rows.iter()
                    .filter_map(|row| {
                        let name = row.first()?.clone();
                        if name.is_empty() { None } else { Some(serde_json::json!({"name": name})) }
                    })
                    .collect();
                serde_json::json!({"catalogs": catalogs})
            }
            "schemas" => {
                let schemas: Vec<_> = self.parse_schemas(rows).into_iter().map(|s| {
                    serde_json::json!({"name": s.name, "catalog": s.catalog})
                }).collect();
                serde_json::json!({"schemas": schemas})
            }
            "tables" | "all_tables" | "system_tables" => {
                let tables: Vec<_> = self.parse_tables(columns, rows).into_iter().map(|t| {
                    serde_json::json!({
                        "name": t.name,
                        "type": format!("{:?}", t.table_type),
                        "schema": t.schema,
                        "catalog": t.catalog,
                        "comment": t.comment,
                    })
                }).collect();
                serde_json::json!({"tables": tables})
            }
            "views" => {
                let views: Vec<_> = self.parse_tables(columns, rows).into_iter().map(|v| {
                    serde_json::json!({
                        "name": v.name,
                        "type": format!("{:?}", v.table_type),
                        "schema": v.schema,
                        "comment": v.comment,
                    })
                }).collect();
                serde_json::json!({"views": views})
            }
            "materialized_views" => {
                let views: Vec<_> = self.parse_tables(columns, rows).into_iter().map(|v| {
                    serde_json::json!({"name": v.name, "type": "MaterializedView"})
                }).collect();
                serde_json::json!({"materialized_views": views})
            }
            "columns" => {
                let cols: Vec<_> = self.parse_columns(columns, rows).into_iter().map(|c| {
                    serde_json::json!({
                        "name": c.name,
                        "type": c.data_type,
                        "nullable": c.nullable,
                        "ordinal": c.ordinal_position,
                        "default": c.default_value,
                        "primary_key": c.is_primary_key,
                        "foreign_key": c.is_foreign_key,
                        "comment": c.comment,
                    })
                }).collect();
                serde_json::json!({"columns": cols})
            }
            "indexes" | "unique_indexes" => {
                let indexes: Vec<_> = self.parse_indexes(columns, rows).into_iter().map(|i| {
                    serde_json::json!({
                        "name": i.name,
                        "unique": i.is_unique,
                        "columns": i.columns,
                        "type": i.index_type,
                    })
                }).collect();
                serde_json::json!({"indexes": indexes})
            }
            "primary_keys" => {
                let pks = self.parse_primary_keys(columns, rows, table.unwrap_or(""));
                let pk_rows: Vec<_> = pks.into_iter().flat_map(|pk| {
                    pk.columns.into_iter().map(move |col| {
                        serde_json::json!({"pk_name": pk.name.clone(), "column": col})
                    })
                }).collect();
                serde_json::json!({"primary_keys": pk_rows})
            }
            "foreign_keys" | "exported_keys" => {
                let fks = self.parse_foreign_keys(columns, rows, table.unwrap_or(""));
                let fk_rows: Vec<_> = fks.into_iter().flat_map(|fk| {
                    let fk_name = fk.name.clone();
                    let fk_table = fk.table_name.clone();
                    let fk_catalog = fk.catalog.clone();
                    let fk_schema = fk.schema.clone();
                    let pk_table = fk.ref_table.clone();
                    let pk_catalog = fk.ref_catalog.clone();
                    let pk_schema = fk.ref_schema.clone();
                    fk.columns.into_iter().zip(fk.ref_columns).map(move |(fk_col, pk_col)| {
                        serde_json::json!({
                            "fk_name": fk_name.clone(),
                            "fk_table": fk_table.clone(),
                            "fk_catalog": fk_catalog.clone(),
                            "fk_schema": fk_schema.clone(),
                            "fk_column": fk_col,
                            "pk_table": pk_table,
                            "pk_catalog": pk_catalog,
                            "pk_schema": pk_schema,
                            "pk_column": pk_col,
                        })
                    })
                }).collect();
                serde_json::json!({"foreign_keys": fk_rows})
            }
            "procedures" => {
                let procs: Vec<_> = self.parse_procedures(columns, rows).into_iter().map(|p| {
                    serde_json::json!({
                        "name": p.name,
                        "type": format!("{:?}", p.procedure_type),
                    })
                }).collect();
                serde_json::json!({"procedures": procs})
            }
            "functions" => {
                let funcs: Vec<_> = self.parse_functions(columns, rows).into_iter().map(|f| {
                    serde_json::json!({
                        "name": f.name,
                        "type": "FUNCTION",
                    })
                }).collect();
                serde_json::json!({"functions": funcs})
            }
            "triggers" => {
                let triggers: Vec<_> = self.parse_triggers(columns, rows).into_iter().map(|t| {
                    serde_json::json!({
                        "name": t.name,
                        "table_name": t.table_name,
                        "event": t.event,
                        "timing": t.timing,
                        "definition": t.definition,
                    })
                }).collect();
                serde_json::json!({"triggers": triggers})
            }
            "sequences" => {
                let seqs: Vec<_> = self.parse_sequences(columns, rows).into_iter().map(|s| {
                    serde_json::json!({
                        "name": s.name,
                        "current_value": s.current_value,
                        "increment": s.increment,
                        "start_value": s.start_value,
                        "min_value": s.min_value,
                        "max_value": s.max_value,
                        "data_type": s.data_type,
                        "is_cyclic": s.is_cyclic,
                    })
                }).collect();
                serde_json::json!({"sequences": seqs})
            }
            "extensions" => {
                let exts: Vec<_> = self.parse_extensions(columns, rows).into_iter().map(|e| {
                    serde_json::json!({
                        "name": e.name,
                        "version": e.version,
                        "schema": e.schema,
                        "relocatable": e.relocatable,
                    })
                }).collect();
                serde_json::json!({"extensions": exts})
            }
            "roles" => {
                let roles: Vec<_> = self.parse_roles(columns, rows).into_iter().map(|r| {
                    serde_json::json!({
                        "name": r.name,
                        "superuser": r.is_superuser,
                        "can_login": r.can_login,
                        "can_create_db": r.can_create_db,
                        "can_create_role": r.can_create_role,
                        "is_replication": r.is_replication,
                        "connection_limit": r.connection_limit,
                    })
                }).collect();
                serde_json::json!({"roles": roles})
            }
            "tablespaces" => {
                let tss: Vec<_> = self.parse_tablespaces(columns, rows).into_iter().map(|t| {
                    serde_json::json!({
                        "name": t.name,
                        "location": t.location,
                        "owner": t.owner,
                        "size": t.size,
                    })
                }).collect();
                serde_json::json!({"tablespaces": tss})
            }
            "sessions" => {
                let sessions: Vec<_> = self.parse_sessions(columns, rows).into_iter().map(|s| {
                    serde_json::json!({
                        "pid": s.pid,
                        "user": s.username,
                        "database": s.database,
                        "client_addr": s.client_addr,
                        "state": s.state,
                        "query": s.query,
                        "backend_start": s.backend_start,
                    })
                }).collect();
                serde_json::json!({"sessions": sessions})
            }
            "locks" => {
                let locks: Vec<_> = self.parse_locks(columns, rows).into_iter().map(|l| {
                    serde_json::json!({
                        "pid": l.pid,
                        "type": l.lock_type,
                        "mode": l.mode,
                        "granted": l.granted,
                        "relation": l.relation_name,
                        "database": l.database,
                    })
                }).collect();
                serde_json::json!({"locks": locks})
            }
            _ => {
                let raw_columns: Vec<_> = columns.iter().map(|c| {
                    serde_json::json!({
                        "name": c.name,
                        "label": c.label,
                        "type_name": c.type_name,
                    })
                }).collect();
                let decoded_rows: Vec<Vec<serde_json::Value>> = rows.iter().map(|row| {
                    row.iter().map(|cell| {
                        if cell == "\u{0000}NULL\u{0000}" {
                            serde_json::Value::Null
                        } else if let Some(unescaped) = cell.strip_prefix("\u{0000}ESC\u{0000}") {
                            serde_json::Value::String(unescaped.to_string())
                        } else {
                            serde_json::Value::String(cell.clone())
                        }
                    }).collect()
                }).collect();
                serde_json::json!({
                    "columns": raw_columns,
                    "rows": decoded_rows,
                    "row_count": decoded_rows.len(),
                })
            }
        }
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

    #[test]
    fn test_parse_metadata_response_primary_and_foreign_keys() {
        let bridge = Arc::new(ThriftBridgeManager::new(
            "fake.jar".to_string(),
            "drivers/".to_string(),
        ));
        let provider = SchemaProvider::new(bridge);

        let pk_cols = vec![
            make_column_meta("TABLE_NAME"),
            make_column_meta("COLUMN_NAME"),
            make_column_meta("PK_NAME"),
        ];
        let pk_rows = vec![vec![
            "orders".to_string(),
            "id".to_string(),
            "orders_pkey".to_string(),
        ]];
        let pk_json = provider.parse_metadata_response("primary_keys", &pk_cols, &pk_rows, Some("orders"));
        let pks = pk_json["primary_keys"].as_array().expect("primary_keys array");
        assert_eq!(pks.len(), 1);
        assert_eq!(pks[0]["pk_name"], "orders_pkey");
        assert_eq!(pks[0]["column"], "id");

        let fk_cols = vec![
            make_column_meta("FK_NAME"),
            make_column_meta("FKCOLUMN_NAME"),
            make_column_meta("PKTABLE_NAME"),
            make_column_meta("PKCOLUMN_NAME"),
        ];
        let fk_rows = vec![vec![
            "fk_orders_user".to_string(),
            "user_id".to_string(),
            "users".to_string(),
            "id".to_string(),
        ]];
        let fk_json = provider.parse_metadata_response("foreign_keys", &fk_cols, &fk_rows, Some("orders"));
        let fks = fk_json["foreign_keys"].as_array().expect("foreign_keys array");
        assert_eq!(fks.len(), 1);
        assert_eq!(fks[0]["fk_name"], "fk_orders_user");
        assert_eq!(fks[0]["fk_column"], "user_id");
        assert_eq!(fks[0]["pk_table"], "users");
        assert_eq!(fks[0]["pk_column"], "id");
    }

    #[test]
    fn test_hydrate_column_keys_sets_pk_and_fk() {
        let mut cols = vec![
            ColumnInfo {
                name: "id".to_string(),
                data_type: "INTEGER".to_string(),
                nullable: false,
                ordinal_position: 1,
                default_value: None,
                is_primary_key: false,
                is_foreign_key: false,
                comment: None,
            },
            ColumnInfo {
                name: "user_id".to_string(),
                data_type: "INTEGER".to_string(),
                nullable: false,
                ordinal_position: 2,
                default_value: None,
                is_primary_key: false,
                is_foreign_key: false,
                comment: None,
            },
        ];
        let pks = vec![ConstraintInfo {
            name: "orders_pkey".to_string(),
            catalog: None,
            schema: None,
            table_name: "orders".to_string(),
            constraint_type: ConstraintType::PrimaryKey,
            columns: vec!["ID".to_string()],
            ref_table: None,
            ref_catalog: None,
            ref_schema: None,
            ref_columns: vec![],
            check_clause: None,
        }];
        let fks = vec![ConstraintInfo {
            name: "fk_orders_user".to_string(),
            catalog: None,
            schema: None,
            table_name: "orders".to_string(),
            constraint_type: ConstraintType::ForeignKey,
            columns: vec!["USER_ID".to_string()],
            ref_table: Some("users".to_string()),
            ref_catalog: None,
            ref_schema: None,
            ref_columns: vec!["id".to_string()],
            check_clause: None,
        }];

        SchemaProvider::hydrate_column_keys(&mut cols, &pks, &fks);
        assert!(cols[0].is_primary_key);
        assert!(!cols[0].is_foreign_key);
        assert!(!cols[1].is_primary_key);
        assert!(cols[1].is_foreign_key);
    }
}

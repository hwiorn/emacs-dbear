#![allow(dead_code)]

use serde::{Deserialize, Serialize};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CatalogInfo {
    pub name: String,
    pub schemas: Vec<SchemaInfo>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SchemaInfo {
    pub name: String,
    pub catalog: Option<String>,
    pub tables: Vec<TableInfo>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TableInfo {
    pub name: String,
    pub schema: Option<String>,
    pub catalog: Option<String>,
    pub table_type: TableType,
    pub columns: Vec<ColumnInfo>,
    pub comment: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum TableType {
    Table,
    PartitionedTable,
    View,
    MaterializedView,
    SystemTable,
    Temporary,
    Foreign,
    Unknown,
}

impl TableType {
    pub fn from_str(s: &str) -> Self {
        match s.to_uppercase().as_str() {
            "TABLE" | "BASE TABLE" => TableType::Table,
            "PARTITIONED TABLE" => TableType::PartitionedTable,
            "VIEW" => TableType::View,
            "MATERIALIZED VIEW" => TableType::MaterializedView,
            "SYSTEM TABLE" | "SYSTEM VIEW" => TableType::SystemTable,
            "LOCAL TEMPORARY" | "GLOBAL TEMPORARY" | "TEMPORARY" => TableType::Temporary,
            "FOREIGN TABLE" | "FOREIGN" => TableType::Foreign,
            _ => TableType::Unknown,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ColumnInfo {
    pub name: String,
    pub data_type: String,
    pub nullable: bool,
    pub ordinal_position: i32,
    pub default_value: Option<String>,
    pub is_primary_key: bool,
    pub is_foreign_key: bool,
    pub comment: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct IndexInfo {
    pub name: String,
    pub table_name: String,
    pub schema: Option<String>,
    pub is_unique: bool,
    pub is_primary: bool,
    pub index_type: Option<String>,
    pub columns: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ConstraintInfo {
    pub name: String,
    pub table_name: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub catalog: Option<String>,
    pub schema: Option<String>,
    pub constraint_type: ConstraintType,
    pub columns: Vec<String>,
    pub ref_table: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ref_catalog: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub ref_schema: Option<String>,
    pub ref_columns: Vec<String>,
    pub check_clause: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ConstraintType {
    PrimaryKey,
    ForeignKey,
    Unique,
    Check,
    Unknown,
}

impl ConstraintType {
    pub fn from_str(s: &str) -> Self {
        match s.to_uppercase().as_str() {
            "PRIMARY KEY" | "P" => ConstraintType::PrimaryKey,
            "FOREIGN KEY" | "F" | "R" => ConstraintType::ForeignKey,
            "UNIQUE" | "U" => ConstraintType::Unique,
            "CHECK" | "C" => ConstraintType::Check,
            _ => ConstraintType::Unknown,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TriggerInfo {
    pub name: String,
    pub table_name: String,
    pub schema: Option<String>,
    pub event: String,
    pub timing: String,
    pub definition: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProcedureInfo {
    pub name: String,
    pub schema: Option<String>,
    pub procedure_type: ProcedureType,
    pub return_type: Option<String>,
    pub definition: Option<String>,
    pub parameters: Vec<ParameterInfo>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ProcedureType {
    Procedure,
    Function,
    Unknown,
}

impl ProcedureType {
    pub fn from_str(s: &str) -> Self {
        match s.to_uppercase().as_str() {
            "PROCEDURE" => ProcedureType::Procedure,
            "FUNCTION" => ProcedureType::Function,
            _ => ProcedureType::Unknown,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ParameterInfo {
    pub name: String,
    pub data_type: String,
    pub mode: ParameterMode,
    pub ordinal_position: i32,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum ParameterMode {
    In,
    Out,
    InOut,
    Unknown,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SequenceInfo {
    pub name: String,
    pub schema: Option<String>,
    pub data_type: Option<String>,
    pub start_value: Option<i64>,
    pub min_value: Option<i64>,
    pub max_value: Option<i64>,
    pub increment: Option<i64>,
    pub is_cyclic: bool,
    pub current_value: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ExtensionInfo {
    pub name: String,
    pub version: Option<String>,
    pub schema: Option<String>,
    pub relocatable: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RoleInfo {
    pub name: String,
    pub is_superuser: bool,
    pub can_create_db: bool,
    pub can_create_role: bool,
    pub can_login: bool,
    pub is_replication: bool,
    pub connection_limit: Option<i32>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct TablespaceInfo {
    pub name: String,
    pub location: Option<String>,
    pub size: Option<String>,
    pub owner: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SessionInfo {
    pub pid: i64,
    pub username: Option<String>,
    pub database: Option<String>,
    pub client_addr: Option<String>,
    pub state: Option<String>,
    pub query: Option<String>,
    pub backend_start: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct LockInfo {
    pub pid: i64,
    pub lock_type: Option<String>,
    pub mode: Option<String>,
    pub granted: bool,
    pub relation_name: Option<String>,
    pub database: Option<String>,
}

impl TableInfo {
    pub fn qualified_name(&self) -> String {
        match (&self.catalog, &self.schema) {
            (Some(c), Some(s)) => format!("{}.{}.{}", c, s, self.name),
            (None, Some(s)) => format!("{}.{}", s, self.name),
            _ => self.name.clone(),
        }
    }

    pub fn column_names(&self) -> Vec<&str> {
        self.columns.iter().map(|c| c.name.as_str()).collect()
    }

    pub fn get_column(&self, name: &str) -> Option<&ColumnInfo> {
        let name_upper = name.to_uppercase();
        self.columns
            .iter()
            .find(|c| c.name.to_uppercase() == name_upper)
    }
}

impl ColumnInfo {
    pub fn display_type(&self) -> String {
        if self.nullable {
            self.data_type.clone()
        } else {
            format!("{} NOT NULL", self.data_type)
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_table_type_from_str() {
        assert_eq!(TableType::from_str("TABLE"), TableType::Table);
        assert_eq!(TableType::from_str("BASE TABLE"), TableType::Table);
        assert_eq!(TableType::from_str("VIEW"), TableType::View);
        assert_eq!(
            TableType::from_str("MATERIALIZED VIEW"),
            TableType::MaterializedView
        );
        assert_eq!(TableType::from_str("unknown"), TableType::Unknown);
    }

    #[test]
    fn test_table_qualified_name() {
        let table = TableInfo {
            name: "users".to_string(),
            schema: Some("public".to_string()),
            catalog: Some("mydb".to_string()),
            table_type: TableType::Table,
            columns: vec![],
            comment: None,
        };
        assert_eq!(table.qualified_name(), "mydb.public.users");

        let table2 = TableInfo {
            name: "orders".to_string(),
            schema: Some("public".to_string()),
            catalog: None,
            table_type: TableType::Table,
            columns: vec![],
            comment: None,
        };
        assert_eq!(table2.qualified_name(), "public.orders");
    }

    #[test]
    fn test_column_display_type() {
        let col = ColumnInfo {
            name: "id".to_string(),
            data_type: "INTEGER".to_string(),
            nullable: false,
            ordinal_position: 1,
            default_value: None,
            is_primary_key: true,
            is_foreign_key: false,
            comment: None,
        };
        assert_eq!(col.display_type(), "INTEGER NOT NULL");

        let col2 = ColumnInfo {
            name: "name".to_string(),
            data_type: "VARCHAR(255)".to_string(),
            nullable: true,
            ordinal_position: 2,
            default_value: None,
            is_primary_key: false,
            is_foreign_key: false,
            comment: None,
        };
        assert_eq!(col2.display_type(), "VARCHAR(255)");
    }
}

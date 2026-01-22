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

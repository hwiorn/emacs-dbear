use serde::{Deserialize, Serialize};
use std::collections::HashMap;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DriverDescriptor {
    pub id: String,
    pub name: String,
    pub icon: Option<String>,
    pub driver_class: String,
    pub url_template: String,
    pub default_port: Option<u16>,
    pub default_database: Option<String>,
    pub default_user: Option<String>,
    pub maven_artifacts: Vec<String>,
    pub properties: HashMap<String, String>,
}

pub struct DriverRegistry {
    drivers: HashMap<String, DriverDescriptor>,
}

impl DriverRegistry {
    pub fn new() -> Self {
        let mut registry = Self {
            drivers: HashMap::new(),
        };
        registry.register_builtin_drivers();
        registry
    }

    fn register_builtin_drivers(&mut self) {
        self.register(DriverDescriptor {
            id: "postgresql".to_string(),
            name: "PostgreSQL".to_string(),
            icon: Some("postgresql_icon.png".to_string()),
            driver_class: "org.postgresql.Driver".to_string(),
            url_template: "jdbc:postgresql://{host}:{port}/{database}".to_string(),
            default_port: Some(5432),
            default_database: Some("postgres".to_string()),
            default_user: Some("postgres".to_string()),
            maven_artifacts: vec!["org.postgresql:postgresql:42.7.2".to_string()],
            properties: HashMap::new(),
        });

        self.register(DriverDescriptor {
            id: "mysql".to_string(),
            name: "MySQL".to_string(),
            icon: Some("mysql_icon.png".to_string()),
            driver_class: "com.mysql.cj.jdbc.Driver".to_string(),
            url_template: "jdbc:mysql://{host}:{port}/{database}".to_string(),
            default_port: Some(3306),
            default_database: None,
            default_user: Some("root".to_string()),
            maven_artifacts: vec!["com.mysql:mysql-connector-j:8.2.0".to_string()],
            properties: HashMap::new(),
        });

        self.register(DriverDescriptor {
            id: "mariadb".to_string(),
            name: "MariaDB".to_string(),
            icon: Some("mariadb_icon.png".to_string()),
            driver_class: "org.mariadb.jdbc.Driver".to_string(),
            url_template: "jdbc:mariadb://{host}:{port}/{database}".to_string(),
            default_port: Some(3306),
            default_database: None,
            default_user: Some("root".to_string()),
            maven_artifacts: vec!["org.mariadb.jdbc:mariadb-java-client:3.3.2".to_string()],
            properties: HashMap::new(),
        });

        self.register(DriverDescriptor {
            id: "sqlite".to_string(),
            name: "SQLite".to_string(),
            icon: Some("sqlite_icon.png".to_string()),
            driver_class: "org.sqlite.JDBC".to_string(),
            url_template: "jdbc:sqlite:{database}".to_string(),
            default_port: None,
            default_database: None,
            default_user: None,
            maven_artifacts: vec!["org.xerial:sqlite-jdbc:3.45.0.0".to_string()],
            properties: HashMap::new(),
        });

        self.register(DriverDescriptor {
            id: "h2".to_string(),
            name: "H2".to_string(),
            icon: Some("h2_icon.png".to_string()),
            driver_class: "org.h2.Driver".to_string(),
            url_template: "jdbc:h2:{database}".to_string(),
            default_port: None,
            default_database: None,
            default_user: Some("sa".to_string()),
            maven_artifacts: vec!["com.h2database:h2:2.2.224".to_string()],
            properties: HashMap::new(),
        });

        self.register(DriverDescriptor {
            id: "clickhouse".to_string(),
            name: "ClickHouse".to_string(),
            icon: Some("clickhouse_icon.png".to_string()),
            driver_class: "com.clickhouse.jdbc.ClickHouseDriver".to_string(),
            url_template: "jdbc:clickhouse://{host}:{port}/{database}".to_string(),
            default_port: Some(8123),
            default_database: Some("default".to_string()),
            default_user: Some("default".to_string()),
            maven_artifacts: vec![
                "com.clickhouse:clickhouse-jdbc:0.6.0".to_string(),
                "org.apache.httpcomponents.client5:httpclient5:5.3".to_string(),
            ],
            properties: HashMap::new(),
        });

        self.register(DriverDescriptor {
            id: "mssql".to_string(),
            name: "Microsoft SQL Server".to_string(),
            icon: Some("mssql_icon.png".to_string()),
            driver_class: "com.microsoft.sqlserver.jdbc.SQLServerDriver".to_string(),
            url_template: "jdbc:sqlserver://{host}:{port};databaseName={database}".to_string(),
            default_port: Some(1433),
            default_database: Some("master".to_string()),
            default_user: Some("sa".to_string()),
            maven_artifacts: vec!["com.microsoft.sqlserver:mssql-jdbc:12.4.2.jre11".to_string()],
            properties: HashMap::new(),
        });

        self.register(DriverDescriptor {
            id: "oracle".to_string(),
            name: "Oracle".to_string(),
            icon: Some("oracle_icon.png".to_string()),
            driver_class: "oracle.jdbc.OracleDriver".to_string(),
            url_template: "jdbc:oracle:thin:@{host}:{port}/{database}".to_string(),
            default_port: Some(1521),
            default_database: Some("FREEPDB1".to_string()),
            default_user: Some("system".to_string()),
            maven_artifacts: vec!["com.oracle.database.jdbc:ojdbc11:23.3.0.23.09".to_string()],
            properties: HashMap::new(),
        });

        self.register(DriverDescriptor {
            id: "duckdb".to_string(),
            name: "DuckDB".to_string(),
            icon: Some("duckdb_icon.png".to_string()),
            driver_class: "org.duckdb.DuckDBDriver".to_string(),
            url_template: "jdbc:duckdb:{database}".to_string(),
            default_port: None,
            default_database: None,
            default_user: None,
            maven_artifacts: vec!["org.duckdb:duckdb_jdbc:0.10.0".to_string()],
            properties: HashMap::new(),
        });
    }

    pub fn register(&mut self, driver: DriverDescriptor) {
        self.drivers.insert(driver.id.clone(), driver);
    }

    #[allow(dead_code)]
    pub fn get(&self, id: &str) -> Option<&DriverDescriptor> {
        self.drivers.get(id)
    }

    pub fn list(&self) -> Vec<&DriverDescriptor> {
        self.drivers.values().collect()
    }
}

impl Default for DriverRegistry {
    fn default() -> Self {
        Self::new()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn test_driver_registry() {
        let registry = DriverRegistry::new();

        assert!(registry.get("postgresql").is_some());
        assert!(registry.get("mysql").is_some());
        assert!(registry.get("sqlite").is_some());
        assert!(registry.get("unknown").is_none());
    }

    #[test]
    fn test_driver_descriptor() {
        let registry = DriverRegistry::new();
        let pg = registry.get("postgresql").unwrap();

        assert_eq!(pg.name, "PostgreSQL");
        assert_eq!(pg.default_port, Some(5432));
        assert_eq!(pg.driver_class, "org.postgresql.Driver");
    }
}

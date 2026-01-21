#!/usr/bin/env python3
"""
Migrate all DBear plugins to the new API (org.dbear.plugin.api.*)
"""

import os
import re
import json
from pathlib import Path

PLUGINS_DIR = Path("dbear-plugins")

# Plugin configurations: plugin_name -> (driver_class, default_port, category, url_template)
PLUGIN_CONFIGS = {
    # Phase 1-2: Core
    "sqlite": ("org.sqlite.JDBC", 0, "Embedded", "jdbc:sqlite:{database}"),
    "postgresql": (
        "org.postgresql.Driver",
        5432,
        "RDBMS",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
    "mysql": (
        "com.mysql.cj.jdbc.Driver",
        3306,
        "RDBMS",
        "jdbc:mysql://{host}:{port}/{database}",
    ),
    "oracle": (
        "oracle.jdbc.OracleDriver",
        1521,
        "Enterprise",
        "jdbc:oracle:thin:@{host}:{port}:{database}",
    ),
    "mssql": (
        "com.microsoft.sqlserver.jdbc.SQLServerDriver",
        1433,
        "Enterprise",
        "jdbc:sqlserver://{host}:{port};databaseName={database}",
    ),
    "db2": (
        "com.ibm.db2.jcc.DB2Driver",
        50000,
        "Enterprise",
        "jdbc:db2://{host}:{port}/{database}",
    ),
    "clickhouse": (
        "com.clickhouse.jdbc.ClickHouseDriver",
        8123,
        "Analytics",
        "jdbc:clickhouse://{host}:{port}/{database}",
    ),
    "snowflake": (
        "net.snowflake.client.jdbc.SnowflakeDriver",
        443,
        "Cloud",
        "jdbc:snowflake://{host}/?db={database}",
    ),
    "bigquery": (
        "com.simba.googlebigquery.jdbc.Driver",
        443,
        "Cloud",
        "jdbc:bigquery://https://www.googleapis.com/bigquery/v2:443;ProjectId={database}",
    ),
    "redshift": (
        "com.amazon.redshift.jdbc42.Driver",
        5439,
        "Cloud",
        "jdbc:redshift://{host}:{port}/{database}",
    ),
    "h2": ("org.h2.Driver", 0, "Embedded", "jdbc:h2:{database}"),
    "duckdb": ("org.duckdb.DuckDBDriver", 0, "Embedded", "jdbc:duckdb:{database}"),
    "mariadb": (
        "org.mariadb.jdbc.Driver",
        3306,
        "RDBMS",
        "jdbc:mariadb://{host}:{port}/{database}",
    ),
    "derby": (
        "org.apache.derby.jdbc.EmbeddedDriver",
        0,
        "Embedded",
        "jdbc:derby:{database}",
    ),
    "generic": ("java.sql.Driver", 0, "Generic", "jdbc:{database}"),
    # Phase 3-5: Enterprise & RDBMS
    "db2i": (
        "com.ibm.as400.access.AS400JDBCDriver",
        446,
        "Enterprise",
        "jdbc:as400://{host}/{database}",
    ),
    "db2zos": (
        "com.ibm.db2.jcc.DB2Driver",
        446,
        "Enterprise",
        "jdbc:db2://{host}:{port}/{database}",
    ),
    "athena": (
        "com.simba.athena.jdbc.Driver",
        443,
        "Cloud",
        "jdbc:awsathena://athena.{host}.amazonaws.com:443",
    ),
    "databricks": (
        "com.databricks.client.jdbc.Driver",
        443,
        "Cloud",
        "jdbc:databricks://{host}:443",
    ),
    "spanner": (
        "com.google.cloud.spanner.jdbc.JdbcDriver",
        443,
        "Cloud",
        "jdbc:cloudspanner:/projects/{database}",
    ),
    "hive": (
        "org.apache.hive.jdbc.HiveDriver",
        10000,
        "Analytics",
        "jdbc:hive2://{host}:{port}/{database}",
    ),
    "trino": (
        "io.trino.jdbc.TrinoDriver",
        8080,
        "Analytics",
        "jdbc:trino://{host}:{port}/{database}",
    ),
    "hsqldb": (
        "org.hsqldb.jdbc.JDBCDriver",
        9001,
        "Embedded",
        "jdbc:hsqldb:{database}",
    ),
    "firebird": (
        "org.firebirdsql.jdbc.FBDriver",
        3050,
        "RDBMS",
        "jdbc:firebirdsql://{host}:{port}/{database}",
    ),
    "informix": (
        "com.informix.jdbc.IfxDriver",
        9088,
        "Enterprise",
        "jdbc:informix-sqli://{host}:{port}/{database}",
    ),
    "hana": (
        "com.sap.db.jdbc.Driver",
        30015,
        "Enterprise",
        "jdbc:sap://{host}:{port}/?databaseName={database}",
    ),
    "teradata": (
        "com.teradata.jdbc.TeraDriver",
        1025,
        "Enterprise",
        "jdbc:teradata://{host}/DATABASE={database}",
    ),
    "vertica": (
        "com.vertica.jdbc.Driver",
        5433,
        "Analytics",
        "jdbc:vertica://{host}:{port}/{database}",
    ),
    "netezza": (
        "org.netezza.Driver",
        5480,
        "Analytics",
        "jdbc:netezza://{host}:{port}/{database}",
    ),
    "exasol": (
        "com.exasol.jdbc.EXADriver",
        8563,
        "Analytics",
        "jdbc:exa:{host}:{port}",
    ),
    # Phase 6-7: PostgreSQL-compatible & Regional
    "cockroachdb": (
        "org.postgresql.Driver",
        26257,
        "NewSQL",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
    "yugabytedb": (
        "com.yugabyte.Driver",
        5433,
        "NewSQL",
        "jdbc:yugabytedb://{host}:{port}/{database}",
    ),
    "timescaledb": (
        "org.postgresql.Driver",
        5432,
        "TimeSeries",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
    "greenplum": (
        "org.postgresql.Driver",
        5432,
        "Analytics",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
    "materialize": (
        "org.postgresql.Driver",
        6875,
        "Streaming",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
    "cratedb": (
        "io.crate.client.jdbc.CrateDriver",
        5432,
        "Distributed",
        "jdbc:crate://{host}:{port}/{database}",
    ),
    "risingwave": (
        "org.postgresql.Driver",
        4566,
        "Streaming",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
    "tidb": (
        "com.mysql.cj.jdbc.Driver",
        4000,
        "NewSQL",
        "jdbc:mysql://{host}:{port}/{database}",
    ),
    "oceanbase": (
        "com.oceanbase.jdbc.Driver",
        2881,
        "Distributed",
        "jdbc:oceanbase://{host}:{port}/{database}",
    ),
    "altibase": (
        "Altibase.jdbc.driver.AltibaseDriver",
        20300,
        "RDBMS",
        "jdbc:Altibase://{host}:{port}/{database}",
    ),
    "cubrid": (
        "cubrid.jdbc.driver.CUBRIDDriver",
        33000,
        "RDBMS",
        "jdbc:cubrid:{host}:{port}:{database}",
    ),
    "dameng": (
        "dm.jdbc.driver.DmDriver",
        5236,
        "RDBMS",
        "jdbc:dm://{host}:{port}/{database}",
    ),
    "gaussdb": (
        "com.huawei.gaussdb.jdbc.Driver",
        5432,
        "RDBMS",
        "jdbc:gaussdb://{host}:{port}/{database}",
    ),
    "kingbase": (
        "com.kingbase8.Driver",
        54321,
        "RDBMS",
        "jdbc:kingbase8://{host}:{port}/{database}",
    ),
    "databend": (
        "com.databend.jdbc.DatabendDriver",
        8000,
        "Analytics",
        "jdbc:databend://{host}:{port}/{database}",
    ),
    "gbase8s": (
        "com.gbasedbt.jdbc.Driver",
        9088,
        "RDBMS",
        "jdbc:gbasedbt-sqli://{host}:{port}/{database}",
    ),
    "denodo": (
        "com.denodo.vdp.jdbc.Driver",
        9999,
        "Virtualization",
        "jdbc:vdb://{host}:{port}/{database}",
    ),
    "phoenix": (
        "org.apache.phoenix.jdbc.PhoenixDriver",
        8765,
        "Analytics",
        "jdbc:phoenix:{host}:{port}",
    ),
    "ocient": (
        "com.ocient.jdbc.OcientDriver",
        4050,
        "Analytics",
        "jdbc:ocient://{host}:{port}/{database}",
    ),
    "iotdb": (
        "org.apache.iotdb.jdbc.IoTDBDriver",
        6667,
        "TimeSeries",
        "jdbc:iotdb://{host}:{port}/",
    ),
    # Phase 8: NoSQL & Specialized
    "mongodb": (
        "com.mongodb.jdbc.MongoDriver",
        27017,
        "NoSQL",
        "jdbc:mongodb://{host}:{port}/{database}",
    ),
    "cassandra": (
        "com.simba.cassandra.jdbc42.Driver",
        9042,
        "NoSQL",
        "jdbc:cassandra://{host}:{port}/{database}",
    ),
    "neo4j": ("org.neo4j.jdbc.Driver", 7687, "Graph", "jdbc:neo4j://{host}:{port}"),
    "elasticsearch": (
        "org.elasticsearch.xpack.sql.jdbc.EsDriver",
        9200,
        "Search",
        "jdbc:es://{host}:{port}",
    ),
    "influxdb": (
        "com.influxdb.jdbc.InfluxDriver",
        8086,
        "TimeSeries",
        "jdbc:influxdb://{host}:{port}/{database}",
    ),
    "singlestore": (
        "com.singlestore.jdbc.Driver",
        3306,
        "Distributed",
        "jdbc:singlestore://{host}:{port}/{database}",
    ),
    "voltdb": (
        "org.voltdb.jdbc.Driver",
        21212,
        "InMemory",
        "jdbc:voltdb://{host}:{port}",
    ),
    "nuodb": (
        "com.nuodb.jdbc.Driver",
        48004,
        "Distributed",
        "jdbc:com.nuodb://{host}:{port}/{database}",
    ),
    "ignite": (
        "org.apache.ignite.IgniteJdbcThinDriver",
        10800,
        "InMemory",
        "jdbc:ignite:thin://{host}:{port}",
    ),
    "questdb": (
        "org.postgresql.Driver",
        8812,
        "TimeSeries",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
    # Phase 9: Analytics & Search
    "druid": (
        "org.apache.calcite.avatica.remote.Driver",
        8082,
        "Analytics",
        "jdbc:avatica:remote:url=http://{host}:{port}/druid/v2/sql/avatica/",
    ),
    "pinot": (
        "org.apache.pinot.client.PinotDriver",
        8099,
        "Analytics",
        "jdbc:pinot://{host}:{port}",
    ),
    "solr": (
        "org.apache.solr.client.solrj.io.sql.DriverImpl",
        8983,
        "Search",
        "jdbc:solr://{host}:{port}",
    ),
    "couchbase": (
        "com.couchbase.jdbc.CBDriver",
        8093,
        "NoSQL",
        "jdbc:couchbase://{host}:{port}",
    ),
    "redis": ("com.redis.jdbc.Driver", 6379, "NoSQL", "jdbc:redis://{host}:{port}"),
    "kylin": (
        "org.apache.kylin.jdbc.Driver",
        7070,
        "Analytics",
        "jdbc:kylin://{host}:{port}/{database}",
    ),
    "doris": (
        "com.mysql.cj.jdbc.Driver",
        9030,
        "Analytics",
        "jdbc:mysql://{host}:{port}/{database}",
    ),
    "starrocks": (
        "com.mysql.cj.jdbc.Driver",
        9030,
        "Analytics",
        "jdbc:mysql://{host}:{port}/{database}",
    ),
    "firebolt": (
        "com.firebolt.FireboltDriver",
        443,
        "Cloud",
        "jdbc:firebolt://{host}/{database}",
    ),
    "yellowbrick": (
        "com.yellowbrick.jdbc.Driver",
        5432,
        "Analytics",
        "jdbc:yellowbrick://{host}:{port}/{database}",
    ),
    # Phase 10: Cloud Native & Serverless
    "splicemachine": (
        "com.splicemachine.db.jdbc.ClientDriver",
        1527,
        "HTAP",
        "jdbc:splice://{host}:{port}/{database}",
    ),
    "tdengine": (
        "com.taosdata.jdbc.TSDBDriver",
        6030,
        "TimeSeries",
        "jdbc:TAOS://{host}:{port}/{database}",
    ),
    "aerospike": (
        "com.aerospike.jdbc.AerospikeDriver",
        3000,
        "NoSQL",
        "jdbc:aerospike://{host}:{port}/{database}",
    ),
    "dremio": (
        "com.dremio.jdbc.Driver",
        31010,
        "Lakehouse",
        "jdbc:dremio:direct={host}:{port}",
    ),
    "starburst": (
        "io.trino.jdbc.TrinoDriver",
        8080,
        "Analytics",
        "jdbc:trino://{host}:{port}/{database}",
    ),
    "rockset": (
        "com.rockset.jdbc.RocksetDriver",
        443,
        "Analytics",
        "jdbc:rockset://{host}",
    ),
    "fauna": (
        "com.fauna.jdbc.FaunaDriver",
        443,
        "Serverless",
        "jdbc:fauna://{host}/{database}",
    ),
    "planetscale": (
        "com.mysql.cj.jdbc.Driver",
        3306,
        "Serverless",
        "jdbc:mysql://{host}:{port}/{database}",
    ),
    "neon": (
        "org.postgresql.Driver",
        5432,
        "Serverless",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
    "supabase": (
        "org.postgresql.Driver",
        5432,
        "Serverless",
        "jdbc:postgresql://{host}:{port}/{database}",
    ),
}


def to_pascal_case(name):
    """Convert plugin name to PascalCase"""
    special_cases = {
        "db2": "DB2",
        "db2i": "DB2i",
        "db2zos": "DB2zOS",
        "mssql": "MSSQL",
        "hsqldb": "HSQLDB",
        "h2": "H2",
        "neo4j": "Neo4j",
        "iotdb": "IoTDB",
        "gbase8s": "GBase8s",
        "tdengine": "TDengine",
    }
    if name in special_cases:
        return special_cases[name]
    return "".join(word.capitalize() for word in name.split("_"))


def generate_driver_provider(plugin_name, config):
    """Generate DriverProvider.java content"""
    driver_class, default_port, category, url_template = config
    class_name = to_pascal_case(plugin_name)

    return f'''package org.dbear.plugin.{plugin_name};

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class {class_name}DriverProvider implements DriverProvider {{

    @Override
    public String getDriverId() {{
        return "{plugin_name}";
    }}

    @Override
    public DriverInfo getDriverInfo() {{
        return DriverInfo.builder()
            .id("{plugin_name}")
            .name("{class_name}")
            .driverClass("{driver_class}")
            .defaultPort({default_port})
            .urlTemplate("{url_template}")
            .sampleUrl("{url_template.replace("{host}", "localhost").replace("{port}", str(default_port)).replace("{database}", "mydb")}")
            .category("{category}")
            .supportsSchemas(true)
            .supportsCatalogs(false)
            .build();
    }}

    @Override
    public String buildJdbcUrl(Map<String, String> params) {{
        DriverInfo info = getDriverInfo();
        String host = params.getOrDefault("host", "localhost");
        String port = params.getOrDefault("port", String.valueOf(info.getDefaultPort()));
        String database = params.getOrDefault("database", info.getDefaultDatabase());
        
        return info.getUrlTemplate()
            .replace("{{host}}", host)
            .replace("{{port}}", port)
            .replace("{{database}}", database);
    }}
}}
'''


def generate_metadata_provider(plugin_name):
    """Generate MetadataProvider.java content"""
    class_name = to_pascal_case(plugin_name)

    return f'''package org.dbear.plugin.{plugin_name};

import org.dbear.plugin.api.MetadataProvider;
import org.dbear.plugin.api.model.*;
import org.pf4j.Extension;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

@Extension
public class {class_name}MetadataProvider implements MetadataProvider {{

    @Override
    public String getDriverId() {{
        return "{plugin_name}";
    }}

    @Override
    public List<SchemaInfo> getSchemas(Connection conn, String catalog) throws SQLException {{
        List<SchemaInfo> schemas = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getSchemas(catalog, null)) {{
            while (rs.next()) {{
                schemas.add(SchemaInfo.builder()
                    .name(rs.getString("TABLE_SCHEM"))
                    .catalog(rs.getString("TABLE_CATALOG"))
                    .build());
            }}
        }}
        return schemas;
    }}

    @Override
    public List<TableInfo> getTables(Connection conn, String catalog, String schema) throws SQLException {{
        List<TableInfo> tables = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getTables(catalog, schema, "%", new String[]{{"TABLE", "VIEW"}})) {{
            while (rs.next()) {{
                tables.add(TableInfo.builder()
                    .name(rs.getString("TABLE_NAME"))
                    .schema(rs.getString("TABLE_SCHEM"))
                    .catalog(rs.getString("TABLE_CAT"))
                    .type(rs.getString("TABLE_TYPE"))
                    .remarks(rs.getString("REMARKS"))
                    .build());
            }}
        }}
        return tables;
    }}

    @Override
    public List<ColumnInfo> getColumns(Connection conn, String catalog, String schema, String table) throws SQLException {{
        List<ColumnInfo> columns = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getColumns(catalog, schema, table, "%")) {{
            while (rs.next()) {{
                columns.add(ColumnInfo.builder()
                    .name(rs.getString("COLUMN_NAME"))
                    .dataType(rs.getString("TYPE_NAME"))
                    .size(rs.getInt("COLUMN_SIZE"))
                    .decimalDigits(rs.getInt("DECIMAL_DIGITS"))
                    .nullable(rs.getInt("NULLABLE") == DatabaseMetaData.columnNullable)
                    .remarks(rs.getString("REMARKS"))
                    .defaultValue(rs.getString("COLUMN_DEF"))
                    .ordinalPosition(rs.getInt("ORDINAL_POSITION"))
                    .build());
            }}
        }}
        return columns;
    }}

    @Override
    public List<PrimaryKeyInfo> getPrimaryKeys(Connection conn, String catalog, String schema, String table) throws SQLException {{
        List<PrimaryKeyInfo> keys = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getPrimaryKeys(catalog, schema, table)) {{
            while (rs.next()) {{
                keys.add(PrimaryKeyInfo.builder()
                    .columnName(rs.getString("COLUMN_NAME"))
                    .keySeq(rs.getInt("KEY_SEQ"))
                    .pkName(rs.getString("PK_NAME"))
                    .build());
            }}
        }}
        return keys;
    }}

    @Override
    public List<IndexInfo> getIndexes(Connection conn, String catalog, String schema, String table) throws SQLException {{
        List<IndexInfo> indexes = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getIndexInfo(catalog, schema, table, false, false)) {{
            while (rs.next()) {{
                String indexName = rs.getString("INDEX_NAME");
                if (indexName != null) {{
                    indexes.add(IndexInfo.builder()
                        .name(indexName)
                        .tableName(rs.getString("TABLE_NAME"))
                        .columnName(rs.getString("COLUMN_NAME"))
                        .nonUnique(rs.getBoolean("NON_UNIQUE"))
                        .ordinalPosition(rs.getInt("ORDINAL_POSITION"))
                        .type(String.valueOf(rs.getShort("TYPE")))
                        .build());
                }}
            }}
        }}
        return indexes;
    }}

    @Override
    public List<ForeignKeyInfo> getForeignKeys(Connection conn, String catalog, String schema, String table) throws SQLException {{
        List<ForeignKeyInfo> keys = new ArrayList<>();
        try (ResultSet rs = conn.getMetaData().getImportedKeys(catalog, schema, table)) {{
            while (rs.next()) {{
                keys.add(ForeignKeyInfo.builder()
                    .fkName(rs.getString("FK_NAME"))
                    .fkColumnName(rs.getString("FKCOLUMN_NAME"))
                    .pkTableName(rs.getString("PKTABLE_NAME"))
                    .pkColumnName(rs.getString("PKCOLUMN_NAME"))
                    .keySeq(rs.getInt("KEY_SEQ"))
                    .updateRule(String.valueOf(rs.getShort("UPDATE_RULE")))
                    .deleteRule(String.valueOf(rs.getShort("DELETE_RULE")))
                    .build());
            }}
        }}
        return keys;
    }}
}}
'''


def generate_plugin_class(plugin_name):
    """Generate Plugin.java content"""
    class_name = to_pascal_case(plugin_name)

    return f"""package org.dbear.plugin.{plugin_name};

import org.pf4j.Plugin;

public class {class_name}Plugin extends Plugin {{
}}
"""


def generate_queries_class(plugin_name):
    """Generate Queries.java content - placeholder for custom queries"""
    class_name = to_pascal_case(plugin_name)

    return f"""package org.dbear.plugin.{plugin_name};

public final class {class_name}Queries {{

    private {class_name}Queries() {{}}

    // Add database-specific metadata queries here
    // These will override the default JDBC metadata methods
}}
"""


def generate_plugin_properties(plugin_name):
    """Generate plugin.properties content"""
    class_name = to_pascal_case(plugin_name)

    return f"""plugin.id=dbear-plugin-{plugin_name}
plugin.class=org.dbear.plugin.{plugin_name}.{class_name}Plugin
plugin.version=0.1.0
plugin.provider=DBear
plugin.description={class_name} database plugin for DBear
plugin.requires=*
"""


def migrate_plugin(plugin_name):
    """Migrate a single plugin to the new API"""
    if plugin_name not in PLUGIN_CONFIGS:
        print(f"  ⚠️  No config for {plugin_name}, skipping")
        return False

    config = PLUGIN_CONFIGS[plugin_name]
    class_name = to_pascal_case(plugin_name)
    plugin_dir = PLUGINS_DIR / f"dbear-plugin-{plugin_name}"
    java_dir = plugin_dir / "src/main/java/org/dbear/plugin" / plugin_name
    resources_dir = plugin_dir / "src/main/resources"

    # Create directories
    java_dir.mkdir(parents=True, exist_ok=True)
    resources_dir.mkdir(parents=True, exist_ok=True)

    # Generate files
    files = {
        java_dir / f"{class_name}DriverProvider.java": generate_driver_provider(
            plugin_name, config
        ),
        java_dir / f"{class_name}MetadataProvider.java": generate_metadata_provider(
            plugin_name
        ),
        java_dir / f"{class_name}Plugin.java": generate_plugin_class(plugin_name),
        java_dir / f"{class_name}Queries.java": generate_queries_class(plugin_name),
        resources_dir / "plugin.properties": generate_plugin_properties(plugin_name),
    }

    for path, content in files.items():
        path.write_text(content)

    return True


def main():
    print("Migrating all plugins to new API...")
    print("")

    success_count = 0
    skip_count = 0

    for plugin_name in sorted(PLUGIN_CONFIGS.keys()):
        plugin_dir = PLUGINS_DIR / f"dbear-plugin-{plugin_name}"
        if not plugin_dir.exists():
            print(f"  ⚠️  Plugin directory not found: {plugin_name}")
            skip_count += 1
            continue

        if migrate_plugin(plugin_name):
            print(f"  ✅ Migrated: {plugin_name}")
            success_count += 1
        else:
            skip_count += 1

    print("")
    print(f"Migration complete: {success_count} migrated, {skip_count} skipped")


if __name__ == "__main__":
    main()

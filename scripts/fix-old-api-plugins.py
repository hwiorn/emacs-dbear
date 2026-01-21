#!/usr/bin/env python3
import re
from pathlib import Path

PLUGINS_DIR = Path("dbear-plugins")

PLUGIN_CONFIGS = {
    "mongodb": (
        "MongoDB",
        "com.mongodb.jdbc.MongoDriver",
        27017,
        "NoSQL",
        "jdbc:mongodb://{host}:{port}/{database}",
    ),
    "influxdb": (
        "InfluxDB",
        "org.influxdb.jdbc.InfluxDBDriver",
        8086,
        "TimeSeries",
        "jdbc:influxdb://{host}:{port}/{database}",
    ),
    "nuodb": (
        "NuoDB",
        "com.nuodb.jdbc.Driver",
        48004,
        "NewSQL",
        "jdbc:com.nuodb://{host}:{port}/{database}",
    ),
    "questdb": (
        "QuestDB",
        "io.questdb.jdbc.QuestDBDriver",
        8812,
        "TimeSeries",
        "jdbc:questdb://{host}:{port}/{database}",
    ),
    "singlestore": (
        "SingleStore",
        "com.singlestore.jdbc.Driver",
        3306,
        "NewSQL",
        "jdbc:singlestore://{host}:{port}/{database}",
    ),
    "splicemachine": (
        "SpliceMachine",
        "com.splicemachine.db.jdbc.ClientDriver",
        1527,
        "NewSQL",
        "jdbc:splice://{host}:{port}/{database}",
    ),
    "starrocks": (
        "StarRocks",
        "com.mysql.cj.jdbc.Driver",
        9030,
        "Analytics",
        "jdbc:mysql://{host}:{port}/{database}",
    ),
    "voltdb": (
        "VoltDB",
        "org.voltdb.jdbc.Driver",
        21212,
        "NewSQL",
        "jdbc:voltdb://{host}:{port}",
    ),
}


def generate_driver_provider(plugin_name: str, config: tuple) -> str:
    class_name, driver_class, port, category, url_template = config
    sample_url = (
        url_template.replace("{host}", "localhost")
        .replace("{port}", str(port))
        .replace("{database}", "mydb")
    )

    return f'''package org.dbear.plugin.{plugin_name};

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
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
            .defaultPort({port})
            .urlTemplate("{url_template}")
            .sampleUrl("{sample_url}")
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


def generate_metadata_provider(plugin_name: str, class_name: str) -> str:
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


def main():
    print("Fixing plugins with old API...")

    for plugin_name, config in PLUGIN_CONFIGS.items():
        class_name = config[0]

        provider_path = (
            PLUGINS_DIR
            / f"dbear-plugin-{plugin_name}"
            / "src"
            / "main"
            / "java"
            / "org"
            / "dbear"
            / "plugin"
            / plugin_name
            / f"{class_name}DriverProvider.java"
        )
        metadata_path = (
            PLUGINS_DIR
            / f"dbear-plugin-{plugin_name}"
            / "src"
            / "main"
            / "java"
            / "org"
            / "dbear"
            / "plugin"
            / plugin_name
            / f"{class_name}MetadataProvider.java"
        )

        if provider_path.exists():
            content = generate_driver_provider(plugin_name, config)
            with open(provider_path, "w") as f:
                f.write(content)
            print(f"  Fixed DriverProvider: {plugin_name}")
        else:
            print(
                f"  Skipped DriverProvider: {plugin_name} (not found at {provider_path})"
            )

        if metadata_path.exists():
            content = generate_metadata_provider(plugin_name, class_name)
            with open(metadata_path, "w") as f:
                f.write(content)
            print(f"  Fixed MetadataProvider: {plugin_name}")
        else:
            print(
                f"  Skipped MetadataProvider: {plugin_name} (not found at {metadata_path})"
            )

    print("\nDone!")


if __name__ == "__main__":
    main()

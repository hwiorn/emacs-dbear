#!/bin/bash
# Fix all plugins to use correct API and add plugin.properties

set -e

PLUGINS_DIR="dbear-plugins"

# List of plugins with WRONG API (org.dbear.plugin.api.*)
WRONG_API_PLUGINS=(
    aerospike athena cassandra couchbase databend databricks db2i db2zos
    denodo doris dremio druid elasticsearch exasol fauna firebird firebolt
    gbase8s hana hive hsqldb ignite influxdb informix kingbase kylin
    mongodb neo4j neon netezza nuodb ocient phoenix pinot planetscale
    questdb redis rockset singlestore solr spanner splicemachine starburst
    starrocks supabase tdengine teradata trino vertica voltdb yellowbrick
)

# List of plugins with CORRECT API (org.dbear.plugin.*)
CORRECT_API_PLUGINS=(
    altibase bigquery clickhouse cockroachdb cratedb cubrid dameng db2
    derby duckdb gaussdb generic greenplum h2 iotdb mariadb materialize
    mssql mysql oceanbase oracle postgresql redshift risingwave snowflake
    sqlite tidb timescaledb yugabytedb
)

echo "=== Generating plugin.properties for ALL plugins ==="

for plugin_dir in "$PLUGINS_DIR"/dbear-plugin-*/; do
    plugin_name=$(basename "$plugin_dir" | sed 's/dbear-plugin-//')
    
    # Skip API module
    if [ "$plugin_name" = "api" ]; then
        continue
    fi
    
    resources_dir="$plugin_dir/src/main/resources"
    mkdir -p "$resources_dir"
    
    # Generate plugin.properties
    cat > "$resources_dir/plugin.properties" << EOF
plugin.id=dbear-plugin-$plugin_name
plugin.class=org.dbear.plugin.$plugin_name.${plugin_name^}Plugin
plugin.version=0.1.0
plugin.provider=DBear
plugin.description=$plugin_name database plugin for DBear
plugin.requires=*
EOF

    echo "Created plugin.properties for $plugin_name"
done

echo ""
echo "=== Summary ==="
echo "Total plugins with plugin.properties: $(find $PLUGINS_DIR -name 'plugin.properties' | wc -l)"

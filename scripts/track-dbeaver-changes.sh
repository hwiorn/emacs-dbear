#!/bin/bash
set -e

DBEAVER_REPO="dbeaver/dbeaver"
TRACKING_FILE="docs/dbeaver-tracking.json"
PLUGINS_DIR="dbear-plugins"

print_usage() {
    echo "Usage: $0 <command>"
    echo ""
    echo "Commands:"
    echo "  init          Initialize tracking file with current DBeaver commit"
    echo "  check         Check for changes since last tracking"
    echo "  update        Update tracking file to current DBeaver HEAD"
    echo "  report        Generate detailed change report"
    echo "  list-plugins  List all tracked DBeaver plugins"
}

get_dbeaver_plugins() {
    cat << 'EOF'
postgresql:plugins/org.jkiss.dbeaver.ext.postgresql
mysql:plugins/org.jkiss.dbeaver.ext.mysql
oracle:plugins/org.jkiss.dbeaver.ext.oracle
mssql:plugins/org.jkiss.dbeaver.ext.mssql
db2:plugins/org.jkiss.dbeaver.ext.db2
sqlite:plugins/org.jkiss.dbeaver.ext.sqlite
mariadb:plugins/org.jkiss.dbeaver.ext.mysql
h2:plugins/org.jkiss.dbeaver.ext.h2
derby:plugins/org.jkiss.dbeaver.ext.derby
hsqldb:plugins/org.jkiss.dbeaver.ext.hsqldb
firebird:plugins/org.jkiss.dbeaver.ext.firebird
clickhouse:plugins/org.jkiss.dbeaver.ext.clickhouse
snowflake:plugins/org.jkiss.dbeaver.ext.snowflake
bigquery:plugins/org.jkiss.dbeaver.ext.bigquery
redshift:plugins/org.jkiss.dbeaver.ext.postgresql
athena:plugins/org.jkiss.dbeaver.ext.athena
databricks:plugins/org.jkiss.dbeaver.ext.databricks
spanner:plugins/org.jkiss.dbeaver.ext.spanner
hive:plugins/org.jkiss.dbeaver.ext.hive
trino:plugins/org.jkiss.dbeaver.ext.trino
cockroachdb:plugins/org.jkiss.dbeaver.ext.cockroachdb
yugabytedb:plugins/org.jkiss.dbeaver.ext.yugabytedb
timescaledb:plugins/org.jkiss.dbeaver.ext.postgresql
greenplum:plugins/org.jkiss.dbeaver.ext.greenplum
tidb:plugins/org.jkiss.dbeaver.ext.tidb
oceanbase:plugins/org.jkiss.dbeaver.ext.oceanbase
dameng:plugins/org.jkiss.dbeaver.ext.dameng
kingbase:plugins/org.jkiss.dbeaver.ext.kingbase
gaussdb:plugins/org.jkiss.dbeaver.ext.gaussdb
hana:plugins/org.jkiss.dbeaver.ext.hana
teradata:plugins/org.jkiss.dbeaver.ext.teradata
vertica:plugins/org.jkiss.dbeaver.ext.vertica
netezza:plugins/org.jkiss.dbeaver.ext.netezza
exasol:plugins/org.jkiss.dbeaver.ext.exasol
informix:plugins/org.jkiss.dbeaver.ext.informix
mongodb:plugins/org.jkiss.dbeaver.ext.mongodb
cassandra:plugins/org.jkiss.dbeaver.ext.cassandra
neo4j:plugins/org.jkiss.dbeaver.ext.neo4j
elasticsearch:plugins/org.jkiss.dbeaver.ext.es
influxdb:plugins/org.jkiss.dbeaver.ext.influxdb
couchbase:plugins/org.jkiss.dbeaver.ext.couchbase
redis:plugins/org.jkiss.dbeaver.ext.redis
phoenix:plugins/org.jkiss.dbeaver.ext.phoenix
duckdb:plugins/org.jkiss.dbeaver.ext.duckdb
EOF
}

init_tracking() {
    echo "Initializing DBeaver tracking..."
    
    local current_date=$(date -u +"%Y-%m-%dT%H:%M:%SZ")
    local dbeaver_head=$(gh api repos/$DBEAVER_REPO/commits/HEAD --jq '.sha' 2>/dev/null || echo "unknown")
    local dbeaver_date=$(gh api repos/$DBEAVER_REPO/commits/HEAD --jq '.commit.committer.date' 2>/dev/null || echo "unknown")
    
    mkdir -p "$(dirname "$TRACKING_FILE")"
    
    cat > "$TRACKING_FILE" << EOF
{
  "last_sync": "$current_date",
  "dbeaver_commit": "$dbeaver_head",
  "dbeaver_commit_date": "$dbeaver_date",
  "dbear_plugins_count": $(ls -1 "$PLUGINS_DIR" | grep -c "^dbear-plugin-" || echo 0),
  "plugins": {
EOF

    local first=true
    while IFS=: read -r plugin path; do
        if [ "$first" = true ]; then
            first=false
        else
            echo "," >> "$TRACKING_FILE"
        fi
        
        local plugin_commit=$(gh api "repos/$DBEAVER_REPO/commits?path=$path&per_page=1" --jq '.[0].sha // "none"' 2>/dev/null || echo "unknown")
        local plugin_date=$(gh api "repos/$DBEAVER_REPO/commits?path=$path&per_page=1" --jq '.[0].commit.committer.date // "unknown"' 2>/dev/null || echo "unknown")
        
        printf '    "%s": {"dbeaver_path": "%s", "last_commit": "%s", "last_commit_date": "%s", "ported": true}' \
            "$plugin" "$path" "$plugin_commit" "$plugin_date" >> "$TRACKING_FILE"
        
        echo "  Tracked: $plugin -> $path"
    done < <(get_dbeaver_plugins)
    
    cat >> "$TRACKING_FILE" << EOF

  }
}
EOF

    echo ""
    echo "Tracking file created: $TRACKING_FILE"
}

check_changes() {
    if [ ! -f "$TRACKING_FILE" ]; then
        echo "Error: Tracking file not found. Run '$0 init' first."
        exit 1
    fi
    
    echo "Checking for DBeaver plugin changes..."
    echo ""
    
    local last_sync=$(jq -r '.last_sync' "$TRACKING_FILE")
    local tracked_commit=$(jq -r '.dbeaver_commit' "$TRACKING_FILE")
    
    echo "Last sync: $last_sync"
    echo "Tracked commit: ${tracked_commit:0:12}"
    echo ""
    
    local changes_found=0
    
    while IFS=: read -r plugin path; do
        local tracked_plugin_commit=$(jq -r ".plugins[\"$plugin\"].last_commit // \"none\"" "$TRACKING_FILE")
        local current_commit=$(gh api "repos/$DBEAVER_REPO/commits?path=$path&per_page=1" --jq '.[0].sha // "none"' 2>/dev/null || echo "error")
        
        if [ "$current_commit" = "error" ]; then
            echo "  ⚠️  $plugin: Failed to fetch (API error)"
            continue
        fi
        
        if [ "$tracked_plugin_commit" != "$current_commit" ] && [ "$current_commit" != "none" ]; then
            local commit_count=$(gh api "repos/$DBEAVER_REPO/commits?path=$path&sha=$current_commit" --jq 'length' 2>/dev/null || echo "?")
            local current_date=$(gh api "repos/$DBEAVER_REPO/commits?path=$path&per_page=1" --jq '.[0].commit.committer.date' 2>/dev/null || echo "unknown")
            
            echo "  🔄 $plugin: CHANGED"
            echo "      Path: $path"
            echo "      Tracked: ${tracked_plugin_commit:0:12}"
            echo "      Current: ${current_commit:0:12} ($current_date)"
            echo ""
            changes_found=$((changes_found + 1))
        fi
    done < <(get_dbeaver_plugins)
    
    echo "---"
    if [ $changes_found -eq 0 ]; then
        echo "✅ No changes detected in tracked DBeaver plugins."
    else
        echo "⚠️  $changes_found plugin(s) have changes. Run '$0 report' for details."
    fi
}

generate_report() {
    if [ ! -f "$TRACKING_FILE" ]; then
        echo "Error: Tracking file not found. Run '$0 init' first."
        exit 1
    fi
    
    local report_file="docs/dbeaver-changes-report-$(date +%Y%m%d).md"
    
    echo "# DBeaver Plugin Changes Report" > "$report_file"
    echo "" >> "$report_file"
    echo "Generated: $(date -u +"%Y-%m-%d %H:%M:%S UTC")" >> "$report_file"
    echo "" >> "$report_file"
    
    local tracked_commit=$(jq -r '.dbeaver_commit' "$TRACKING_FILE")
    local last_sync=$(jq -r '.last_sync' "$TRACKING_FILE")
    
    echo "## Tracking Info" >> "$report_file"
    echo "- Last sync: $last_sync" >> "$report_file"
    echo "- Tracked DBeaver commit: \`${tracked_commit:0:12}\`" >> "$report_file"
    echo "" >> "$report_file"
    
    echo "## Changed Plugins" >> "$report_file"
    echo "" >> "$report_file"
    echo "| Plugin | DBeaver Path | Status | Commits Behind |" >> "$report_file"
    echo "|--------|--------------|--------|----------------|" >> "$report_file"
    
    while IFS=: read -r plugin path; do
        local tracked_plugin_commit=$(jq -r ".plugins[\"$plugin\"].last_commit // \"none\"" "$TRACKING_FILE")
        local current_commit=$(gh api "repos/$DBEAVER_REPO/commits?path=$path&per_page=1" --jq '.[0].sha // "none"' 2>/dev/null || echo "error")
        
        if [ "$current_commit" = "error" ] || [ "$current_commit" = "none" ]; then
            echo "| $plugin | $path | ⚠️ Error | - |" >> "$report_file"
            continue
        fi
        
        if [ "$tracked_plugin_commit" != "$current_commit" ]; then
            local compare_url="https://github.com/$DBEAVER_REPO/compare/${tracked_plugin_commit:0:12}...${current_commit:0:12}"
            echo "| $plugin | $path | 🔄 Changed | [View diff]($compare_url) |" >> "$report_file"
        else
            echo "| $plugin | $path | ✅ Up to date | 0 |" >> "$report_file"
        fi
    done < <(get_dbeaver_plugins)
    
    echo "" >> "$report_file"
    echo "## Recommended Actions" >> "$report_file"
    echo "" >> "$report_file"
    echo "1. Review changed plugins for new features or bug fixes" >> "$report_file"
    echo "2. Update DBear plugins if necessary" >> "$report_file"
    echo "3. Run \`$0 update\` after porting changes" >> "$report_file"
    
    echo "Report generated: $report_file"
}

update_tracking() {
    echo "Updating tracking file..."
    init_tracking
    echo "Tracking file updated."
}

list_plugins() {
    echo "Tracked DBeaver Plugins:"
    echo ""
    printf "%-20s %s\n" "DBear Plugin" "DBeaver Path"
    printf "%-20s %s\n" "------------" "------------"
    
    while IFS=: read -r plugin path; do
        printf "%-20s %s\n" "$plugin" "$path"
    done < <(get_dbeaver_plugins)
}

case "${1:-}" in
    init)
        init_tracking
        ;;
    check)
        check_changes
        ;;
    update)
        update_tracking
        ;;
    report)
        generate_report
        ;;
    list-plugins)
        list_plugins
        ;;
    *)
        print_usage
        exit 1
        ;;
esac

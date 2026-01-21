# DBear Plugin Build Status

## Overview

**Total Plugins**: 42  
**Successfully Building**: 37 (88%)  
**Skipped (Unavailable Dependencies)**: 5 (12%)

## Build Command

```bash
cd dbear-plugins
./mvnw clean compile -pl '!dbear-plugin-cubrid,!dbear-plugin-generic,!dbear-plugin-google_spanner,!dbear-plugin-hana,!dbear-plugin-hive'
```

Or use the helper script:

```bash
./scripts/test-build-plugins.sh
```

## Successfully Building Plugins (37)

| Plugin | Drivers | Status |
|--------|---------|--------|
| dbear-plugin-api | - | ✅ Core API |
| dbear-plugin-altibase | 1 | ✅ |
| dbear-plugin-athena | 1 | ✅ |
| dbear-plugin-bigquery | 1 | ✅ |
| dbear-plugin-clickhouse | 2 | ✅ |
| dbear-plugin-cloudberry | 1 | ✅ |
| dbear-plugin-dameng | 1 | ✅ |
| dbear-plugin-databend | 1 | ✅ |
| dbear-plugin-databricks | 1 | ✅ |
| dbear-plugin-db2 | 1 | ✅ |
| dbear-plugin-db2_i | 1 | ✅ |
| dbear-plugin-db2_zos | 1 | ✅ |
| dbear-plugin-denodo | 1 | ✅ |
| dbear-plugin-duckdb | 1 | ✅ |
| dbear-plugin-elasticsearch | 1 | ✅ |
| dbear-plugin-exasol | 1 | ✅ |
| dbear-plugin-gaussdb | 1 | ✅ |
| dbear-plugin-gbase8s | 1 | ✅ |
| dbear-plugin-greengage | 1 | ✅ |
| dbear-plugin-greenplum | 1 | ✅ |
| dbear-plugin-h2 | 3 | ✅ |
| dbear-plugin-h2gis | 1 | ✅ |
| dbear-plugin-iotdb | 1 | ✅ |
| dbear-plugin-jaybird | 1 | ✅ Firebird |
| dbear-plugin-kingbase | 1 | ✅ |
| dbear-plugin-mssql | 9 | ✅ SQL Server variants |
| dbear-plugin-mysql | 5 | ✅ MySQL, MariaDB, etc. |
| dbear-plugin-oceanbase | 1 | ✅ |
| dbear-plugin-ocient | 1 | ✅ |
| dbear-plugin-open-distro-elasticsearch | 1 | ✅ |
| dbear-plugin-oracle | 1 | ✅ |
| dbear-plugin-postgresql | 13 | ✅ PostgreSQL, TimescaleDB, etc. |
| dbear-plugin-snowflake | 1 | ✅ |
| dbear-plugin-sqlite | 2 | ✅ SQLite, LibSQL |
| dbear-plugin-sqlserver | 4 | ✅ |
| dbear-plugin-tidb | 1 | ✅ |
| dbear-plugin-vertica | 1 | ✅ |
| dbear-plugin-wmi | 1 | ✅ |

## Skipped Plugins (5)

### 1. dbear-plugin-cubrid
**Reason**: `cubrid:cubrid-jdbc:11.3.0.0206` not available in Maven Central  
**Workaround**: Requires manual download from CUBRID website

### 2. dbear-plugin-generic (54 drivers)
**Reason**: Multiple proprietary/unavailable drivers:
- `com.intersystems:intersystems-jdbc` (InterSystems IRIS)
- `io.snappydata:gemfirexd-client` (SnappyData)
- `com.openlinksw:virtjdbc4_3` (Virtuoso)
- `com.taosdata.jdbc:taos-jdbcdriver` (TDengine)
- `monetdb:monetdb-jdbc` (MonetDB)
- `com.omnisci:omnisci-jdbc` (OmniSci)
- `org.apache.kylin:kylin-jdbc` (Apache Kylin)
- `com.salesforce.datacloud:jdbc` (Salesforce Data Cloud)
- `org.teiid:teiid` (Teiid)

**Workaround**: These dependencies are marked as `<optional>true</optional>` but Maven still tries to resolve them. Need to either:
1. Remove unavailable drivers from plugin.xml
2. Use Maven profiles to make them truly optional
3. Provide custom Maven repository with these artifacts

### 3. dbear-plugin-google_spanner
**Reason**: `nl.topicus:spanner-jdbc:3.4.2` not in Maven Central  
**Alternative**: Use official `com.google.cloud:google-cloud-spanner-jdbc` instead

### 4. dbear-plugin-hana
**Reason**: SAP HANA JDBC driver requires SAP account/license  
**Workaround**: Manual download from SAP

### 5. dbear-plugin-hive
**Reason**: Complex Apache Hive dependencies with version conflicts  
**Status**: Needs dependency resolution

## Scripts

### fix-release-versions.py
Replaces `RELEASE` versions in plugin.xml and pom.xml with actual versions from Maven Central.

```bash
python3 scripts/fix-release-versions.py
```

### make-deps-optional.py
Marks unavailable dependencies as `<optional>true</optional>` in pom.xml.

```bash
python3 scripts/make-deps-optional.py
```

### test-build-plugins.sh
Builds all plugins except those with unavailable dependencies.

```bash
./scripts/test-build-plugins.sh
```

## Next Steps

1. **For Production Use**: Focus on the 37 successfully building plugins
2. **For Skipped Plugins**: 
   - Document manual installation steps for proprietary drivers
   - Create Maven profiles for optional drivers
   - Consider removing unavailable drivers from generic plugin
3. **Testing**: Add integration tests for each plugin
4. **Documentation**: Document driver installation for each plugin

## Version Mappings

See `scripts/fix-release-versions.py` for the complete mapping of Maven coordinates to versions.

Key versions:
- PostgreSQL: 42.7.4
- MySQL Connector/J: 9.1.0
- SQLite: 3.47.1.0
- DuckDB: 1.1.3
- H2: 2.3.232
- HSQLDB: 2.7.4
- Derby: 10.17.1.0
- ClickHouse: 0.7.1
- Trino: 465
- Presto: 0.289

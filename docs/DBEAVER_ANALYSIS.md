# DBeaver Code Architecture Analysis

## Overview

DBeaver is a universal database manager with extensive database-specific implementations. This document analyzes its architecture to understand what can be leveraged for DBear.

## Directory Structure

```
references/dbeaver/plugins/
├── org.jkiss.dbeaver.ext.postgresql/    # PostgreSQL plugin (235 Java files)
├── org.jkiss.dbeaver.ext.mysql/         # MySQL plugin
├── org.jkiss.dbeaver.ext.oracle/        # Oracle plugin
├── org.jkiss.dbeaver.ext.sqlite/        # SQLite plugin
├── org.jkiss.dbeaver.model.jdbc/        # JDBC base classes (96 Java files)
└── ... (140+ database plugins)
```

## Plugin Structure (PostgreSQL Example)

```
org.jkiss.dbeaver.ext.postgresql/
├── plugin.xml                    # Driver definition (Maven coords, JDBC URL template)
├── icons/                        # Database icons
├── src/org/jkiss/dbeaver/ext/postgresql/
│   ├── PostgreConstants.java     # Constants
│   ├── PostgreDataSourceProvider.java  # DataSource factory
│   ├── model/                    # Core model classes (21,000+ lines)
│   │   ├── PostgreDataSource.java    # Connection management
│   │   ├── PostgreDatabase.java      # Database object
│   │   ├── PostgreSchema.java        # Schema + caches
│   │   ├── PostgreTable.java         # Table
│   │   ├── PostgreView.java          # View
│   │   ├── PostgreIndex.java         # Index
│   │   ├── PostgreProcedure.java     # Function/Procedure
│   │   ├── PostgreTableColumn.java   # Column
│   │   ├── PostgreConstraint.java    # Constraint
│   │   └── ... (90+ model classes)
│   ├── edit/                     # DDL generation, object modification
│   └── tasks/                    # Backup, restore tasks
```

## Key Architectural Patterns

### 1. JDBCObjectCache - Lazy Loading Pattern

DBeaver's core is **cache-based lazy loading**. Each schema contains multiple caches:

```java
// PostgreSchema.java
public class PostgreSchema {
    private final ExtensionCache extensionCache;
    private final AggregateCache aggregateCache;
    private final TableCache tableCache;
    private final ConstraintCache constraintCache;
    private final ProceduresCache proceduresCache;
    private final IndexCache indexCache;
    private final PostgreDataTypeCache dataTypeCache;
}
```

### 2. TableCache Implementation

```java
public class TableCache extends JDBCStructLookupCache<PostgreTableContainer, PostgreTableBase, PostgreTableColumn> {
    
    @Override
    public JDBCStatement prepareLookupStatement(JDBCSession session, ...) {
        // Database-specific metadata query
        return session.prepareStatement(
            "SELECT c.oid, c.*, d.description " +
            "FROM pg_catalog.pg_class c " +
            "LEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=c.oid " +
            "WHERE c.relnamespace=? AND c.relkind not in ('i','I','c')"
        );
    }
    
    @Override
    protected PostgreTableBase fetchObject(JDBCSession session, JDBCResultSet dbResult) {
        // ResultSet -> Model object conversion
        PostgreClass.RelKind kind = PostgreClass.RelKind.valueOf(kindString);
        return dataSource.getServerType().createRelationOfClass(schema, kind, dbResult);
    }
}
```

### 3. ConstraintCache - Composite Cache

```java
public class ConstraintCache extends JDBCCompositeCache<...> {
    @Override
    protected JDBCStatement prepareObjectsStatement(...) {
        return session.prepareStatement(
            "SELECT c.oid, c.*, t.relname as tabrelname " +
            "FROM pg_catalog.pg_constraint c " +
            "INNER JOIN pg_catalog.pg_class t ON t.oid=c.conrelid " +
            "WHERE t.relnamespace=?"
        );
    }
    
    @Override
    protected PostgreTableConstraintBase fetchObject(..., JDBCResultSet resultSet) {
        String type = JDBCUtils.safeGetString(resultSet, "contype");
        switch (type) {
            case "c": return CHECK;
            case "f": return FOREIGN_KEY;
            case "p": return PRIMARY_KEY;
            case "u": return UNIQUE_KEY;
            case "t": return TRIGGER;
            case "x": return EXCLUSIVE;
        }
    }
}
```

## Database-Specific Code Locations

| Purpose | File | Content |
|---------|------|---------|
| **Metadata queries** | `PostgreSchema.java` | `pg_catalog.pg_class`, `pg_namespace` queries |
| **DDL generation** | `PostgreTable.java` | `CREATE TABLE`, `ALTER TABLE` |
| **Type mapping** | `PostgreDataType.java` | PostgreSQL type <-> Java type |
| **SQL dialect** | `PostgreDialect.java` | Keywords, functions, operators |
| **Version branching** | `PostgreServerType.java` | PG 9.x vs 10+ vs 14+ features |

## PostgreSQL System Catalog Queries

### Tables Query
```sql
SELECT c.oid, c.*, d.description
FROM pg_catalog.pg_class c
LEFT OUTER JOIN pg_catalog.pg_description d 
  ON d.objoid=c.oid AND d.objsubid=0 AND d.classoid='pg_class'::regclass
WHERE c.relnamespace=? AND c.relkind not in ('i','I','c')
```

### Columns Query
```sql
SELECT c.relname, a.*, 
       pg_catalog.pg_get_expr(ad.adbin, ad.adrelid, true) as def_value,
       dsc.description
FROM pg_catalog.pg_attribute a
INNER JOIN pg_catalog.pg_class c ON (a.attrelid=c.oid)
LEFT OUTER JOIN pg_catalog.pg_attrdef ad ON (a.attrelid=ad.adrelid AND a.attnum = ad.adnum)
LEFT OUTER JOIN pg_catalog.pg_description dsc ON (c.oid=dsc.objoid AND a.attnum = dsc.objsubid)
WHERE NOT a.attisdropped AND c.relkind not in ('i','I','c') AND c.relnamespace=?
ORDER BY a.attnum
```

### Constraints Query
```sql
SELECT c.oid, c.*, t.relname as tabrelname, rt.relnamespace as refnamespace, d.description
FROM pg_catalog.pg_constraint c
INNER JOIN pg_catalog.pg_class t ON t.oid=c.conrelid
LEFT OUTER JOIN pg_catalog.pg_class rt ON rt.oid=c.confrelid
LEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=c.oid
WHERE t.relnamespace=?
```

### Indexes Query
```sql
SELECT i.*, c.relname, am.amname, d.description,
       pg_catalog.pg_get_expr(i.indpred, i.indrelid) as filter_condition,
       pg_catalog.pg_get_indexdef(i.indexrelid) as index_def
FROM pg_catalog.pg_index i
INNER JOIN pg_catalog.pg_class c ON c.oid=i.indexrelid
INNER JOIN pg_catalog.pg_am am ON am.oid=c.relam
LEFT OUTER JOIN pg_catalog.pg_description d ON d.objoid=i.indexrelid
WHERE c.relnamespace=?
```

### Table Inheritance Query
```sql
SELECT i.inhrelid relid, pc.relnamespace parent_ns, pc.oid parent_oid, i.inhseqno
FROM pg_catalog.pg_inherits i, pg_class rc, pg_class pc
WHERE rc.oid=i.inhrelid AND rc.relnamespace=? AND pc.oid=i.inhparent
```

### Statistics Query
```sql
SELECT c.oid,
       pg_catalog.pg_total_relation_size(c.oid) as total_rel_size,
       pg_catalog.pg_relation_size(c.oid) as rel_size
FROM pg_class c
WHERE c.relnamespace=?
```

## What plugin.xml Provides vs Java Code

### plugin.xml (Driver Definition Only)
```xml
<driver
    id="postgres-jdbc"
    label="PostgreSQL"
    class="org.postgresql.Driver"
    sampleURL="jdbc:postgresql://{host}[:{port}]/[{database}]"
    defaultPort="5432">
    <file type="jar" path="maven:/org.postgresql:postgresql:RELEASE[42.7.2]"/>
</driver>
```

### Java Code (Actual Implementation)
- 235 Java files for PostgreSQL alone
- 21,000+ lines of code
- Database-specific metadata queries
- Version-specific branching (PG 9.x vs 10+ vs 14+)
- DDL generation logic
- Type mapping tables

## DBear Integration Options

| Option | Pros | Cons |
|--------|------|------|
| **A. Standard JDBC metadata only** | Simple, all DBs supported | Limited features |
| **B. Reference DBeaver SQL queries** | Rich metadata | DB-specific implementation needed |
| **C. Port DBeaver code** | Full features | Massive effort, Eclipse dependencies |

### Current DBear Approach
- Uses **Option A** (standard JDBC metadata)
- `plugin.xml` parsing for driver definitions (99 drivers loaded)
- Generic metadata via `DatabaseMetaData.getTables()`, `getColumns()`, etc.

### To Get Richer Metadata
Would need to implement DB-specific queries like DBeaver does:
1. Copy relevant SQL queries from DBeaver model classes
2. Implement in `RequestHandler.java` with DB type detection
3. Handle version differences per database

## Key Files to Reference

| Database | Model File | Lines |
|----------|------------|-------|
| PostgreSQL | `PostgreSchema.java` | 1,100+ |
| PostgreSQL | `PostgreTable.java` | 400+ |
| PostgreSQL | `PostgreDataSource.java` | 800+ |
| MySQL | `MySQLCatalog.java` | 600+ |
| Oracle | `OracleSchema.java` | 900+ |
| SQLite | `SQLiteDataSource.java` | 300+ |

## Version-Specific Features (PostgreSQL)

```java
// PostgreServerType.java
public boolean supportsPartitions() { return version >= 10.0; }
public boolean supportsGeneratedColumns() { return version >= 12.0; }
public boolean supportsMultirangeTypes() { return version >= 14.0; }
public boolean supportsTableStatistics() { return true; }
public boolean supportsInheritance() { return true; }
public boolean supportsSequences() { return true; }
```

## Conclusion

**plugin.xml alone is insufficient** for rich database management. DBeaver's real value lies in:

1. **235 Java files** (PostgreSQL only) with metadata query logic
2. **Version-specific branching** (PG 9.x vs 10+ vs 14+)
3. **DDL generation logic**
4. **Type mapping tables**
5. **Cache-based lazy loading architecture**

For DBear to achieve DBeaver-level functionality, we would need to:
1. Implement database-specific metadata queries
2. Handle version differences
3. Build a caching layer similar to JDBCObjectCache
4. Implement DDL generation per database type

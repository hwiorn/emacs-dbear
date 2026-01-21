package org.dbear.plugin;

import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.util.*;

public class PluginRequestHandler {
    private static final Logger log = LoggerFactory.getLogger(PluginRequestHandler.class);
    
    public Map<String, Object> listPlugins() {
        List<DatabasePlugin> plugins = PluginManagerFactory.getDatabasePlugins();
        List<Map<String, Object>> pluginList = new ArrayList<>();
        
        for (DatabasePlugin plugin : plugins) {
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("id", plugin.getId());
            info.put("name", plugin.getName());
            info.put("description", plugin.getDescription());
            info.put("serverTypes", plugin.getSupportedServerTypes());
            info.put("priority", plugin.getPriority());
            
            DriverProvider driver = plugin.getDriverProvider();
            if (driver != null) {
                Map<String, Object> driverInfo = new LinkedHashMap<>();
                driverInfo.put("id", driver.getDriverId());
                driverInfo.put("class", driver.getDriverClass());
                driverInfo.put("sampleUrl", driver.getSampleUrl());
                driverInfo.put("defaultPort", driver.getDefaultPort());
                driverInfo.put("defaultDatabase", driver.getDefaultDatabase());
                driverInfo.put("defaultUser", driver.getDefaultUser());
                driverInfo.put("artifacts", driver.getMavenArtifacts().stream()
                    .map(MavenArtifact::toCoordinate)
                    .toList());
                info.put("driver", driverInfo);
            }
            
            pluginList.add(info);
        }
        
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("plugins", pluginList);
        result.put("count", pluginList.size());
        return result;
    }
    
    public Map<String, Object> getMetadata(Connection conn, String pluginId, String operation, Map<String, String> params) {
        DatabasePlugin plugin = PluginManagerFactory.getPluginById(pluginId);
        if (plugin == null) {
            return errorResult("Plugin not found: " + pluginId);
        }
        
        MetadataProvider metadata = plugin.getMetadataProvider();
        if (metadata == null) {
            return errorResult("Plugin does not provide metadata: " + pluginId);
        }
        
        String catalog = params.getOrDefault("catalog", null);
        String schema = params.getOrDefault("schema", null);
        String table = params.getOrDefault("table", null);
        
        try {
            return switch (operation) {
                case "catalogs" -> catalogsToMap(metadata.getCatalogs(conn));
                case "schemas" -> schemasToMap(metadata.getSchemas(conn, catalog));
                case "tables" -> tablesToMap(metadata.getTables(conn, catalog, schema));
                case "columns" -> columnsToMap(metadata.getColumns(conn, catalog, schema, table));
                case "indexes" -> indexesToMap(metadata.getIndexes(conn, catalog, schema, table));
                case "constraints" -> constraintsToMap(metadata.getConstraints(conn, catalog, schema, table));
                case "procedures" -> proceduresToMap(metadata.getProcedures(conn, catalog, schema));
                case "sequences" -> sequencesToMap(metadata.getSequences(conn, catalog, schema));
                case "triggers" -> triggersToMap(metadata.getTriggers(conn, catalog, schema, table));
                case "views" -> viewsToMap(metadata.getViews(conn, catalog, schema));
                case "table_ddl" -> ddlToMap(metadata.getTableDDL(conn, catalog, schema, table));
                case "statistics" -> statisticsToMap(metadata.getTableStatistics(conn, catalog, schema, table));
                default -> errorResult("Unknown operation: " + operation);
            };
        } catch (Exception e) {
            log.error("Metadata operation failed: {}", operation, e);
            return errorResult("Metadata operation failed: " + e.getMessage());
        }
    }
    
    private Map<String, Object> catalogsToMap(List<Catalog> catalogs) {
        List<Map<String, Object>> list = catalogs.stream().map(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.getName());
            m.put("description", c.getDescription());
            m.put("characterSet", c.getCharacterSet());
            m.put("collation", c.getCollation());
            return m;
        }).toList();
        return Map.of("catalogs", list, "count", list.size());
    }
    
    private Map<String, Object> schemasToMap(List<Schema> schemas) {
        List<Map<String, Object>> list = schemas.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s.getName());
            m.put("catalog", s.getCatalogName());
            m.put("description", s.getDescription());
            m.put("owner", s.getOwner());
            m.put("isSystem", s.isSystem());
            return m;
        }).toList();
        return Map.of("schemas", list, "count", list.size());
    }
    
    private Map<String, Object> tablesToMap(List<Table> tables) {
        List<Map<String, Object>> list = tables.stream().map(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", t.getName());
            m.put("schema", t.getSchemaName());
            m.put("catalog", t.getCatalogName());
            m.put("type", t.getTableType().name());
            m.put("description", t.getDescription());
            m.put("rowCount", t.getRowCount());
            m.put("dataSize", t.getDataSize());
            return m;
        }).toList();
        return Map.of("tables", list, "count", list.size());
    }
    
    private Map<String, Object> columnsToMap(List<Column> columns) {
        List<Map<String, Object>> list = columns.stream().map(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.getName());
            m.put("ordinal", c.getOrdinalPosition());
            m.put("dataType", c.getDataType());
            m.put("fullTypeName", c.getFullTypeName());
            m.put("precision", c.getPrecision());
            m.put("scale", c.getScale());
            m.put("length", c.getLength());
            m.put("nullable", c.isNullable());
            m.put("defaultValue", c.getDefaultValue());
            m.put("autoIncrement", c.isAutoIncrement());
            m.put("primaryKey", c.isPrimaryKey());
            m.put("description", c.getDescription());
            return m;
        }).toList();
        return Map.of("columns", list, "count", list.size());
    }
    
    private Map<String, Object> indexesToMap(List<Index> indexes) {
        List<Map<String, Object>> list = indexes.stream().map(i -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", i.getName());
            m.put("table", i.getTableName());
            m.put("type", i.getIndexType().name());
            m.put("unique", i.isUnique());
            m.put("primary", i.isPrimary());
            m.put("columns", i.getColumns().stream().map(c -> {
                Map<String, Object> cm = new LinkedHashMap<>();
                cm.put("name", c.getColumnName());
                cm.put("ordinal", c.getOrdinalPosition());
                cm.put("ascending", c.isAscending());
                cm.put("expression", c.getExpression());
                return cm;
            }).toList());
            m.put("ddl", i.getDdl());
            return m;
        }).toList();
        return Map.of("indexes", list, "count", list.size());
    }
    
    private Map<String, Object> constraintsToMap(List<Constraint> constraints) {
        List<Map<String, Object>> list = constraints.stream().map(c -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", c.getName());
            m.put("table", c.getTableName());
            m.put("type", c.getConstraintType().name());
            m.put("checkExpression", c.getCheckExpression());
            m.put("deferrable", c.isDeferrable());
            m.put("enabled", c.isEnabled());
            if (c.getConstraintType() == Constraint.ConstraintType.FOREIGN_KEY) {
                m.put("referencedTable", c.getReferencedTableName());
                m.put("referencedSchema", c.getReferencedTableSchema());
                m.put("onUpdate", c.getOnUpdate().name());
                m.put("onDelete", c.getOnDelete().name());
            }
            m.put("columns", c.getColumns().stream().map(col -> {
                Map<String, Object> cm = new LinkedHashMap<>();
                cm.put("name", col.getColumnName());
                cm.put("referencedColumn", col.getReferencedColumnName());
                return cm;
            }).toList());
            return m;
        }).toList();
        return Map.of("constraints", list, "count", list.size());
    }
    
    private Map<String, Object> proceduresToMap(List<Procedure> procedures) {
        List<Map<String, Object>> list = procedures.stream().map(p -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", p.getName());
            m.put("schema", p.getSchemaName());
            m.put("type", p.getProcedureType().name());
            m.put("returnType", p.getReturnType());
            m.put("language", p.getLanguage());
            m.put("description", p.getDescription());
            return m;
        }).toList();
        return Map.of("procedures", list, "count", list.size());
    }
    
    private Map<String, Object> sequencesToMap(List<Sequence> sequences) {
        List<Map<String, Object>> list = sequences.stream().map(s -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", s.getName());
            m.put("schema", s.getSchemaName());
            m.put("startValue", s.getStartValue());
            m.put("minValue", s.getMinValue());
            m.put("maxValue", s.getMaxValue());
            m.put("incrementBy", s.getIncrementBy());
            m.put("currentValue", s.getCurrentValue());
            m.put("cycle", s.isCycle());
            return m;
        }).toList();
        return Map.of("sequences", list, "count", list.size());
    }
    
    private Map<String, Object> triggersToMap(List<Trigger> triggers) {
        List<Map<String, Object>> list = triggers.stream().map(t -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", t.getName());
            m.put("table", t.getTableName());
            m.put("timing", t.getTiming() != null ? t.getTiming().name() : null);
            m.put("event", t.getEvent() != null ? t.getEvent().name() : null);
            m.put("level", t.getLevel().name());
            m.put("enabled", t.isEnabled());
            return m;
        }).toList();
        return Map.of("triggers", list, "count", list.size());
    }
    
    private Map<String, Object> viewsToMap(List<View> views) {
        List<Map<String, Object>> list = views.stream().map(v -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", v.getName());
            m.put("schema", v.getSchemaName());
            m.put("type", v.getViewType().name());
            m.put("definition", v.getDefinition());
            m.put("description", v.getDescription());
            m.put("updatable", v.isUpdatable());
            return m;
        }).toList();
        return Map.of("views", list, "count", list.size());
    }
    
    private Map<String, Object> ddlToMap(String ddl) {
        if (ddl == null) {
            return Map.of("ddl", "", "available", false);
        }
        return Map.of("ddl", ddl, "available", true);
    }
    
    private Map<String, Object> statisticsToMap(TableStatistics stats) {
        if (stats == null) {
            return Map.of("available", false);
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("available", true);
        m.put("table", stats.getTableName());
        m.put("rowCount", stats.getRowCount());
        m.put("dataSize", stats.getDataSize());
        m.put("indexSize", stats.getIndexSize());
        m.put("totalSize", stats.getTotalSize());
        m.put("lastAnalyzed", stats.getLastAnalyzed() != null ? stats.getLastAnalyzed().toString() : null);
        return m;
    }
    
    private Map<String, Object> errorResult(String message) {
        return Map.of("error", true, "message", message);
    }
}

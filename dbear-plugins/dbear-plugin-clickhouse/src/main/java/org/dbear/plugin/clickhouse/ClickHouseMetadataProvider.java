package org.dbear.plugin.clickhouse;

import org.dbear.plugin.MetadataProvider;
import org.dbear.plugin.model.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.*;
import java.util.*;

public class ClickHouseMetadataProvider implements MetadataProvider {
    private static final Logger log = LoggerFactory.getLogger(ClickHouseMetadataProvider.class);
    
    @Override
    public List<Catalog> getCatalogs(Connection conn) {
        List<Catalog> catalogs = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(ClickHouseQueries.GET_DATABASES)) {
            while (rs.next()) {
                Catalog catalog = new Catalog(rs.getString("name"));
                catalog.setProperty("engine", rs.getString("engine"));
                catalog.setProperty("dataPath", rs.getString("data_path"));
                catalog.setProperty("uuid", rs.getString("uuid"));
                catalog.setDescription(rs.getString("comment"));
                catalogs.add(catalog);
            }
        } catch (SQLException e) {
            log.warn("Failed to get databases: {}", e.getMessage());
        }
        
        return catalogs;
    }
    
    @Override
    public List<Schema> getSchemas(Connection conn, String catalog) {
        List<Schema> schemas = new ArrayList<>();
        if (catalog != null) {
            Schema schema = new Schema(catalog, catalog);
            schemas.add(schema);
        }
        return schemas;
    }
    
    @Override
    public List<Table> getTables(Connection conn, String catalog, String schema) {
        List<Table> tables = new ArrayList<>();
        String database = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(ClickHouseQueries.GET_TABLES)) {
            stmt.setString(1, database);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String tableName = rs.getString("name");
                    String engine = rs.getString("engine");
                    
                    if (isViewEngine(engine)) continue;
                    
                    Table table = new Table(tableName, database, database);
                    table.setTableType(mapTableType(engine));
                    table.setRowCount(rs.getLong("total_rows"));
                    table.setDataSize(rs.getLong("total_bytes"));
                    table.setDescription(rs.getString("comment"));
                    
                    table.setProperty("uuid", rs.getString("uuid"));
                    table.setProperty("engine", engine);
                    table.setProperty("engineFull", rs.getString("engine_full"));
                    table.setProperty("isTemporary", rs.getInt("is_temporary") == 1);
                    table.setProperty("partitionKey", rs.getString("partition_key"));
                    table.setProperty("sortingKey", rs.getString("sorting_key"));
                    table.setProperty("primaryKey", rs.getString("primary_key"));
                    table.setProperty("samplingKey", rs.getString("sampling_key"));
                    table.setProperty("storagePolicy", rs.getString("storage_policy"));
                    table.setProperty("totalBytesUncompressed", rs.getLong("total_bytes_uncompressed"));
                    table.setProperty("parts", rs.getLong("parts"));
                    table.setProperty("activeParts", rs.getLong("active_parts"));
                    table.setProperty("totalMarks", rs.getLong("total_marks"));
                    table.setProperty("lifetimeRows", rs.getLong("lifetime_rows"));
                    table.setProperty("lifetimeBytes", rs.getLong("lifetime_bytes"));
                    
                    tables.add(table);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get tables for database {}: {}", database, e.getMessage());
        }
        
        return tables;
    }
    
    @Override
    public List<Column> getColumns(Connection conn, String catalog, String schema, String table) {
        List<Column> columns = new ArrayList<>();
        String database = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(ClickHouseQueries.GET_COLUMNS)) {
            stmt.setString(1, database);
            stmt.setString(2, table);
            int position = 1;
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String columnName = rs.getString("name");
                    Column column = new Column(columnName, table, database, database);
                    
                    column.setOrdinalPosition(position++);
                    column.setDataType(rs.getString("type"));
                    column.setFullTypeName(rs.getString("type"));
                    column.setDescription(rs.getString("comment"));
                    
                    String defaultKind = rs.getString("default_kind");
                    if (defaultKind != null && !defaultKind.isEmpty()) {
                        column.setDefaultValue(rs.getString("default_expression"));
                        if ("MATERIALIZED".equals(defaultKind) || "ALIAS".equals(defaultKind)) {
                            column.setGenerated(true);
                            column.setGenerationExpression(rs.getString("default_expression"));
                        }
                    }
                    
                    column.setNullable(column.getDataType().startsWith("Nullable"));
                    
                    column.setProperty("dataCompressedBytes", rs.getLong("data_compressed_bytes"));
                    column.setProperty("dataUncompressedBytes", rs.getLong("data_uncompressed_bytes"));
                    column.setProperty("marksBytes", rs.getLong("marks_bytes"));
                    column.setProperty("isInPartitionKey", rs.getInt("is_in_partition_key") == 1);
                    column.setProperty("isInSortingKey", rs.getInt("is_in_sorting_key") == 1);
                    column.setProperty("isInPrimaryKey", rs.getInt("is_in_primary_key") == 1);
                    column.setProperty("isInSamplingKey", rs.getInt("is_in_sampling_key") == 1);
                    column.setProperty("compressionCodec", rs.getString("compression_codec"));
                    
                    int precision = rs.getInt("numeric_precision");
                    if (!rs.wasNull()) {
                        column.setPrecision(precision);
                    }
                    
                    int scale = rs.getInt("numeric_scale");
                    if (!rs.wasNull()) {
                        column.setScale(scale);
                    }
                    
                    columns.add(column);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get columns for {}.{}: {}", database, table, e.getMessage());
        }
        
        return columns;
    }
    
    @Override
    public List<Index> getIndexes(Connection conn, String catalog, String schema, String table) {
        List<Index> indexes = new ArrayList<>();
        String database = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(ClickHouseQueries.GET_INDEXES)) {
            stmt.setString(1, database);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String indexName = rs.getString("name");
                    Index index = new Index(indexName, table, database, database);
                    
                    index.setIndexType(mapIndexType(rs.getString("type")));
                    index.setProperty("typeFull", rs.getString("type_full"));
                    index.setProperty("expr", rs.getString("expr"));
                    index.setProperty("granularity", rs.getLong("granularity"));
                    index.setProperty("dataCompressedBytes", rs.getLong("data_compressed_bytes"));
                    index.setProperty("dataUncompressedBytes", rs.getLong("data_uncompressed_bytes"));
                    index.setProperty("marks", rs.getLong("marks"));
                    
                    indexes.add(index);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get indexes for {}.{}: {}", database, table, e.getMessage());
        }
        
        return indexes;
    }
    
    @Override
    public List<Constraint> getConstraints(Connection conn, String catalog, String schema, String table) {
        return new ArrayList<>();
    }
    
    @Override
    public List<Procedure> getProcedures(Connection conn, String catalog, String schema) {
        List<Procedure> procedures = new ArrayList<>();
        
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(ClickHouseQueries.GET_FUNCTIONS)) {
            while (rs.next()) {
                String funcName = rs.getString("name");
                Procedure proc = new Procedure(funcName, schema, catalog);
                
                proc.setProcedureType(rs.getInt("is_aggregate") == 1 
                    ? Procedure.ProcedureType.AGGREGATE 
                    : Procedure.ProcedureType.FUNCTION);
                proc.setSource(rs.getString("create_query"));
                proc.setDescription(rs.getString("description"));
                
                proc.setProperty("aliasTo", rs.getString("alias_to"));
                proc.setProperty("syntax", rs.getString("syntax"));
                proc.setProperty("arguments", rs.getString("arguments"));
                proc.setProperty("returnedValue", rs.getString("returned_value"));
                
                procedures.add(proc);
            }
        } catch (SQLException e) {
            log.warn("Failed to get functions: {}", e.getMessage());
        }
        
        return procedures;
    }
    
    @Override
    public List<Sequence> getSequences(Connection conn, String catalog, String schema) {
        return new ArrayList<>();
    }
    
    @Override
    public List<Trigger> getTriggers(Connection conn, String catalog, String schema, String table) {
        return new ArrayList<>();
    }
    
    @Override
    public List<View> getViews(Connection conn, String catalog, String schema) {
        List<View> views = new ArrayList<>();
        String database = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(ClickHouseQueries.GET_VIEWS)) {
            stmt.setString(1, database);
            try (ResultSet rs = stmt.executeQuery()) {
                while (rs.next()) {
                    String viewName = rs.getString("name");
                    View view = new View(viewName, database, database);
                    
                    String engine = rs.getString("engine");
                    view.setViewType(mapViewType(engine));
                    view.setDefinition(rs.getString("as_select"));
                    view.setDescription(rs.getString("comment"));
                    
                    view.setProperty("uuid", rs.getString("uuid"));
                    view.setProperty("engine", engine);
                    view.setProperty("createQuery", rs.getString("create_table_query"));
                    
                    views.add(view);
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get views for database {}: {}", database, e.getMessage());
        }
        
        return views;
    }
    
    @Override
    public String getTableDDL(Connection conn, String catalog, String schema, String table) {
        String database = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT create_table_query FROM system.tables WHERE database = ? AND name = ?")) {
            stmt.setString(1, database);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("create_table_query");
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get DDL for {}.{}: {}", database, table, e.getMessage());
        }
        
        return null;
    }
    
    @Override
    public TableStatistics getTableStatistics(Connection conn, String catalog, String schema, String table) {
        String database = catalog != null ? catalog : schema;
        
        try (PreparedStatement stmt = conn.prepareStatement(ClickHouseQueries.GET_TABLE_STATISTICS)) {
            stmt.setString(1, database);
            stmt.setString(2, table);
            try (ResultSet rs = stmt.executeQuery()) {
                if (rs.next()) {
                    TableStatistics stats = new TableStatistics(table, database, database);
                    stats.setRowCount(rs.getLong("total_rows"));
                    stats.setDataSize(rs.getLong("total_bytes"));
                    stats.setTotalSize(rs.getLong("total_bytes"));
                    
                    stats.setProperty("totalBytesUncompressed", rs.getLong("total_bytes_uncompressed"));
                    stats.setProperty("parts", rs.getLong("parts"));
                    stats.setProperty("activeParts", rs.getLong("active_parts"));
                    stats.setProperty("totalMarks", rs.getLong("total_marks"));
                    stats.setProperty("lifetimeRows", rs.getLong("lifetime_rows"));
                    stats.setProperty("lifetimeBytes", rs.getLong("lifetime_bytes"));
                    
                    return stats;
                }
            }
        } catch (SQLException e) {
            log.warn("Failed to get statistics for {}.{}: {}", database, table, e.getMessage());
        }
        
        return null;
    }
    
    private boolean isViewEngine(String engine) {
        return engine != null && (
            engine.equals("View") ||
            engine.equals("MaterializedView") ||
            engine.equals("LiveView") ||
            engine.equals("WindowView")
        );
    }
    
    private Table.TableType mapTableType(String engine) {
        if (engine == null) return Table.TableType.TABLE;
        
        if (engine.startsWith("Replicated")) {
            return Table.TableType.TABLE;
        }
        if (engine.startsWith("Distributed")) {
            return Table.TableType.TABLE;
        }
        if (engine.equals("Dictionary")) {
            return Table.TableType.TABLE;
        }
        if (engine.equals("Memory") || engine.equals("Buffer")) {
            return Table.TableType.TEMPORARY;
        }
        
        return Table.TableType.TABLE;
    }
    
    private View.ViewType mapViewType(String engine) {
        if (engine == null) return View.ViewType.VIEW;
        return switch (engine) {
            case "MaterializedView" -> View.ViewType.MATERIALIZED_VIEW;
            case "LiveView", "WindowView" -> View.ViewType.VIEW;
            default -> View.ViewType.VIEW;
        };
    }
    
    private Index.IndexType mapIndexType(String type) {
        if (type == null) return Index.IndexType.OTHER;
        return switch (type.toLowerCase()) {
            case "minmax" -> Index.IndexType.OTHER;
            case "set" -> Index.IndexType.OTHER;
            case "bloom_filter" -> Index.IndexType.OTHER;
            case "tokenbf_v1" -> Index.IndexType.FULLTEXT;
            case "ngrambf_v1" -> Index.IndexType.FULLTEXT;
            default -> Index.IndexType.OTHER;
        };
    }
}

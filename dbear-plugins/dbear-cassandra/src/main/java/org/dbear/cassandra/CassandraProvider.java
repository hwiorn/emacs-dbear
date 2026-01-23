package org.dbear.cassandra;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.CqlSessionBuilder;
import com.datastax.oss.driver.api.core.cql.*;
import com.datastax.oss.driver.api.core.metadata.schema.ColumnMetadata;
import com.datastax.oss.driver.api.core.metadata.schema.KeyspaceMetadata;
import com.datastax.oss.driver.api.core.metadata.schema.TableMetadata;
import com.datastax.oss.driver.api.core.type.DataType;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.*;
import java.util.stream.Collectors;

@Extension
public class CassandraProvider implements WideColumnProvider {
    private static final Logger log = LoggerFactory.getLogger(CassandraProvider.class);
    
    @Override
    public String getDriverId() {
        return "cassandra";
    }
    
    @Override
    public String getDriverName() {
        return "Apache Cassandra";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("org.apache.cassandra", "java-driver-core", "4.18.1")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 9042;
    }
    
    @Override
    public String getUrlTemplate() {
        return "cassandra://{host}:{port}/{database}";
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) 
            throws NoSqlException {
        try {
            URI uri = new URI(url.replace("cassandra://", "http://"));
            String host = uri.getHost();
            int port = uri.getPort() > 0 ? uri.getPort() : 9042;
            String keyspace = uri.getPath() != null && uri.getPath().length() > 1 
                ? uri.getPath().substring(1) : null;
            
            CqlSessionBuilder builder = CqlSession.builder()
                .addContactPoint(new InetSocketAddress(host, port))
                .withLocalDatacenter(properties != null ? properties.getOrDefault("datacenter", "datacenter1") : "datacenter1");
            
            if (user != null && password != null) {
                builder.withAuthCredentials(user, password);
            }
            
            if (keyspace != null && !keyspace.isEmpty()) {
                builder.withKeyspace(keyspace);
            }
            
            CqlSession session = builder.build();
            
            session.execute("SELECT release_version FROM system.local");
            
            String connectionId = UUID.randomUUID().toString();
            log.info("Connected to Cassandra at {}:{}", host, port);
            
            return new CassandraConnection(connectionId, getDriverId(), session);
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to Cassandra: " + e.getMessage());
        }
    }
    
    private CassandraConnection getCassandraConnection(NoSqlConnection conn) throws NoSqlException {
        if (!(conn instanceof CassandraConnection)) {
            throw new NoSqlException("INVALID_CONNECTION", "Expected CassandraConnection");
        }
        return (CassandraConnection) conn;
    }
    
    @Override
    public List<String> listKeyspaces(NoSqlConnection conn) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            return cassConn.getSession().getMetadata().getKeyspaces().keySet().stream()
                .map(id -> id.asInternal())
                .sorted()
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list keyspaces: " + e.getMessage());
        }
    }
    
    @Override
    public List<String> listTables(NoSqlConnection conn, String keyspace) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            Optional<KeyspaceMetadata> ks = cassConn.getSession().getMetadata().getKeyspace(keyspace);
            if (ks.isEmpty()) {
                return List.of();
            }
            return ks.get().getTables().keySet().stream()
                .map(id -> id.asInternal())
                .sorted()
                .collect(Collectors.toList());
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list tables: " + e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> describeTable(NoSqlConnection conn, String keyspace, String table) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            Optional<KeyspaceMetadata> ks = cassConn.getSession().getMetadata().getKeyspace(keyspace);
            if (ks.isEmpty()) {
                throw new NoSqlException("NOT_FOUND", "Keyspace not found: " + keyspace);
            }
            Optional<TableMetadata> tbl = ks.get().getTable(table);
            if (tbl.isEmpty()) {
                throw new NoSqlException("NOT_FOUND", "Table not found: " + table);
            }
            
            List<Map<String, Object>> columns = new ArrayList<>();
            for (ColumnMetadata col : tbl.get().getColumns().values()) {
                Map<String, Object> colInfo = new LinkedHashMap<>();
                colInfo.put("name", col.getName().asInternal());
                colInfo.put("type", col.getType().asCql(true, true));
                colInfo.put("isPartitionKey", tbl.get().getPartitionKey().contains(col));
                colInfo.put("isClusteringKey", tbl.get().getClusteringColumns().containsKey(col));
                columns.add(colInfo);
            }
            return columns;
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to describe table: " + e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> executeQuery(NoSqlConnection conn, String cql) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            ResultSet rs = cassConn.getSession().execute(cql);
            return convertResultSet(rs);
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to execute query: " + e.getMessage());
        }
    }
    
    @Override
    public void executeStatement(NoSqlConnection conn, String cql) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            cassConn.getSession().execute(cql);
        } catch (Exception e) {
            throw new NoSqlException("EXECUTE_FAILED", "Failed to execute statement: " + e.getMessage());
        }
    }
    
    private List<Map<String, Object>> convertResultSet(ResultSet rs) {
        List<Map<String, Object>> results = new ArrayList<>();
        List<ColumnDefinition> columns = new ArrayList<>();
        rs.getColumnDefinitions().forEach(columns::add);
        
        for (Row row : rs) {
            Map<String, Object> rowMap = new LinkedHashMap<>();
            for (ColumnDefinition col : columns) {
                String name = col.getName().asInternal();
                Object value = row.getObject(name);
                rowMap.put(name, value != null ? value.toString() : null);
            }
            results.add(rowMap);
        }
        return results;
    }
    
    @Override
    public List<Map<String, Object>> select(NoSqlConnection conn, String keyspace, String table,
                                            List<String> columns, String whereClause, int limit) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String cols = columns != null && !columns.isEmpty() ? String.join(", ", columns) : "*";
            StringBuilder cql = new StringBuilder("SELECT " + cols + " FROM " + keyspace + "." + table);
            
            if (whereClause != null && !whereClause.isEmpty()) {
                cql.append(" WHERE ").append(whereClause);
            }
            if (limit > 0) {
                cql.append(" LIMIT ").append(limit);
            }
            
            ResultSet rs = cassConn.getSession().execute(cql.toString());
            return convertResultSet(rs);
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to select: " + e.getMessage());
        }
    }
    
    @Override
    public void insert(NoSqlConnection conn, String keyspace, String table, Map<String, Object> values) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String cols = String.join(", ", values.keySet());
            String placeholders = values.keySet().stream().map(k -> "?").collect(Collectors.joining(", "));
            String cql = "INSERT INTO " + keyspace + "." + table + " (" + cols + ") VALUES (" + placeholders + ")";
            
            PreparedStatement ps = cassConn.getSession().prepare(cql);
            BoundStatement bs = ps.bind(values.values().toArray());
            cassConn.getSession().execute(bs);
        } catch (Exception e) {
            throw new NoSqlException("INSERT_FAILED", "Failed to insert: " + e.getMessage());
        }
    }
    
    @Override
    public void update(NoSqlConnection conn, String keyspace, String table, 
                       Map<String, Object> values, String whereClause) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String setClause = values.entrySet().stream()
                .map(e -> e.getKey() + " = ?")
                .collect(Collectors.joining(", "));
            String cql = "UPDATE " + keyspace + "." + table + " SET " + setClause + " WHERE " + whereClause;
            
            PreparedStatement ps = cassConn.getSession().prepare(cql);
            BoundStatement bs = ps.bind(values.values().toArray());
            cassConn.getSession().execute(bs);
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_FAILED", "Failed to update: " + e.getMessage());
        }
    }
    
    @Override
    public void delete(NoSqlConnection conn, String keyspace, String table, String whereClause) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            String cql = "DELETE FROM " + keyspace + "." + table + " WHERE " + whereClause;
            cassConn.getSession().execute(cql);
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", "Failed to delete: " + e.getMessage());
        }
    }
    
    @Override
    public long countRows(NoSqlConnection conn, String keyspace, String table) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            ResultSet rs = cassConn.getSession().execute("SELECT COUNT(*) FROM " + keyspace + "." + table);
            Row row = rs.one();
            return row != null ? row.getLong(0) : 0;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to count rows: " + e.getMessage());
        }
    }
    
    @Override
    public void createKeyspace(NoSqlConnection conn, String keyspace, Map<String, Object> options) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String replicationClass = options != null 
                ? (String) options.getOrDefault("replication_class", "SimpleStrategy")
                : "SimpleStrategy";
            int replicationFactor = options != null 
                ? ((Number) options.getOrDefault("replication_factor", 1)).intValue()
                : 1;
            
            String cql = String.format(
                "CREATE KEYSPACE IF NOT EXISTS %s WITH replication = {'class': '%s', 'replication_factor': %d}",
                keyspace, replicationClass, replicationFactor
            );
            cassConn.getSession().execute(cql);
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", "Failed to create keyspace: " + e.getMessage());
        }
    }
    
    @Override
    public void dropKeyspace(NoSqlConnection conn, String keyspace) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            cassConn.getSession().execute("DROP KEYSPACE IF EXISTS " + keyspace);
        } catch (Exception e) {
            throw new NoSqlException("DROP_FAILED", "Failed to drop keyspace: " + e.getMessage());
        }
    }
    
    @Override
    public void createTable(NoSqlConnection conn, String keyspace, String table, 
                            Map<String, String> columns, List<String> primaryKey) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String colDefs = columns.entrySet().stream()
                .map(e -> e.getKey() + " " + e.getValue())
                .collect(Collectors.joining(", "));
            String pk = String.join(", ", primaryKey);
            
            String cql = String.format(
                "CREATE TABLE IF NOT EXISTS %s.%s (%s, PRIMARY KEY (%s))",
                keyspace, table, colDefs, pk
            );
            cassConn.getSession().execute(cql);
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", "Failed to create table: " + e.getMessage());
        }
    }
    
    @Override
    public void dropTable(NoSqlConnection conn, String keyspace, String table) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            cassConn.getSession().execute("DROP TABLE IF EXISTS " + keyspace + "." + table);
        } catch (Exception e) {
            throw new NoSqlException("DROP_FAILED", "Failed to drop table: " + e.getMessage());
        }
    }
    
    @Override
    public void truncateTable(NoSqlConnection conn, String keyspace, String table) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            cassConn.getSession().execute("TRUNCATE " + keyspace + "." + table);
        } catch (Exception e) {
            throw new NoSqlException("TRUNCATE_FAILED", "Failed to truncate table: " + e.getMessage());
        }
    }
}

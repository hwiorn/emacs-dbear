package org.dbear.cassandra;

import com.datastax.oss.driver.api.core.CqlSession;
import com.datastax.oss.driver.api.core.CqlSessionBuilder;
import com.datastax.oss.driver.api.core.cql.*;
import com.datastax.oss.driver.api.core.metadata.Node;
import com.datastax.oss.driver.api.core.metadata.schema.ColumnMetadata;
import com.datastax.oss.driver.api.core.metadata.schema.KeyspaceMetadata;
import com.datastax.oss.driver.api.core.metadata.schema.TableMetadata;
import com.datastax.oss.driver.api.core.type.DataType;
import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.*;
import org.dbear.plugin.api.nosql.cassandra.CassandraExtendedProvider;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Extension
public class CassandraProvider implements CassandraExtendedProvider {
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
            new MavenArtifact("org.apache.cassandra", "java-driver-core", "4.18.1"),
            new MavenArtifact("software.aws.mcs", "aws-sigv4-auth-cassandra-java-driver-plugin", "4.0.9")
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
            
            // Check if this is Amazon Keyspaces (requires SigV4 auth)
            boolean useAwsSigV4 = properties != null && "true".equalsIgnoreCase(properties.get("aws_sigv4"));
            
            if (useAwsSigV4) {
                // Amazon Keyspaces SigV4 authentication
                String awsRegion = properties.getOrDefault("aws_region", "us-east-1");
                
                try {
                    // Use reflection to avoid compile-time dependency
                    Class<?> sigV4Class = Class.forName("software.aws.mcs.auth.SigV4AuthProvider");
                    Object authProvider = sigV4Class.getConstructor(String.class).newInstance(awsRegion);
                    builder.withAuthProvider((com.datastax.oss.driver.api.core.auth.AuthProvider) authProvider);
                    
                    log.info("Using AWS SigV4 authentication for region: {}", awsRegion);
                } catch (ClassNotFoundException e) {
                    throw new NoSqlException("AUTH_FAILED", 
                        "AWS SigV4 auth plugin not available. Add aws-sigv4-auth-cassandra-java-driver-plugin dependency.");
                } catch (Exception e) {
                    throw new NoSqlException("AUTH_FAILED", "Failed to initialize AWS SigV4 auth: " + e.getMessage());
                }
                
                // Amazon Keyspaces requires SSL - use default TLS context
                try {
                    SSLContext sslContext = SSLContext.getDefault();
                    builder.withSslContext(sslContext);
                } catch (NoSuchAlgorithmException e) {
                    throw new NoSqlException("SSL_FAILED", "Failed to initialize SSL context: " + e.getMessage());
                }
            } else if (user != null && password != null) {
                // Standard username/password authentication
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
        } catch (NoSqlException e) {
            throw e;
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
    
    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(2 + bytes.length * 2);
        sb.append("0x");
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xff));
        }
        return sb.toString();
    }

    private static String escapeJsonString(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private static String formatNestedValue(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String s) {
            return escapeJsonString(s);
        }
        return formatCassandraValue(value);
    }

    private static String formatCassandraValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof java.nio.ByteBuffer bb) {
            java.nio.ByteBuffer slice = bb.slice();
            byte[] bytes = new byte[slice.remaining()];
            slice.get(bytes);
            return bytesToHex(bytes);
        }
        if (value instanceof byte[] bytes) {
            return bytesToHex(bytes);
        }
        if (value instanceof java.util.Collection<?> coll) {
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            for (Object item : coll) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(formatNestedValue(item));
            }
            sb.append("]");
            return sb.toString();
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) sb.append(", ");
                first = false;
                sb.append(formatNestedValue(entry.getKey()))
                  .append(": ")
                  .append(formatNestedValue(entry.getValue()));
            }
            sb.append("}");
            return sb.toString();
        }
        if (value instanceof com.datastax.oss.driver.api.core.data.TupleValue tuple) {
            StringBuilder sb = new StringBuilder("(");
            int size = tuple.size();
            for (int i = 0; i < size; i++) {
                if (i > 0) sb.append(", ");
                sb.append(formatNestedValue(tuple.getObject(i)));
            }
            sb.append(")");
            return sb.toString();
        }
        if (value instanceof com.datastax.oss.driver.api.core.data.UdtValue udt) {
            StringBuilder sb = new StringBuilder("{");
            var fieldNames = udt.getType().getFieldNames();
            for (int i = 0; i < fieldNames.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(fieldNames.get(i).asInternal())
                  .append(": ")
                  .append(formatNestedValue(udt.getObject(i)));
            }
            sb.append("}");
            return sb.toString();
        }
        return value.toString();
    }

    private static List<String> buildUniqueColumnKeys(List<ColumnDefinition> columns) {
        List<String> columnKeys = new ArrayList<>(columns.size());
        Set<String> usedKeys = new HashSet<>();
        for (ColumnDefinition col : columns) {
            String baseName = col.getName().asInternal();
            String key = baseName;
            int suffix = 2;
            while (!usedKeys.add(key)) {
                key = baseName + "_" + suffix++;
            }
            columnKeys.add(key);
        }
        return columnKeys;
    }

    private static Map<String, Object> convertRow(Row row, List<String> columnKeys) {
        Map<String, Object> rowMap = new LinkedHashMap<>();
        for (int i = 0; i < columnKeys.size(); i++) {
            Object value = row.getObject(i);
            rowMap.put(columnKeys.get(i), formatCassandraValue(value));
        }
        return rowMap;
    }

    private List<Map<String, Object>> convertResultSet(ResultSet rs) {
        List<Map<String, Object>> results = new ArrayList<>();
        List<ColumnDefinition> columns = new ArrayList<>();
        rs.getColumnDefinitions().forEach(columns::add);

        // Precompute deterministic unique column names by index so duplicate aliases
        // (e.g. SELECT first_name AS name, last_name AS name) are never silently lost.
        List<String> columnKeys = buildUniqueColumnKeys(columns);

        for (Row row : rs) {
            results.add(convertRow(row, columnKeys));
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
    
    private final Map<String, Map<String, PreparedStatement>> preparedStatements = new ConcurrentHashMap<>();
    
    @Override
    public void executeBatch(NoSqlConnection conn, List<String> statements, String batchType) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            BatchType type = switch (batchType != null ? batchType.toUpperCase() : "LOGGED") {
                case "UNLOGGED" -> BatchType.UNLOGGED;
                case "COUNTER" -> BatchType.COUNTER;
                default -> BatchType.LOGGED;
            };
            
            BatchStatementBuilder builder = BatchStatement.builder(type);
            for (String stmt : statements) {
                builder.addStatement(SimpleStatement.newInstance(stmt));
            }
            
            cassConn.getSession().execute(builder.build());
        } catch (Exception e) {
            throw new NoSqlException("BATCH_FAILED", "Failed to execute batch: " + e.getMessage());
        }
    }
    
    @Override
    public void insertWithTtl(NoSqlConnection conn, String keyspace, String table, 
            Map<String, Object> values, int ttlSeconds) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String cols = String.join(", ", values.keySet());
            String placeholders = values.keySet().stream().map(k -> "?").collect(Collectors.joining(", "));
            String cql = "INSERT INTO " + keyspace + "." + table + " (" + cols + ") VALUES (" + placeholders + ") USING TTL " + ttlSeconds;
            
            PreparedStatement ps = cassConn.getSession().prepare(cql);
            BoundStatement bs = ps.bind(values.values().toArray());
            cassConn.getSession().execute(bs);
        } catch (Exception e) {
            throw new NoSqlException("INSERT_FAILED", "Failed to insert with TTL: " + e.getMessage());
        }
    }
    
    @Override
    public void updateWithTtl(NoSqlConnection conn, String keyspace, String table, 
            Map<String, Object> values, String whereClause, int ttlSeconds) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String setClause = values.entrySet().stream()
                .map(e -> e.getKey() + " = ?")
                .collect(Collectors.joining(", "));
            String cql = "UPDATE " + keyspace + "." + table + " USING TTL " + ttlSeconds + 
                         " SET " + setClause + " WHERE " + whereClause;
            
            PreparedStatement ps = cassConn.getSession().prepare(cql);
            BoundStatement bs = ps.bind(values.values().toArray());
            cassConn.getSession().execute(bs);
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_FAILED", "Failed to update with TTL: " + e.getMessage());
        }
    }
    
    @Override
    public boolean insertIfNotExists(NoSqlConnection conn, String keyspace, String table, 
            Map<String, Object> values) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String cols = String.join(", ", values.keySet());
            String placeholders = values.keySet().stream().map(k -> "?").collect(Collectors.joining(", "));
            String cql = "INSERT INTO " + keyspace + "." + table + " (" + cols + ") VALUES (" + placeholders + ") IF NOT EXISTS";
            
            PreparedStatement ps = cassConn.getSession().prepare(cql);
            BoundStatement bs = ps.bind(values.values().toArray());
            ResultSet rs = cassConn.getSession().execute(bs);
            Row row = rs.one();
            return row != null && row.getBoolean("[applied]");
        } catch (Exception e) {
            throw new NoSqlException("INSERT_FAILED", "Failed to insert if not exists: " + e.getMessage());
        }
    }
    
    @Override
    public boolean updateIf(NoSqlConnection conn, String keyspace, String table, 
            Map<String, Object> values, String whereClause, String condition) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            String setClause = values.entrySet().stream()
                .map(e -> e.getKey() + " = ?")
                .collect(Collectors.joining(", "));
            String cql = "UPDATE " + keyspace + "." + table + " SET " + setClause + 
                         " WHERE " + whereClause + " IF " + condition;
            
            PreparedStatement ps = cassConn.getSession().prepare(cql);
            BoundStatement bs = ps.bind(values.values().toArray());
            ResultSet rs = cassConn.getSession().execute(bs);
            Row row = rs.one();
            return row != null && row.getBoolean("[applied]");
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_FAILED", "Failed to conditional update: " + e.getMessage());
        }
    }
    
    @Override
    public boolean deleteIf(NoSqlConnection conn, String keyspace, String table, 
            String whereClause, String condition) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            String cql = "DELETE FROM " + keyspace + "." + table + " WHERE " + whereClause + " IF " + condition;
            ResultSet rs = cassConn.getSession().execute(cql);
            Row row = rs.one();
            return row != null && row.getBoolean("[applied]");
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", "Failed to conditional delete: " + e.getMessage());
        }
    }
    
    @Override
    public String prepareStatement(NoSqlConnection conn, String cql) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            PreparedStatement ps = cassConn.getSession().prepare(cql);
            
            String preparedId = UUID.randomUUID().toString();
            preparedStatements.computeIfAbsent(conn.getConnectionId(), k -> new ConcurrentHashMap<>())
                .put(preparedId, ps);
            
            return preparedId;
        } catch (Exception e) {
            throw new NoSqlException("PREPARE_FAILED", "Failed to prepare statement: " + e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> executePrepared(NoSqlConnection conn, String preparedId, 
            List<Object> values) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            Map<String, PreparedStatement> connStatements = preparedStatements.get(conn.getConnectionId());
            if (connStatements == null) {
                throw new NoSqlException("NOT_FOUND", "No prepared statements for this connection");
            }
            
            PreparedStatement ps = connStatements.get(preparedId);
            if (ps == null) {
                throw new NoSqlException("NOT_FOUND", "Prepared statement not found: " + preparedId);
            }
            
            BoundStatement bs = ps.bind(values.toArray());
            ResultSet rs = cassConn.getSession().execute(bs);
            return convertResultSet(rs);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("EXECUTE_FAILED", "Failed to execute prepared statement: " + e.getMessage());
        }
    }
    
    @Override
    public PagedResult executeQueryPaged(NoSqlConnection conn, String cql, int pageSize, 
            String pagingState) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            SimpleStatementBuilder stmtBuilder = SimpleStatement.builder(cql)
                .setPageSize(pageSize);
            
            if (pagingState != null && !pagingState.isEmpty()) {
                stmtBuilder.setPagingState(ByteBuffer.wrap(Base64.getDecoder().decode(pagingState)));
            }
            
            ResultSet rs = cassConn.getSession().execute(stmtBuilder.build());
            List<Map<String, Object>> rows = new ArrayList<>();
            List<ColumnDefinition> columns = new ArrayList<>();
            rs.getColumnDefinitions().forEach(columns::add);
            List<String> columnKeys = buildUniqueColumnKeys(columns);
            
            // Read ONLY rows already buffered in the current page so we never
            // trigger an automatic fetch of the next page before capturing pagingState.
            int available = rs.getAvailableWithoutFetching();
            int toRead = Math.min(available, pageSize);
            for (int count = 0; count < toRead; count++) {
                Row row = rs.one();
                if (row == null) break;
                rows.add(convertRow(row, columnKeys));
            }
            
            ByteBuffer nextState = rs.getExecutionInfo().getPagingState();
            String nextPagingState = null;
            if (nextState != null) {
                ByteBuffer slice = nextState.slice();
                byte[] stateBytes = new byte[slice.remaining()];
                slice.get(stateBytes);
                nextPagingState = Base64.getEncoder().encodeToString(stateBytes);
            }
            boolean hasMore = nextPagingState != null && !nextPagingState.isEmpty();
            
            return new PagedResult(rows, nextPagingState, hasMore);
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to execute paged query: " + e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> executeWithTracing(NoSqlConnection conn, String cql) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            
            SimpleStatement stmt = SimpleStatement.builder(cql)
                .setTracing(true)
                .build();
            
            ResultSet rs = cassConn.getSession().execute(stmt);
            List<Map<String, Object>> traceEvents = new ArrayList<>();
            
            List<Map<String, Object>> results = convertResultSet(rs);
            var trace = rs.getExecutionInfo().getQueryTrace();
            if (trace != null) {
                for (var event : trace.getEvents()) {
                    Map<String, Object> eventMap = new LinkedHashMap<>();
                    eventMap.put("activity", event.getActivity());
                    eventMap.put("source", event.getSource().toString());
                    eventMap.put("sourceElapsedMicros", event.getSourceElapsedMicros());
                    eventMap.put("thread", event.getThreadName());
                    traceEvents.add(eventMap);
                }
            }
            
            Map<String, Object> combined = new LinkedHashMap<>();
            combined.put("results", results);
            combined.put("trace", traceEvents);
            if (trace != null) {
                combined.put("duration", trace.getDurationMicros());
                combined.put("coordinator", trace.getCoordinator().toString());
            }
            
            return List.of(combined);
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to execute with tracing: " + e.getMessage());
        }
    }
    
    @Override
    public Map<String, Object> getClusterInfo(NoSqlConnection conn) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            var metadata = cassConn.getSession().getMetadata();
            
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("clusterName", metadata.getClusterName().orElse("unknown"));
            info.put("keyspaceCount", metadata.getKeyspaces().size());
            info.put("nodeCount", metadata.getNodes().size());
            
            ResultSet rs = cassConn.getSession().execute("SELECT release_version, cluster_name, data_center FROM system.local");
            Row row = rs.one();
            if (row != null) {
                info.put("releaseVersion", row.getString("release_version"));
                info.put("dataCenter", row.getString("data_center"));
            }
            
            return info;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to get cluster info: " + e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> listNodes(NoSqlConnection conn) throws NoSqlException {
        try {
            CassandraConnection cassConn = getCassandraConnection(conn);
            var nodes = cassConn.getSession().getMetadata().getNodes();
            
            List<Map<String, Object>> nodeList = new ArrayList<>();
            for (Node node : nodes.values()) {
                Map<String, Object> nodeInfo = new LinkedHashMap<>();
                nodeInfo.put("hostId", node.getHostId().toString());
                nodeInfo.put("address", node.getEndPoint().toString());
                nodeInfo.put("datacenter", node.getDatacenter());
                nodeInfo.put("rack", node.getRack());
                nodeInfo.put("state", node.getState().name());
                nodeInfo.put("cassandraVersion", node.getCassandraVersion() != null ? 
                    node.getCassandraVersion().toString() : "unknown");
                nodeList.add(nodeInfo);
            }
            
            return nodeList;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list nodes: " + e.getMessage());
        }
    }
}

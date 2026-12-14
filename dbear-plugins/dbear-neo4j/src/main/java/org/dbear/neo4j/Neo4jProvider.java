package org.dbear.neo4j;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.GraphNode;
import org.dbear.plugin.api.nosql.model.GraphRelationship;
import org.dbear.plugin.api.nosql.model.GraphResult;
import org.dbear.plugin.api.nosql.neo4j.Neo4jExtendedProvider;
import org.neo4j.driver.*;
import org.neo4j.driver.summary.ResultSummary;
import org.neo4j.driver.types.Node;
import org.neo4j.driver.types.Relationship;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Extension
public class Neo4jProvider implements Neo4jExtendedProvider {
    
    private static final Logger log = LoggerFactory.getLogger(Neo4jProvider.class);
    
    @Override
    public String getDriverId() {
        return "neo4j";
    }
    
    @Override
    public String getDriverName() {
        return "Neo4j";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("org.neo4j.driver", "neo4j-java-driver", "5.27.0")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 7687;
    }
    
    @Override
    public String getUrlTemplate() {
        return "bolt://{host}:{port}";
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties) 
            throws NoSqlException {
        try {
            Driver driver;
            if (user != null && password != null) {
                driver = GraphDatabase.driver(url, AuthTokens.basic(user, password));
            } else {
                driver = GraphDatabase.driver(url);
            }
            
            driver.verifyConnectivity();
            
            String database = properties != null ? properties.get("database") : null;
            String connectionId = UUID.randomUUID().toString();
            
            log.info("Connected to Neo4j at {} (database: {})", url, database != null ? database : "default");
            
            return new Neo4jConnection(connectionId, getDriverId(), driver, database);
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_FAILED", "Failed to connect to Neo4j: " + e.getMessage());
        }
    }
    
    private Neo4jConnection getNeo4jConnection(NoSqlConnection conn) throws NoSqlException {
        if (!(conn instanceof Neo4jConnection)) {
            throw new NoSqlException("INVALID_CONNECTION", "Expected Neo4jConnection");
        }
        return (Neo4jConnection) conn;
    }
    
    @Override
    public List<String> listLabels(NoSqlConnection conn) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            Result result = session.run("CALL db.labels()");
            List<String> labels = new ArrayList<>();
            while (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                labels.add(record.get("label").asString());
            }
            return labels;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list labels: " + e.getMessage());
        }
    }
    
    @Override
    public List<String> listRelationshipTypes(NoSqlConnection conn) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            Result result = session.run("CALL db.relationshipTypes()");
            List<String> types = new ArrayList<>();
            while (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                types.add(record.get("relationshipType").asString());
            }
            return types;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list relationship types: " + e.getMessage());
        }
    }
    
    @Override
    public List<String> listPropertyKeys(NoSqlConnection conn) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            Result result = session.run("CALL db.propertyKeys()");
            List<String> keys = new ArrayList<>();
            while (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                keys.add(record.get("propertyKey").asString());
            }
            return keys;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list property keys: " + e.getMessage());
        }
    }
    
    @Override
    public GraphResult executeQuery(NoSqlConnection conn, String query, Map<String, Object> parameters) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            Map<String, Object> params = parameters != null ? parameters : Map.of();
            Result result = session.run(query, params);
            
            List<String> keys = result.keys();
            List<Map<String, Object>> records = new ArrayList<>();
            
            while (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                Map<String, Object> row = new LinkedHashMap<>();
                for (String key : keys) {
                    Value value = record.get(key);
                    row.put(key, convertValue(value));
                }
                records.add(row);
            }
            
            return GraphResult.of(records, keys, records.size());
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to execute query: " + e.getMessage());
        }
    }
    
    private Object sanitizeJsonValue(Object obj) {
        if (obj == null || obj instanceof String || obj instanceof Number || obj instanceof Boolean) {
            return obj;
        }
        if (obj instanceof java.time.temporal.TemporalAccessor
                || obj instanceof java.time.temporal.TemporalAmount
                || obj instanceof org.neo4j.driver.types.IsoDuration) {
            return obj.toString();
        }
        if (obj instanceof org.neo4j.driver.types.Point pt) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("srid", pt.srid());
            m.put("x", pt.x());
            m.put("y", pt.y());
            if (!Double.isNaN(pt.z())) m.put("z", pt.z());
            return m;
        }
        if (obj instanceof byte[] bytes) {
            return java.util.Base64.getEncoder().encodeToString(bytes);
        }
        if (obj instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                copy.put(String.valueOf(entry.getKey()), sanitizeJsonValue(entry.getValue()));
            }
            return copy;
        }
        if (obj instanceof Collection<?> col) {
            List<Object> copy = new ArrayList<>(col.size());
            for (Object item : col) {
                copy.add(sanitizeJsonValue(item));
            }
            return copy;
        }
        return obj.toString();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> sanitizeProperties(Map<String, Object> props) {
        Object sanitized = sanitizeJsonValue(props);
        return sanitized instanceof Map ? (Map<String, Object>) sanitized : Map.of();
    }

    private Object convertValue(Value value) {
        if (value == null || value.isNull()) {
            return null;
        }
        
        switch (value.type().name()) {
            case "NODE":
                Node node = value.asNode();
                return Map.of(
                    "__dbear_graph_entity", Boolean.TRUE,
                    "_type", "node",
                    "id", String.valueOf(node.id()),
                    "labels", StreamSupport.stream(node.labels().spliterator(), false).collect(Collectors.toList()),
                    "properties", sanitizeJsonValue(node.asMap(this::convertValue))
                );
            case "RELATIONSHIP":
                Relationship rel = value.asRelationship();
                return Map.of(
                    "__dbear_graph_entity", Boolean.TRUE,
                    "_type", "relationship",
                    "id", String.valueOf(rel.id()),
                    "type", rel.type(),
                    "startNodeId", String.valueOf(rel.startNodeId()),
                    "endNodeId", String.valueOf(rel.endNodeId()),
                    "properties", sanitizeJsonValue(rel.asMap(this::convertValue))
                );
            case "PATH":
                return value.asPath().toString();
            case "LIST":
                return value.asList(this::convertValue);
            case "MAP":
                return value.asMap(this::convertValue);
            default:
                return sanitizeJsonValue(value.asObject());
        }
    }
    
    @Override
    public GraphNode createNode(NoSqlConnection conn, List<String> labels, Map<String, Object> properties) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            String labelStr = labels.stream()
                .map(l -> ":" + l)
                .collect(Collectors.joining());
            
            String query = "CREATE (n" + labelStr + " $props) RETURN n";
            Result result = session.run(query, Map.of("props", properties != null ? properties : Map.of()));
            
            if (result.hasNext()) {
                Node node = result.next().get("n").asNode();
                return GraphNode.of(
                    String.valueOf(node.id()),
                    StreamSupport.stream(node.labels().spliterator(), false).collect(Collectors.toList()),
                    sanitizeProperties(node.asMap(this::convertValue))
                );
            }
            throw new NoSqlException("CREATE_FAILED", "Failed to create node");
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", "Failed to create node: " + e.getMessage());
        }
    }
    
    @Override
    public GraphRelationship createRelationship(NoSqlConnection conn, String startNodeId, String endNodeId,
                                                String type, Map<String, Object> properties) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            String query = "MATCH (a), (b) WHERE id(a) = $startId AND id(b) = $endId " +
                          "CREATE (a)-[r:" + type + " $props]->(b) RETURN r";
            
            Map<String, Object> params = Map.of(
                "startId", Long.parseLong(startNodeId),
                "endId", Long.parseLong(endNodeId),
                "props", properties != null ? properties : Map.of()
            );
            
            Result result = session.run(query, params);
            
            if (result.hasNext()) {
                Relationship rel = result.next().get("r").asRelationship();
                return GraphRelationship.of(
                    String.valueOf(rel.id()),
                    rel.type(),
                    String.valueOf(rel.startNodeId()),
                    String.valueOf(rel.endNodeId()),
                    sanitizeProperties(rel.asMap(this::convertValue))
                );
            }
            throw new NoSqlException("CREATE_FAILED", "Failed to create relationship");
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", "Failed to create relationship: " + e.getMessage());
        }
    }
    
    @Override
    public GraphNode getNodeById(NoSqlConnection conn, String nodeId) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            Result result = session.run("MATCH (n) WHERE id(n) = $id RETURN n", 
                Map.of("id", Long.parseLong(nodeId)));
            
            if (result.hasNext()) {
                Node node = result.next().get("n").asNode();
                return GraphNode.of(
                    String.valueOf(node.id()),
                    StreamSupport.stream(node.labels().spliterator(), false).collect(Collectors.toList()),
                    sanitizeProperties(node.asMap(this::convertValue))
                );
            }
            return null;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to get node: " + e.getMessage());
        }
    }
    
    @Override
    public GraphRelationship getRelationshipById(NoSqlConnection conn, String relationshipId) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            Result result = session.run("MATCH ()-[r]->() WHERE id(r) = $id RETURN r",
                Map.of("id", Long.parseLong(relationshipId)));
            
            if (result.hasNext()) {
                Relationship rel = result.next().get("r").asRelationship();
                return GraphRelationship.of(
                    String.valueOf(rel.id()),
                    rel.type(),
                    String.valueOf(rel.startNodeId()),
                    String.valueOf(rel.endNodeId()),
                    sanitizeProperties(rel.asMap(this::convertValue))
                );
            }
            return null;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to get relationship: " + e.getMessage());
        }
    }
    
    @Override
    public void deleteNode(NoSqlConnection conn, String nodeId) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            session.run("MATCH (n) WHERE id(n) = $id DETACH DELETE n",
                Map.of("id", Long.parseLong(nodeId)));
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", "Failed to delete node: " + e.getMessage());
        }
    }
    
    @Override
    public void deleteRelationship(NoSqlConnection conn, String relationshipId) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            session.run("MATCH ()-[r]->() WHERE id(r) = $id DELETE r",
                Map.of("id", Long.parseLong(relationshipId)));
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", "Failed to delete relationship: " + e.getMessage());
        }
    }
    
    @Override
    public GraphNode updateNode(NoSqlConnection conn, String nodeId, Map<String, Object> properties) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            Result result = session.run("MATCH (n) WHERE id(n) = $id SET n += $props RETURN n",
                Map.of("id", Long.parseLong(nodeId), "props", properties));
            
            if (result.hasNext()) {
                Node node = result.next().get("n").asNode();
                return GraphNode.of(
                    String.valueOf(node.id()),
                    StreamSupport.stream(node.labels().spliterator(), false).collect(Collectors.toList()),
                    sanitizeProperties(node.asMap(this::convertValue))
                );
            }
            throw new NoSqlException("UPDATE_FAILED", "Node not found");
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_FAILED", "Failed to update node: " + e.getMessage());
        }
    }
    
    @Override
    public GraphRelationship updateRelationship(NoSqlConnection conn, String relationshipId, Map<String, Object> properties) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            Result result = session.run("MATCH ()-[r]->() WHERE id(r) = $id SET r += $props RETURN r",
                Map.of("id", Long.parseLong(relationshipId), "props", properties));
            
            if (result.hasNext()) {
                Relationship rel = result.next().get("r").asRelationship();
                return GraphRelationship.of(
                    String.valueOf(rel.id()),
                    rel.type(),
                    String.valueOf(rel.startNodeId()),
                    String.valueOf(rel.endNodeId()),
                    sanitizeProperties(rel.asMap(this::convertValue))
                );
            }
            throw new NoSqlException("UPDATE_FAILED", "Relationship not found");
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_FAILED", "Failed to update relationship: " + e.getMessage());
        }
    }
    
    @Override
    public long countNodes(NoSqlConnection conn, String label) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            String query = label != null && !label.isEmpty() 
                ? "MATCH (n:" + label + ") RETURN count(n) as count"
                : "MATCH (n) RETURN count(n) as count";
            
            Result result = session.run(query);
            if (result.hasNext()) {
                return result.next().get("count").asLong();
            }
            return 0;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to count nodes: " + e.getMessage());
        }
    }
    
    @Override
    public long countRelationships(NoSqlConnection conn, String type) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            String query = type != null && !type.isEmpty()
                ? "MATCH ()-[r:" + type + "]->() RETURN count(r) as count"
                : "MATCH ()-[r]->() RETURN count(r) as count";
            
            Result result = session.run(query);
            if (result.hasNext()) {
                return result.next().get("count").asLong();
            }
            return 0;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to count relationships: " + e.getMessage());
        }
    }
    
    private final Map<String, Transaction> activeTransactions = new ConcurrentHashMap<>();
    private final Map<String, Session> transactionSessions = new ConcurrentHashMap<>();
    
    @Override
    public String beginTransaction(NoSqlConnection conn, String database, String accessMode) 
            throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            
            SessionConfig.Builder configBuilder = SessionConfig.builder();
            if (database != null && !database.isEmpty()) {
                configBuilder.withDatabase(database);
            }
            if ("READ".equalsIgnoreCase(accessMode)) {
                configBuilder.withDefaultAccessMode(AccessMode.READ);
            } else {
                configBuilder.withDefaultAccessMode(AccessMode.WRITE);
            }
            
            Session txSession = neo4jConn.getDriver().session(configBuilder.build());
            Transaction tx = txSession.beginTransaction();
            
            String txId = UUID.randomUUID().toString();
            activeTransactions.put(txId, tx);
            transactionSessions.put(txId, txSession);
            
            return txId;
        } catch (Exception e) {
            throw new NoSqlException("TX_BEGIN_FAILED", "Failed to begin transaction: " + e.getMessage());
        }
    }
    
    @Override
    public GraphResult executeInTransaction(NoSqlConnection conn, String txId, String query, 
            Map<String, Object> parameters) throws NoSqlException {
        try {
            Transaction tx = activeTransactions.get(txId);
            if (tx == null) {
                throw new NoSqlException("INVALID_TX", "Transaction not found: " + txId);
            }
            
            Map<String, Object> params = parameters != null ? parameters : Map.of();
            Result result = tx.run(query, params);
            
            List<String> keys = result.keys();
            List<Map<String, Object>> records = new ArrayList<>();
            
            while (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                Map<String, Object> row = new LinkedHashMap<>();
                for (String key : keys) {
                    Value value = record.get(key);
                    row.put(key, convertValue(value));
                }
                records.add(row);
            }
            
            return GraphResult.of(records, keys, records.size());
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("TX_QUERY_FAILED", "Failed to execute in transaction: " + e.getMessage());
        }
    }
    
    @Override
    public void commitTransaction(NoSqlConnection conn, String txId) throws NoSqlException {
        try {
            Transaction tx = activeTransactions.remove(txId);
            Session txSession = transactionSessions.remove(txId);
            
            if (tx == null) {
                throw new NoSqlException("INVALID_TX", "Transaction not found: " + txId);
            }
            
            tx.commit();
            tx.close();
            if (txSession != null) {
                txSession.close();
            }
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("TX_COMMIT_FAILED", "Failed to commit transaction: " + e.getMessage());
        }
    }
    
    @Override
    public void rollbackTransaction(NoSqlConnection conn, String txId) throws NoSqlException {
        try {
            Transaction tx = activeTransactions.remove(txId);
            Session txSession = transactionSessions.remove(txId);
            
            if (tx == null) {
                throw new NoSqlException("INVALID_TX", "Transaction not found: " + txId);
            }
            
            tx.rollback();
            tx.close();
            if (txSession != null) {
                txSession.close();
            }
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("TX_ROLLBACK_FAILED", "Failed to rollback transaction: " + e.getMessage());
        }
    }
    
    @Override
    public List<GraphResult> executeBatch(NoSqlConnection conn, List<String> queries, 
            List<Map<String, Object>> paramsList) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            List<GraphResult> results = new ArrayList<>();
            
            session.executeWrite(tx -> {
                for (int i = 0; i < queries.size(); i++) {
                    String query = queries.get(i);
                    Map<String, Object> params = (paramsList != null && i < paramsList.size()) 
                        ? paramsList.get(i) : Map.of();
                    
                    Result result = tx.run(query, params);
                    List<String> keys = result.keys();
                    List<Map<String, Object>> records = new ArrayList<>();
                    
                    while (result.hasNext()) {
                        org.neo4j.driver.Record record = result.next();
                        Map<String, Object> row = new LinkedHashMap<>();
                        for (String key : keys) {
                            Value value = record.get(key);
                            row.put(key, convertValue(value));
                        }
                        records.add(row);
                    }
                    
                    results.add(GraphResult.of(records, keys, records.size()));
                }
                return null;
            });
            
            return results;
        } catch (Exception e) {
            throw new NoSqlException("BATCH_FAILED", "Failed to execute batch: " + e.getMessage());
        }
    }
    
    @Override
    public List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getDriver().session(
                SessionConfig.builder().withDatabase("system").build());
            
            try {
                Result result = session.run("SHOW DATABASES");
                List<String> databases = new ArrayList<>();
                while (result.hasNext()) {
                    org.neo4j.driver.Record record = result.next();
                    databases.add(record.get("name").asString());
                }
                return databases;
            } finally {
                session.close();
            }
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list databases: " + e.getMessage());
        }
    }
    
    @Override
    public void createDatabase(NoSqlConnection conn, String database) throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getDriver().session(
                SessionConfig.builder().withDatabase("system").build());
            
            try {
                session.run("CREATE DATABASE " + database);
            } finally {
                session.close();
            }
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", "Failed to create database: " + e.getMessage());
        }
    }
    
    @Override
    public void dropDatabase(NoSqlConnection conn, String database) throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getDriver().session(
                SessionConfig.builder().withDatabase("system").build());
            
            try {
                session.run("DROP DATABASE " + database);
            } finally {
                session.close();
            }
        } catch (Exception e) {
            throw new NoSqlException("DROP_FAILED", "Failed to drop database: " + e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> listIndexes(NoSqlConnection conn) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            Result result = session.run("SHOW INDEXES");
            List<Map<String, Object>> indexes = new ArrayList<>();
            
            while (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                Map<String, Object> index = new LinkedHashMap<>();
                for (String key : record.keys()) {
                    index.put(key, convertValue(record.get(key)));
                }
                indexes.add(index);
            }
            return indexes;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list indexes: " + e.getMessage());
        }
    }
    
    @Override
    public void createIndex(NoSqlConnection conn, String name, String label, List<String> properties, 
            String indexType) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            String propsStr = properties.stream()
                .map(p -> "n." + p)
                .collect(Collectors.joining(", "));
            
            String query;
            if ("FULLTEXT".equalsIgnoreCase(indexType)) {
                query = String.format("CREATE FULLTEXT INDEX %s FOR (n:%s) ON EACH [%s]", 
                    name, label, propsStr);
            } else if ("TEXT".equalsIgnoreCase(indexType)) {
                query = String.format("CREATE TEXT INDEX %s FOR (n:%s) ON (%s)", 
                    name, label, propsStr);
            } else {
                query = String.format("CREATE INDEX %s FOR (n:%s) ON (%s)", 
                    name, label, propsStr);
            }
            
            session.run(query);
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", "Failed to create index: " + e.getMessage());
        }
    }
    
    @Override
    public void dropIndex(NoSqlConnection conn, String name) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            session.run("DROP INDEX " + name);
        } catch (Exception e) {
            throw new NoSqlException("DROP_FAILED", "Failed to drop index: " + e.getMessage());
        }
    }
    
    @Override
    public List<Map<String, Object>> listConstraints(NoSqlConnection conn) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            Result result = session.run("SHOW CONSTRAINTS");
            List<Map<String, Object>> constraints = new ArrayList<>();
            
            while (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                Map<String, Object> constraint = new LinkedHashMap<>();
                for (String key : record.keys()) {
                    constraint.put(key, convertValue(record.get(key)));
                }
                constraints.add(constraint);
            }
            return constraints;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to list constraints: " + e.getMessage());
        }
    }
    
    @Override
    public void createConstraint(NoSqlConnection conn, String name, String label, List<String> properties, 
            String constraintType) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            String propsStr = properties.stream()
                .map(p -> "n." + p)
                .collect(Collectors.joining(", "));
            
            String query;
            if ("UNIQUE".equalsIgnoreCase(constraintType)) {
                query = String.format("CREATE CONSTRAINT %s FOR (n:%s) REQUIRE (%s) IS UNIQUE", 
                    name, label, propsStr);
            } else if ("EXISTS".equalsIgnoreCase(constraintType) || "NOT_NULL".equalsIgnoreCase(constraintType)) {
                query = String.format("CREATE CONSTRAINT %s FOR (n:%s) REQUIRE %s IS NOT NULL", 
                    name, label, propsStr);
            } else if ("NODE_KEY".equalsIgnoreCase(constraintType)) {
                query = String.format("CREATE CONSTRAINT %s FOR (n:%s) REQUIRE (%s) IS NODE KEY", 
                    name, label, propsStr);
            } else {
                throw new NoSqlException("INVALID_TYPE", "Unknown constraint type: " + constraintType);
            }
            
            session.run(query);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", "Failed to create constraint: " + e.getMessage());
        }
    }
    
    @Override
    public void dropConstraint(NoSqlConnection conn, String name) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            session.run("DROP CONSTRAINT " + name);
        } catch (Exception e) {
            throw new NoSqlException("DROP_FAILED", "Failed to drop constraint: " + e.getMessage());
        }
    }
    
    @Override
    public Map<String, Object> getServerInfo(NoSqlConnection conn) throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            Result result = session.run("CALL dbms.components()");
            Map<String, Object> info = new LinkedHashMap<>();
            
            if (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                for (String key : record.keys()) {
                    info.put(key, convertValue(record.get(key)));
                }
            }
            
            Result configResult = session.run("CALL dbms.listConfig() YIELD name, value WHERE name STARTS WITH 'dbms.default' RETURN name, value");
            Map<String, Object> config = new LinkedHashMap<>();
            while (configResult.hasNext()) {
                org.neo4j.driver.Record record = configResult.next();
                config.put(record.get("name").asString(), record.get("value").asString());
            }
            info.put("config", config);
            
            return info;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to get server info: " + e.getMessage());
        }
    }
    
    @Override
    public GraphResult explainQuery(NoSqlConnection conn, String query, Map<String, Object> parameters) 
            throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            String explainQuery = "EXPLAIN " + query;
            Map<String, Object> params = parameters != null ? parameters : Map.of();
            Result result = session.run(explainQuery, params);
            
            List<Map<String, Object>> records = new ArrayList<>();
            ResultSummary summary = result.consume();
            
            Map<String, Object> planInfo = new LinkedHashMap<>();
            if (summary.hasPlan()) {
                planInfo.put("plan", extractPlan(summary.plan()));
            }
            records.add(planInfo);
            
            return GraphResult.of(records, List.of("plan"), 1);
        } catch (Exception e) {
            throw new NoSqlException("EXPLAIN_FAILED", "Failed to explain query: " + e.getMessage());
        }
    }
    
    @Override
    public GraphResult profileQuery(NoSqlConnection conn, String query, Map<String, Object> parameters) 
            throws NoSqlException {
        try (Session session = getNeo4jConnection(conn).newSession()) {
            
            String profileQuery = "PROFILE " + query;
            Map<String, Object> params = parameters != null ? parameters : Map.of();
            Result result = session.run(profileQuery, params);
            
            List<Map<String, Object>> records = new ArrayList<>();
            while (result.hasNext()) {
                org.neo4j.driver.Record record = result.next();
                Map<String, Object> row = new LinkedHashMap<>();
                for (String key : result.keys()) {
                    row.put(key, convertValue(record.get(key)));
                }
                records.add(row);
            }
            
            ResultSummary summary = result.consume();
            Map<String, Object> profileInfo = new LinkedHashMap<>();
            if (summary.hasProfile()) {
                profileInfo.put("profile", extractPlan(summary.profile()));
                profileInfo.put("dbHits", summary.profile().dbHits());
                profileInfo.put("rows", summary.profile().records());
            }
            records.add(profileInfo);
            
            return GraphResult.of(records, result.keys(), records.size());
        } catch (Exception e) {
            throw new NoSqlException("PROFILE_FAILED", "Failed to profile query: " + e.getMessage());
        }
    }
    
    private Map<String, Object> extractPlan(org.neo4j.driver.summary.Plan plan) {
        Map<String, Object> planMap = new LinkedHashMap<>();
        planMap.put("operatorType", plan.operatorType());
        planMap.put("arguments", plan.arguments());
        planMap.put("identifiers", plan.identifiers());
        
        List<Map<String, Object>> children = new ArrayList<>();
        for (org.neo4j.driver.summary.Plan child : plan.children()) {
            children.add(extractPlan(child));
        }
        if (!children.isEmpty()) {
            planMap.put("children", children);
        }
        
        return planMap;
    }
}

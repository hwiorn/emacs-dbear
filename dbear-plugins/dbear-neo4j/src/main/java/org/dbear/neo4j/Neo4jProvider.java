package org.dbear.neo4j;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.GraphProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.GraphNode;
import org.dbear.plugin.api.nosql.model.GraphRelationship;
import org.dbear.plugin.api.nosql.model.GraphResult;
import org.neo4j.driver.*;
import org.neo4j.driver.types.Node;
import org.neo4j.driver.types.Relationship;
import org.pf4j.Extension;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

@Extension
public class Neo4jProvider implements GraphProvider {
    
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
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
    
    private Object convertValue(Value value) {
        if (value == null || value.isNull()) {
            return null;
        }
        
        switch (value.type().name()) {
            case "NODE":
                Node node = value.asNode();
                return Map.of(
                    "_type", "node",
                    "id", String.valueOf(node.id()),
                    "labels", StreamSupport.stream(node.labels().spliterator(), false).collect(Collectors.toList()),
                    "properties", node.asMap()
                );
            case "RELATIONSHIP":
                Relationship rel = value.asRelationship();
                return Map.of(
                    "_type", "relationship",
                    "id", String.valueOf(rel.id()),
                    "type", rel.type(),
                    "startNodeId", String.valueOf(rel.startNodeId()),
                    "endNodeId", String.valueOf(rel.endNodeId()),
                    "properties", rel.asMap()
                );
            case "PATH":
                return value.asPath().toString();
            case "LIST":
                return value.asList(this::convertValue);
            case "MAP":
                return value.asMap(this::convertValue);
            default:
                return value.asObject();
        }
    }
    
    @Override
    public GraphNode createNode(NoSqlConnection conn, List<String> labels, Map<String, Object> properties) throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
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
                    node.asMap()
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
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
                    rel.asMap()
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
            Result result = session.run("MATCH (n) WHERE id(n) = $id RETURN n", 
                Map.of("id", Long.parseLong(nodeId)));
            
            if (result.hasNext()) {
                Node node = result.next().get("n").asNode();
                return GraphNode.of(
                    String.valueOf(node.id()),
                    StreamSupport.stream(node.labels().spliterator(), false).collect(Collectors.toList()),
                    node.asMap()
                );
            }
            return null;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to get node: " + e.getMessage());
        }
    }
    
    @Override
    public GraphRelationship getRelationshipById(NoSqlConnection conn, String relationshipId) throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
            Result result = session.run("MATCH ()-[r]->() WHERE id(r) = $id RETURN r",
                Map.of("id", Long.parseLong(relationshipId)));
            
            if (result.hasNext()) {
                Relationship rel = result.next().get("r").asRelationship();
                return GraphRelationship.of(
                    String.valueOf(rel.id()),
                    rel.type(),
                    String.valueOf(rel.startNodeId()),
                    String.valueOf(rel.endNodeId()),
                    rel.asMap()
                );
            }
            return null;
        } catch (Exception e) {
            throw new NoSqlException("QUERY_FAILED", "Failed to get relationship: " + e.getMessage());
        }
    }
    
    @Override
    public void deleteNode(NoSqlConnection conn, String nodeId) throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
            session.run("MATCH (n) WHERE id(n) = $id DETACH DELETE n",
                Map.of("id", Long.parseLong(nodeId)));
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", "Failed to delete node: " + e.getMessage());
        }
    }
    
    @Override
    public void deleteRelationship(NoSqlConnection conn, String relationshipId) throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
            session.run("MATCH ()-[r]->() WHERE id(r) = $id DELETE r",
                Map.of("id", Long.parseLong(relationshipId)));
        } catch (Exception e) {
            throw new NoSqlException("DELETE_FAILED", "Failed to delete relationship: " + e.getMessage());
        }
    }
    
    @Override
    public GraphNode updateNode(NoSqlConnection conn, String nodeId, Map<String, Object> properties) throws NoSqlException {
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
            Result result = session.run("MATCH (n) WHERE id(n) = $id SET n += $props RETURN n",
                Map.of("id", Long.parseLong(nodeId), "props", properties));
            
            if (result.hasNext()) {
                Node node = result.next().get("n").asNode();
                return GraphNode.of(
                    String.valueOf(node.id()),
                    StreamSupport.stream(node.labels().spliterator(), false).collect(Collectors.toList()),
                    node.asMap()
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
            Result result = session.run("MATCH ()-[r]->() WHERE id(r) = $id SET r += $props RETURN r",
                Map.of("id", Long.parseLong(relationshipId), "props", properties));
            
            if (result.hasNext()) {
                Relationship rel = result.next().get("r").asRelationship();
                return GraphRelationship.of(
                    String.valueOf(rel.id()),
                    rel.type(),
                    String.valueOf(rel.startNodeId()),
                    String.valueOf(rel.endNodeId()),
                    rel.asMap()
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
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
        try {
            Neo4jConnection neo4jConn = getNeo4jConnection(conn);
            Session session = neo4jConn.getSession();
            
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
}

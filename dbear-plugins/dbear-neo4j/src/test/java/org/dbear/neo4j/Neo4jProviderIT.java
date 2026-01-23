package org.dbear.neo4j;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.model.GraphNode;
import org.dbear.plugin.api.nosql.model.GraphResult;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class Neo4jProviderIT {
    
    private static Neo4jProvider provider;
    private static NoSqlConnection connection;
    
    @BeforeAll
    static void setUp() throws Exception {
        provider = new Neo4jProvider();
        connection = provider.connect(
            "neo4j://localhost:7687",
            "neo4j",
            "dbear_test123",
            null
        );
        assertNotNull(connection);
        assertTrue(connection.isConnected());
    }
    
    @AfterAll
    static void tearDown() throws Exception {
        if (connection != null) {
            provider.executeQuery(connection, "MATCH (n:TestPerson) DELETE n", null);
            connection.close();
        }
    }
    
    @Test
    @Order(1)
    void testCreateNode() throws Exception {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("name", "Alice");
        properties.put("age", 30);
        
        GraphNode node = provider.createNode(connection, List.of("TestPerson"), properties);
        assertNotNull(node);
        assertNotNull(node.id());
        System.out.println("Created node ID: " + node.id());
    }
    
    @Test
    @Order(2)
    void testQuery() throws Exception {
        GraphResult result = provider.executeQuery(connection, 
            "MATCH (p:TestPerson {name: 'Alice'}) RETURN p.name as name, p.age as age", null);
        assertNotNull(result);
        assertFalse(result.records().isEmpty());
        assertEquals("Alice", result.records().get(0).get("name"));
        System.out.println("Query results: " + result.records());
    }
    
    @Test
    @Order(3)
    void testListLabels() throws Exception {
        List<String> labels = provider.listLabels(connection);
        assertNotNull(labels);
        assertTrue(labels.contains("TestPerson"));
        System.out.println("Labels: " + labels);
    }
    
    @Test
    @Order(4)
    void testCountNodes() throws Exception {
        long count = provider.countNodes(connection, "TestPerson");
        assertTrue(count >= 1);
        System.out.println("TestPerson node count: " + count);
    }
}

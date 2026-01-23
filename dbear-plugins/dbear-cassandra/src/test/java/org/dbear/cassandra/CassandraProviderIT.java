package org.dbear.cassandra;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class CassandraProviderIT {
    
    private static CassandraProvider provider;
    private static NoSqlConnection connection;
    private static final String TEST_KEYSPACE = "dbear_test";
    
    @BeforeAll
    static void setUp() throws Exception {
        provider = new CassandraProvider();
        connection = provider.connect(
            "cassandra://localhost:9042",
            null,
            null,
            Map.of("datacenter", "datacenter1")
        );
        assertNotNull(connection);
        assertTrue(connection.isConnected());
        
        provider.createKeyspace(connection, TEST_KEYSPACE, 
            Map.of("replication_class", "SimpleStrategy", "replication_factor", 1));
    }
    
    @AfterAll
    static void tearDown() throws Exception {
        if (connection != null) {
            try {
                provider.dropKeyspace(connection, TEST_KEYSPACE);
            } catch (Exception e) {
            }
            connection.close();
        }
    }
    
    @Test
    @Order(1)
    void testListKeyspaces() throws Exception {
        List<String> keyspaces = provider.listKeyspaces(connection);
        assertNotNull(keyspaces);
        assertTrue(keyspaces.contains(TEST_KEYSPACE));
        System.out.println("Keyspaces: " + keyspaces);
    }
    
    @Test
    @Order(2)
    void testCreateTable() throws Exception {
        Map<String, String> columns = new LinkedHashMap<>();
        columns.put("id", "uuid");
        columns.put("name", "text");
        columns.put("email", "text");
        
        provider.createTable(connection, TEST_KEYSPACE, "users", columns, List.of("id"));
        
        List<String> tables = provider.listTables(connection, TEST_KEYSPACE);
        assertTrue(tables.contains("users"));
        System.out.println("Tables in " + TEST_KEYSPACE + ": " + tables);
    }
    
    @Test
    @Order(3)
    void testInsertAndSelect() throws Exception {
        String insertCql = String.format(
            "INSERT INTO %s.users (id, name, email) VALUES (uuid(), 'Alice', 'alice@example.com')",
            TEST_KEYSPACE
        );
        provider.executeStatement(connection, insertCql);
        
        List<Map<String, Object>> results = provider.select(
            connection, TEST_KEYSPACE, "users", null, null, 10
        );
        assertFalse(results.isEmpty());
        System.out.println("Selected rows: " + results.size());
    }
    
    @Test
    @Order(4)
    void testDescribeTable() throws Exception {
        List<Map<String, Object>> columns = provider.describeTable(connection, TEST_KEYSPACE, "users");
        assertNotNull(columns);
        assertFalse(columns.isEmpty());
        System.out.println("Table columns: " + columns);
    }
    
    @Test
    @Order(5)
    void testClusterInfo() throws Exception {
        Map<String, Object> info = provider.getClusterInfo(connection);
        assertNotNull(info);
        System.out.println("Cluster info: " + info);
    }
}

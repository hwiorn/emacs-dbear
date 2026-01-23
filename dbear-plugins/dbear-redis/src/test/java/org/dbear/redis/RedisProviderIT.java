package org.dbear.redis;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.model.ScanResult;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class RedisProviderIT {
    
    private static RedisProvider provider;
    private static NoSqlConnection connection;
    
    @BeforeAll
    static void setUp() throws Exception {
        provider = new RedisProvider();
        connection = provider.connect(
            "redis://localhost:6379",
            null,
            "dbear_test",
            null
        );
        assertNotNull(connection);
        assertTrue(connection.isConnected());
    }
    
    @AfterAll
    static void tearDown() {
        if (connection != null) {
            connection.close();
        }
    }
    
    @Test
    @Order(1)
    void testSetAndGet() throws Exception {
        provider.set(connection, "test_key", "test_value");
        String value = provider.get(connection, "test_key");
        assertEquals("test_value", value);
        System.out.println("GET test_key: " + value);
    }
    
    @Test
    @Order(2)
    void testSetWithTtl() throws Exception {
        provider.set(connection, "ttl_key", "ttl_value", 60);
        String value = provider.get(connection, "ttl_key");
        assertEquals("ttl_value", value);
        
        long ttl = provider.ttl(connection, "ttl_key");
        assertTrue(ttl > 0 && ttl <= 60);
        System.out.println("TTL for ttl_key: " + ttl);
    }
    
    @Test
    @Order(3)
    void testScan() throws Exception {
        provider.set(connection, "scan_key_1", "value1");
        provider.set(connection, "scan_key_2", "value2");
        
        ScanResult result = provider.scan(connection, "0", "scan_key_*", 100);
        assertNotNull(result);
        assertNotNull(result.keys());
        assertTrue(result.keys().size() >= 2);
        System.out.println("Scanned keys: " + result.keys());
    }
    
    @Test
    @Order(4)
    void testType() throws Exception {
        String type = provider.type(connection, "test_key");
        assertEquals("string", type);
        System.out.println("Type of test_key: " + type);
    }
    
    @Test
    @Order(5)
    void testDelete() throws Exception {
        boolean deleted = provider.delete(connection, "test_key");
        assertTrue(deleted);
        
        String value = provider.get(connection, "test_key");
        assertNull(value);
        System.out.println("Deleted test_key successfully");
    }
}

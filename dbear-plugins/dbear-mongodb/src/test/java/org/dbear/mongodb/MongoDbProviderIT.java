package org.dbear.mongodb;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.model.*;
import org.junit.jupiter.api.*;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
public class MongoDbProviderIT {
    
    private static MongoDbProvider provider;
    private static NoSqlConnection connection;
    
    @BeforeAll
    static void setUp() throws Exception {
        provider = new MongoDbProvider();
        connection = provider.connect(
            "mongodb://dbear:dbear_test@localhost:27017/dbear_test?authSource=admin",
            "dbear",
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
    void testListDatabases() throws Exception {
        List<String> databases = provider.listDatabases(connection);
        assertNotNull(databases);
        System.out.println("Databases: " + databases);
    }
    
    @Test
    @Order(2)
    void testInsertAndFind() throws Exception {
        String documentJson = "{\"name\": \"test_user\", \"email\": \"test@example.com\", \"age\": 30}";
        
        InsertResult insertResult = provider.insertOne(connection, "dbear_test", "users", documentJson);
        assertNotNull(insertResult);
        assertFalse(insertResult.insertedIds().isEmpty());
        System.out.println("Inserted document ID: " + insertResult.insertedIds().get(0));
        
        String filterJson = "{\"name\": \"test_user\"}";
        DocumentResult results = provider.find(connection, "dbear_test", "users", filterJson, null, 0, 10);
        assertNotNull(results);
        assertFalse(results.documents().isEmpty());
        System.out.println("Found documents: " + results.documents().size());
    }
    
    @Test
    @Order(3)
    void testListCollections() throws Exception {
        List<CollectionInfo> collections = provider.listCollections(connection, "dbear_test");
        assertNotNull(collections);
        boolean hasUsers = collections.stream().anyMatch(c -> "users".equals(c.name()));
        assertTrue(hasUsers);
        System.out.println("Collections: " + collections.size());
    }
    
    @Test
    @Order(4)
    void testDeleteMany() throws Exception {
        String filterJson = "{\"name\": \"test_user\"}";
        DeleteResult deleted = provider.deleteMany(connection, "dbear_test", "users", filterJson);
        assertNotNull(deleted);
        assertTrue(deleted.deletedCount() >= 0);
        System.out.println("Deleted documents: " + deleted.deletedCount());
    }
}

package org.dbear.plugin.api.nosql.neo4j;

import org.dbear.plugin.api.nosql.GraphProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.GraphResult;

import java.util.List;
import java.util.Map;

public interface Neo4jExtendedProvider extends GraphProvider {
    
    // Transactions
    default String beginTransaction(NoSqlConnection conn, String database, String accessMode) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default GraphResult executeInTransaction(NoSqlConnection conn, String txId, String query, 
            Map<String, Object> parameters) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default void commitTransaction(NoSqlConnection conn, String txId) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default void rollbackTransaction(NoSqlConnection conn, String txId) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    // Bookmarks (Causal Consistency)
    default String getLastBookmark(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Bookmarks not supported by this driver");
    }
    
    default void setBookmarks(NoSqlConnection conn, List<String> bookmarks) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Bookmarks not supported by this driver");
    }
    
    // Batch Operations
    default List<GraphResult> executeBatch(NoSqlConnection conn, List<String> queries, 
            List<Map<String, Object>> paramsList) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Batch operations not supported by this driver");
    }
    
    // Database Management
    default List<String> listDatabases(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Database listing not supported by this driver");
    }
    
    default void createDatabase(NoSqlConnection conn, String database) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Database creation not supported by this driver");
    }
    
    default void dropDatabase(NoSqlConnection conn, String database) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Database deletion not supported by this driver");
    }
    
    // Index Management
    default List<Map<String, Object>> listIndexes(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Index listing not supported by this driver");
    }
    
    default void createIndex(NoSqlConnection conn, String name, String label, List<String> properties, 
            String indexType) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Index creation not supported by this driver");
    }
    
    default void dropIndex(NoSqlConnection conn, String name) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Index deletion not supported by this driver");
    }
    
    // Constraint Management
    default List<Map<String, Object>> listConstraints(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Constraint listing not supported by this driver");
    }
    
    default void createConstraint(NoSqlConnection conn, String name, String label, List<String> properties, 
            String constraintType) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Constraint creation not supported by this driver");
    }
    
    default void dropConstraint(NoSqlConnection conn, String name) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Constraint deletion not supported by this driver");
    }
    
    // Server Info
    default Map<String, Object> getServerInfo(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Server info not supported by this driver");
    }
    
    // Query Profiling
    default GraphResult explainQuery(NoSqlConnection conn, String query, Map<String, Object> parameters) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Query explain not supported by this driver");
    }
    
    default GraphResult profileQuery(NoSqlConnection conn, String query, Map<String, Object> parameters) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Query profile not supported by this driver");
    }
}

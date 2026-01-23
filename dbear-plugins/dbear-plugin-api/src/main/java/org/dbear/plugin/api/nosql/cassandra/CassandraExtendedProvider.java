package org.dbear.plugin.api.nosql.cassandra;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.WideColumnProvider;

import java.util.List;
import java.util.Map;

public interface CassandraExtendedProvider extends WideColumnProvider {
    
    // Batch Operations
    default void executeBatch(NoSqlConnection conn, List<String> statements, String batchType) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Batch operations not supported by this driver");
    }
    
    // TTL (Time To Live)
    default void insertWithTtl(NoSqlConnection conn, String keyspace, String table, 
            Map<String, Object> values, int ttlSeconds) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "TTL not supported by this driver");
    }
    
    default void updateWithTtl(NoSqlConnection conn, String keyspace, String table, 
            Map<String, Object> values, String whereClause, int ttlSeconds) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "TTL not supported by this driver");
    }
    
    // Lightweight Transactions (LWT)
    default boolean insertIfNotExists(NoSqlConnection conn, String keyspace, String table, 
            Map<String, Object> values) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "LWT not supported by this driver");
    }
    
    default boolean updateIf(NoSqlConnection conn, String keyspace, String table, 
            Map<String, Object> values, String whereClause, String condition) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "LWT not supported by this driver");
    }
    
    default boolean deleteIf(NoSqlConnection conn, String keyspace, String table, 
            String whereClause, String condition) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "LWT not supported by this driver");
    }
    
    // Prepared Statements
    default String prepareStatement(NoSqlConnection conn, String cql) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Prepared statements not supported by this driver");
    }
    
    default List<Map<String, Object>> executePrepared(NoSqlConnection conn, String preparedId, 
            List<Object> values) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Prepared statements not supported by this driver");
    }
    
    // Paging
    default PagedResult executeQueryPaged(NoSqlConnection conn, String cql, int pageSize, 
            String pagingState) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Paging not supported by this driver");
    }
    
    // Tracing
    default List<Map<String, Object>> executeWithTracing(NoSqlConnection conn, String cql) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Tracing not supported by this driver");
    }
    
    // Cluster Info
    default Map<String, Object> getClusterInfo(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Cluster info not supported by this driver");
    }
    
    default List<Map<String, Object>> listNodes(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Node listing not supported by this driver");
    }
    
    // Result types
    record PagedResult(List<Map<String, Object>> rows, String nextPagingState, boolean hasMore) {}
}

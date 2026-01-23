package org.dbear.plugin.api.nosql.milvus;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;

import java.util.List;
import java.util.Map;

public interface MilvusExtendedProvider extends VectorProvider {
    
    // Partition Management
    default List<String> listPartitions(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Partitions not supported by this driver");
    }
    
    default void createPartition(NoSqlConnection conn, String collection, String partition) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Partitions not supported by this driver");
    }
    
    default void dropPartition(NoSqlConnection conn, String collection, String partition) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Partitions not supported by this driver");
    }
    
    default void loadPartitions(NoSqlConnection conn, String collection, List<String> partitions) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Partitions not supported by this driver");
    }
    
    default void releasePartitions(NoSqlConnection conn, String collection, List<String> partitions) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Partitions not supported by this driver");
    }
    
    // Collection Loading
    default void loadCollection(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Collection loading not supported by this driver");
    }
    
    default void releaseCollection(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Collection release not supported by this driver");
    }
    
    default boolean isCollectionLoaded(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Collection status not supported by this driver");
    }
    
    // Maintenance
    default void flush(NoSqlConnection conn, List<String> collections) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Flush not supported by this driver");
    }
    
    default long compact(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Compaction not supported by this driver");
    }
    
    default Map<String, Object> getCompactionState(NoSqlConnection conn, long compactionId) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Compaction state not supported by this driver");
    }
    
    // Query (Filter without Vector)
    default List<Map<String, Object>> query(NoSqlConnection conn, String collection, String expr, 
            List<String> outputFields, int limit) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Query not supported by this driver");
    }
    
    // Get by IDs
    default List<Map<String, Object>> getByIds(NoSqlConnection conn, String collection, List<String> ids, 
            List<String> outputFields) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Get by IDs not supported by this driver");
    }
    
    // Statistics
    default long getCollectionRowCount(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Row count not supported by this driver");
    }
    
    default Map<String, Object> getCollectionStats(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Collection stats not supported by this driver");
    }
    
    // Alias Management
    default List<String> listAliases(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Aliases not supported by this driver");
    }
    
    default void createAlias(NoSqlConnection conn, String collection, String alias) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Aliases not supported by this driver");
    }
    
    default void dropAlias(NoSqlConnection conn, String alias) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Aliases not supported by this driver");
    }
}

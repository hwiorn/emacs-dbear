package org.dbear.plugin.api.nosql.qdrant;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.dbear.plugin.api.nosql.model.VectorSearchResult;

import java.util.List;
import java.util.Map;

public interface QdrantExtendedProvider extends VectorProvider {
    
    // Payload Index Management
    default void createPayloadIndex(NoSqlConnection conn, String collection, String field, 
            String fieldType) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Payload indexes not supported by this driver");
    }
    
    default void deletePayloadIndex(NoSqlConnection conn, String collection, String field) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Payload indexes not supported by this driver");
    }
    
    // Scroll (Iterate All Points)
    default ScrollResult scroll(NoSqlConnection conn, String collection, String cursor, int limit, 
            boolean withPayload, boolean withVectors) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Scroll not supported by this driver");
    }
    
    // Recommend (Find Similar to Existing Points)
    default VectorSearchResult recommend(NoSqlConnection conn, String collection, 
            List<String> positiveIds, List<String> negativeIds, int limit) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Recommend not supported by this driver");
    }
    
    // Snapshots
    default String createSnapshot(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Snapshots not supported by this driver");
    }
    
    default List<SnapshotInfo> listSnapshots(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Snapshots not supported by this driver");
    }
    
    default void deleteSnapshot(NoSqlConnection conn, String collection, String snapshotName) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Snapshots not supported by this driver");
    }
    
    // Collection Aliases
    default void createAlias(NoSqlConnection conn, String collection, String alias) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Aliases not supported by this driver");
    }
    
    default void deleteAlias(NoSqlConnection conn, String alias) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Aliases not supported by this driver");
    }
    
    default List<String> listAliases(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Aliases not supported by this driver");
    }
    
    // Count Points
    default long countPoints(NoSqlConnection conn, String collection, String filter) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Count not supported by this driver");
    }
    
    // Get Points by IDs
    default List<Map<String, Object>> getPoints(NoSqlConnection conn, String collection, List<String> ids, 
            boolean withPayload, boolean withVectors) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Get points not supported by this driver");
    }
    
    // Result types
    record ScrollResult(List<Map<String, Object>> points, String nextCursor) {}
    record SnapshotInfo(String name, long createdAt, long size) {}
}

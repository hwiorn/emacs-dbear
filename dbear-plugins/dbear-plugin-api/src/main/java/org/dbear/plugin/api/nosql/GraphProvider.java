package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.nosql.model.*;

import java.util.List;
import java.util.Map;

public interface GraphProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.GRAPH;
    }
    
    List<String> listLabels(NoSqlConnection conn) throws NoSqlException;
    
    List<String> listRelationshipTypes(NoSqlConnection conn) throws NoSqlException;
    
    List<String> listPropertyKeys(NoSqlConnection conn) throws NoSqlException;
    
    GraphResult executeQuery(NoSqlConnection conn, String query, Map<String, Object> parameters) throws NoSqlException;
    
    GraphNode createNode(NoSqlConnection conn, List<String> labels, Map<String, Object> properties) throws NoSqlException;
    
    GraphRelationship createRelationship(NoSqlConnection conn, String startNodeId, String endNodeId,
                                        String type, Map<String, Object> properties) throws NoSqlException;
    
    GraphNode getNodeById(NoSqlConnection conn, String nodeId) throws NoSqlException;
    
    GraphRelationship getRelationshipById(NoSqlConnection conn, String relationshipId) throws NoSqlException;
    
    void deleteNode(NoSqlConnection conn, String nodeId) throws NoSqlException;
    
    void deleteRelationship(NoSqlConnection conn, String relationshipId) throws NoSqlException;
    
    GraphNode updateNode(NoSqlConnection conn, String nodeId, Map<String, Object> properties) throws NoSqlException;
    
    GraphRelationship updateRelationship(NoSqlConnection conn, String relationshipId, Map<String, Object> properties) throws NoSqlException;
    
    long countNodes(NoSqlConnection conn, String label) throws NoSqlException;
    
    long countRelationships(NoSqlConnection conn, String type) throws NoSqlException;
    
    default void beginTransaction(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default void commit(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    default void rollback(NoSqlConnection conn) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
}

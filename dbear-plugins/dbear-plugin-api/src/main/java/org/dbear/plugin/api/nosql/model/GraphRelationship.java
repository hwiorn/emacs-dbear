package org.dbear.plugin.api.nosql.model;

import java.util.Map;

public record GraphRelationship(
    String id,
    String type,
    String startNodeId,
    String endNodeId,
    Map<String, Object> properties
) {
    public static GraphRelationship of(String id, String type, String startNodeId, String endNodeId, Map<String, Object> properties) {
        return new GraphRelationship(id, type, startNodeId, endNodeId, properties);
    }
    
    public static GraphRelationship of(String id, String type, String startNodeId, String endNodeId) {
        return new GraphRelationship(id, type, startNodeId, endNodeId, Map.of());
    }
}

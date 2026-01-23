package org.dbear.plugin.api.nosql.model;

import java.util.List;
import java.util.Map;

public record GraphNode(
    String id,
    List<String> labels,
    Map<String, Object> properties
) {
    public static GraphNode of(String id, List<String> labels, Map<String, Object> properties) {
        return new GraphNode(id, labels, properties);
    }
    
    public static GraphNode of(String id, String label, Map<String, Object> properties) {
        return new GraphNode(id, List.of(label), properties);
    }
}

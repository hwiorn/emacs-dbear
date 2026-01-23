package org.dbear.plugin.api.nosql.model;

public record VectorCollectionInfo(
    String name,
    int dimension,
    String metricType,
    long vectorCount,
    String indexType
) {
    public static VectorCollectionInfo of(String name, int dimension, String metricType, long vectorCount, String indexType) {
        return new VectorCollectionInfo(name, dimension, metricType, vectorCount, indexType);
    }
    
    public static VectorCollectionInfo of(String name, int dimension, String metricType) {
        return new VectorCollectionInfo(name, dimension, metricType, -1, null);
    }
}

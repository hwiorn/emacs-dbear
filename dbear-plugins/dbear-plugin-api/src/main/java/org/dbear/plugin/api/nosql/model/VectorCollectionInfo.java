package org.dbear.plugin.api.nosql.model;

import java.util.Map;

public record VectorCollectionInfo(
    String name,
    int dimension,
    String metricType,
    long vectorCount,
    String indexType,
    boolean hasSparseIndex,
    Map<String, Object> indexParams
) {
    public static VectorCollectionInfo of(String name, int dimension, String metricType, long vectorCount, String indexType) {
        return new VectorCollectionInfo(name, dimension, metricType, vectorCount, indexType, false, null);
    }
    
    public static VectorCollectionInfo of(String name, int dimension, String metricType) {
        return new VectorCollectionInfo(name, dimension, metricType, -1, null, false, null);
    }
    
    public static VectorCollectionInfo of(String name, int dimension, String metricType, long vectorCount, 
                                         String indexType, boolean hasSparseIndex, Map<String, Object> indexParams) {
        return new VectorCollectionInfo(name, dimension, metricType, vectorCount, indexType, hasSparseIndex, indexParams);
    }
}

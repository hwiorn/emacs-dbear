package org.dbear.plugin.api.nosql.model;

import java.util.List;
import java.util.Map;

public record VectorSearchResult(
    List<VectorMatch> matches,
    long totalCount
) {
    public static VectorSearchResult of(List<VectorMatch> matches, long totalCount) {
        return new VectorSearchResult(matches, totalCount);
    }
    
    public static VectorSearchResult of(List<VectorMatch> matches) {
        return new VectorSearchResult(matches, matches.size());
    }
    
    public record VectorMatch(
        String id,
        double score,
        float[] vector,
        Map<String, Object> metadata
    ) {
        public static VectorMatch of(String id, double score, float[] vector, Map<String, Object> metadata) {
            return new VectorMatch(id, score, vector, metadata);
        }
        
        public static VectorMatch of(String id, double score, Map<String, Object> metadata) {
            return new VectorMatch(id, score, null, metadata);
        }
    }
}

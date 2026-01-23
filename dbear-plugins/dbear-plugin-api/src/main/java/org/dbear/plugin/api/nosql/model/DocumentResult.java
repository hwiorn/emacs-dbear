package org.dbear.plugin.api.nosql.model;

import java.util.List;

public record DocumentResult(
    List<Document> documents,
    long totalCount,
    boolean hasMore,
    String cursorId
) {
    public static DocumentResult of(List<Document> documents, long totalCount, boolean hasMore, String cursorId) {
        return new DocumentResult(documents, totalCount, hasMore, cursorId);
    }
    
    public static DocumentResult of(List<Document> documents) {
        return new DocumentResult(documents, documents.size(), false, null);
    }
}

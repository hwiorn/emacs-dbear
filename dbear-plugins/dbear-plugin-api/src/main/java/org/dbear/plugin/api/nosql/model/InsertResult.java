package org.dbear.plugin.api.nosql.model;

import java.util.List;

public record InsertResult(
    long insertedCount,
    List<String> insertedIds
) {
    public static InsertResult of(long insertedCount, List<String> insertedIds) {
        return new InsertResult(insertedCount, insertedIds);
    }
    
    public static InsertResult of(String insertedId) {
        return new InsertResult(1, List.of(insertedId));
    }
}

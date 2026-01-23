package org.dbear.plugin.api.nosql.model;

public record UpdateResult(
    long matchedCount,
    long modifiedCount,
    String upsertedId
) {
    public static UpdateResult of(long matchedCount, long modifiedCount) {
        return new UpdateResult(matchedCount, modifiedCount, null);
    }
    
    public static UpdateResult of(long matchedCount, long modifiedCount, String upsertedId) {
        return new UpdateResult(matchedCount, modifiedCount, upsertedId);
    }
}

package org.dbear.plugin.api.nosql.mongodb.model;

import java.util.List;

public record MongoChangeStreamResult(
    List<MongoChangeEvent> events,
    String resumeToken,
    boolean hasMore
) {
    public static MongoChangeStreamResult of(List<MongoChangeEvent> events, String resumeToken, boolean hasMore) {
        return new MongoChangeStreamResult(events, resumeToken, hasMore);
    }
}

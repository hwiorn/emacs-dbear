package org.dbear.plugin.api.nosql.mongodb.model;

import java.util.List;

public record MongoChangeStreamRequest(
    String database,
    String collection,
    List<String> pipeline,
    Long maxAwaitTimeMs,
    String resumeToken
) {
    public static MongoChangeStreamRequest of(String database, String collection) {
        return new MongoChangeStreamRequest(database, collection, null, null, null);
    }
    
    public static MongoChangeStreamRequest of(String database, String collection, List<String> pipeline) {
        return new MongoChangeStreamRequest(database, collection, pipeline, null, null);
    }
}

package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoChangeEvent(
    String operationType,
    String documentKey,
    String fullDocument,
    String updateDescription,
    String resumeToken,
    long clusterTime
) {
    public static MongoChangeEvent of(String operationType, String documentKey, String resumeToken, long clusterTime) {
        return new MongoChangeEvent(operationType, documentKey, null, null, resumeToken, clusterTime);
    }
}

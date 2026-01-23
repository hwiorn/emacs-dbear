package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoCreateIndexRequest(
    String database,
    String collection,
    String keys,
    String name,
    Boolean unique,
    Boolean sparse,
    Long expireAfterSeconds,
    String partialFilterExpression
) {
    public static MongoCreateIndexRequest of(String database, String collection, String keys) {
        return new MongoCreateIndexRequest(database, collection, keys, null, null, null, null, null);
    }
    
    public static MongoCreateIndexRequest of(String database, String collection, String keys, String name) {
        return new MongoCreateIndexRequest(database, collection, keys, name, null, null, null, null);
    }
}

package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoIndexInfo(
    String name,
    String keys,
    boolean unique,
    boolean sparse,
    Long expireAfterSeconds,
    String partialFilterExpression
) {
    public static MongoIndexInfo of(String name, String keys, boolean unique, boolean sparse) {
        return new MongoIndexInfo(name, keys, unique, sparse, null, null);
    }
}

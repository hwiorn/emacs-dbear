package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoGridFsListRequest(
    String database,
    String filter,
    int skip,
    int limit
) {
    public static MongoGridFsListRequest of(String database, int skip, int limit) {
        return new MongoGridFsListRequest(database, null, skip, limit);
    }
}

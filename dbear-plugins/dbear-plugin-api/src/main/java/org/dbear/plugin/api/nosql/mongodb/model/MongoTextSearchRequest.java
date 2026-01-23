package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoTextSearchRequest(
    String database,
    String collection,
    String searchText,
    String language,
    Boolean caseSensitive,
    Boolean diacriticSensitive,
    int skip,
    int limit
) {
    public static MongoTextSearchRequest of(String database, String collection, String searchText, int skip, int limit) {
        return new MongoTextSearchRequest(database, collection, searchText, null, null, null, skip, limit);
    }
}

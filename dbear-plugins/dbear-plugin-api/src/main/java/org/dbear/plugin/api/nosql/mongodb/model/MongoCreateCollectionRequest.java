package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoCreateCollectionRequest(
    String database,
    String collection,
    Boolean capped,
    Long sizeInBytes,
    Long maxDocuments
) {
    public static MongoCreateCollectionRequest of(String database, String collection) {
        return new MongoCreateCollectionRequest(database, collection, null, null, null);
    }
    
    public static MongoCreateCollectionRequest ofCapped(String database, String collection, long sizeInBytes) {
        return new MongoCreateCollectionRequest(database, collection, true, sizeInBytes, null);
    }
}

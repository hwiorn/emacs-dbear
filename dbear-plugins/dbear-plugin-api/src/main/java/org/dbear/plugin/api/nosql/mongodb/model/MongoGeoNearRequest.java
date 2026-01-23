package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoGeoNearRequest(
    String database,
    String collection,
    String field,
    MongoGeoPoint point,
    Double maxDistanceMeters,
    Double minDistanceMeters,
    int limit
) {
    public static MongoGeoNearRequest of(String database, String collection, String field, MongoGeoPoint point, int limit) {
        return new MongoGeoNearRequest(database, collection, field, point, null, null, limit);
    }
}

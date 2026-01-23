package org.dbear.plugin.api.nosql.mongodb.model;

import java.util.List;

public record MongoGeoWithinRequest(
    String database,
    String collection,
    String field,
    List<MongoGeoPoint> polygon
) {
    public static MongoGeoWithinRequest of(String database, String collection, String field, List<MongoGeoPoint> polygon) {
        return new MongoGeoWithinRequest(database, collection, field, polygon);
    }
}

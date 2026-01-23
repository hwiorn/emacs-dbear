package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoGeoPoint(
    double longitude,
    double latitude
) {
    public static MongoGeoPoint of(double longitude, double latitude) {
        return new MongoGeoPoint(longitude, latitude);
    }
}

package org.dbear.plugin.api.nosql.redis.model;

public record RedisGeoResult(
    String member,
    double distance,
    Double longitude,
    Double latitude,
    String geohash
) {
    public static RedisGeoResult of(String member, double distance) {
        return new RedisGeoResult(member, distance, null, null, null);
    }
    
    public static RedisGeoResult of(String member, double distance, double longitude, double latitude) {
        return new RedisGeoResult(member, distance, longitude, latitude, null);
    }
}

package org.dbear.plugin.api.nosql.redis.model;

public record RedisScoredValue(
    String member,
    double score
) {
    public static RedisScoredValue of(String member, double score) {
        return new RedisScoredValue(member, score);
    }
}

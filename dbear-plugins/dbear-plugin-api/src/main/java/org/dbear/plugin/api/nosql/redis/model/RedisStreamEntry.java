package org.dbear.plugin.api.nosql.redis.model;

import java.util.Map;

public record RedisStreamEntry(
    String stream,
    String id,
    Map<String, String> fields
) {
    public static RedisStreamEntry of(String stream, String id, Map<String, String> fields) {
        return new RedisStreamEntry(stream, id, fields);
    }
}

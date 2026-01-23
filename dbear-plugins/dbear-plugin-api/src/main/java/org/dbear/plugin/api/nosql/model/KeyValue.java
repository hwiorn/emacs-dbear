package org.dbear.plugin.api.nosql.model;

public record KeyValue(
    String key,
    String value,
    String type,
    long ttl
) {
    public static KeyValue of(String key, String value, String type, long ttl) {
        return new KeyValue(key, value, type, ttl);
    }
    
    public static KeyValue of(String key, String value, String type) {
        return new KeyValue(key, value, type, -1);
    }
    
    public static KeyValue of(String key, String value) {
        return new KeyValue(key, value, "string", -1);
    }
}

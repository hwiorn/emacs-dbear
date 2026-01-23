package org.dbear.plugin.api.nosql.model;

public record CollectionInfo(
    String name,
    String type,
    long documentCount,
    long sizeBytes
) {
    public static CollectionInfo of(String name, String type, long documentCount, long sizeBytes) {
        return new CollectionInfo(name, type, documentCount, sizeBytes);
    }
    
    public static CollectionInfo of(String name, String type) {
        return new CollectionInfo(name, type, -1, -1);
    }
}

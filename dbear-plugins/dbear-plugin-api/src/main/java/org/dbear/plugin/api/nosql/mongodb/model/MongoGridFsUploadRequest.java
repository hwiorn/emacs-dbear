package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoGridFsUploadRequest(
    String database,
    String filename,
    byte[] data,
    String metadata
) {
    public static MongoGridFsUploadRequest of(String database, String filename, byte[] data) {
        return new MongoGridFsUploadRequest(database, filename, data, null);
    }
}

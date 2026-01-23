package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoGridFsFileInfo(
    String id,
    String filename,
    long length,
    long chunkSize,
    long uploadDate,
    String metadata
) {
    public static MongoGridFsFileInfo of(String id, String filename, long length, long chunkSize, long uploadDate) {
        return new MongoGridFsFileInfo(id, filename, length, chunkSize, uploadDate, null);
    }
}

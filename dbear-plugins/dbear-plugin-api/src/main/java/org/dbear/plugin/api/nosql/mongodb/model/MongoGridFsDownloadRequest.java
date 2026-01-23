package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoGridFsDownloadRequest(
    String database,
    String fileId
) {
    public static MongoGridFsDownloadRequest of(String database, String fileId) {
        return new MongoGridFsDownloadRequest(database, fileId);
    }
}

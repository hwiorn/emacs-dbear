package org.dbear.plugin.api.nosql.model;

public record DeleteResult(
    long deletedCount
) {
    public static DeleteResult of(long deletedCount) {
        return new DeleteResult(deletedCount);
    }
}

package org.dbear.plugin.api.nosql.model;

public record Document(
    String id,
    String json
) {
    public static Document of(String id, String json) {
        return new Document(id, json);
    }
}

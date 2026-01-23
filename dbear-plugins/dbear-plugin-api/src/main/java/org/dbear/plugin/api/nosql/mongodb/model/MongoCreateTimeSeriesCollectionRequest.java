package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoCreateTimeSeriesCollectionRequest(
    String database,
    String collection,
    String timeField,
    String metaField,
    MongoTimeSeriesGranularity granularity
) {
    public static MongoCreateTimeSeriesCollectionRequest of(String database, String collection, String timeField) {
        return new MongoCreateTimeSeriesCollectionRequest(database, collection, timeField, null, null);
    }
}

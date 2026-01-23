package org.dbear.plugin.api.nosql.mongodb.model;

public record MongoStartTransactionRequest(
    String readConcern,
    String writeConcern,
    Long maxCommitTimeMs
) {
    public static MongoStartTransactionRequest of() {
        return new MongoStartTransactionRequest(null, null, null);
    }
    
    public static MongoStartTransactionRequest of(String readConcern, String writeConcern) {
        return new MongoStartTransactionRequest(readConcern, writeConcern, null);
    }
}

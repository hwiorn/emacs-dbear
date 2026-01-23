package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.nosql.model.*;

import java.util.List;
import java.util.Map;

public interface DocumentProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.DOCUMENT;
    }
    
    List<String> listDatabases(NoSqlConnection conn) throws NoSqlException;
    
    List<CollectionInfo> listCollections(NoSqlConnection conn, String database) throws NoSqlException;
    
    DocumentResult find(NoSqlConnection conn, String database, String collection,
                       String filterJson, String projectionJson,
                       int skip, int limit) throws NoSqlException;
    
    Document findById(NoSqlConnection conn, String database, String collection,
                     String id) throws NoSqlException;
    
    InsertResult insertOne(NoSqlConnection conn, String database, String collection,
                          String documentJson) throws NoSqlException;
    
    InsertResult insertMany(NoSqlConnection conn, String database, String collection,
                           List<String> documentsJson) throws NoSqlException;
    
    UpdateResult updateOne(NoSqlConnection conn, String database, String collection,
                          String filterJson, String updateJson) throws NoSqlException;
    
    UpdateResult updateMany(NoSqlConnection conn, String database, String collection,
                           String filterJson, String updateJson) throws NoSqlException;
    
    DeleteResult deleteOne(NoSqlConnection conn, String database, String collection,
                          String filterJson) throws NoSqlException;
    
    DeleteResult deleteMany(NoSqlConnection conn, String database, String collection,
                           String filterJson) throws NoSqlException;
    
    default DocumentResult aggregateJson(NoSqlConnection conn, String database, String collection,
                                    String pipelineJson) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Aggregation not supported by this driver");
    }
    
    default List<Map<String, Object>> aggregate(NoSqlConnection conn, String database, String collection,
                                               List<Map<String, Object>> pipeline) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Aggregation not supported by this driver");
    }
    
    default String inferSchema(NoSqlConnection conn, String database, String collection,
                              int sampleSize) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Schema inference not supported by this driver");
    }
}

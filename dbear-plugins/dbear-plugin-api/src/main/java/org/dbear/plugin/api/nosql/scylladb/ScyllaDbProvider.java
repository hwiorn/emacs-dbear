package org.dbear.plugin.api.nosql.scylladb;

import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.util.List;
import java.util.Map;

public interface ScyllaDbProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.WIDE_COLUMN;
    }
    
    List<String> listTables(NoSqlConnection conn) throws NoSqlException;
    
    ScyllaTableInfo describeTable(NoSqlConnection conn, String tableName) throws NoSqlException;
    
    void createTable(NoSqlConnection conn, String tableName, 
                     List<ScyllaAttributeDefinition> attributes,
                     List<ScyllaKeySchemaElement> keySchema,
                     Map<String, Object> options) throws NoSqlException;
    
    void deleteTable(NoSqlConnection conn, String tableName) throws NoSqlException;
    
    Map<String, Object> getItem(NoSqlConnection conn, String tableName, 
                                Map<String, Object> key) throws NoSqlException;
    
    void putItem(NoSqlConnection conn, String tableName, 
                 Map<String, Object> item) throws NoSqlException;
    
    void updateItem(NoSqlConnection conn, String tableName, 
                    Map<String, Object> key, 
                    Map<String, Object> updates) throws NoSqlException;
    
    void deleteItem(NoSqlConnection conn, String tableName, 
                    Map<String, Object> key) throws NoSqlException;
    
    ScyllaScanResult scan(NoSqlConnection conn, String tableName, 
                          String filterExpression,
                          Map<String, Object> expressionValues,
                          int limit, String startKey) throws NoSqlException;
    
    ScyllaQueryResult query(NoSqlConnection conn, String tableName,
                            String keyConditionExpression,
                            String filterExpression,
                            Map<String, Object> expressionValues,
                            int limit, String startKey) throws NoSqlException;
    
    void batchWriteItems(NoSqlConnection conn, 
                         Map<String, List<ScyllaBatchWriteRequest>> requestItems) throws NoSqlException;
    
    Map<String, List<Map<String, Object>>> batchGetItems(NoSqlConnection conn,
                         Map<String, ScyllaBatchGetRequest> requestItems) throws NoSqlException;
}

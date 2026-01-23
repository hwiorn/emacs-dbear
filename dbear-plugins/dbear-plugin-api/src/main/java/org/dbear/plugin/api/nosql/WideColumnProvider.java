package org.dbear.plugin.api.nosql;

import java.util.List;
import java.util.Map;

public interface WideColumnProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.WIDE_COLUMN;
    }
    
    List<String> listKeyspaces(NoSqlConnection conn) throws NoSqlException;
    
    List<String> listTables(NoSqlConnection conn, String keyspace) throws NoSqlException;
    
    List<Map<String, Object>> describeTable(NoSqlConnection conn, String keyspace, String table) throws NoSqlException;
    
    List<Map<String, Object>> executeQuery(NoSqlConnection conn, String cql) throws NoSqlException;
    
    void executeStatement(NoSqlConnection conn, String cql) throws NoSqlException;
    
    List<Map<String, Object>> select(NoSqlConnection conn, String keyspace, String table,
                                     List<String> columns, String whereClause, int limit) throws NoSqlException;
    
    void insert(NoSqlConnection conn, String keyspace, String table, Map<String, Object> values) throws NoSqlException;
    
    void update(NoSqlConnection conn, String keyspace, String table, 
                Map<String, Object> values, String whereClause) throws NoSqlException;
    
    void delete(NoSqlConnection conn, String keyspace, String table, String whereClause) throws NoSqlException;
    
    long countRows(NoSqlConnection conn, String keyspace, String table) throws NoSqlException;
    
    void createKeyspace(NoSqlConnection conn, String keyspace, Map<String, Object> options) throws NoSqlException;
    
    void dropKeyspace(NoSqlConnection conn, String keyspace) throws NoSqlException;
    
    void createTable(NoSqlConnection conn, String keyspace, String table, 
                     Map<String, String> columns, List<String> primaryKey) throws NoSqlException;
    
    void dropTable(NoSqlConnection conn, String keyspace, String table) throws NoSqlException;
    
    void truncateTable(NoSqlConnection conn, String keyspace, String table) throws NoSqlException;
}

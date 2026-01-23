package org.dbear.plugin.api.nosql.datastax;

import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;

import java.util.List;
import java.util.Map;

public interface DataStaxProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.DOCUMENT;
    }
    
    List<String> listNamespaces(NoSqlConnection conn) throws NoSqlException;
    
    void createNamespace(NoSqlConnection conn, String namespace) throws NoSqlException;
    
    void deleteNamespace(NoSqlConnection conn, String namespace) throws NoSqlException;
    
    List<DataStaxCollectionInfo> listCollections(NoSqlConnection conn, String namespace) throws NoSqlException;
    
    void createCollection(NoSqlConnection conn, String namespace, String collection) throws NoSqlException;
    
    void deleteCollection(NoSqlConnection conn, String namespace, String collection) throws NoSqlException;
    
    DataStaxDocumentResult searchDocuments(NoSqlConnection conn, String namespace, String collection,
                                           String whereClause, int pageSize, String pageState) throws NoSqlException;
    
    String createDocument(NoSqlConnection conn, String namespace, String collection,
                         String documentJson) throws NoSqlException;
    
    String getDocument(NoSqlConnection conn, String namespace, String collection,
                      String documentId) throws NoSqlException;
    
    void updateDocument(NoSqlConnection conn, String namespace, String collection,
                       String documentId, String documentJson) throws NoSqlException;
    
    void patchDocument(NoSqlConnection conn, String namespace, String collection,
                      String documentId, String patchJson) throws NoSqlException;
    
    void deleteDocument(NoSqlConnection conn, String namespace, String collection,
                       String documentId) throws NoSqlException;
    
    String getDocumentPath(NoSqlConnection conn, String namespace, String collection,
                          String documentId, String path) throws NoSqlException;
    
    void updateDocumentPath(NoSqlConnection conn, String namespace, String collection,
                           String documentId, String path, String valueJson) throws NoSqlException;
    
    void deleteDocumentPath(NoSqlConnection conn, String namespace, String collection,
                           String documentId, String path) throws NoSqlException;
    
    String getJsonSchema(NoSqlConnection conn, String namespace, String collection) throws NoSqlException;
    
    void setJsonSchema(NoSqlConnection conn, String namespace, String collection,
                      String schemaJson) throws NoSqlException;
}

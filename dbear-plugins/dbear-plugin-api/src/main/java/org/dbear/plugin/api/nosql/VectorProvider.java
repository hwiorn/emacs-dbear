package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.nosql.model.*;

import java.util.List;
import java.util.Map;

public interface VectorProvider extends NoSqlDriverProvider {
    
    @Override
    default NoSqlCategory getCategory() {
        return NoSqlCategory.VECTOR;
    }
    
    enum MetricType {
        L2,
        COSINE,
        INNER_PRODUCT,
        HAMMING,
        JACCARD
    }
    
    enum IndexType {
        FLAT,
        IVF_FLAT,
        IVF_SQ8,
        IVF_PQ,
        HNSW,
        ANNOY,
        DISKANN
    }
    
    List<VectorCollectionInfo> listCollections(NoSqlConnection conn) throws NoSqlException;
    
    void createCollection(NoSqlConnection conn, String name, int dimension, MetricType metricType) throws NoSqlException;
    
    void dropCollection(NoSqlConnection conn, String name) throws NoSqlException;
    
    VectorCollectionInfo getCollectionInfo(NoSqlConnection conn, String name) throws NoSqlException;
    
    void insert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata) throws NoSqlException;
    
    void insertBatch(NoSqlConnection conn, String collection, List<String> ids, List<float[]> vectors, List<Map<String, Object>> metadata) throws NoSqlException;
    
    void upsert(NoSqlConnection conn, String collection, String id, float[] vector, Map<String, Object> metadata) throws NoSqlException;
    
    VectorSearchResult search(NoSqlConnection conn, String collection, float[] queryVector, int topK) throws NoSqlException;
    
    VectorSearchResult search(NoSqlConnection conn, String collection, float[] queryVector, int topK, String filterJson) throws NoSqlException;
    
    void delete(NoSqlConnection conn, String collection, String id) throws NoSqlException;
    
    void delete(NoSqlConnection conn, String collection, List<String> ids) throws NoSqlException;
    
    default void createIndex(NoSqlConnection conn, String collection, IndexType indexType, Map<String, Object> params) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Index creation not supported by this driver");
    }
    
    default void dropIndex(NoSqlConnection conn, String collection) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Index deletion not supported by this driver");
    }
    
    default VectorSearchResult hybridSearch(NoSqlConnection conn, String collection, float[] queryVector, String textQuery, int topK) throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Hybrid search not supported by this driver");
    }
}

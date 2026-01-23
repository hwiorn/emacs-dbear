package org.dbear.plugin.api.nosql.mongodb;

import org.dbear.plugin.api.nosql.DocumentProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.DocumentResult;
import org.dbear.plugin.api.nosql.mongodb.model.*;

import java.util.List;
import java.util.Map;

/**
 * Extended interface for MongoDB-specific features beyond generic DocumentProvider.
 * 
 * This interface exposes MongoDB's native capabilities:
 * - Change Streams (real-time data changes)
 * - GridFS (large file storage)
 * - Multi-document Transactions
 * - Text Search with scoring
 * - Geospatial queries
 * - Index management
 * - Capped Collections
 * - Time Series Collections
 */
public interface MongoDbExtendedProvider extends DocumentProvider {
    
    // ========================================================================
    // Change Streams (Real-time Data Changes)
    // ========================================================================
    
    /**
     * Watch for changes in a collection, database, or entire cluster.
     * 
     * @param conn MongoDB connection
     * @param request Change stream configuration
     * @return Stream of change events
     * @throws NoSqlException if watch fails
     */
    default MongoChangeStreamResult watchChanges(NoSqlConnection conn, MongoChangeStreamRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Change streams not supported by this driver");
    }
    
    /**
     * Resume a change stream from a previous resume token.
     * 
     * @param conn MongoDB connection
     * @param request Change stream configuration with resume token
     * @return Stream of change events
     * @throws NoSqlException if resume fails
     */
    default MongoChangeStreamResult resumeChangeStream(NoSqlConnection conn, MongoChangeStreamRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Change stream resume not supported by this driver");
    }
    
    // ========================================================================
    // GridFS (Large File Storage)
    // ========================================================================
    
    /**
     * Upload a file to GridFS.
     * 
     * @param conn MongoDB connection
     * @param request Upload request with file data and metadata
     * @return File ID
     * @throws NoSqlException if upload fails
     */
    default String gridFsUpload(NoSqlConnection conn, MongoGridFsUploadRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "GridFS not supported by this driver");
    }
    
    /**
     * Download a file from GridFS.
     * 
     * @param conn MongoDB connection
     * @param request Download request with file ID
     * @return File data
     * @throws NoSqlException if download fails
     */
    default byte[] gridFsDownload(NoSqlConnection conn, MongoGridFsDownloadRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "GridFS not supported by this driver");
    }
    
    /**
     * List files in GridFS.
     * 
     * @param conn MongoDB connection
     * @param request List request with filter and pagination
     * @return List of file metadata
     * @throws NoSqlException if list fails
     */
    default List<MongoGridFsFileInfo> gridFsList(NoSqlConnection conn, MongoGridFsListRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "GridFS not supported by this driver");
    }
    
    /**
     * Delete a file from GridFS.
     * 
     * @param conn MongoDB connection
     * @param database Database name
     * @param fileId File ID to delete
     * @throws NoSqlException if delete fails
     */
    default void gridFsDelete(NoSqlConnection conn, String database, String fileId) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "GridFS not supported by this driver");
    }
    
    // ========================================================================
    // Multi-document Transactions
    // ========================================================================
    
    /**
     * Start a multi-document transaction.
     * 
     * @param conn MongoDB connection
     * @param request Transaction configuration
     * @return Session ID for the transaction
     * @throws NoSqlException if transaction start fails
     */
    default String startTransaction(NoSqlConnection conn, MongoStartTransactionRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    /**
     * Commit a transaction.
     * 
     * @param conn MongoDB connection
     * @param sessionId Session ID from startTransaction
     * @throws NoSqlException if commit fails
     */
    default void commitTransaction(NoSqlConnection conn, String sessionId) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    /**
     * Abort a transaction.
     * 
     * @param conn MongoDB connection
     * @param sessionId Session ID from startTransaction
     * @throws NoSqlException if abort fails
     */
    default void abortTransaction(NoSqlConnection conn, String sessionId) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Transactions not supported by this driver");
    }
    
    // ========================================================================
    // Text Search
    // ========================================================================
    
    /**
     * Perform full-text search with relevance scoring.
     * 
     * @param conn MongoDB connection
     * @param request Text search configuration
     * @return Search results with scores
     * @throws NoSqlException if search fails
     */
    default DocumentResult textSearch(NoSqlConnection conn, MongoTextSearchRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Text search not supported by this driver");
    }
    
    // ========================================================================
    // Geospatial Queries
    // ========================================================================
    
    /**
     * Find documents near a geographic point.
     * 
     * @param conn MongoDB connection
     * @param request Geo near query configuration
     * @return Documents sorted by distance
     * @throws NoSqlException if query fails
     */
    default DocumentResult geoNear(NoSqlConnection conn, MongoGeoNearRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Geospatial queries not supported by this driver");
    }
    
    /**
     * Find documents within a geographic area.
     * 
     * @param conn MongoDB connection
     * @param request Geo within query configuration
     * @return Documents within the area
     * @throws NoSqlException if query fails
     */
    default DocumentResult geoWithin(NoSqlConnection conn, MongoGeoWithinRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Geospatial queries not supported by this driver");
    }
    
    // ========================================================================
    // Index Management
    // ========================================================================
    
    /**
     * Create an index on a collection.
     * 
     * @param conn MongoDB connection
     * @param request Index creation configuration
     * @throws NoSqlException if index creation fails
     */
    default void createIndex(NoSqlConnection conn, MongoCreateIndexRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Index management not supported by this driver");
    }
    
    /**
     * List all indexes on a collection.
     * 
     * @param conn MongoDB connection
     * @param database Database name
     * @param collection Collection name
     * @return List of index metadata
     * @throws NoSqlException if list fails
     */
    default List<MongoIndexInfo> listIndexes(NoSqlConnection conn, String database, String collection) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Index management not supported by this driver");
    }
    
    /**
     * Drop an index from a collection.
     * 
     * @param conn MongoDB connection
     * @param database Database name
     * @param collection Collection name
     * @param indexName Index name to drop
     * @throws NoSqlException if drop fails
     */
    default void dropIndex(NoSqlConnection conn, String database, String collection, String indexName) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Index management not supported by this driver");
    }
    
    // ========================================================================
    // Collection Management
    // ========================================================================
    
    /**
     * Create a collection with options (capped, validator, etc.).
     * 
     * @param conn MongoDB connection
     * @param request Collection creation configuration
     * @throws NoSqlException if creation fails
     */
    default void createCollection(NoSqlConnection conn, MongoCreateCollectionRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Collection management not supported by this driver");
    }
    
    /**
     * Create a time series collection.
     * 
     * @param conn MongoDB connection
     * @param request Time series collection configuration
     * @throws NoSqlException if creation fails
     */
    default void createTimeSeriesCollection(NoSqlConnection conn, MongoCreateTimeSeriesCollectionRequest request) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Time series collections not supported by this driver");
    }
    
    /**
     * Drop a collection.
     * 
     * @param conn MongoDB connection
     * @param database Database name
     * @param collection Collection name
     * @throws NoSqlException if drop fails
     */
    default void dropCollection(NoSqlConnection conn, String database, String collection) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Collection management not supported by this driver");
    }
    
    // ========================================================================
    // Database Statistics
    // ========================================================================
    
    /**
     * Get collection statistics (size, count, indexes, etc.).
     * 
     * @param conn MongoDB connection
     * @param database Database name
     * @param collection Collection name
     * @return Collection statistics
     * @throws NoSqlException if stats retrieval fails
     */
    default Map<String, Object> getCollectionStats(NoSqlConnection conn, String database, String collection) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Collection stats not supported by this driver");
    }
    
    /**
     * Get database statistics (size, collections, indexes, etc.).
     * 
     * @param conn MongoDB connection
     * @param database Database name
     * @return Database statistics
     * @throws NoSqlException if stats retrieval fails
     */
    default Map<String, Object> getDatabaseStats(NoSqlConnection conn, String database) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Database stats not supported by this driver");
    }
    
    /**
     * Infer detailed schema from a collection by sampling documents.
     * Returns field names, types, frequency, and nested structure.
     * 
     * @param conn MongoDB connection
     * @param database Database name
     * @param collection Collection name
     * @param sampleSize Number of documents to sample (default 100)
     * @return Schema information with field paths and types
     * @throws NoSqlException if schema inference fails
     */
    default MongoSchemaInfo inferDetailedSchema(NoSqlConnection conn, String database, String collection, int sampleSize) 
            throws NoSqlException {
        throw new NoSqlException("UNSUPPORTED", "Schema inference not supported by this driver");
    }
    
    record MongoSchemaInfo(
        List<MongoFieldInfo> fields,
        long documentCount,
        long sampleSize
    ) {}
    
    record MongoFieldInfo(
        String path,
        String type,
        double frequency,
        List<MongoFieldInfo> nestedFields
    ) {}
}

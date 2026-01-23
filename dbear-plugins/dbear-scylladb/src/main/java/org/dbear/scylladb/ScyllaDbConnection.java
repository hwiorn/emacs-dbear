package org.dbear.scylladb;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

import java.net.URI;

public class ScyllaDbConnection implements NoSqlConnection {
    
    private final DynamoDbClient client;
    private final String connectionId;
    private final String endpoint;
    private boolean closed = false;
    
    public ScyllaDbConnection(String endpoint, String accessKey, String secretKey) {
        this.endpoint = endpoint;
        this.connectionId = "scylladb-" + System.currentTimeMillis();
        
        AwsBasicCredentials credentials = AwsBasicCredentials.create(
            accessKey != null ? accessKey : "none",
            secretKey != null ? secretKey : "none"
        );
        
        this.client = DynamoDbClient.builder()
            .endpointOverride(URI.create(endpoint))
            .region(Region.US_EAST_1)
            .credentialsProvider(StaticCredentialsProvider.create(credentials))
            .build();
    }
    
    public DynamoDbClient getClient() {
        return client;
    }
    
    public String getEndpoint() {
        return endpoint;
    }
    
    @Override
    public String getConnectionId() {
        return connectionId;
    }
    
    @Override
    public String getDriverId() {
        return "scylladb";
    }
    
    @Override
    public boolean isConnected() {
        return !closed && client != null;
    }
    
    @Override
    public void ping() throws NoSqlException {
        try {
            client.listTables();
        } catch (Exception e) {
            throw new NoSqlException("CONNECTION_ERROR", "Failed to ping ScyllaDB: " + e.getMessage());
        }
    }
    
    @Override
    public void close() {
        if (!closed && client != null) {
            client.close();
            closed = true;
        }
    }
}

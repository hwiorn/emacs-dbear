package org.dbear.datastax;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.MediaType;
import okhttp3.RequestBody;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

public class DataStaxConnection implements NoSqlConnection {
    
    private static final MediaType JSON = MediaType.parse("application/json");
    
    private final OkHttpClient client;
    private final ObjectMapper mapper;
    private final String baseUrl;
    private final String token;
    private final String connectionId;
    private boolean closed = false;
    
    public DataStaxConnection(String baseUrl, String token) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.token = token;
        this.connectionId = "datastax-" + System.currentTimeMillis();
        this.mapper = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.USE_BIG_INTEGER_FOR_INTS);
        this.client = new OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build();
    }
    
    public String getBaseUrl() {
        return baseUrl;
    }
    
    public JsonNode get(String path) throws NoSqlException {
        String url = baseUrl + path;
        Request request = new Request.Builder()
            .url(url)
            .header("X-Cassandra-Token", token)
            .header("Content-Type", "application/json")
            .get()
            .build();
        
        return execute(request);
    }
    
    public JsonNode post(String path, Object body) throws NoSqlException {
        String url = baseUrl + path;
        try {
            String json = body != null ? mapper.writeValueAsString(body) : "{}";
            Request request = new Request.Builder()
                .url(url)
                .header("X-Cassandra-Token", token)
                .header("Content-Type", "application/json")
                .post(RequestBody.create(json, JSON))
                .build();
            
            return execute(request);
        } catch (IOException e) {
            throw new NoSqlException("SERIALIZATION_ERROR", "Failed to serialize request: " + e.getMessage());
        }
    }
    
    public JsonNode put(String path, Object body) throws NoSqlException {
        String url = baseUrl + path;
        try {
            String json = body != null ? mapper.writeValueAsString(body) : "{}";
            Request request = new Request.Builder()
                .url(url)
                .header("X-Cassandra-Token", token)
                .header("Content-Type", "application/json")
                .put(RequestBody.create(json, JSON))
                .build();
            
            return execute(request);
        } catch (IOException e) {
            throw new NoSqlException("SERIALIZATION_ERROR", "Failed to serialize request: " + e.getMessage());
        }
    }
    
    public JsonNode patch(String path, Object body) throws NoSqlException {
        String url = baseUrl + path;
        try {
            String json = body != null ? mapper.writeValueAsString(body) : "{}";
            Request request = new Request.Builder()
                .url(url)
                .header("X-Cassandra-Token", token)
                .header("Content-Type", "application/json")
                .patch(RequestBody.create(json, JSON))
                .build();
            
            return execute(request);
        } catch (IOException e) {
            throw new NoSqlException("SERIALIZATION_ERROR", "Failed to serialize request: " + e.getMessage());
        }
    }
    
    public JsonNode delete(String path) throws NoSqlException {
        String url = baseUrl + path;
        Request request = new Request.Builder()
            .url(url)
            .header("X-Cassandra-Token", token)
            .delete()
            .build();
        
        return execute(request);
    }
    
    private JsonNode execute(Request request) throws NoSqlException {
        try (Response response = client.newCall(request).execute()) {
            String responseBody = response.body() != null ? response.body().string() : "";
            
            if (!response.isSuccessful()) {
                String error = "HTTP " + response.code();
                if (!responseBody.isEmpty()) {
                    try {
                        JsonNode errorNode = mapper.readTree(responseBody);
                        if (errorNode.has("description")) {
                            error = errorNode.get("description").asText();
                        } else if (errorNode.has("message")) {
                            error = errorNode.get("message").asText();
                        }
                    } catch (Exception ignored) {
                        error = responseBody;
                    }
                }
                throw new NoSqlException("API_ERROR", error);
            }
            
            if (responseBody.isEmpty()) {
                return mapper.createObjectNode();
            }
            
            return mapper.readTree(responseBody);
        } catch (IOException e) {
            throw new NoSqlException("CONNECTION_ERROR", "Failed to connect to DataStax API: " + e.getMessage());
        }
    }
    
    public ObjectMapper getMapper() {
        return mapper;
    }
    
    @Override
    public String getConnectionId() {
        return connectionId;
    }
    
    @Override
    public String getDriverId() {
        return "datastax";
    }
    
    @Override
    public boolean isConnected() {
        return !closed;
    }
    
    @Override
    public void ping() throws NoSqlException {
        get("/v2/schemas/namespaces");
    }
    
    @Override
    public void close() {
        closed = true;
    }
}

package org.dbear.turso;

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

public class TursoConnection implements NoSqlConnection {
    
    private static final String TURSO_API_BASE = "https://api.turso.tech/v1";
    private static final MediaType JSON = MediaType.parse("application/json");
    
    private final OkHttpClient client;
    private final ObjectMapper mapper;
    private final String apiToken;
    private final String organization;
    private final String connectionId;
    private boolean closed = false;
    
    public TursoConnection(String apiToken, String organization) {
        this.apiToken = apiToken;
        this.organization = organization;
        this.connectionId = "turso-" + organization + "-" + System.currentTimeMillis();
        this.mapper = new ObjectMapper();
        this.client = new OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build();
    }
    
    @Override
    public String getConnectionId() {
        return connectionId;
    }
    
    @Override
    public String getDriverId() {
        return "turso";
    }
    
    @Override
    public boolean isConnected() {
        return !closed;
    }
    
    public String getOrganization() {
        return organization;
    }
    
    public JsonNode get(String path) throws NoSqlException {
        String url = TURSO_API_BASE + path;
        Request request = new Request.Builder()
            .url(url)
            .header("Authorization", "Bearer " + apiToken)
            .get()
            .build();
        
        return execute(request);
    }
    
    public JsonNode post(String path, Object body) throws NoSqlException {
        String url = TURSO_API_BASE + path;
        try {
            String json = body != null ? mapper.writeValueAsString(body) : "{}";
            Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + apiToken)
                .post(RequestBody.create(json, JSON))
                .build();
            
            return execute(request);
        } catch (IOException e) {
            throw new NoSqlException("SERIALIZATION_ERROR", "Failed to serialize request: " + e.getMessage());
        }
    }
    
    public JsonNode delete(String path) throws NoSqlException {
        String url = TURSO_API_BASE + path;
        Request request = new Request.Builder()
            .url(url)
            .header("Authorization", "Bearer " + apiToken)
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
                        if (errorNode.has("error")) {
                            error = errorNode.get("error").asText();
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
            throw new NoSqlException("CONNECTION_ERROR", "Failed to connect to Turso API: " + e.getMessage());
        }
    }
    
    @Override
    public void ping() throws NoSqlException {
        get("/organizations/" + organization);
    }
    
    @Override
    public void close() {
        closed = true;
    }
    
    public boolean isClosed() {
        return closed;
    }
}

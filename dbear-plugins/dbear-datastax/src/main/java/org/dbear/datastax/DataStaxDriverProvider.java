package org.dbear.datastax;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.datastax.*;
import org.pf4j.Extension;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.*;
import java.util.stream.Collectors;

@Extension
public class DataStaxDriverProvider implements DataStaxProvider {
    
    @Override
    public String getDriverId() {
        return "datastax";
    }
    
    @Override
    public String getDriverName() {
        return "DataStax Astra";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("com.datastax.astra", "astra-sdk", "1.2.9"),
            new MavenArtifact("com.squareup.okhttp3", "okhttp", "4.12.0"),
            new MavenArtifact("com.fasterxml.jackson.core", "jackson-databind", "2.17.0")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 443;
    }
    
    @Override
    public String getUrlTemplate() {
        return "https://{database}-{region}.apps.astra.datastax.com";
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password,
                                   Map<String, String> properties) throws NoSqlException {
        String token = password;
        if (token == null || token.isEmpty()) {
            token = properties.get("token");
        }
        if (token == null || token.isEmpty()) {
            throw new NoSqlException("INVALID_CONFIG", "Application token is required");
        }
        
        DataStaxConnection conn = new DataStaxConnection(url, token);
        conn.ping();
        return conn;
    }
    
    private DataStaxConnection getConnection(NoSqlConnection conn) throws NoSqlException {
        if (!(conn instanceof DataStaxConnection)) {
            throw new NoSqlException("INVALID_CONNECTION", "Expected DataStaxConnection");
        }
        return (DataStaxConnection) conn;
    }
    
    @Override
    public List<String> listNamespaces(NoSqlConnection conn) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        JsonNode response = dc.get("/v2/schemas/namespaces");
        
        List<String> namespaces = new ArrayList<>();
        JsonNode data = response.get("data");
        if (data != null && data.isArray()) {
            for (JsonNode ns : data) {
                namespaces.add(ns.get("name").asText());
            }
        }
        return namespaces;
    }
    
    @Override
    public void createNamespace(NoSqlConnection conn, String namespace) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        Map<String, Object> body = new HashMap<>();
        body.put("name", namespace);
        dc.post("/v2/schemas/namespaces", body);
    }
    
    @Override
    public void deleteNamespace(NoSqlConnection conn, String namespace) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        dc.delete("/v2/schemas/namespaces/" + encodePathSegment(namespace, "namespace"));
    }
    
    @Override
    public List<DataStaxCollectionInfo> listCollections(NoSqlConnection conn, String namespace) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        JsonNode response = dc.get("/v2/namespaces/" + encodePathSegment(namespace, "namespace") + "/collections");
        
        List<DataStaxCollectionInfo> collections = new ArrayList<>();
        JsonNode data = response.get("data");
        if (data != null && data.isArray()) {
            for (JsonNode col : data) {
                collections.add(new DataStaxCollectionInfo(
                    col.get("name").asText(),
                    col.has("upgradeAvailable") && col.get("upgradeAvailable").asBoolean(),
                    col.has("upgradeType") ? col.get("upgradeType").asText() : null
                ));
            }
        }
        return collections;
    }
    
    @Override
    public void createCollection(NoSqlConnection conn, String namespace, String collection) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        Map<String, Object> body = new HashMap<>();
        body.put("name", collection);
        dc.post("/v2/namespaces/" + encodePathSegment(namespace, "namespace") + "/collections", body);
    }
    
    @Override
    public void deleteCollection(NoSqlConnection conn, String namespace, String collection) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        dc.delete(collectionPath(namespace, collection));
    }
    
    @Override
    public DataStaxDocumentResult searchDocuments(NoSqlConnection conn, String namespace, String collection,
                                                  String whereClause, int pageSize, String pageState) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        
        StringBuilder path = new StringBuilder();
        path.append(collectionPath(namespace, collection));
        
        List<String> params = new ArrayList<>();
        if (whereClause != null && !whereClause.isEmpty()) {
            params.add("where=" + java.net.URLEncoder.encode(whereClause, java.nio.charset.StandardCharsets.UTF_8));
        }
        if (pageSize > 0) {
            params.add("page-size=" + pageSize);
        }
        if (pageState != null && !pageState.isEmpty()) {
            params.add("page-state=" + java.net.URLEncoder.encode(pageState, java.nio.charset.StandardCharsets.UTF_8));
        }
        
        if (!params.isEmpty()) {
            path.append("?").append(String.join("&", params));
        }
        
        JsonNode response = dc.get(path.toString());
        
        List<Map<String, Object>> documents = new ArrayList<>();
        JsonNode data = response.get("data");
        if (data != null && data.isObject()) {
            var fields = data.fields();
            while (fields.hasNext()) {
                var entry = fields.next();
                Map<String, Object> doc = new HashMap<>();
                doc.put("_id", entry.getKey());
                doc.put("_document", jsonNodeToMap(entry.getValue()));
                documents.add(doc);
            }
        }
        
        String nextPageState = null;
        if (response.hasNonNull("pageState")) {
            String ps = response.get("pageState").asText();
            if (ps != null && !ps.isEmpty()) {
                nextPageState = ps;
            }
        }
        
        return new DataStaxDocumentResult(documents, nextPageState);
    }
    
    @Override
    public String createDocument(NoSqlConnection conn, String namespace, String collection,
                                String documentJson) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        String urlPath = collectionPath(namespace, collection);
        
        try {
            JsonNode document = dc.getMapper().readTree(documentJson);
            if (document == null || !document.isObject()) {
                throw new NoSqlException("INVALID_DOCUMENT", "Document JSON must be a JSON object");
            }
            JsonNode response = dc.post(urlPath, document);
            
            if (response.has("documentId")) {
                return response.get("documentId").asText();
            }
            return null;
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("CREATE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public String getDocument(NoSqlConnection conn, String namespace, String collection,
                             String documentId) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        JsonNode response = dc.get(documentPath(namespace, collection, documentId));
        
        JsonNode data = response.get("data");
        if (data != null) {
            try {
                return dc.getMapper().writeValueAsString(data);
            } catch (Exception e) {
                throw new NoSqlException("SERIALIZATION_ERROR", e.getMessage());
            }
        }
        return null;
    }
    
    @Override
    public void updateDocument(NoSqlConnection conn, String namespace, String collection,
                              String documentId, String documentJson) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        String urlPath = documentPath(namespace, collection, documentId);
        
        try {
            JsonNode document = dc.getMapper().readTree(documentJson);
            if (document == null || !document.isObject()) {
                throw new NoSqlException("INVALID_DOCUMENT", "Document JSON must be a JSON object");
            }
            dc.put(urlPath, document);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void patchDocument(NoSqlConnection conn, String namespace, String collection,
                             String documentId, String patchJson) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        String urlPath = documentPath(namespace, collection, documentId);
        
        try {
            JsonNode patch = dc.getMapper().readTree(patchJson);
            if (patch == null || !patch.isObject()) {
                throw new NoSqlException("INVALID_DOCUMENT", "Patch JSON must be a JSON object");
            }
            dc.patch(urlPath, patch);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("PATCH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void deleteDocument(NoSqlConnection conn, String namespace, String collection,
                              String documentId) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        dc.delete(documentPath(namespace, collection, documentId));
    }
    
    @Override
    public String getDocumentPath(NoSqlConnection conn, String namespace, String collection,
                                 String documentId, String path) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        JsonNode response = dc.get(documentPath(namespace, collection, documentId) + "/" + encodeDocumentSubPath(path));
        
        JsonNode data = response.get("data");
        if (data != null) {
            try {
                return dc.getMapper().writeValueAsString(data);
            } catch (Exception e) {
                throw new NoSqlException("SERIALIZATION_ERROR", e.getMessage());
            }
        }
        return null;
    }
    
    @Override
    public void updateDocumentPath(NoSqlConnection conn, String namespace, String collection,
                                  String documentId, String path, String valueJson) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        String urlPath = documentPath(namespace, collection, documentId) + "/" + encodeDocumentSubPath(path);
        
        try {
            JsonNode value = dc.getMapper().readTree(valueJson);
            dc.put(urlPath, value);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("UPDATE_PATH_FAILED", e.getMessage());
        }
    }
    
    @Override
    public void deleteDocumentPath(NoSqlConnection conn, String namespace, String collection,
                                  String documentId, String path) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        dc.delete(documentPath(namespace, collection, documentId) + "/" + encodeDocumentSubPath(path));
    }
    
    @Override
    public String getJsonSchema(NoSqlConnection conn, String namespace, String collection) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        JsonNode response = dc.get(collectionPath(namespace, collection) + "/json-schema");
        
        JsonNode schema = response.get("schema");
        if (schema != null) {
            try {
                return dc.getMapper().writeValueAsString(schema);
            } catch (Exception e) {
                throw new NoSqlException("SERIALIZATION_ERROR", e.getMessage());
            }
        }
        return null;
    }
    
    @Override
    public void setJsonSchema(NoSqlConnection conn, String namespace, String collection,
                             String schemaJson) throws NoSqlException {
        DataStaxConnection dc = getConnection(conn);
        String urlPath = collectionPath(namespace, collection) + "/json-schema";
        
        try {
            JsonNode schema = dc.getMapper().readTree(schemaJson);
            if (schema == null || !schema.isObject()) {
                throw new NoSqlException("INVALID_SCHEMA", "JSON schema must be a JSON object");
            }
            Map<String, Object> body = new HashMap<>();
            body.put("schema", schema);
            dc.put(urlPath, body);
        } catch (NoSqlException e) {
            throw e;
        } catch (Exception e) {
            throw new NoSqlException("SET_SCHEMA_FAILED", e.getMessage());
        }
    }

    static String encodePathSegment(String segment, String label) throws NoSqlException {
        if (segment == null || segment.isEmpty()) {
            throw new NoSqlException("INVALID_ARGUMENT", label + " must not be empty");
        }
        if (".".equals(segment)) {
            return "%2E";
        }
        if ("..".equals(segment)) {
            return "%2E%2E";
        }
        return java.net.URLEncoder.encode(segment, java.nio.charset.StandardCharsets.UTF_8)
            .replace("+", "%20");
    }

    static String encodeDocumentSubPath(String path) throws NoSqlException {
        if (path == null || path.isEmpty()) {
            throw new NoSqlException("INVALID_ARGUMENT", "path must not be empty");
        }
        String trimmed = path.startsWith("/") ? path.substring(1) : path;
        if (trimmed.isEmpty()) {
            throw new NoSqlException("INVALID_ARGUMENT", "path must not be empty");
        }
        String[] parts = trimmed.split("/", -1);
        StringBuilder encoded = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                encoded.append('/');
            }
            encoded.append(encodePathSegment(parts[i], "path segment"));
        }
        return encoded.toString();
    }

    static String collectionPath(String namespace, String collection) throws NoSqlException {
        return "/v2/namespaces/" + encodePathSegment(namespace, "namespace")
            + "/collections/" + encodePathSegment(collection, "collection");
    }

    static String documentPath(String namespace, String collection, String documentId) throws NoSqlException {
        return collectionPath(namespace, collection) + "/" + encodePathSegment(documentId, "documentId");
    }
    
    @SuppressWarnings("unchecked")
    private Map<String, Object> jsonNodeToMap(JsonNode node) {
        try {
            DataStaxConnection dc = new DataStaxConnection("", "");
            return dc.getMapper().convertValue(node, Map.class);
        } catch (Exception e) {
            return new HashMap<>();
        }
    }
}

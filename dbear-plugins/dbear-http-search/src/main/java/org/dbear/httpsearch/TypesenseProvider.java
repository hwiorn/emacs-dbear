package org.dbear.httpsearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.CollectionInfo;
import org.dbear.plugin.api.nosql.model.DocumentResult;
import org.pf4j.Extension;

import java.net.http.HttpRequest;
import java.util.ArrayList;
import java.util.List;

import static org.dbear.httpsearch.SearchDocuments.*;

@Extension
public final class TypesenseProvider extends SearchProvider {
    @Override public String getDriverId() { return "typesense"; }
    @Override public String getDriverName() { return "Typesense"; }
    @Override public int getDefaultPort() { return 8108; }

    @Override String documentId(String id) throws NoSqlException {
        return switch (segment(id)) {
            case "search", "import", "export" -> throw invalid("Reserved Typesense document route");
            default -> id;
        };
    }

    @Override void authenticate(HttpRequest.Builder request, String key) {
        request.header("X-TYPESENSE-API-KEY", key);
    }

    @Override boolean missing(JsonNode error) {
        return error.path("message").asText().startsWith("Could not find a document with id");
    }

    @Override List<CollectionInfo> catalog(SearchConnection conn, boolean ping) throws NoSqlException {
        var response = conn.get(ping ? "/collections?per_page=1" : "/collections");
        if (!response.isArray()) throw malformed();
        var collections = new ArrayList<CollectionInfo>();
        for (var row : response) {
            String name = row.path("name").textValue();
            if (name == null || name.isBlank()) throw malformed();
            collections.add(CollectionInfo.of(name, "collection", count(row.path("num_documents")), -1));
        }
        return collections;
    }

    @Override String path(String collection) throws NoSqlException {
        return "/collections/" + segment(collection) + "/documents";
    }

    @Override DocumentResult browse(SearchConnection conn, String path, int skip, int size) throws NoSqlException {
        var response = conn.get(path + "/search?q=*&offset=" + skip + "&limit=" + size);
        return page(response.path("hits"), count(response.path("found")), skip, size, true);
    }

    @Override void create(SearchConnection conn, String path, ObjectNode doc) throws NoSqlException {
        String id = doc.get("id").asText();
        doc.put("id", id);
        document(conn.send("POST", path + "?action=create", doc, false), id);
    }

    @Override void edit(SearchConnection conn, String path, JsonNode id, ObjectNode patch) throws NoSqlException {
        document(conn.send("PATCH", path + "/" + id.asText(), patch, false), id.asText());
    }

    @Override long remove(SearchConnection conn, String path, String id) throws NoSqlException {
        var row = conn.send("DELETE", path + "/" + id, null, true);
        if (row == null) return 0;
        document(row, id);
        return 1;
    }
}

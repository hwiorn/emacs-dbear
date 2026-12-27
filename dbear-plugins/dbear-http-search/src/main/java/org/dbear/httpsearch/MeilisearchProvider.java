package org.dbear.httpsearch;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.CollectionInfo;
import org.dbear.plugin.api.nosql.model.DocumentResult;
import org.pf4j.Extension;

import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.dbear.httpsearch.SearchDocuments.*;

@Extension
public final class MeilisearchProvider extends SearchProvider {
    @Override public String getDriverId() { return "meilisearch"; }
    @Override public String getDriverName() { return "Meilisearch"; }
    @Override public int getDefaultPort() { return 7700; }

    @Override void authenticate(HttpRequest.Builder request, String key) {
        request.header("Authorization", "Bearer " + key);
    }

    @Override boolean missing(JsonNode error) {
        return "document_not_found".equals(error.path("code").textValue());
    }

    @Override List<CollectionInfo> catalog(SearchConnection conn, boolean ping) throws NoSqlException {
        var indexes = new ArrayList<CollectionInfo>();
        int limit = ping ? 1 : 100;
        while (true) {
            var response = conn.get("/indexes?offset=" + indexes.size() + "&limit=" + limit);
            var rows = response.path("results");
            long total = count(response.path("total"));
            if (!rows.isArray() || rows.size() > limit) throw malformed();
            for (var row : rows) {
                String name = row.path("uid").textValue();
                if (name == null || name.isBlank()) throw malformed();
                indexes.add(CollectionInfo.of(name, "index"));
            }
            if (ping || indexes.size() >= total) return indexes;
            if (rows.isEmpty()) throw malformed();
            if (indexes.size() >= 10_000) throw new NoSqlException("LIMIT_EXCEEDED", "Too many search indexes");
        }
    }

    @Override String path(String collection) throws NoSqlException {
        return "/indexes/" + segment(collection) + "/documents";
    }

    @Override DocumentResult browse(SearchConnection conn, String path, int skip, int size) throws NoSqlException {
        var response = conn.get(path + "?offset=" + skip + "&limit=" + size);
        return page(response.path("results"), count(response.path("total")), skip, size, false);
    }

    @Override void create(SearchConnection conn, String path, ObjectNode doc) throws NoSqlException {
        // Meilisearch POST replaces existing documents. Serialize inserts on this
        // connection; independent writers can still race the GET and POST.
        synchronized (conn) {
            String id = doc.get("id").asText();
            var existing = conn.send("GET", path + "/" + id, null,
                error -> missing(error) || "index_not_found".equals(error.path("code").textValue()));
            if (existing != null) {
                document(existing, id);
                throw new NoSqlException("CONFLICT", "A document with this ID already exists");
            }
            var task = conn.send("POST", path + "?primaryKey=id", JSON.createArrayNode().add(doc), false);
            if (await(conn, task, "indexedDocuments") != 1) throw malformed();
        }
    }

    @Override void edit(SearchConnection conn, String path, JsonNode id, ObjectNode patch) throws NoSqlException {
        var doc = JSON.createObjectNode();
        doc.set("id", id);
        doc.setAll(patch);
        var task = conn.send("PUT", path, JSON.createArrayNode().add(doc), false);
        if (await(conn, task, "indexedDocuments") != 1) throw malformed();
    }

    @Override long remove(SearchConnection conn, String path, String id) throws NoSqlException {
        var task = conn.send("DELETE", path + "/" + id, null, false);
        long deleted = await(conn, task, "deletedDocuments");
        if (deleted > 1) throw malformed();
        return deleted;
    }

    private static long await(SearchConnection conn, JsonNode task, String countField) throws NoSqlException {
        if (!"enqueued".equals(task.path("status").textValue())) throw malformed();
        long uid = count(task.path("taskUid"));
        long start = System.nanoTime();
        while (System.nanoTime() - start < Duration.ofSeconds(20).toNanos()) {
            var progress = conn.get("/tasks/" + uid);
            if (count(progress.path("uid")) != uid) throw malformed();
            switch (progress.path("status").asText()) {
                case "succeeded" -> { return count(progress.path("details").path(countField)); }
                case "failed", "canceled" -> throw new NoSqlException("TASK_FAILED", "Meilisearch task " + uid + " failed or canceled");
                case "enqueued", "processing" -> {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new NoSqlException("INTERRUPTED", "Meilisearch task wait interrupted");
                    }
                }
                default -> throw malformed();
            }
        }
        throw new NoSqlException("TIMEOUT", "Meilisearch task " + uid + " has not finished");
    }
}

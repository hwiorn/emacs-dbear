package org.dbear.falkordb;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.GraphProvider;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.model.GraphNode;
import org.dbear.plugin.api.nosql.model.GraphRelationship;
import org.dbear.plugin.api.nosql.model.GraphResult;
import org.pf4j.Extension;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPool;

import javax.net.ssl.SSLParameters;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Extension
public final class FalkorDBProvider implements GraphProvider {
    @Override public String getDriverId() { return "falkordb"; }
    @Override public String getDriverName() { return "FalkorDB"; }
    @Override public String getUrlTemplate() { return "redis://{host}:{port}"; }
    @Override public int getDefaultPort() { return 6379; }

    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(new MavenArtifact("redis.clients", "jedis", "5.2.0"));
    }

    @Override
    public NoSqlConnection connect(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        String graph = properties == null ? null : properties.get("graph");
        if (graph == null || graph.isBlank()) {
            throw new NoSqlException("INVALID_ARGUMENT", "FalkorDB requires a non-blank graph property");
        }
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url);
        } catch (IllegalArgumentException e) {
            throw invalidEndpoint();
        }
        boolean tls = "rediss".equalsIgnoreCase(uri.getScheme());
        if ((!tls && !"redis".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null
                || uri.getPort() == 0 || uri.getPort() > 65535 || uri.getRawAuthority().endsWith(":")
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getPath().isEmpty() || "/".equals(uri.getPath()))) {
            throw invalidEndpoint();
        }
        var config = DefaultJedisClientConfig.builder().connectionTimeoutMillis(5000).socketTimeoutMillis(30000);
        if (tls) {
            var ssl = new SSLParameters();
            ssl.setEndpointIdentificationAlgorithm("HTTPS");
            config.ssl(true).sslParameters(ssl);
        }
        if (user != null && !user.isEmpty()) config.user(user);
        if (password != null && !password.isEmpty()) config.password(password);
        var endpoint = new HostAndPort(uri.getHost(), uri.getPort() == -1 ? getDefaultPort() : uri.getPort());
        var connection = new FalkorDBConnection(new JedisPool(endpoint, config.build()), graph);
        try {
            connection.ping();
            return connection;
        } catch (NoSqlException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    private static NoSqlException invalidEndpoint() {
        return new NoSqlException("INVALID_ARGUMENT", "Expected redis://host:port or rediss://host:port");
    }

    @Override
    public GraphResult executeQuery(NoSqlConnection conn, String query, Map<String, Object> parameters)
            throws NoSqlException {
        if (!(conn instanceof FalkorDBConnection graph) || !graph.isConnected()) {
            throw new NoSqlException("INVALID_CONNECTION", "Expected an open FalkorDB connection");
        }
        if (query == null || query.isBlank()) {
            throw new NoSqlException("INVALID_ARGUMENT", "Cypher query cannot be empty");
        }
        if (parameters != null && !parameters.isEmpty()) {
            throw new NoSqlException("UNSUPPORTED", "FalkorDB parameter binding is not supported");
        }
        return graph.query(query);
    }

    private List<String> metadata(NoSqlConnection conn, String query) throws NoSqlException {
        GraphResult result = executeQuery(conn, query, Map.of());
        if (result.keys().size() != 1) {
            throw new NoSqlException("INVALID_RESPONSE", "Expected one metadata column");
        }
        List<String> values = new ArrayList<>();
        for (var row : result.records()) {
            if (!(row.get(result.keys().getFirst()) instanceof String value)) {
                throw new NoSqlException("INVALID_RESPONSE", "Expected string metadata");
            }
            values.add(value);
        }
        return values;
    }

    @Override public List<String> listLabels(NoSqlConnection conn) throws NoSqlException {
        return metadata(conn, "CALL db.labels()");
    }

    @Override public List<String> listRelationshipTypes(NoSqlConnection conn) throws NoSqlException {
        return metadata(conn, "CALL db.relationshipTypes()");
    }

    @Override public List<String> listPropertyKeys(NoSqlConnection conn) throws NoSqlException {
        return metadata(conn, "CALL db.propertyKeys()");
    }

    private static NoSqlException unsupported() {
        return new NoSqlException("UNSUPPORTED", "Use a Cypher query for FalkorDB graph operations");
    }

    @Override public GraphNode createNode(NoSqlConnection c, List<String> labels, Map<String, Object> props)
            throws NoSqlException { throw unsupported(); }
    @Override public GraphRelationship createRelationship(NoSqlConnection c, String from, String to,
            String type, Map<String, Object> props) throws NoSqlException { throw unsupported(); }
    @Override public GraphNode getNodeById(NoSqlConnection c, String id) throws NoSqlException { throw unsupported(); }
    @Override public GraphRelationship getRelationshipById(NoSqlConnection c, String id)
            throws NoSqlException { throw unsupported(); }
    @Override public void deleteNode(NoSqlConnection c, String id) throws NoSqlException { throw unsupported(); }
    @Override public void deleteRelationship(NoSqlConnection c, String id) throws NoSqlException { throw unsupported(); }
    @Override public GraphNode updateNode(NoSqlConnection c, String id, Map<String, Object> props)
            throws NoSqlException { throw unsupported(); }
    @Override public GraphRelationship updateRelationship(NoSqlConnection c, String id, Map<String, Object> props)
            throws NoSqlException { throw unsupported(); }
    @Override public long countNodes(NoSqlConnection c, String label) throws NoSqlException { throw unsupported(); }
    @Override public long countRelationships(NoSqlConnection c, String type) throws NoSqlException { throw unsupported(); }
}

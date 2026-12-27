package org.dbear.redisvectorset;

import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.exceptions.JedisConnectionException;
import redis.clients.jedis.exceptions.JedisException;

import javax.net.ssl.SSLParameters;
import java.net.URI;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static java.nio.charset.StandardCharsets.UTF_8;

final class RedisVectorSetConnection implements NoSqlConnection {
    static final int PORT = 6379;
    private final String id = UUID.randomUUID().toString();
    private final Jedis jedis;
    private volatile boolean closed;

    RedisVectorSetConnection(Jedis jedis) {
        this.jedis = jedis;
    }

    static RedisVectorSetConnection open(String url, String user, String password, Map<String, String> properties)
            throws NoSqlException {
        URI endpoint;
        try {
            endpoint = URI.create(url == null ? "" : url);
            if (!"redis".equalsIgnoreCase(endpoint.getScheme()) || endpoint.getHost() == null
                    || endpoint.getRawUserInfo() != null || endpoint.getRawQuery() != null
                    || endpoint.getRawFragment() != null || !endpoint.getRawPath().matches("/?")
                    || endpoint.getRawAuthority().endsWith(":") || endpoint.getPort() == 0 || endpoint.getPort() > 65535) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new NoSqlException("INVALID_URL", "Use redis://host:port without credentials or path");
        }
        Map<String, String> options = properties == null ? Map.of() : properties;
        int timeout;
        try {
            timeout = Integer.parseInt(options.getOrDefault("timeoutMs", "10000"));
            if (timeout <= 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new NoSqlException("INVALID_CONFIG", "Redis timeoutMs must be a positive integer");
        }
        boolean ssl = flag(options, "ssl");
        boolean optIn = flag(options, "allowInsecureAuth");
        var config = DefaultJedisClientConfig.builder().connectionTimeoutMillis(timeout).socketTimeoutMillis(timeout);
        if (ssl) {
            var params = new SSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            config.ssl(true).sslParameters(params);
        }
        if (password != null && !password.isEmpty()) {
            if (!ssl) {
                if (!optIn || !"false".equalsIgnoreCase(options.get("ssl"))) {
                    throw new NoSqlException("TLS_REQUIRED", "Redis credentials require TLS unless explicitly overridden");
                }
                System.getLogger(RedisVectorSetConnection.class.getName()).log(System.Logger.Level.WARNING,
                        "Plaintext Redis authentication explicitly enabled; use only on isolated networks");
            }
            config.password(password);
            if (user != null && !user.isBlank()) config.user(user);
        } else if (user != null && !user.isBlank()) {
            throw new NoSqlException("INVALID_CONFIG", "Redis username requires a password");
        }
        int port = endpoint.getPort() < 0 ? PORT : endpoint.getPort();
        RedisVectorSetConnection connection;
        try {
            connection = new RedisVectorSetConnection(new Jedis(new HostAndPort(endpoint.getHost(), port), config.build()));
        } catch (JedisException e) {
            throw translate(e);
        }
        try {
            connection.checkModule();
            return connection;
        } catch (NoSqlException e) {
            connection.close();
            throw e;
        }
    }

    private static boolean flag(Map<String, String> options, String key) throws NoSqlException {
        String value = options.getOrDefault(key, "false");
        if ("true".equalsIgnoreCase(value)) return true;
        if ("false".equalsIgnoreCase(value)) return false;
        throw new NoSqlException("INVALID_CONFIG", key + " must be true or false");
    }

    @Override public String getConnectionId() { return id; }
    @Override public String getDriverId() { return "redis-vectorset"; }
    @Override public boolean isConnected() { return !closed; }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            jedis.close();
        }
    }

    @Override
    public void ping() throws NoSqlException {
        if (!"PONG".equals(text(send("PING")))) throw invalidResponse("PING");
    }

    void checkModule() throws NoSqlException {
        // VCARD returns zero for an absent key and never creates it.
        if (!Long.valueOf(0).equals(send("VCARD", "dbear:vs:probe:" + id))) throw invalidResponse("VCARD");
    }

    synchronized Object send(String command, Object... arguments) throws NoSqlException {
        if (closed) throw new NoSqlException("CONNECTION_CLOSED", "Redis connection is closed");
        byte[][] data = new byte[arguments.length][];
        for (int i = 0; i < data.length; i++) {
            data[i] = arguments[i] instanceof byte[] bytes ? bytes : arguments[i].toString().getBytes(UTF_8);
        }
        try {
            return jedis.sendCommand(() -> command.getBytes(UTF_8), data);
        } catch (JedisException e) {
            if (e instanceof JedisConnectionException) close();
            throw translate(e);
        }
    }

    static String text(Object raw) throws NoSqlException {
        if (raw instanceof byte[] bytes) return new String(bytes, UTF_8);
        if (raw instanceof String string) return string;
        throw invalidResponse("expected string");
    }

    static NoSqlException invalidResponse(String field) {
        return new NoSqlException("INVALID_RESPONSE", "Invalid Redis Vector Set response: " + field);
    }

    private static NoSqlException translate(JedisException error) {
        String message = String.valueOf(error.getMessage()).toUpperCase(Locale.ROOT);
        if (message.contains("UNKNOWN COMMAND") || message.contains("UNKNOWN REDIS COMMAND")) {
            return new NoSqlException("VECTORSET_UNAVAILABLE", "The Redis Vector Set commands are required");
        }
        if (message.contains("NOAUTH") || message.contains("WRONGPASS")) {
            return new NoSqlException("AUTH_FAILED", "Redis authentication failed");
        }
        if (message.contains("NOPERM")) return new NoSqlException("ACCESS_DENIED", "Redis command not permitted");
        if (message.contains("WRONGTYPE")) return new NoSqlException("NOT_OWNED", "Unexpected key type");
        if (error instanceof JedisConnectionException) {
            return new NoSqlException("CONNECTION_FAILED", "Redis transport failed or timed out");
        }
        return new NoSqlException("VECTORSET_FAILED", "Redis Vector Set rejected the command");
    }
}

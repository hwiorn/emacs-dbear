package org.dbear.connection;

import java.util.Map;

public record PoolConfig(
    int minimumIdle,
    int maximumPoolSize,
    long connectionTimeoutMs,
    long idleTimeoutMs,
    long maxLifetimeMs,
    long keepaliveTimeMs,
    long validationTimeoutMs,
    long leakDetectionThresholdMs,
    boolean autoCommit,
    String connectionTestQuery
) {
    public static final int DEFAULT_MIN_IDLE = 1;
    public static final int DEFAULT_MAX_POOL_SIZE = 10;
    public static final long DEFAULT_CONNECTION_TIMEOUT_MS = 30_000;
    public static final long DEFAULT_IDLE_TIMEOUT_MS = 600_000;
    public static final long DEFAULT_MAX_LIFETIME_MS = 1_800_000;
    public static final long DEFAULT_KEEPALIVE_TIME_MS = 0;
    public static final long DEFAULT_VALIDATION_TIMEOUT_MS = 5_000;
    public static final long DEFAULT_LEAK_DETECTION_THRESHOLD_MS = 0;
    public static final boolean DEFAULT_AUTO_COMMIT = true;

    public static PoolConfig defaults() {
        return new PoolConfig(
            DEFAULT_MIN_IDLE,
            DEFAULT_MAX_POOL_SIZE,
            DEFAULT_CONNECTION_TIMEOUT_MS,
            DEFAULT_IDLE_TIMEOUT_MS,
            DEFAULT_MAX_LIFETIME_MS,
            DEFAULT_KEEPALIVE_TIME_MS,
            DEFAULT_VALIDATION_TIMEOUT_MS,
            DEFAULT_LEAK_DETECTION_THRESHOLD_MS,
            DEFAULT_AUTO_COMMIT,
            null
        );
    }

    public static PoolConfig fromProperties(Map<String, String> properties) {
        if (properties == null) {
            return null;
        }

        String poolEnabled = properties.get("pool.enabled");
        if (poolEnabled == null || !Boolean.parseBoolean(poolEnabled)) {
            return null;
        }

        return new PoolConfig(
            parseInt(properties.get("pool.minIdle"), DEFAULT_MIN_IDLE),
            parseInt(properties.get("pool.maxSize"), DEFAULT_MAX_POOL_SIZE),
            parseLong(properties.get("pool.connectionTimeout"), DEFAULT_CONNECTION_TIMEOUT_MS),
            parseLong(properties.get("pool.idleTimeout"), DEFAULT_IDLE_TIMEOUT_MS),
            parseLong(properties.get("pool.maxLifetime"), DEFAULT_MAX_LIFETIME_MS),
            parseLong(properties.get("pool.keepaliveTime"), DEFAULT_KEEPALIVE_TIME_MS),
            parseLong(properties.get("pool.validationTimeout"), DEFAULT_VALIDATION_TIMEOUT_MS),
            parseLong(properties.get("pool.leakDetectionThreshold"), DEFAULT_LEAK_DETECTION_THRESHOLD_MS),
            parseBoolean(properties.get("pool.autoCommit"), DEFAULT_AUTO_COMMIT),
            properties.get("pool.connectionTestQuery")
        );
    }

    public PoolConfig withMinimumIdle(int minIdle) {
        return new PoolConfig(minIdle, maximumPoolSize, connectionTimeoutMs, idleTimeoutMs,
            maxLifetimeMs, keepaliveTimeMs, validationTimeoutMs, leakDetectionThresholdMs,
            autoCommit, connectionTestQuery);
    }

    public PoolConfig withMaximumPoolSize(int maxSize) {
        return new PoolConfig(minimumIdle, maxSize, connectionTimeoutMs, idleTimeoutMs,
            maxLifetimeMs, keepaliveTimeMs, validationTimeoutMs, leakDetectionThresholdMs,
            autoCommit, connectionTestQuery);
    }

    public PoolConfig withConnectionTimeout(long timeoutMs) {
        return new PoolConfig(minimumIdle, maximumPoolSize, timeoutMs, idleTimeoutMs,
            maxLifetimeMs, keepaliveTimeMs, validationTimeoutMs, leakDetectionThresholdMs,
            autoCommit, connectionTestQuery);
    }

    public PoolConfig withIdleTimeout(long timeoutMs) {
        return new PoolConfig(minimumIdle, maximumPoolSize, connectionTimeoutMs, timeoutMs,
            maxLifetimeMs, keepaliveTimeMs, validationTimeoutMs, leakDetectionThresholdMs,
            autoCommit, connectionTestQuery);
    }

    public PoolConfig withMaxLifetime(long lifetimeMs) {
        return new PoolConfig(minimumIdle, maximumPoolSize, connectionTimeoutMs, idleTimeoutMs,
            lifetimeMs, keepaliveTimeMs, validationTimeoutMs, leakDetectionThresholdMs,
            autoCommit, connectionTestQuery);
    }

    private static int parseInt(String value, int defaultValue) {
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static long parseLong(String value, long defaultValue) {
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static boolean parseBoolean(String value, boolean defaultValue) {
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        return Boolean.parseBoolean(value);
    }
}

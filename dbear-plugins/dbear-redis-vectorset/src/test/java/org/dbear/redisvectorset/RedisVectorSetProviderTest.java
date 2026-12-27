package org.dbear.redisvectorset;

import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.VectorProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.Map;
import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.*;

class RedisVectorSetProviderTest {
    private static void fails(String code, Executable action) {
        var error = assertThrows(NoSqlException.class, action);
        assertEquals(code, error.getErrorCode(), error::getMessage);
        assertFalse(error.getMessage().contains("synthetic"));
    }

    @Test
    void discoversVectorExtensionAndRejectsUnsafeCredentials() {
        var provider = ServiceLoader.load(NoSqlDriverProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .filter(p -> "redis-vectorset".equals(p.getDriverId()))
                .map(VectorProvider.class::cast)
                .findFirst().orElseThrow(() -> new AssertionError("Redis Vector Set driver not registered"));
        assertEquals(NoSqlCategory.VECTOR, provider.getCategory());
        assertEquals("redis://localhost:6379", provider.buildUrl(Map.of()));
        assertTrue(provider.getMavenArtifacts().isEmpty());
        String url = "redis://example.test:6379";
        fails("TLS_REQUIRED", () -> provider.connect(url, "", "synthetic", null));
        fails("TLS_REQUIRED", () -> provider.connect(url, "user", "synthetic", Map.of("allowInsecureAuth", "true")));
        fails("INVALID_URL", () -> provider.connect("redis://synthetic@host", "", "", null));
        fails("INVALID_CONFIG", () -> provider.connect(url, "user", "", null));
        fails("INVALID_CONFIG", () -> provider.connect(url, "", "", Map.of("timeoutMs", "0")));
        fails("INVALID_CONFIG", () -> provider.connect(url, "", "", Map.of("ssl", "invalid")));
    }
}

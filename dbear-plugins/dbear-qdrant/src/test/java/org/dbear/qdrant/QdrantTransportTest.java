package org.dbear.qdrant;

import org.dbear.plugin.api.nosql.NoSqlException;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class QdrantTransportTest {
    private final QdrantProvider provider = new QdrantProvider();
    private static final String URL = "qdrant://127.0.0.1:6334";

    private void fails(String code, String url, String key, Map<String, String> properties) {
        var error = assertThrows(NoSqlException.class, () -> {
            try (var ignored = provider.connect(url, null, key, properties)) {
                fail("Unexpectedly accepted Qdrant configuration");
            }
        });
        assertEquals(code, error.getErrorCode());
        assertFalse(error.getMessage().contains("synthetic"));
    }

    @Test
    void rejectsUnprotectedKeysUnlessBothSettingsAreExplicit() {
        fails("TLS_REQUIRED", URL, "synthetic", null);
        fails("TLS_REQUIRED", URL, null, Map.of("ssl", "false", "apiKey", "synthetic"));
        fails("TLS_REQUIRED", URL, null, Map.of("allowInsecureAuth", "true", "api-key", "synthetic"));
    }

    @Test
    void rejectsInvalidTransportSettingsWithoutEchoingUrl() {
        fails("INVALID_URL", "qdrant://synthetic@localhost", null, null);
        fails("INVALID_URL", URL + "?key=synthetic", null, null);
        fails("INVALID_URL", "qdrant://host:65536", null, null);
        fails("INVALID_CONFIG", URL, null, Map.of("ssl", "typo"));
        fails("INVALID_CONFIG", URL, null, Map.of("allowInsecureAuth", "typo"));
        fails("INVALID_CONFIG", URL, null, Map.of("timeoutMs", "0"));
        fails("INVALID_CONFIG", URL, null, Map.of("timeoutMs", "1.0"));
    }

    @Test
    void constructsTlsChannelForKeys() throws Exception {
        try (var connection = provider.connect(URL, null, "synthetic", Map.of("ssl", "true"))) {
            assertTrue(connection.isConnected());
        }
    }
}

package org.dbear.falkordb;

import org.dbear.plugin.api.nosql.GraphProvider;
import org.dbear.plugin.api.nosql.NoSqlCategory;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.junit.jupiter.api.Test;

import java.util.ServiceLoader;

import static org.junit.jupiter.api.Assertions.*;

class FalkorDBProviderTest {
    @Test
    void advertisesFalkorGraphDriver() {
        var provider = ServiceLoader.load(NoSqlDriverProvider.class).stream()
            .map(ServiceLoader.Provider::get)
            .filter(p -> "falkordb".equals(p.getDriverId())).findFirst().orElseThrow();
        assertInstanceOf(GraphProvider.class, provider);
        assertEquals(NoSqlCategory.GRAPH, provider.getCategory());
        assertEquals(6379, provider.getDefaultPort());
        assertEquals("redis://{host}:{port}", provider.getUrlTemplate());
    }
}

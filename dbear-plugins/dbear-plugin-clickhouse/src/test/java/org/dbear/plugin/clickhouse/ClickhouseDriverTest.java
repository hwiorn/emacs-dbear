package org.dbear.plugin.clickhouse;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ClickhouseDriverTest {
    private static Map<String, Element> drivers() throws Exception {
        try (var xml = ClickhouseDriverTest.class.getResourceAsStream("/plugin.xml")) {
            assertNotNull(xml);
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml);
            var elements = document.getElementsByTagName("driver");
            Map<String, Element> result = new HashMap<>();
            for (int i = 0; i < elements.getLength(); i++) {
                var entry = (Element) elements.item(i);
                assertNull(result.put(entry.getAttribute("id"), entry), "duplicate driver ID");
            }
            return result;
        }
    }

    @Test
    void preservesTheExistingHttpDefaults() throws Exception {
        var http = new ClickhouseDriverProvider();
        assertEquals("clickhouse", http.getDriverId());
        assertEquals("jdbc:clickhouse://localhost:8123/default", http.buildJdbcUrl(Map.of("database", "default")));
        var entries = drivers();
        for (String id : new String[]{"com_clickhouse", "yandex_clickhouse"}) {
            assertEquals("8123", entries.get(id).getAttribute("default-port"));
            assertEquals("com.clickhouse.jdbc.ClickHouseDriver", entries.get(id).getAttribute("class"));
        }
    }

    @Test
    void registersNativeTcpAsASeparateShadedDriver() throws Exception {
        var nativeDriver = drivers().get("clickhouse_native");
        assertNotNull(nativeDriver, "Missing ClickHouse native TCP driver");
        assertEquals("ClickHouse (Native TCP)", nativeDriver.getAttribute("name"));
        assertEquals("com.github.housepower.jdbc.ClickHouseDriver", nativeDriver.getAttribute("class"));
        assertEquals("9000", nativeDriver.getAttribute("default-port"));
        assertEquals("jdbc:clickhouse://{host}:{port}/{database}", nativeDriver.getAttribute("url-template"));
        var artifacts = nativeDriver.getElementsByTagName("maven");
        assertEquals(1, artifacts.getLength());
        var artifact = (Element) artifacts.item(0);
        assertEquals("com.github.housepower", artifact.getAttribute("group"));
        assertEquals("clickhouse-native-jdbc-shaded", artifact.getAttribute("artifact"));
        assertEquals("2.7.1", artifact.getAttribute("version"));
    }
}

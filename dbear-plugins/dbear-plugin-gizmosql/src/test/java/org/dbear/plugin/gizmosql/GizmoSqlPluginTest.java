package org.dbear.plugin.gizmosql;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GizmoSqlPluginTest {
    private Element driver;

    @BeforeEach
    void readDriver() throws Exception {
        try (InputStream xml = getClass().getResourceAsStream("/plugin.xml")) {
            assertNotNull(xml, "PF4J must package the GizmoSQL JDBC descriptor");
            var document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml);
            var drivers = document.getElementsByTagName("driver");
            assertEquals(1, drivers.getLength());
            driver = (Element) drivers.item(0);
        }
    }

    @Test
    void selectsGizmoSqlRatherThanTheGenericArrowArtifact() {
        assertEquals("gizmosql", driver.getAttribute("id"));
        assertEquals("GizmoSQL", driver.getAttribute("label"));
        assertEquals("org.apache.arrow.driver.jdbc.ArrowFlightJdbcDriver", driver.getAttribute("class"));
        var artifacts = driver.getElementsByTagName("maven");
        assertEquals(1, artifacts.getLength());
        var artifact = (Element) artifacts.item(0);
        assertEquals("com.gizmodata", artifact.getAttribute("group"));
        assertEquals("gizmosql-jdbc-driver", artifact.getAttribute("artifact"));
        assertEquals("1.8.0", artifact.getAttribute("version"));
    }

    @Test
    void usesAnOptionalCatalogAndKeepsCredentialsOutOfTheUrl() {
        assertEquals("31337", driver.getAttribute("defaultPort"));
        assertEquals("jdbc:gizmosql://{host}:{port}[?catalog={database}]", driver.getAttribute("sampleURL"));
    }

    @Test
    void defaultsToVerifiedTlsWithoutForcingSettingsIntoTheUrl() {
        var properties = driver.getElementsByTagName("property");
        Map<String, String> defaults = new HashMap<>();
        for (int i = 0; i < properties.getLength(); i++) {
            var property = (Element) properties.item(i);
            defaults.put(property.getAttribute("name"), property.getAttribute("value"));
        }
        assertEquals(Map.of("useEncryption", "true", "disableCertificateVerification", "false"), defaults);
    }
}

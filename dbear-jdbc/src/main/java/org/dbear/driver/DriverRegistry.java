package org.dbear.driver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.*;
import javax.xml.parsers.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.sql.Driver;
import java.util.*;

public class DriverRegistry {
    private static final Logger log = LoggerFactory.getLogger(DriverRegistry.class);

    private final Map<String, DriverDescriptor> drivers = new HashMap<>();
    private final Map<String, Driver> loadedDrivers = new HashMap<>();

    public DriverRegistry() {
        registerBuiltinDrivers();
    }

    private void registerBuiltinDrivers() {
        register(new DriverDescriptor(
            "postgresql",
            "PostgreSQL",
            "org.postgresql.Driver",
            "jdbc:postgresql://{host}:{port}/{database}",
            5432,
            List.of("org.postgresql:postgresql:42.7.2")
        ));

        register(new DriverDescriptor(
            "mysql",
            "MySQL",
            "com.mysql.cj.jdbc.Driver",
            "jdbc:mysql://{host}:{port}/{database}",
            3306,
            List.of("com.mysql:mysql-connector-j:8.2.0")
        ));

        register(new DriverDescriptor(
            "sqlite",
            "SQLite",
            "org.sqlite.JDBC",
            "jdbc:sqlite:{database}",
            0,
            List.of("org.xerial:sqlite-jdbc:3.45.0.0")
        ));
    }

    public void register(DriverDescriptor descriptor) {
        drivers.put(descriptor.id(), descriptor);
    }

    public DriverDescriptor get(String id) {
        return drivers.get(id);
    }

    public Collection<DriverDescriptor> list() {
        return drivers.values();
    }

    public void loadDriverDefinitions(String path) {
        Path definitionsPath = Paths.get(path);
        if (!Files.exists(definitionsPath)) {
            log.warn("Driver definitions path does not exist: {}", path);
            return;
        }

        try (var stream = Files.walk(definitionsPath)) {
            stream.filter(p -> p.toString().endsWith(".xml"))
                  .forEach(this::loadDriverXml);
        } catch (IOException e) {
            log.error("Failed to load driver definitions", e);
        }
    }

    private void loadDriverXml(Path xmlPath) {
        try {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document doc = builder.parse(xmlPath.toFile());

            NodeList driverNodes = doc.getElementsByTagName("driver");
            for (int i = 0; i < driverNodes.getLength(); i++) {
                Element driverEl = (Element) driverNodes.item(i);
                DriverDescriptor descriptor = parseDriver(driverEl);
                register(descriptor);
            }
        } catch (Exception e) {
            log.error("Failed to load driver definition: {}", xmlPath, e);
        }
    }

    private DriverDescriptor parseDriver(Element el) {
        String id = el.getAttribute("id");
        String label = el.getAttribute("label");
        String driverClass = el.getAttribute("class");
        String sampleUrl = el.getAttribute("sampleURL");
        int defaultPort = 0;
        if (el.hasAttribute("defaultPort")) {
            defaultPort = Integer.parseInt(el.getAttribute("defaultPort"));
        }

        List<String> mavenArtifacts = new ArrayList<>();
        NodeList files = el.getElementsByTagName("file");
        for (int i = 0; i < files.getLength(); i++) {
            Element fileEl = (Element) files.item(i);
            if ("jar".equals(fileEl.getAttribute("type"))) {
                String path = fileEl.getAttribute("path");
                if (path.startsWith("maven:")) {
                    mavenArtifacts.add(path.substring(7));
                }
            }
        }

        return new DriverDescriptor(id, label, driverClass, sampleUrl, defaultPort, mavenArtifacts);
    }

    public Driver loadDriver(String driverId) throws Exception {
        if (loadedDrivers.containsKey(driverId)) {
            return loadedDrivers.get(driverId);
        }

        DriverDescriptor desc = drivers.get(driverId);
        if (desc == null) {
            throw new IllegalArgumentException("Unknown driver: " + driverId);
        }

        Class<?> driverClass = Class.forName(desc.driverClass());
        Driver driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
        loadedDrivers.put(driverId, driver);
        return driver;
    }
}

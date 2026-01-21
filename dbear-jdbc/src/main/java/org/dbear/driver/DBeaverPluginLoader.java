package org.dbear.driver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.*;
import javax.xml.parsers.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * Parses DBeaver plugin.xml files to extract JDBC driver definitions.
 * 
 * Expected XML structure:
 * {@code
 * <datasource id="postgresql">
 *   <drivers>
 *     <driver id="postgres-jdbc" class="org.postgresql.Driver">
 *       <file type="jar" path="maven:/org.postgresql:postgresql:RELEASE[42.7.2]"/>
 *     </driver>
 *   </drivers>
 * </datasource>
 * }
 */
public class DBeaverPluginLoader {
    private static final Logger log = LoggerFactory.getLogger(DBeaverPluginLoader.class);
    
    // maven:/org.postgresql:postgresql:RELEASE[42.7.2] -> extracts "42.7.2"
    private static final Pattern MAVEN_VERSION_PATTERN = Pattern.compile("RELEASE\\[([^\\]]+)\\]");
    // maven:/groupId:artifactId:version
    private static final Pattern MAVEN_COORD_PATTERN = Pattern.compile("maven:/([^:]+):([^:]+):(.+)");
    
    private final Path pluginsPath;
    private final List<DriverDescriptor> drivers = new ArrayList<>();
    
    public DBeaverPluginLoader(Path pluginsPath) {
        this.pluginsPath = pluginsPath;
    }
    
    public List<DriverDescriptor> loadAll() {
        if (!Files.exists(pluginsPath)) {
            log.warn("DBeaver plugins path does not exist: {}", pluginsPath);
            return drivers;
        }
        
        try (var stream = Files.list(pluginsPath)) {
            stream.filter(Files::isDirectory)
                  .filter(p -> p.getFileName().toString().startsWith("org.jkiss.dbeaver.ext."))
                  .filter(p -> !p.getFileName().toString().endsWith(".ui"))
                  .forEach(this::loadPluginDirectory);
        } catch (IOException e) {
            log.error("Failed to scan plugins directory", e);
        }
        
        log.info("Loaded {} drivers from DBeaver plugins", drivers.size());
        return drivers;
    }
    
    private void loadPluginDirectory(Path pluginDir) {
        Path pluginXml = pluginDir.resolve("plugin.xml");
        if (!Files.exists(pluginXml)) {
            return;
        }
        
        try {
            parsePluginXml(pluginXml);
        } catch (Exception e) {
            log.warn("Failed to parse plugin.xml in {}: {}", pluginDir.getFileName(), e.getMessage());
        }
    }
    
    private void parsePluginXml(Path xmlPath) throws Exception {
        DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
        Document doc = builder.parse(xmlPath.toFile());
        
        NodeList datasources = doc.getElementsByTagName("datasource");
        for (int i = 0; i < datasources.getLength(); i++) {
            Element datasource = (Element) datasources.item(i);
            String providerId = datasource.getAttribute("id");
            String providerLabel = datasource.getAttribute("label");
            
            NodeList driversNodes = datasource.getElementsByTagName("drivers");
            for (int j = 0; j < driversNodes.getLength(); j++) {
                Element driversEl = (Element) driversNodes.item(j);
                parseDrivers(driversEl, providerId, providerLabel);
            }
        }
    }
    
    private void parseDrivers(Element driversEl, String providerId, String providerLabel) {
        NodeList driverNodes = driversEl.getElementsByTagName("driver");
        for (int i = 0; i < driverNodes.getLength(); i++) {
            Element driverEl = (Element) driverNodes.item(i);
            
            if (!driverEl.getParentNode().equals(driversEl)) {
                continue;
            }
            
            try {
                DriverDescriptor driver = parseDriver(driverEl, providerId, providerLabel);
                if (driver != null && isValidDriver(driver)) {
                    drivers.add(driver);
                    log.debug("Loaded driver: {} ({})", driver.name(), driver.id());
                }
            } catch (Exception e) {
                log.warn("Failed to parse driver: {}", e.getMessage());
            }
        }
    }
    
    private DriverDescriptor parseDriver(Element el, String providerId, String providerLabel) {
        String id = el.getAttribute("id");
        String label = el.getAttribute("label");
        String driverClass = el.getAttribute("class");
        String sampleUrl = el.getAttribute("sampleURL");
        
        if (id.isEmpty() || driverClass.isEmpty()) {
            return null;
        }
        
        if (label.isEmpty()) {
            label = providerLabel;
        }
        
        int defaultPort = 0;
        if (el.hasAttribute("defaultPort") && !el.getAttribute("defaultPort").isEmpty()) {
            try {
                defaultPort = Integer.parseInt(el.getAttribute("defaultPort"));
            } catch (NumberFormatException ignored) {
            }
        }
        
        List<String> mavenArtifacts = new ArrayList<>();
        NodeList files = el.getElementsByTagName("file");
        for (int i = 0; i < files.getLength(); i++) {
            Element fileEl = (Element) files.item(i);
            
            if (!fileEl.getParentNode().equals(el)) {
                continue;
            }
            
            if ("jar".equals(fileEl.getAttribute("type"))) {
                String path = fileEl.getAttribute("path");
                if (path.startsWith("maven:")) {
                    String artifact = parseMavenPath(path);
                    if (artifact != null) {
                        mavenArtifacts.add(artifact);
                    }
                }
            }
        }
        
        String uniqueId = providerId.equals(id) ? id : providerId + "_" + id;
        
        return DriverDescriptor.create(
            uniqueId,
            label,
            driverClass,
            sampleUrl,
            defaultPort,
            mavenArtifacts
        );
    }
    
    private String parseMavenPath(String path) {
        String coords = path.substring(7);
        
        Matcher versionMatcher = MAVEN_VERSION_PATTERN.matcher(coords);
        if (versionMatcher.find()) {
            String version = versionMatcher.group(1);
            coords = coords.replaceAll("RELEASE\\[[^\\]]+\\]", version);
        } else if (coords.contains("RELEASE")) {
            coords = coords.replace("RELEASE", "LATEST");
        }
        
        Matcher coordMatcher = MAVEN_COORD_PATTERN.matcher("maven:/" + coords);
        if (!coordMatcher.matches()) {
            log.debug("Invalid Maven coordinate: {}", path);
            return null;
        }
        
        return coords;
    }
    
    private boolean isValidDriver(DriverDescriptor driver) {
        if (driver.className() == null || driver.className().isEmpty()) {
            return false;
        }
        
        if (driver.mavenArtifacts().isEmpty()) {
            return driver.className().contains("sqlite") || 
                   driver.className().contains("h2") ||
                   driver.className().contains("derby");
        }
        
        return true;
    }
    
    public List<DriverDescriptor> getDrivers() {
        return Collections.unmodifiableList(drivers);
    }
}

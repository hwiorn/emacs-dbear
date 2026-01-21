package org.dbear.plugin.api;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class DriverRegistry {
    
    private static final DriverRegistry INSTANCE = new DriverRegistry();
    
    private final Map<String, DriverInfo> driversById = new ConcurrentHashMap<>();
    private final Map<String, List<DriverInfo>> driversByPlugin = new ConcurrentHashMap<>();
    
    private DriverRegistry() {}
    
    public static DriverRegistry getInstance() {
        return INSTANCE;
    }
    
    public void loadFromPluginXml(InputStream xmlStream, String pluginId) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document doc = builder.parse(xmlStream);
        
        Element root = doc.getDocumentElement();
        NodeList driverNodes = root.getElementsByTagName("driver");
        
        List<DriverInfo> pluginDrivers = new ArrayList<>();
        
        for (int i = 0; i < driverNodes.getLength(); i++) {
            Element driverEl = (Element) driverNodes.item(i);
            DriverInfo driver = parseDriver(driverEl);
            if (driver != null) {
                driversById.put(driver.getId(), driver);
                pluginDrivers.add(driver);
            }
        }
        
        driversByPlugin.put(pluginId, Collections.unmodifiableList(pluginDrivers));
    }
    
    private DriverInfo parseDriver(Element el) {
        String id = el.getAttribute("id");
        String name = el.getAttribute("name");
        String driverClass = el.getAttribute("class");
        
        if (id.isEmpty() || driverClass.isEmpty()) {
            return null;
        }
        
        DriverInfo.Builder builder = DriverInfo.builder()
            .id(id)
            .name(name.isEmpty() ? id : name)
            .driverClass(driverClass)
            .urlTemplate(el.getAttribute("url-template"));
        
        String defaultPort = el.getAttribute("default-port");
        if (!defaultPort.isEmpty()) {
            try {
                builder.defaultPort(Integer.parseInt(defaultPort));
            } catch (NumberFormatException ignored) {}
        }
        
        String defaultDatabase = el.getAttribute("default-database");
        if (!defaultDatabase.isEmpty()) {
            builder.defaultDatabase(defaultDatabase);
        }
        
        String defaultUser = el.getAttribute("default-user");
        if (!defaultUser.isEmpty()) {
            builder.defaultUser(defaultUser);
        }
        
        String categories = el.getAttribute("categories");
        if (!categories.isEmpty()) {
            builder.category(categories.split(",")[0]);
        }
        
        NodeList mavenNodes = el.getElementsByTagName("maven");
        for (int i = 0; i < mavenNodes.getLength(); i++) {
            Element mavenEl = (Element) mavenNodes.item(i);
            String groupId = mavenEl.getAttribute("group");
            String artifactId = mavenEl.getAttribute("artifact");
            String version = mavenEl.getAttribute("version");
            if (!groupId.isEmpty() && !artifactId.isEmpty()) {
                builder.mavenArtifact(groupId, artifactId, version.isEmpty() ? "RELEASE" : version);
            }
        }
        
        NodeList propNodes = el.getElementsByTagName("property");
        for (int i = 0; i < propNodes.getLength(); i++) {
            Element propEl = (Element) propNodes.item(i);
            String propName = propEl.getAttribute("name");
            String propValue = propEl.getAttribute("value");
            if (!propName.isEmpty()) {
                builder.property(propName, propValue);
            }
        }
        
        return builder.build();
    }
    
    public Optional<DriverInfo> getDriver(String driverId) {
        return Optional.ofNullable(driversById.get(driverId));
    }
    
    public List<DriverInfo> getDriversForPlugin(String pluginId) {
        return driversByPlugin.getOrDefault(pluginId, Collections.emptyList());
    }
    
    public Collection<DriverInfo> getAllDrivers() {
        return Collections.unmodifiableCollection(driversById.values());
    }
    
    public Set<String> getPluginIds() {
        return Collections.unmodifiableSet(driversByPlugin.keySet());
    }
    
    public int getDriverCount() {
        return driversById.size();
    }
    
    public void clear() {
        driversById.clear();
        driversByPlugin.clear();
    }
}

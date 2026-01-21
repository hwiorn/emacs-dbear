package org.dbear.plugin.clickhouse;

import org.dbear.plugin.DriverProvider;
import org.dbear.plugin.MavenArtifact;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Driver;
import java.util.List;
import java.util.Map;

public class ClickHouseDriverProvider implements DriverProvider {
    private static final Logger log = LoggerFactory.getLogger(ClickHouseDriverProvider.class);
    
    private static final String DRIVER_CLASS = "com.clickhouse.jdbc.ClickHouseDriver";
    private static final MavenArtifact DRIVER_ARTIFACT = new MavenArtifact(
        "com.clickhouse", "clickhouse-jdbc", "0.6.0"
    );
    
    @Override
    public String getDriverId() {
        return "clickhouse";
    }
    
    @Override
    public String getDriverClass() {
        return DRIVER_CLASS;
    }
    
    @Override
    public String getSampleUrl() {
        return "jdbc:clickhouse://{host}:{port}/{database}";
    }
    
    @Override
    public int getDefaultPort() {
        return 8123;
    }
    
    @Override
    public String getDefaultDatabase() {
        return "default";
    }
    
    @Override
    public String getDefaultUser() {
        return "default";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(DRIVER_ARTIFACT);
    }
    
    @Override
    public Driver loadDriver(Path driverPath) throws Exception {
        Path jarPath = driverPath.resolve(DRIVER_ARTIFACT.toFileName());
        
        if (!Files.exists(jarPath)) {
            log.warn("ClickHouse driver JAR not found at: {}", jarPath);
            try {
                Class<?> driverClass = Class.forName(DRIVER_CLASS);
                return (Driver) driverClass.getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("ClickHouse driver not found. Please download: " + 
                    DRIVER_ARTIFACT.toMavenCentralUrl());
            }
        }
        
        URL[] urls = { jarPath.toUri().toURL() };
        URLClassLoader classLoader = new URLClassLoader(urls, getClass().getClassLoader());
        
        Class<?> driverClass = classLoader.loadClass(DRIVER_CLASS);
        Driver driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
        
        log.info("Loaded ClickHouse driver v{}.{} from {}", 
            driver.getMajorVersion(), driver.getMinorVersion(), jarPath);
        
        return driver;
    }
    
    @Override
    public Map<String, Object> getDefaultProperties() {
        return Map.of(
            "socket_timeout", "300000",
            "connect_timeout", "10000",
            "compress", "true",
            "decompress", "true"
        );
    }
}

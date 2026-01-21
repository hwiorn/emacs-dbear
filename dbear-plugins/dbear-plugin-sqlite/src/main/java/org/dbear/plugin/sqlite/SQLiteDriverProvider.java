package org.dbear.plugin.sqlite;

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

public class SQLiteDriverProvider implements DriverProvider {
    private static final Logger log = LoggerFactory.getLogger(SQLiteDriverProvider.class);
    
    private static final String DRIVER_CLASS = "org.sqlite.JDBC";
    private static final MavenArtifact DRIVER_ARTIFACT = new MavenArtifact(
        "org.xerial", "sqlite-jdbc", "3.45.0.0"
    );
    
    @Override
    public String getDriverId() {
        return "sqlite";
    }
    
    @Override
    public String getDriverClass() {
        return DRIVER_CLASS;
    }
    
    @Override
    public String getSampleUrl() {
        return "jdbc:sqlite:{database}";
    }
    
    @Override
    public int getDefaultPort() {
        return 0;
    }
    
    @Override
    public String getDefaultDatabase() {
        return ":memory:";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(DRIVER_ARTIFACT);
    }
    
    @Override
    public Driver loadDriver(Path driverPath) throws Exception {
        Path jarPath = driverPath.resolve(DRIVER_ARTIFACT.toFileName());
        
        if (!Files.exists(jarPath)) {
            log.warn("SQLite driver JAR not found at: {}", jarPath);
            try {
                Class<?> driverClass = Class.forName(DRIVER_CLASS);
                return (Driver) driverClass.getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("SQLite driver not found. Please download: " + 
                    DRIVER_ARTIFACT.toMavenCentralUrl());
            }
        }
        
        URL[] urls = { jarPath.toUri().toURL() };
        URLClassLoader classLoader = new URLClassLoader(urls, getClass().getClassLoader());
        
        Class<?> driverClass = classLoader.loadClass(DRIVER_CLASS);
        Driver driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
        
        log.info("Loaded SQLite driver v{}.{} from {}", 
            driver.getMajorVersion(), driver.getMinorVersion(), jarPath);
        
        return driver;
    }
    
    @Override
    public Map<String, String> getDefaultProperties() {
        return Map.of(
            "date_string_format", "yyyy-MM-dd HH:mm:ss",
            "busy_timeout", "30000"
        );
    }
}

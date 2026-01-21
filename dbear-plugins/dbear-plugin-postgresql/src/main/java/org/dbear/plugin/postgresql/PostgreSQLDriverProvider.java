package org.dbear.plugin.postgresql;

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

public class PostgreSQLDriverProvider implements DriverProvider {
    private static final Logger log = LoggerFactory.getLogger(PostgreSQLDriverProvider.class);
    
    private static final String DRIVER_CLASS = "org.postgresql.Driver";
    private static final MavenArtifact DRIVER_ARTIFACT = new MavenArtifact(
        "org.postgresql", "postgresql", "42.7.2"
    );
    
    @Override
    public String getDriverId() {
        return "postgresql";
    }
    
    @Override
    public String getDriverClass() {
        return DRIVER_CLASS;
    }
    
    @Override
    public String getSampleUrl() {
        return "jdbc:postgresql://{host}:{port}/{database}";
    }
    
    @Override
    public int getDefaultPort() {
        return 5432;
    }
    
    @Override
    public String getDefaultDatabase() {
        return "postgres";
    }
    
    @Override
    public String getDefaultUser() {
        return "postgres";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(DRIVER_ARTIFACT);
    }
    
    @Override
    public Driver loadDriver(Path driverPath) throws Exception {
        Path jarPath = driverPath.resolve(DRIVER_ARTIFACT.toFileName());
        
        if (!Files.exists(jarPath)) {
            log.warn("PostgreSQL driver JAR not found at: {}", jarPath);
            try {
                Class<?> driverClass = Class.forName(DRIVER_CLASS);
                return (Driver) driverClass.getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("PostgreSQL driver not found. Please download: " + 
                    DRIVER_ARTIFACT.toMavenCentralUrl());
            }
        }
        
        URL[] urls = { jarPath.toUri().toURL() };
        URLClassLoader classLoader = new URLClassLoader(urls, getClass().getClassLoader());
        
        Class<?> driverClass = classLoader.loadClass(DRIVER_CLASS);
        Driver driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
        
        log.info("Loaded PostgreSQL driver v{}.{} from {}", 
            driver.getMajorVersion(), driver.getMinorVersion(), jarPath);
        
        return driver;
    }
    
    @Override
    public Map<String, String> getDefaultProperties() {
        return Map.of(
            "loginTimeout", "20",
            "connectTimeout", "20",
            "socketTimeout", "0",
            "tcpKeepAlive", "true"
        );
    }
}

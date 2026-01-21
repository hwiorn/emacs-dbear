package org.dbear.plugin.oracle;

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

public class OracleDriverProvider implements DriverProvider {
    private static final Logger log = LoggerFactory.getLogger(OracleDriverProvider.class);
    
    private static final String DRIVER_CLASS = "oracle.jdbc.OracleDriver";
    private static final MavenArtifact DRIVER_ARTIFACT = new MavenArtifact(
        "com.oracle.database.jdbc", "ojdbc11", "23.3.0.23.09"
    );
    
    @Override
    public String getDriverId() {
        return "oracle";
    }
    
    @Override
    public String getDriverClass() {
        return DRIVER_CLASS;
    }
    
    @Override
    public String getSampleUrl() {
        return "jdbc:oracle:thin:@{host}:{port}:{sid}";
    }
    
    @Override
    public int getDefaultPort() {
        return 1521;
    }
    
    @Override
    public String getDefaultDatabase() {
        return "ORCL";
    }
    
    @Override
    public String getDefaultUser() {
        return "system";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(DRIVER_ARTIFACT);
    }
    
    @Override
    public Driver loadDriver(Path driverPath) throws Exception {
        Path jarPath = driverPath.resolve(DRIVER_ARTIFACT.toFileName());
        
        if (!Files.exists(jarPath)) {
            log.warn("Oracle driver JAR not found at: {}", jarPath);
            try {
                Class<?> driverClass = Class.forName(DRIVER_CLASS);
                return (Driver) driverClass.getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("Oracle driver not found. Please download: " + 
                    DRIVER_ARTIFACT.toMavenCentralUrl());
            }
        }
        
        URL[] urls = { jarPath.toUri().toURL() };
        URLClassLoader classLoader = new URLClassLoader(urls, getClass().getClassLoader());
        
        Class<?> driverClass = classLoader.loadClass(DRIVER_CLASS);
        Driver driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
        
        log.info("Loaded Oracle driver v{}.{} from {}", 
            driver.getMajorVersion(), driver.getMinorVersion(), jarPath);
        
        return driver;
    }
    
    @Override
    public Map<String, Object> getDefaultProperties() {
        return Map.of(
            "oracle.net.CONNECT_TIMEOUT", "20000",
            "oracle.jdbc.ReadTimeout", "0",
            "oracle.net.keepAlive", "true",
            "v$session.program", "DBear"
        );
    }
}

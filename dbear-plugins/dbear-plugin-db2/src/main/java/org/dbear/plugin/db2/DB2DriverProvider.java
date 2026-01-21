package org.dbear.plugin.db2;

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

public class DB2DriverProvider implements DriverProvider {
    private static final Logger log = LoggerFactory.getLogger(DB2DriverProvider.class);
    
    private static final String DRIVER_CLASS = "com.ibm.db2.jcc.DB2Driver";
    private static final MavenArtifact DRIVER_ARTIFACT = new MavenArtifact(
        "com.ibm.db2", "jcc", "11.5.9.0"
    );
    
    @Override
    public String getDriverId() {
        return "db2";
    }
    
    @Override
    public String getDriverClass() {
        return DRIVER_CLASS;
    }
    
    @Override
    public String getSampleUrl() {
        return "jdbc:db2://{host}:{port}/{database}";
    }
    
    @Override
    public int getDefaultPort() {
        return 50000;
    }
    
    @Override
    public String getDefaultDatabase() {
        return "SAMPLE";
    }
    
    @Override
    public String getDefaultUser() {
        return "db2inst1";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(DRIVER_ARTIFACT);
    }
    
    @Override
    public Driver loadDriver(Path driverPath) throws Exception {
        Path jarPath = driverPath.resolve(DRIVER_ARTIFACT.toFileName());
        
        if (!Files.exists(jarPath)) {
            log.warn("DB2 driver JAR not found at: {}", jarPath);
            try {
                Class<?> driverClass = Class.forName(DRIVER_CLASS);
                return (Driver) driverClass.getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                throw new RuntimeException("DB2 driver not found. Please download: " + 
                    DRIVER_ARTIFACT.toMavenCentralUrl());
            }
        }
        
        URL[] urls = { jarPath.toUri().toURL() };
        URLClassLoader classLoader = new URLClassLoader(urls, getClass().getClassLoader());
        
        Class<?> driverClass = classLoader.loadClass(DRIVER_CLASS);
        Driver driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
        
        log.info("Loaded DB2 driver v{}.{} from {}", 
            driver.getMajorVersion(), driver.getMinorVersion(), jarPath);
        
        return driver;
    }
    
    @Override
    public Map<String, Object> getDefaultProperties() {
        return Map.of(
            "loginTimeout", "20",
            "commandTimeout", "0",
            "retrieveMessagesFromServerOnGetMessage", "true",
            "clientProgramName", "DBear"
        );
    }
}

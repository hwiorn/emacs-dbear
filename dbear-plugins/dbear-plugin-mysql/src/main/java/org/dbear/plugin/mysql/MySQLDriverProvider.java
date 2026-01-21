package org.dbear.plugin.mysql;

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

/**
 * MySQL/MariaDB JDBC driver provider.
 * Supports both MySQL Connector/J and MariaDB Connector/J.
 */
public class MySQLDriverProvider implements DriverProvider {
    private static final Logger log = LoggerFactory.getLogger(MySQLDriverProvider.class);
    
    private static final String MYSQL_DRIVER_CLASS = "com.mysql.cj.jdbc.Driver";
    private static final String MARIADB_DRIVER_CLASS = "org.mariadb.jdbc.Driver";
    
    private static final MavenArtifact MYSQL_DRIVER_ARTIFACT = new MavenArtifact(
        "com.mysql", "mysql-connector-j", "8.2.0"
    );
    
    private static final MavenArtifact MARIADB_DRIVER_ARTIFACT = new MavenArtifact(
        "org.mariadb.jdbc", "mariadb-java-client", "3.3.2"
    );
    
    private final boolean useMariaDbDriver;
    
    public MySQLDriverProvider() {
        this(false);
    }
    
    public MySQLDriverProvider(boolean useMariaDbDriver) {
        this.useMariaDbDriver = useMariaDbDriver;
    }
    
    @Override
    public String getDriverId() {
        return useMariaDbDriver ? "mariadb" : "mysql";
    }
    
    @Override
    public String getDriverClass() {
        return useMariaDbDriver ? MARIADB_DRIVER_CLASS : MYSQL_DRIVER_CLASS;
    }
    
    @Override
    public String getSampleUrl() {
        if (useMariaDbDriver) {
            return "jdbc:mariadb://{host}:{port}/{database}";
        }
        return "jdbc:mysql://{host}:{port}/{database}";
    }
    
    @Override
    public int getDefaultPort() {
        return 3306;
    }
    
    @Override
    public String getDefaultDatabase() {
        return "";
    }
    
    @Override
    public String getDefaultUser() {
        return "root";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return useMariaDbDriver 
            ? List.of(MARIADB_DRIVER_ARTIFACT) 
            : List.of(MYSQL_DRIVER_ARTIFACT);
    }
    
    @Override
    public Driver loadDriver(Path driverPath) throws Exception {
        MavenArtifact artifact = useMariaDbDriver ? MARIADB_DRIVER_ARTIFACT : MYSQL_DRIVER_ARTIFACT;
        String driverClass = getDriverClass();
        
        Path jarPath = driverPath.resolve(artifact.toFileName());
        
        if (!Files.exists(jarPath)) {
            log.warn("{} driver JAR not found at: {}", getDriverId(), jarPath);
            // Try to load from classpath
            try {
                Class<?> clazz = Class.forName(driverClass);
                return (Driver) clazz.getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                throw new RuntimeException(getDriverId() + " driver not found. Please download: " + 
                    artifact.toMavenCentralUrl());
            }
        }
        
        URL[] urls = { jarPath.toUri().toURL() };
        URLClassLoader classLoader = new URLClassLoader(urls, getClass().getClassLoader());
        
        Class<?> clazz = classLoader.loadClass(driverClass);
        Driver driver = (Driver) clazz.getDeclaredConstructor().newInstance();
        
        log.info("Loaded {} driver v{}.{} from {}", 
            getDriverId(), driver.getMajorVersion(), driver.getMinorVersion(), jarPath);
        
        return driver;
    }
    
    @Override
    public Map<String, String> getDefaultProperties() {
        if (useMariaDbDriver) {
            return Map.of(
                "connectTimeout", "20000",
                "socketTimeout", "0",
                "autoReconnect", "true",
                "useServerPrepStmts", "true"
            );
        }
        return Map.of(
            "connectTimeout", "20000",
            "socketTimeout", "0",
            "autoReconnect", "true",
            "useSSL", "false",
            "allowPublicKeyRetrieval", "true",
            "serverTimezone", "UTC",
            "useServerPrepStmts", "true",
            "cachePrepStmts", "true"
        );
    }
}

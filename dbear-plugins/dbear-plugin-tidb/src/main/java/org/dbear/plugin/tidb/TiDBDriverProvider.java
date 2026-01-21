package org.dbear.plugin.tidb;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

/**
 * Driver provider for TiDB.
 * TiDB uses the MySQL protocol, so it can use the MySQL JDBC driver.
 */
public class TiDBDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "tidb";
    }
    
    @Override
    public String getDriverClassName() {
        return "com.mysql.cj.jdbc.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:com.mysql:mysql-connector-j:8.2.0"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:mysql://localhost:4000/";
    }
    
    @Override
    public int getDefaultPort() {
        return 4000;  // TiDB default port
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("useSSL", "false");
        props.setProperty("allowPublicKeyRetrieval", "true");
        props.setProperty("serverTimezone", "UTC");
        props.setProperty("useServerPrepStmts", "true");
        props.setProperty("cachePrepStmts", "true");
        return props;
    }
    
    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }
    
    @Override
    public boolean acceptsUrl(String jdbcUrl) {
        if (jdbcUrl == null) return false;
        // TiDB uses MySQL protocol, check for port 4000 or tidb in URL
        return jdbcUrl.startsWith("jdbc:mysql:") && 
               (jdbcUrl.contains(":4000") || jdbcUrl.toLowerCase().contains("tidb"));
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

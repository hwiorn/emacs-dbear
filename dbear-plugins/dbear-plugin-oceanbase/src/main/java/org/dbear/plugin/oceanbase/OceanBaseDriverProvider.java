package org.dbear.plugin.oceanbase;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class OceanBaseDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "oceanbase";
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
        return "jdbc:mysql://localhost:2881/";
    }
    
    @Override
    public int getDefaultPort() {
        return 2881;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("useSSL", "false");
        props.setProperty("allowPublicKeyRetrieval", "true");
        props.setProperty("serverTimezone", "UTC");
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
        return jdbcUrl.startsWith("jdbc:mysql:") && 
               (jdbcUrl.contains(":2881") || jdbcUrl.toLowerCase().contains("oceanbase"));
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

package org.dbear.plugin.cockroachdb;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class CockroachDBDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "cockroachdb";
    }
    
    @Override
    public String getDriverClassName() {
        return "org.postgresql.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:org.postgresql:postgresql:42.7.1"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:postgresql://localhost:26257/defaultdb?sslmode=disable";
    }
    
    @Override
    public int getDefaultPort() {
        return 26257;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("sslmode", "disable");
        props.setProperty("ApplicationName", "DBear");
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
        return jdbcUrl.contains(":26257") || 
               jdbcUrl.contains("cockroachdb") ||
               jdbcUrl.contains("cockroachlabs");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

package org.dbear.plugin.yugabytedb;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class YugabyteDBDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "yugabytedb";
    }
    
    @Override
    public String getDriverClassName() {
        return "com.yugabyte.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:com.yugabyte:jdbc-yugabytedb:42.3.5-yb-4"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:yugabytedb://localhost:5433/yugabyte";
    }
    
    @Override
    public int getDefaultPort() {
        return 5433;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("load-balance", "true");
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
        return jdbcUrl.startsWith("jdbc:yugabytedb:") ||
               (jdbcUrl.startsWith("jdbc:postgresql:") && jdbcUrl.contains(":5433"));
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

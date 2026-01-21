package org.dbear.plugin.h2;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class H2DriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "h2";
    }
    
    @Override
    public String getDriverClassName() {
        return "org.h2.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:com.h2database:h2:2.2.224"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:h2:~/test";
    }
    
    @Override
    public int getDefaultPort() {
        return 9092;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("MODE", "PostgreSQL");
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
        return jdbcUrl.startsWith("jdbc:h2:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

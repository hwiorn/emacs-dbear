package org.dbear.plugin.derby;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class DerbyDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "derby";
    }
    
    @Override
    public String getDriverClassName() {
        return "org.apache.derby.jdbc.EmbeddedDriver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:org.apache.derby:derby:10.16.1.1",
            "maven:org.apache.derby:derbytools:10.16.1.1"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:derby:mydb;create=true";
    }
    
    @Override
    public int getDefaultPort() {
        return 1527;
    }
    
    @Override
    public Properties getDefaultProperties() {
        return new Properties();
    }
    
    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }
    
    @Override
    public boolean acceptsUrl(String jdbcUrl) {
        if (jdbcUrl == null) return false;
        return jdbcUrl.startsWith("jdbc:derby:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

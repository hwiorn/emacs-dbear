package org.dbear.plugin.mariadb;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class MariaDBDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "mariadb";
    }
    
    @Override
    public String getDriverClassName() {
        return "org.mariadb.jdbc.Driver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:org.mariadb.jdbc:mariadb-java-client:3.3.2"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:mariadb://localhost:3306/";
    }
    
    @Override
    public int getDefaultPort() {
        return 3306;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("useSSL", "false");
        props.setProperty("allowPublicKeyRetrieval", "true");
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
        return jdbcUrl.startsWith("jdbc:mariadb:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

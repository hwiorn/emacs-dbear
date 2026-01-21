package org.dbear.plugin.cubrid;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class CUBRIDDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "cubrid";
    }
    
    @Override
    public String getDriverClassName() {
        return "cubrid.jdbc.driver.CUBRIDDriver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:cubrid:cubrid-jdbc:11.0.0"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:cubrid:localhost:33000:demodb:::";
    }
    
    @Override
    public int getDefaultPort() {
        return 33000;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("charset", "UTF-8");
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
        return jdbcUrl.toLowerCase().startsWith("jdbc:cubrid:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

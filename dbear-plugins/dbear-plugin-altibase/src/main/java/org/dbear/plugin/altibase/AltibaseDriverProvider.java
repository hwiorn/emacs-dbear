package org.dbear.plugin.altibase;

import org.dbear.plugin.DriverProvider;

import java.sql.Driver;
import java.util.List;
import java.util.Properties;

public class AltibaseDriverProvider implements DriverProvider {
    
    @Override
    public String getDriverId() {
        return "altibase";
    }
    
    @Override
    public String getDriverClassName() {
        return "Altibase.jdbc.driver.AltibaseDriver";
    }
    
    @Override
    public List<String> getDriverJarUrls() {
        return List.of(
            "maven:com.altibase:altibase-jdbc:7.1.0"
        );
    }
    
    @Override
    public String getDefaultUrl() {
        return "jdbc:Altibase://localhost:20300/mydb";
    }
    
    @Override
    public int getDefaultPort() {
        return 20300;
    }
    
    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("encoding", "UTF-8");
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
        return jdbcUrl.toLowerCase().startsWith("jdbc:altibase:");
    }
    
    @Override
    public String normalizeUrl(String jdbcUrl) {
        return jdbcUrl;
    }
}

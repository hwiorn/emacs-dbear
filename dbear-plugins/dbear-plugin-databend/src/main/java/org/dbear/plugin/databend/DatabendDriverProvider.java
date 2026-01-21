package org.dbear.plugin.databend;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class DatabendDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.databend.jdbc.DatabendDriver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:databend://%s:%d/%s", host, actualPort, database);
    }

    @Override
    public int getDefaultPort() {
        return 8000;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("ssl", "false");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:databend:");
    }
}

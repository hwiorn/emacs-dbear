package org.dbear.plugin.ocient;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class OcientDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.ocient.jdbc.OcientDriver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:ocient://%s:%d/%s", host, actualPort, database);
    }

    @Override
    public int getDefaultPort() {
        return 4050;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("handshakeTimeout", "30000");
        props.setProperty("networkTimeout", "0");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:ocient:");
    }
}

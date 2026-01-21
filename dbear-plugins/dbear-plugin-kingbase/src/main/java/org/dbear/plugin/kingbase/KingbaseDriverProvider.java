package org.dbear.plugin.kingbase;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class KingbaseDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.kingbase8.Driver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:kingbase8://%s:%d/%s", host, actualPort, database);
    }

    @Override
    public int getDefaultPort() {
        return 54321;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("characterEncoding", "UTF-8");
        props.setProperty("useUnicode", "true");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:kingbase8:");
    }
}

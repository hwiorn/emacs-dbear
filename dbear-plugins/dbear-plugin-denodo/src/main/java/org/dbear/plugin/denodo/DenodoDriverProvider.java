package org.dbear.plugin.denodo;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class DenodoDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.denodo.vdp.jdbc.Driver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:vdb://%s:%d/%s", host, actualPort, database);
    }

    @Override
    public int getDefaultPort() {
        return 9999;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("queryTimeout", "0");
        props.setProperty("chunkTimeout", "90000");
        props.setProperty("chunkSize", "1000");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:vdb:");
    }
}

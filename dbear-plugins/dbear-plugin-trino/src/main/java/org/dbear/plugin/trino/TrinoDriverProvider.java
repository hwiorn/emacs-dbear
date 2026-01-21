package org.dbear.plugin.trino;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class TrinoDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "io.trino.jdbc.TrinoDriver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        String catalog = database != null ? "/" + database : "";
        return String.format("jdbc:trino://%s:%d%s", host, actualPort, catalog);
    }

    @Override
    public int getDefaultPort() {
        return 8080;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("SSL", "false");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && (url.startsWith("jdbc:trino:") || url.startsWith("jdbc:presto:"));
    }
}

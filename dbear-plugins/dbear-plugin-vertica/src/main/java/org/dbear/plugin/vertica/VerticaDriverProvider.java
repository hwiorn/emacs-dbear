package org.dbear.plugin.vertica;

import org.dbear.plugin.api.DriverProvider;
import java.sql.Driver;
import java.util.Properties;

public class VerticaDriverProvider implements DriverProvider {
    @Override public String getDriverClassName() { return "com.vertica.jdbc.Driver"; }
    @Override public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:vertica://%s:%d/%s", host, actualPort, database != null ? database : "");
    }
    @Override public int getDefaultPort() { return 5433; }
    @Override public Properties getDefaultProperties() { Properties p = new Properties(); p.setProperty("ConnectionLoadBalance", "1"); return p; }
    @Override public Driver loadDriver() throws Exception { return (Driver) Class.forName(getDriverClassName()).getDeclaredConstructor().newInstance(); }
    @Override public boolean acceptsUrl(String url) { return url != null && url.startsWith("jdbc:vertica:"); }
}

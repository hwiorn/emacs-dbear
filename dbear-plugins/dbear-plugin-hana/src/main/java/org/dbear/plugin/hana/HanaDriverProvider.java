package org.dbear.plugin.hana;

import org.dbear.plugin.api.DriverProvider;
import java.sql.Driver;
import java.util.Properties;

public class HanaDriverProvider implements DriverProvider {
    @Override public String getDriverClassName() { return "com.sap.db.jdbc.Driver"; }
    @Override public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:sap://%s:%d/?databaseName=%s", host, actualPort, database != null ? database : "");
    }
    @Override public int getDefaultPort() { return 30015; }
    @Override public Properties getDefaultProperties() { Properties p = new Properties(); p.setProperty("reconnect", "true"); return p; }
    @Override public Driver loadDriver() throws Exception { return (Driver) Class.forName(getDriverClassName()).getDeclaredConstructor().newInstance(); }
    @Override public boolean acceptsUrl(String url) { return url != null && url.startsWith("jdbc:sap:"); }
}

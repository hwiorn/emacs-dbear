package org.dbear.plugin.teradata;

import org.dbear.plugin.api.DriverProvider;
import java.sql.Driver;
import java.util.Properties;

public class TeradataDriverProvider implements DriverProvider {
    @Override public String getDriverClassName() { return "com.teradata.jdbc.TeraDriver"; }
    @Override public String getDefaultUrl(String host, int port, String database) { return String.format("jdbc:teradata://%s/DATABASE=%s", host, database != null ? database : "DBC"); }
    @Override public int getDefaultPort() { return 1025; }
    @Override public Properties getDefaultProperties() { Properties p = new Properties(); p.setProperty("CHARSET", "UTF8"); return p; }
    @Override public Driver loadDriver() throws Exception { return (Driver) Class.forName(getDriverClassName()).getDeclaredConstructor().newInstance(); }
    @Override public boolean acceptsUrl(String url) { return url != null && url.startsWith("jdbc:teradata:"); }
}

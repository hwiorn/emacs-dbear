package org.dbear.plugin.informix;

import org.dbear.plugin.api.DriverProvider;
import java.sql.Driver;
import java.util.Properties;

public class InformixDriverProvider implements DriverProvider {
    @Override public String getDriverClassName() { return "com.informix.jdbc.IfxDriver"; }
    @Override public String getDefaultUrl(String host, int port, String database) {
        int actualPort = (port > 0) ? port : getDefaultPort();
        return String.format("jdbc:informix-sqli://%s:%d/%s:INFORMIXSERVER=ol_informix", host, actualPort, database);
    }
    @Override public int getDefaultPort() { return 9088; }
    @Override public Properties getDefaultProperties() { Properties p = new Properties(); p.setProperty("NEWCODESET", "UTF-8,utf8,57372"); return p; }
    @Override public Driver loadDriver() throws Exception { return (Driver) Class.forName(getDriverClassName()).getDeclaredConstructor().newInstance(); }
    @Override public boolean acceptsUrl(String url) { return url != null && url.startsWith("jdbc:informix-sqli:"); }
}

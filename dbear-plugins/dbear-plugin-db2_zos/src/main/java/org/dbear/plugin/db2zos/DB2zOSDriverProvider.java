package org.dbear.plugin.db2zos;

import org.dbear.plugin.api.DriverInfo;
import org.dbear.plugin.api.DriverProvider;
import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.Extension;

import java.util.Map;

@Extension
public class DB2zOSDriverProvider implements DriverProvider {

    @Override
    public String getDriverId() {
        return "db2zos";
    }

    @Override
    public DriverInfo getDriverInfo() {
        return DriverInfo.builder()
            .id("db2zos")
            .name("DB2zOS")
            .driverClass("com.ibm.db2.jcc.DB2Driver")
            .defaultPort(446)
            .urlTemplate("jdbc:db2://{host}:{port}/{database}")
            .sampleUrl("jdbc:db2://localhost:446/mydb")
            .category("Enterprise")
            .supportsSchemas(true)
            .supportsCatalogs(false)
            .build();
    }

    @Override
    public String buildJdbcUrl(Map<String, String> params) {
        DriverInfo info = getDriverInfo();
        String host = params.getOrDefault("host", "localhost");
        String port = params.getOrDefault("port", String.valueOf(info.getDefaultPort()));
        String database = params.getOrDefault("database", info.getDefaultDatabase());
        
        return info.getUrlTemplate()
            .replace("{host}", host)
            .replace("{port}", port)
            .replace("{database}", database);
    }
}

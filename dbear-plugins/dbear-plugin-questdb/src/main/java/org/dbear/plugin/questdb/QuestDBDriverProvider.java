package org.dbear.plugin.questdb;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class QuestDBDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "questdb";
    }

    @Override
    public String getDriverName() {
        return "QuestDB";
    }

    @Override
    public String getDriverClassName() {
        return "org.postgresql.Driver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:postgresql://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 8812;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:postgresql://localhost:8812/qdb";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.postgresql:postgresql:RELEASE[42.7.2]"
        };
    }
}

package org.dbear.plugin.mongodb;

import org.dbear.plugin.api.DriverProvider;
import org.pf4j.Extension;

@Extension
public class MongoDBDriverProvider implements DriverProvider {
    @Override
    public String getDriverId() {
        return "mongodb";
    }

    @Override
    public String getDriverName() {
        return "MongoDB";
    }

    @Override
    public String getDriverClassName() {
        return "com.mongodb.jdbc.MongoDriver";
    }

    @Override
    public String getUrlTemplate() {
        return "jdbc:mongodb://{host}:{port}/{database}";
    }

    @Override
    public int getDefaultPort() {
        return 27017;
    }

    @Override
    public String getSampleUrl() {
        return "jdbc:mongodb://localhost:27017/test";
    }

    @Override
    public String[] getMavenCoordinates() {
        return new String[]{
            "org.mongodb:mongodb-jdbc:RELEASE[2.1.0]"
        };
    }
}

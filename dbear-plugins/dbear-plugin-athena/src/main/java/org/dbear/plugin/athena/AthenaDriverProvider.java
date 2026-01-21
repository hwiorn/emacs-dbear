package org.dbear.plugin.athena;

import org.dbear.plugin.api.DriverProvider;

import java.sql.Driver;
import java.util.Properties;

public class AthenaDriverProvider implements DriverProvider {

    @Override
    public String getDriverClassName() {
        return "com.simba.athena.jdbc.Driver";
    }

    @Override
    public String getDefaultUrl(String host, int port, String database) {
        return String.format("jdbc:awsathena://athena.%s.amazonaws.com:443", 
            host != null ? host : "us-east-1");
    }

    @Override
    public int getDefaultPort() {
        return 443;
    }

    @Override
    public Properties getDefaultProperties() {
        Properties props = new Properties();
        props.setProperty("S3OutputLocation", "s3://aws-athena-query-results/");
        props.setProperty("AwsCredentialsProviderClass", "com.simba.athena.amazonaws.auth.DefaultAWSCredentialsProviderChain");
        return props;
    }

    @Override
    public Driver loadDriver() throws Exception {
        Class<?> driverClass = Class.forName(getDriverClassName());
        return (Driver) driverClass.getDeclaredConstructor().newInstance();
    }

    @Override
    public boolean acceptsUrl(String url) {
        return url != null && url.startsWith("jdbc:awsathena:");
    }
}

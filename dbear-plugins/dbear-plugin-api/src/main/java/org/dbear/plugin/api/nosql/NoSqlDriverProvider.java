package org.dbear.plugin.api.nosql;

import org.dbear.plugin.api.MavenArtifact;
import org.pf4j.ExtensionPoint;

import java.util.List;
import java.util.Map;

public interface NoSqlDriverProvider extends ExtensionPoint {
    
    String getDriverId();
    
    String getDriverName();
    
    NoSqlCategory getCategory();
    
    List<MavenArtifact> getMavenArtifacts();
    
    int getDefaultPort();
    
    String getUrlTemplate();
    
    NoSqlConnection connect(String url, String user, String password,
                           Map<String, String> properties) throws NoSqlException;
    
    default boolean testConnection(String url, String user, String password,
                                   Map<String, String> properties) {
        try (NoSqlConnection conn = connect(url, user, password, properties)) {
            conn.ping();
            return true;
        } catch (Exception e) {
            return false;
        }
    }
    
    default String buildUrl(Map<String, String> params) {
        String template = getUrlTemplate();
        String host = params.getOrDefault("host", "localhost");
        String port = params.getOrDefault("port", String.valueOf(getDefaultPort()));
        String database = params.getOrDefault("database", "");
        
        return template
            .replace("{host}", host)
            .replace("{port}", port)
            .replace("{database}", database);
    }
}

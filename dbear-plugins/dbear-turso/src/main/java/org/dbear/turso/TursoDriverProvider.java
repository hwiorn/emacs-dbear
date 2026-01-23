package org.dbear.turso;

import org.dbear.plugin.api.MavenArtifact;
import org.dbear.plugin.api.nosql.NoSqlConnection;
import org.dbear.plugin.api.nosql.NoSqlException;
import org.dbear.plugin.api.nosql.turso.*;
import org.pf4j.Extension;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Extension
public class TursoDriverProvider implements TursoProvider {
    
    @Override
    public String getDriverId() {
        return "turso";
    }
    
    @Override
    public String getDriverName() {
        return "Turso";
    }
    
    @Override
    public List<MavenArtifact> getMavenArtifacts() {
        return List.of(
            new MavenArtifact("com.dbeaver.jdbc", "com.dbeaver.jdbc.driver.libsql", "1.0.4"),
            new MavenArtifact("com.squareup.okhttp3", "okhttp", "4.12.0"),
            new MavenArtifact("com.fasterxml.jackson.core", "jackson-databind", "2.17.0")
        );
    }
    
    @Override
    public int getDefaultPort() {
        return 443;
    }
    
    @Override
    public String getUrlTemplate() {
        return "libsql://{host}";
    }
    
    @Override
    public NoSqlConnection connect(String url, String user, String password,
                                   Map<String, String> properties) throws NoSqlException {
        String organization = properties.getOrDefault("organization", user);
        if (organization == null || organization.isEmpty()) {
            throw new NoSqlException("INVALID_CONFIG", "Organization is required");
        }
        if (password == null || password.isEmpty()) {
            throw new NoSqlException("INVALID_CONFIG", "API token is required");
        }
        
        TursoConnection conn = new TursoConnection(password, organization);
        conn.ping();
        return conn;
    }
    
    private TursoConnection getConnection(NoSqlConnection conn) throws NoSqlException {
        if (!(conn instanceof TursoConnection)) {
            throw new NoSqlException("INVALID_CONNECTION", "Expected TursoConnection");
        }
        return (TursoConnection) conn;
    }
    
    @Override
    public List<TursoDatabaseInfo> listDatabases(NoSqlConnection conn) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        JsonNode response = tc.get("/organizations/" + tc.getOrganization() + "/databases");
        
        List<TursoDatabaseInfo> databases = new ArrayList<>();
        JsonNode dbs = response.get("databases");
        if (dbs != null && dbs.isArray()) {
            for (JsonNode db : dbs) {
                databases.add(parseDatabaseInfo(db));
            }
        }
        return databases;
    }
    
    @Override
    public TursoDatabaseInfo getDatabaseInfo(NoSqlConnection conn, String database) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        JsonNode response = tc.get("/organizations/" + tc.getOrganization() + "/databases/" + database);
        return parseDatabaseInfo(response.get("database"));
    }
    
    @Override
    public TursoDatabaseInfo createDatabase(NoSqlConnection conn, String name, String group,
                                            String region) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        if (group != null) body.put("group", group);
        if (region != null) body.put("location", region);
        
        JsonNode response = tc.post("/organizations/" + tc.getOrganization() + "/databases", body);
        return parseDatabaseInfo(response.get("database"));
    }
    
    @Override
    public void deleteDatabase(NoSqlConnection conn, String database) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        tc.delete("/organizations/" + tc.getOrganization() + "/databases/" + database);
    }
    
    @Override
    public List<TursoGroupInfo> listGroups(NoSqlConnection conn) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        JsonNode response = tc.get("/organizations/" + tc.getOrganization() + "/groups");
        
        List<TursoGroupInfo> groups = new ArrayList<>();
        JsonNode grps = response.get("groups");
        if (grps != null && grps.isArray()) {
            for (JsonNode g : grps) {
                groups.add(parseGroupInfo(g));
            }
        }
        return groups;
    }
    
    @Override
    public TursoGroupInfo createGroup(NoSqlConnection conn, String name, String primaryRegion,
                                      List<String> replicaRegions) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        Map<String, Object> body = new HashMap<>();
        body.put("name", name);
        body.put("location", primaryRegion);
        
        JsonNode response = tc.post("/organizations/" + tc.getOrganization() + "/groups", body);
        TursoGroupInfo group = parseGroupInfo(response.get("group"));
        
        if (replicaRegions != null) {
            for (String region : replicaRegions) {
                tc.post("/organizations/" + tc.getOrganization() + "/groups/" + name + "/locations/" + region, null);
            }
        }
        
        return group;
    }
    
    @Override
    public void deleteGroup(NoSqlConnection conn, String group) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        tc.delete("/organizations/" + tc.getOrganization() + "/groups/" + group);
    }
    
    @Override
    public List<TursoLocationInfo> listLocations(NoSqlConnection conn) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        JsonNode response = tc.get("/locations");
        
        List<TursoLocationInfo> locations = new ArrayList<>();
        JsonNode locs = response.get("locations");
        if (locs != null && locs.isObject()) {
            var fields = locs.fields();
            while (fields.hasNext()) {
                var entry = fields.next();
                locations.add(new TursoLocationInfo(entry.getKey(), entry.getValue().asText()));
            }
        }
        return locations;
    }
    
    @Override
    public List<TursoReplicaInfo> listReplicas(NoSqlConnection conn, String database) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        JsonNode response = tc.get("/organizations/" + tc.getOrganization() + "/databases/" + database + "/instances");
        
        List<TursoReplicaInfo> replicas = new ArrayList<>();
        JsonNode instances = response.get("instances");
        if (instances != null && instances.isArray()) {
            for (JsonNode inst : instances) {
                replicas.add(new TursoReplicaInfo(
                    inst.path("region").asText(),
                    inst.path("hostname").asText(),
                    inst.path("type").asText(),
                    0, 0
                ));
            }
        }
        return replicas;
    }
    
    @Override
    public TursoReplicaInfo addReplica(NoSqlConnection conn, String database, String region) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        TursoDatabaseInfo dbInfo = getDatabaseInfo(conn, database);
        
        tc.post("/organizations/" + tc.getOrganization() + "/groups/" + dbInfo.group() + "/locations/" + region, null);
        
        return new TursoReplicaInfo(region, "", "creating", 0, 0);
    }
    
    @Override
    public void removeReplica(NoSqlConnection conn, String database, String region) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        TursoDatabaseInfo dbInfo = getDatabaseInfo(conn, database);
        
        tc.delete("/organizations/" + tc.getOrganization() + "/groups/" + dbInfo.group() + "/locations/" + region);
    }
    
    @Override
    public TursoBranchInfo createBranch(NoSqlConnection conn, String database, String branchName) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        Map<String, Object> body = new HashMap<>();
        body.put("name", branchName);
        
        JsonNode response = tc.post("/organizations/" + tc.getOrganization() + "/databases/" + database + "/branches", body);
        JsonNode branch = response.get("database");
        
        return new TursoBranchInfo(
            branch.path("name").asText(),
            database,
            ""
        );
    }
    
    @Override
    public List<TursoBranchInfo> listBranches(NoSqlConnection conn, String database) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        JsonNode response = tc.get("/organizations/" + tc.getOrganization() + "/databases/" + database + "/branches");
        
        List<TursoBranchInfo> branches = new ArrayList<>();
        JsonNode branchList = response.get("databases");
        if (branchList != null && branchList.isArray()) {
            for (JsonNode b : branchList) {
                branches.add(new TursoBranchInfo(
                    b.path("name").asText(),
                    database,
                    ""
                ));
            }
        }
        return branches;
    }
    
    @Override
    public void deleteBranch(NoSqlConnection conn, String database, String branchName) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        tc.delete("/organizations/" + tc.getOrganization() + "/databases/" + branchName);
    }
    
    @Override
    public TursoTokenInfo createToken(NoSqlConnection conn, String database,
                                      String expiration, String authorization) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        StringBuilder path = new StringBuilder();
        path.append("/organizations/").append(tc.getOrganization())
            .append("/databases/").append(database).append("/auth/tokens");
        
        if (expiration != null || authorization != null) {
            path.append("?");
            if (expiration != null) path.append("expiration=").append(expiration);
            if (authorization != null) {
                if (expiration != null) path.append("&");
                path.append("authorization=").append(authorization);
            }
        }
        
        JsonNode response = tc.post(path.toString(), null);
        return new TursoTokenInfo(
            response.path("jwt").asText(),
            ""
        );
    }
    
    @Override
    public void revokeTokens(NoSqlConnection conn, String database) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        tc.post("/organizations/" + tc.getOrganization() + "/databases/" + database + "/auth/rotate", null);
    }
    
    @Override
    public TursoUsageInfo getUsage(NoSqlConnection conn) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        JsonNode response = tc.get("/organizations/" + tc.getOrganization() + "/usage");
        
        JsonNode usage = response.get("organization").get("usage");
        return new TursoUsageInfo(
            tc.getOrganization(),
            null,
            usage.path("rows_read").asLong(),
            usage.path("rows_written").asLong(),
            usage.path("storage_bytes").asLong(),
            usage.path("bytes_synced").asLong(),
            "",
            ""
        );
    }
    
    @Override
    public TursoUsageInfo getDatabaseUsage(NoSqlConnection conn, String database) throws NoSqlException {
        TursoConnection tc = getConnection(conn);
        JsonNode response = tc.get("/organizations/" + tc.getOrganization() + "/databases/" + database + "/usage");
        
        JsonNode usage = response.get("database").get("usage");
        return new TursoUsageInfo(
            tc.getOrganization(),
            database,
            usage.path("rows_read").asLong(),
            usage.path("rows_written").asLong(),
            usage.path("storage_bytes").asLong(),
            usage.path("bytes_synced").asLong(),
            "",
            ""
        );
    }
    
    private TursoDatabaseInfo parseDatabaseInfo(JsonNode db) {
        List<String> regions = new ArrayList<>();
        JsonNode regionsNode = db.get("regions");
        if (regionsNode != null && regionsNode.isArray()) {
            for (JsonNode r : regionsNode) {
                regions.add(r.asText());
            }
        }
        
        return new TursoDatabaseInfo(
            db.path("Name").asText(db.path("name").asText()),
            db.path("DbId").asText(db.path("db_id").asText()),
            db.path("Hostname").asText(db.path("hostname").asText()),
            db.path("group").asText(),
            db.path("primaryRegion").asText(db.path("primary_region").asText()),
            regions,
            db.path("type").asText("regular"),
            db.path("version").asText(),
            db.path("sleeping").asBoolean(false),
            db.path("blocked").asBoolean(false),
            db.path("schema").asText(),
            db.path("allow_attach").asBoolean(false),
            db.path("size_limit").asLong(0)
        );
    }
    
    private TursoGroupInfo parseGroupInfo(JsonNode g) {
        List<String> locations = new ArrayList<>();
        JsonNode locsNode = g.get("locations");
        if (locsNode != null && locsNode.isArray()) {
            for (JsonNode l : locsNode) {
                locations.add(l.asText());
            }
        }
        
        return new TursoGroupInfo(
            g.path("name").asText(),
            g.path("uuid").asText(),
            g.path("primary").asText(),
            locations,
            g.path("archived").asBoolean(false),
            g.path("version").asText()
        );
    }
}

package org.dbear.driver;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.*;
import javax.xml.parsers.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

public class DriverRegistry {
    private static final Logger log = LoggerFactory.getLogger(DriverRegistry.class);

    private final Map<String, DriverDescriptor> drivers = new HashMap<>();
    private final Map<String, Driver> loadedDrivers = new HashMap<>();
    private final Map<String, DriverShim> registeredShims = new HashMap<>();
    private final Map<String, URLClassLoader> driverClassLoaders = new HashMap<>();
    private final Map<String, Long> driverLastUsedMillis = new HashMap<>();
    private Path driverPath;
    private final List<Path> extraDriverPaths = new java.util.concurrent.CopyOnWriteArrayList<>();
    private Path dbeaverPluginsPath;

    public void addDriverSearchPath(Path path) {
        if (path == null) {
            return;
        }
        if (this.driverPath == null) {
            this.driverPath = path;
        } else if (!this.driverPath.equals(path) && !extraDriverPaths.contains(path)) {
            extraDriverPaths.add(path);
        }
    }

    private final java.util.Set<String> pluginRegisteredDriverIds = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public DriverRegistry() {
        registerBuiltinDrivers();
    }

    /**
     * Synchronize SQL drivers provided by PF4J DatabasePlugin and DriverProvider extensions
     * into this registry. Rebuilds plugin-owned registrations cleanly on reload.
     */
    public synchronized void loadPluginDrivers() {
        try {
            // Clear previously plugin-registered drivers and their cached instances before rescanning
            for (String prevId : pluginRegisteredDriverIds) {
                drivers.remove(prevId);
                loadedDrivers.remove(prevId);
                DriverShim prevShim = registeredShims.remove(prevId);
                if (prevShim != null) {
                    try {
                        DriverManager.deregisterDriver(prevShim);
                    } catch (SQLException e) {
                        log.warn("Failed to deregister DriverShim for {}: {}", prevId, e.getMessage());
                    }
                }
                closeDriverClassLoader(prevId);
            }
            pluginRegisteredDriverIds.clear();

            org.pf4j.PluginManager pm = org.dbear.plugin.PluginManagerFactory.getInstance();
            if (pm == null) {
                return;
            }
            int added = 0;
            for (org.dbear.plugin.DatabasePlugin plugin : pm.getExtensions(org.dbear.plugin.DatabasePlugin.class)) {
                org.dbear.plugin.DriverProvider dp = plugin.getDriverProvider();
                if (dp == null || dp.getDriverId() == null || dp.getDriverId().isEmpty()) {
                    continue;
                }
                List<String> coords = dp.getMavenArtifacts() != null
                    ? dp.getMavenArtifacts().stream().map(org.dbear.plugin.MavenArtifact::toCoordinate).toList()
                    : List.of();
                String id = dp.getDriverId();
                String name = (plugin.getName() != null && !plugin.getName().isEmpty()) ? plugin.getName() : id;
                if (!drivers.containsKey(id)) {
                    register(DriverDescriptor.create(
                        id,
                        name,
                        dp.getDriverClass() != null ? dp.getDriverClass() : "",
                        dp.getSampleUrl() != null ? dp.getSampleUrl() : "",
                        dp.getDefaultPort(),
                        coords
                    ));
                    pluginRegisteredDriverIds.add(id);
                    added++;
                }
            }
            for (org.dbear.plugin.DriverProvider dp : pm.getExtensions(org.dbear.plugin.DriverProvider.class)) {
                if (dp == null || dp.getDriverId() == null || dp.getDriverId().isEmpty()) {
                    continue;
                }
                String id = dp.getDriverId();
                if (!drivers.containsKey(id)) {
                    List<String> coords = dp.getMavenArtifacts() != null
                        ? dp.getMavenArtifacts().stream().map(org.dbear.plugin.MavenArtifact::toCoordinate).toList()
                        : List.of();
                    register(DriverDescriptor.create(
                        id,
                        id,
                        dp.getDriverClass() != null ? dp.getDriverClass() : "",
                        dp.getSampleUrl() != null ? dp.getSampleUrl() : "",
                        dp.getDefaultPort(),
                        coords
                    ));
                    pluginRegisteredDriverIds.add(id);
                    added++;
                }
            }
            for (org.dbear.plugin.api.DriverProvider dp : pm.getExtensions(org.dbear.plugin.api.DriverProvider.class)) {
                if (dp == null) {
                    continue;
                }
                org.dbear.plugin.api.DriverInfo info = dp.getDriverInfo();
                if (info == null || info.getId() == null || info.getId().isEmpty()) {
                    continue;
                }
                String id = info.getId();
                if (!drivers.containsKey(id)) {
                    List<String> coords = info.getMavenArtifacts() != null
                        ? info.getMavenArtifacts().stream().map(org.dbear.plugin.api.MavenArtifact::toCoordinate).toList()
                        : List.of();
                    String urlTpl = info.getUrlTemplate() != null && !info.getUrlTemplate().isEmpty()
                        ? info.getUrlTemplate()
                        : (info.getSampleUrl() != null ? info.getSampleUrl() : "");
                    register(DriverDescriptor.create(
                        id,
                        info.getName() != null && !info.getName().isEmpty() ? info.getName() : id,
                        info.getDriverClass() != null ? info.getDriverClass() : "",
                        urlTpl,
                        info.getDefaultPort(),
                        coords
                    ));
                    pluginRegisteredDriverIds.add(id);
                    added++;
                }
            }
            // Also scan plugin.xml inside started PF4J plugin JARs for XML-only SQL plugins
            // and to merge missing Maven coordinates / URL templates onto existing plugin drivers.
            for (org.pf4j.PluginWrapper wrapper : pm.getStartedPlugins()) {
                Path pluginPath = wrapper.getPluginPath();
                if (pluginPath != null && Files.isRegularFile(pluginPath) && pluginPath.toString().endsWith(".jar")) {
                    added += loadDriversFromPluginJarXml(pluginPath);
                }
            }
            if (added > 0) {
                log.info("Registered {} SQL driver(s) from PF4J plugins", added);
            }
        } catch (Exception e) {
            log.warn("Failed to synchronize PF4J SQL drivers: {}", e.getMessage());
        }
    }

    private int loadDriversFromPluginJarXml(Path jarPath) {
        int added = 0;
        try (java.util.jar.JarFile jar = new java.util.jar.JarFile(jarPath.toFile())) {
            java.util.jar.JarEntry entry = jar.getJarEntry("plugin.xml");
            if (entry == null) {
                return 0;
            }
            try (InputStream is = jar.getInputStream(entry)) {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                Document doc = factory.newDocumentBuilder().parse(is);
                NodeList driverNodes = doc.getElementsByTagName("driver");
                for (int i = 0; i < driverNodes.getLength(); i++) {
                    Node node = driverNodes.item(i);
                    if (!(node instanceof Element elem)) continue;
                    String id = elem.getAttribute("id");
                    String className = elem.getAttribute("class");
                    if (id == null || id.isEmpty() || className == null || className.isEmpty()) {
                        continue;
                    }
                    String label = elem.getAttribute("label");
                    if (label == null || label.isEmpty()) label = elem.getAttribute("name");
                    String sampleUrl = elem.getAttribute("sampleURL");
                    if (sampleUrl == null || sampleUrl.isEmpty()) sampleUrl = elem.getAttribute("url-template");
                    String portStr = elem.getAttribute("defaultPort");
                    if (portStr == null || portStr.isEmpty()) portStr = elem.getAttribute("default-port");
                    int port = 0;
                    if (portStr != null && !portStr.isEmpty()) {
                        try { port = Integer.parseInt(portStr.trim()); } catch (NumberFormatException ignored) {}
                    }
                    List<String> coords = new ArrayList<>();
                    NodeList fileNodes = elem.getElementsByTagName("file");
                    for (int j = 0; j < fileNodes.getLength(); j++) {
                        if (fileNodes.item(j) instanceof Element fe) {
                            String pathAttr = fe.getAttribute("path");
                            if (pathAttr != null && pathAttr.startsWith("maven:/")) {
                                coords.add(pathAttr.substring("maven:/".length()));
                            }
                        }
                    }
                    NodeList mavenNodes = elem.getElementsByTagName("maven");
                    for (int j = 0; j < mavenNodes.getLength(); j++) {
                        if (mavenNodes.item(j) instanceof Element me) {
                            String coordAttr = me.getAttribute("coordinates");
                            if (coordAttr != null && !coordAttr.isBlank()) {
                                coords.add(coordAttr.trim());
                            } else {
                                String g = me.getAttribute("group");
                                if (g == null || g.isBlank()) g = me.getAttribute("groupId");
                                String a = me.getAttribute("artifact");
                                if (a == null || a.isBlank()) a = me.getAttribute("artifactId");
                                String v = me.getAttribute("version");
                                if (g != null && !g.isBlank() && a != null && !a.isBlank() && v != null && !v.isBlank()) {
                                    coords.add(g.trim() + ":" + a.trim() + ":" + v.trim());
                                }
                            }
                        }
                    }
                    DriverDescriptor existing = drivers.get(id);
                    if (existing != null) {
                        // Merge missing Maven coordinates / URL template / default port from XML
                        List<String> mergedCoords = (existing.mavenArtifacts() == null || existing.mavenArtifacts().isEmpty())
                            ? coords : existing.mavenArtifacts();
                        String mergedUrl = (existing.urlTemplate() == null || existing.urlTemplate().isEmpty())
                            ? (sampleUrl != null ? sampleUrl : "") : existing.urlTemplate();
                        int mergedPort = existing.defaultPort() > 0 ? existing.defaultPort() : port;
                        if (mergedCoords != existing.mavenArtifacts()
                                || !mergedUrl.equals(existing.urlTemplate())
                                || mergedPort != existing.defaultPort()) {
                            register(DriverDescriptor.create(
                                id, existing.name(), existing.className(), mergedUrl, mergedPort, mergedCoords
                            ));
                        }
                        continue;
                    }
                    register(DriverDescriptor.create(
                        id,
                        label != null && !label.isEmpty() ? label : id,
                        className,
                        sampleUrl != null ? sampleUrl : "",
                        port,
                        coords
                    ));
                    pluginRegisteredDriverIds.add(id);
                    added++;
                }
            }
        } catch (Exception e) {
            log.debug("Could not load plugin.xml from {}: {}", jarPath.getFileName(), e.getMessage());
        }
        return added;
    }

    private void registerBuiltinDrivers() {
        register(DriverDescriptor.create(
            "postgresql",
            "PostgreSQL",
            "org.postgresql.Driver",
            "jdbc:postgresql://{host}:{port}/{database}",
            5432,
            List.of("org.postgresql:postgresql:42.7.2")
        ));

        register(DriverDescriptor.create(
            "mysql",
            "MySQL",
            "com.mysql.cj.jdbc.Driver",
            "jdbc:mysql://{host}:{port}/{database}",
            3306,
            List.of("com.mysql:mysql-connector-j:8.2.0")
        ));

        register(DriverDescriptor.create(
            "mariadb",
            "MariaDB",
            "org.mariadb.jdbc.Driver",
            "jdbc:mariadb://{host}:{port}/{database}",
            3306,
            List.of("org.mariadb.jdbc:mariadb-java-client:3.3.2")
        ));

        register(DriverDescriptor.create(
            "sqlite",
            "SQLite",
            "org.sqlite.JDBC",
            "jdbc:sqlite:{database}",
            0,
            List.of("org.xerial:sqlite-jdbc:3.45.0.0")
        ));

        register(DriverDescriptor.create(
            "h2",
            "H2",
            "org.h2.Driver",
            "jdbc:h2:{database}",
            0,
            List.of("com.h2database:h2:2.2.224")
        ));

        register(DriverDescriptor.create(
            "clickhouse",
            "ClickHouse",
            "com.clickhouse.jdbc.ClickHouseDriver",
            "jdbc:clickhouse://{host}:{port}/{database}",
            8123,
            List.of("com.clickhouse:clickhouse-jdbc:0.6.0", "org.apache.httpcomponents.client5:httpclient5:5.3")
        ));

        register(DriverDescriptor.create(
            "mssql",
            "Microsoft SQL Server",
            "com.microsoft.sqlserver.jdbc.SQLServerDriver",
            "jdbc:sqlserver://{host}:{port};databaseName={database}",
            1433,
            List.of("com.microsoft.sqlserver:mssql-jdbc:12.4.2.jre11")
        ));

        register(DriverDescriptor.create(
            "oracle",
            "Oracle",
            "oracle.jdbc.OracleDriver",
            "jdbc:oracle:thin:@{host}:{port}/{database}",
            1521,
            List.of("com.oracle.database.jdbc:ojdbc11:23.3.0.23.09")
        ));

        register(DriverDescriptor.create(
            "duckdb",
            "DuckDB",
            "org.duckdb.DuckDBDriver",
            "jdbc:duckdb:{database}",
            0,
            List.of("org.duckdb:duckdb_jdbc:0.10.0")
        ));
    }
    
    public void loadDBeaverPlugins(String pluginsPath) {
        this.dbeaverPluginsPath = Paths.get(pluginsPath);
        
        if (!Files.exists(dbeaverPluginsPath)) {
            log.warn("DBeaver plugins path does not exist: {}", pluginsPath);
            return;
        }
        
        DBeaverPluginLoader loader = new DBeaverPluginLoader(dbeaverPluginsPath);
        List<DriverDescriptor> dbeaverDrivers = loader.loadAll();
        
        for (DriverDescriptor driver : dbeaverDrivers) {
            if (!drivers.containsKey(driver.id())) {
                register(driver);
            } else {
                log.debug("Skipping duplicate driver: {}", driver.id());
            }
        }
        
        log.info("Registered {} drivers from DBeaver plugins (total: {})", 
                 dbeaverDrivers.size(), drivers.size());
    }

    public void register(DriverDescriptor descriptor) {
        drivers.put(descriptor.id(), descriptor);
    }

    public DriverDescriptor get(String id) {
        return drivers.get(id);
    }

    public synchronized Collection<DriverDescriptor> list() {
        return new ArrayList<>(drivers.values());
    }

    public void loadDriverDefinitions(String path) {
        this.driverPath = Paths.get(path);
        
        if (!Files.exists(driverPath)) {
            log.warn("Driver path does not exist: {}", path);
            return;
        }

        try (var stream = Files.walk(driverPath)) {
            stream.filter(p -> p.toString().endsWith(".xml"))
                  .forEach(this::loadDriverXml);
        } catch (IOException e) {
            log.error("Failed to load driver definitions", e);
        }
        
        log.info("Driver path set to: {}", driverPath);
    }

    private void loadDriverXml(Path xmlPath) {
        try {
            DocumentBuilder builder = DocumentBuilderFactory.newInstance().newDocumentBuilder();
            Document doc = builder.parse(xmlPath.toFile());

            NodeList driverNodes = doc.getElementsByTagName("driver");
            for (int i = 0; i < driverNodes.getLength(); i++) {
                Element driverEl = (Element) driverNodes.item(i);
                DriverDescriptor descriptor = parseDriver(driverEl);
                register(descriptor);
            }
        } catch (Exception e) {
            log.error("Failed to load driver definition: {}", xmlPath, e);
        }
    }

    private DriverDescriptor parseDriver(Element el) {
        String id = el.getAttribute("id");
        String label = el.getAttribute("label");
        String driverClass = el.getAttribute("class");
        String sampleUrl = el.getAttribute("sampleURL");
        int defaultPort = 0;
        if (el.hasAttribute("defaultPort")) {
            defaultPort = Integer.parseInt(el.getAttribute("defaultPort"));
        }

        List<String> mavenArtifacts = new ArrayList<>();
        NodeList files = el.getElementsByTagName("file");
        for (int i = 0; i < files.getLength(); i++) {
            Element fileEl = (Element) files.item(i);
            if ("jar".equals(fileEl.getAttribute("type"))) {
                String path = fileEl.getAttribute("path");
                if (path.startsWith("maven:")) {
                    mavenArtifacts.add(path.substring(7));
                }
            }
        }

        return DriverDescriptor.create(id, label, driverClass, sampleUrl, defaultPort, mavenArtifacts);
    }

    public void setDriverPath(String path) {
        this.driverPath = Paths.get(path);
    }

    private List<Path> allDriverSearchPaths() {
        List<Path> paths = new ArrayList<>();
        if (driverPath != null) {
            paths.add(driverPath);
        }
        paths.addAll(extraDriverPaths);
        return paths;
    }

    public boolean isDriverAvailable(String driverId) {
        if (loadedDrivers.containsKey(driverId)) {
            return true;
        }
        
        DriverDescriptor desc = drivers.get(driverId);
        if (desc == null) {
            return false;
        }
        
        List<Path> searchPaths = allDriverSearchPaths();
        if (searchPaths.isEmpty()) {
            return false;
        }
        
        for (Path dir : searchPaths) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (var stream = Files.list(dir)) {
                if (stream.anyMatch(p -> p.toString().endsWith(".jar") && matchesDriver(p, driverId))) {
                    return true;
                }
            } catch (IOException ignored) {
            }
        }
        return false;
    }

    public synchronized Driver loadDriver(String driverId) throws Exception {
        if (loadedDrivers.containsKey(driverId)) {
            return loadedDrivers.get(driverId);
        }

        DriverDescriptor desc = drivers.get(driverId);
        if (desc == null) {
            throw new IllegalArgumentException("Unknown driver: " + driverId);
        }

        ClassLoader classLoader = findOrCreateClassLoader(driverId, desc);
        URLClassLoader ownedUrlClassLoader = (classLoader instanceof URLClassLoader ucl) ? ucl : null;
        Driver driver;
        try {
            Class<?> driverClass = classLoader.loadClass(desc.className());
            driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            if (ownedUrlClassLoader != null) {
                try {
                    ownedUrlClassLoader.close();
                } catch (IOException closeErr) {
                    log.warn("Failed to close URLClassLoader after load failure for {}: {}", driverId, closeErr.getMessage());
                }
            }
            throw e;
        }

        DriverShim prevShim = registeredShims.remove(driverId);
        if (prevShim != null) {
            try {
                DriverManager.deregisterDriver(prevShim);
            } catch (SQLException e) {
                log.warn("Failed to deregister previous DriverShim for {}: {}", driverId, e.getMessage());
            }
        }
        closeDriverClassLoader(driverId);
        if (ownedUrlClassLoader != null) {
            driverClassLoaders.put(driverId, ownedUrlClassLoader);
        }

        DriverShim shim = new DriverShim(driver);
        DriverManager.registerDriver(shim);
        registeredShims.put(driverId, shim);

        loadedDrivers.put(driverId, driver);
        driverLastUsedMillis.put(driverId, System.currentTimeMillis());

        String version = driver.getMajorVersion() + "." + driver.getMinorVersion();
        drivers.put(driverId, desc.withLoaded(true, version));

        log.info("Loaded driver: {} v{} ({})", driverId, version, desc.className());
        return driver;
    }

    public record UnloadDriverResult(
        String driverId,
        boolean unloaded,
        boolean inUse,
        boolean classLoaderClosed,
        String message
    ) {}

    public record DriverCacheCleanupResult(
        List<String> deletedFiles,
        long freedBytes,
        List<String> skippedActiveDrivers,
        boolean dryRun
    ) {}

    public record DriverCacheStats(
        String driverPath,
        int totalJars,
        long totalBytes,
        int unusedJars,
        long unusedBytes,
        List<String> loadedDrivers
    ) {}

    private boolean closeDriverClassLoader(String driverId) {
        URLClassLoader cl = driverClassLoaders.remove(driverId);
        if (cl != null) {
            try {
                cl.close();
                log.info("Closed URLClassLoader for driver: {}", driverId);
                return true;
            } catch (IOException e) {
                log.warn("Failed to close URLClassLoader for {}: {}", driverId, e.getMessage());
            }
        }
        return false;
    }

    public synchronized Set<String> getLoadedDriverIds() {
        return new LinkedHashSet<>(loadedDrivers.keySet());
    }

    public synchronized boolean isDriverLoaded(String driverId) {
        return loadedDrivers.containsKey(driverId);
    }

    public synchronized void touchDriver(String driverId) {
        if (driverId != null && !driverId.isBlank()) {
            driverLastUsedMillis.put(driverId, System.currentTimeMillis());
        }
    }

    public synchronized void setDriverLastUsedMillisForTest(String driverId, long epochMillis) {
        if (driverId != null && !driverId.isBlank()) {
            driverLastUsedMillis.put(driverId, epochMillis);
        }
    }

    public synchronized long getDriverIdleSeconds(String driverId) {
        Long lastUsed = driverLastUsedMillis.get(driverId);
        if (lastUsed == null) {
            return Long.MAX_VALUE;
        }
        return Math.max(0L, (System.currentTimeMillis() - lastUsed) / 1000L);
    }

    public synchronized UnloadDriverResult unloadDriver(String driverId, Set<String> activeDriverIds) {
        if (driverId == null || driverId.isBlank()) {
            return new UnloadDriverResult("", false, false, false, "Driver ID is required");
        }
        if (activeDriverIds != null && activeDriverIds.contains(driverId)) {
            return new UnloadDriverResult(driverId, false, true, false,
                "Driver '" + driverId + "' is currently used by an active connection");
        }
        Driver removed = loadedDrivers.remove(driverId);
        driverLastUsedMillis.remove(driverId);
        DriverShim shim = registeredShims.remove(driverId);
        if (shim != null) {
            try {
                DriverManager.deregisterDriver(shim);
            } catch (SQLException e) {
                log.warn("Failed to deregister DriverShim for {}: {}", driverId, e.getMessage());
            }
        }
        boolean closedCl = closeDriverClassLoader(driverId);
        DriverDescriptor desc = drivers.get(driverId);
        if (desc != null && desc.isLoaded()) {
            drivers.put(driverId, desc.withLoaded(false, null));
        }
        if (removed == null && shim == null && !closedCl) {
            return new UnloadDriverResult(driverId, false, false, false,
                "Driver '" + driverId + "' is not currently loaded");
        }
        log.info("Unloaded JDBC driver: {} (classLoaderClosed={})", driverId, closedCl);
        return new UnloadDriverResult(driverId, true, false, closedCl,
            "Unloaded JDBC driver: " + driverId);
    }

    public synchronized List<String> unloadUnusedDrivers(Set<String> activeDriverIds) {
        return unloadUnusedDrivers(activeDriverIds, 0L);
    }

    public synchronized List<String> unloadUnusedDrivers(Set<String> activeDriverIds, long minIdleSeconds) {
        Set<String> active = activeDriverIds != null ? activeDriverIds : Set.of();
        long now = System.currentTimeMillis();
        long thresholdMillis = Math.max(0L, minIdleSeconds) * 1000L;
        List<String> unloaded = new ArrayList<>();
        for (String driverId : new ArrayList<>(loadedDrivers.keySet())) {
            if (active.contains(driverId)) {
                driverLastUsedMillis.put(driverId, now);
                continue;
            }
            if (thresholdMillis > 0L) {
                long lastUsed = driverLastUsedMillis.getOrDefault(driverId, 0L);
                if (now - lastUsed < thresholdMillis) {
                    continue;
                }
            }
            UnloadDriverResult res = unloadDriver(driverId, active);
            if (res.unloaded()) {
                unloaded.add(driverId);
            }
        }
        return unloaded;
    }

    private boolean isJarUsedByAnyDriver(Path jarPath, Set<String> driverIds) {
        if (driverIds == null || driverIds.isEmpty()) {
            return false;
        }
        for (String driverId : driverIds) {
            if (matchesDriver(jarPath, driverId)) {
                return true;
            }
        }
        return false;
    }

    public synchronized DriverCacheCleanupResult cleanupUnusedDriverJars(Set<String> activeDriverIds, boolean dryRun) {
        Set<String> active = activeDriverIds != null ? activeDriverIds : Set.of();
        if (!dryRun) {
            unloadUnusedDrivers(active);
        }
        List<String> deletedFiles = new ArrayList<>();
        long freedBytes = 0L;
        if (driverPath != null && Files.isDirectory(driverPath)) {
            try (var stream = Files.list(driverPath)) {
                List<Path> jars = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .toList();
                for (Path jar : jars) {
                    if (!isJarUsedByAnyDriver(jar, active)) {
                        long size = Files.size(jar);
                        if (!dryRun) {
                            Files.deleteIfExists(jar);
                        }
                        deletedFiles.add(jar.getFileName().toString());
                        freedBytes += size;
                    }
                }
            } catch (IOException e) {
                log.warn("Failed to scan/cleanup driver JARs in {}: {}", driverPath, e.getMessage());
            }
        }
        return new DriverCacheCleanupResult(deletedFiles, freedBytes, new ArrayList<>(active), dryRun);
    }

    public synchronized DriverCacheStats getDriverCacheStats(Set<String> activeDriverIds) {
        Set<String> active = activeDriverIds != null ? activeDriverIds : Set.of();
        int totalJars = 0;
        long totalBytes = 0L;
        int unusedJars = 0;
        long unusedBytes = 0L;
        if (driverPath != null && Files.isDirectory(driverPath)) {
            try (var stream = Files.list(driverPath)) {
                List<Path> jars = stream
                    .filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .toList();
                for (Path jar : jars) {
                    long size = Files.size(jar);
                    totalJars++;
                    totalBytes += size;
                    if (!isJarUsedByAnyDriver(jar, active)) {
                        unusedJars++;
                        unusedBytes += size;
                    }
                }
            } catch (IOException e) {
                log.warn("Failed to compute driver cache stats in {}: {}", driverPath, e.getMessage());
            }
        }
        return new DriverCacheStats(
            driverPath != null ? driverPath.toString() : "",
            totalJars,
            totalBytes,
            unusedJars,
            unusedBytes,
            new ArrayList<>(loadedDrivers.keySet())
        );
    }
    
    private static class DriverShim implements Driver {
        private final Driver delegate;
        
        DriverShim(Driver delegate) {
            this.delegate = delegate;
        }
        
        @Override
        public Connection connect(String url, Properties info) throws SQLException {
            return delegate.connect(url, info);
        }
        
        @Override
        public boolean acceptsURL(String url) throws SQLException {
            return delegate.acceptsURL(url);
        }
        
        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) throws SQLException {
            return delegate.getPropertyInfo(url, info);
        }
        
        @Override
        public int getMajorVersion() {
            return delegate.getMajorVersion();
        }
        
        @Override
        public int getMinorVersion() {
            return delegate.getMinorVersion();
        }
        
        @Override
        public boolean jdbcCompliant() {
            return delegate.jdbcCompliant();
        }
        
        @Override
        public java.util.logging.Logger getParentLogger() {
            return java.util.logging.Logger.getLogger(java.util.logging.Logger.GLOBAL_LOGGER_NAME);
        }
    }

    private ClassLoader findOrCreateClassLoader(String driverId, DriverDescriptor desc) throws Exception {
        List<Path> searchPaths = allDriverSearchPaths();
        if (searchPaths.isEmpty()) {
            return getClass().getClassLoader();
        }

        List<URL> jarUrls = new ArrayList<>();
        for (Path dir : searchPaths) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (var stream = Files.list(dir)) {
                stream.filter(p -> p.toString().endsWith(".jar"))
                      .filter(p -> matchesDriver(p, driverId))
                      .forEach(p -> {
                          try {
                              jarUrls.add(p.toUri().toURL());
                              log.info("Found driver JAR: {}", p);
                          } catch (Exception e) {
                              log.warn("Failed to add JAR: {}", p, e);
                          }
                      });
            }
        }

        if (jarUrls.isEmpty()) {
            log.warn("No JAR files found for driver: {}", driverId);
            return getClass().getClassLoader();
        }

        return new URLClassLoader(jarUrls.toArray(new URL[0]), getClass().getClassLoader());
    }

    private boolean matchesDriver(Path jarPath, String driverId) {
        String fileName = jarPath.getFileName().toString().toLowerCase();
        return switch (driverId) {
            case "sqlite" -> fileName.contains("sqlite");
            case "postgresql" -> fileName.contains("postgresql") || fileName.contains("postgres");
            case "mysql" -> fileName.contains("mysql") && !fileName.contains("mariadb");
            case "mariadb" -> fileName.contains("mariadb");
            case "h2" -> fileName.contains("h2");
            case "duckdb" -> fileName.contains("duckdb");
            case "clickhouse" -> fileName.contains("clickhouse") || fileName.contains("httpclient");
            case "mssql" -> fileName.contains("mssql");
            case "oracle" -> fileName.contains("ojdbc");
            default -> {
                DriverDescriptor desc = drivers.get(driverId);
                if (desc != null && desc.mavenArtifacts() != null && !desc.mavenArtifacts().isEmpty()) {
                    boolean matched = false;
                    for (String coord : desc.mavenArtifacts()) {
                        String[] parts = coord.split(":");
                        if (parts.length >= 2 && !parts[1].isEmpty()
                                && fileName.contains(parts[1].toLowerCase())) {
                            matched = true;
                            break;
                        }
                    }
                    yield matched;
                }
                yield fileName.contains(driverId.toLowerCase());
            }
        };
    }
}

package org.dbear.connection;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.dbear.driver.DriverDescriptor;
import org.dbear.driver.DriverRegistry;
import org.dbear.handler.ConnectionRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.sqlite.JDBC;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

public class ConnectionRegistryDriverSelectionTest {
    private static final String URL = "jdbc:dbear-overlap://localhost/test?token=synthetic-log-marker";
    private final DriverRegistry drivers = new DriverRegistry();
    private final ConnectionRegistry connections = new ConnectionRegistry(drivers);
    private OverlappingDriver first;
    private OverlappingDriver selected;

    @BeforeEach
    void registerCompetingDrivers() throws Exception {
        first = register("first");
        selected = register("selected");
    }

    private OverlappingDriver register(String id) throws Exception {
        drivers.register(DriverDescriptor.create(id, id, OverlappingDriver.class.getName(), URL, 0, List.of()));
        return (OverlappingDriver) drivers.loadDriver(id);
    }

    @AfterEach
    void closeConnectionsAndUnregisterDrivers() {
        connections.closeAll();
        drivers.unloadDriver("first", Set.of());
        drivers.unloadDriver("selected", Set.of());
    }

    private void connect(boolean pooled) throws SQLException {
        connections.connectWithUrl("test", "selected", URL, "localhost", 0, "test", "alice", "example",
            Map.of("pool.enabled", Boolean.toString(pooled), "pool.maxSize", "2", "pool.minIdle", "1",
                "ssh.enabled", "false", "region", "test-region"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void selectedInstanceOpensEveryPhysicalConnection(boolean pooled) throws SQLException {
        connect(pooled);
        if (pooled) {
            // The registry retains the primary lease; a second lease forces another physical connection.
            try (Connection extra = connections.getConnection("test")) {
                assertTrue(extra.isValid(1));
            }
        }
        assertEquals(0, first.calls.size(), "The first registered driver must not receive the selected driver's request");
        assertEquals(pooled ? 2 : 1, selected.calls.size());
        for (Properties call : selected.calls) {
            assertEquals("alice", call.getProperty("user"));
            assertEquals("example", call.getProperty("password"));
            assertEquals("test-region", call.getProperty("region"));
            assertFalse(call.containsKey("ssh.enabled"));
            if (pooled) {
                assertFalse(call.containsKey("pool.enabled"));
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectionDoesNotFallBackToAnotherRegisteredDriver(boolean pooled) {
        selected.reject = true;
        assertThrows(SQLException.class, () -> connect(pooled));
        assertEquals(0, first.calls.size());
        assertFalse(selected.calls.isEmpty());
        assertEquals(0, connections.connectionCount());
        assertEquals(0, connections.pooledConnectionCount());
    }

    @ParameterizedTest
    @CsvSource({
        "false,alice,example", "true,alice,example",
        "false,,", "true,,",
        "false,'',", "true,'',",
        "false,,''", "true,,''"
    })
    void explicitCredentialsWinIndependently(boolean pooled, String user, String password) throws SQLException {
        connections.connectWithUrl("test", "selected", URL, "localhost", 0, "test", user, password,
            Map.of("pool.enabled", Boolean.toString(pooled), "pool.maxSize", "1",
                "user", "property-user", "password", "property-password"));
        Properties call = selected.calls.getFirst();
        assertEquals(user == null ? "property-user" : user, call.getProperty("user"));
        assertEquals(password == null ? "property-password" : password, call.getProperty("password"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void connectionAndTunnelLogsOmitJdbcUrls(boolean pooled) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(ConnectionRegistry.class);
        Level level = logger.getLevel();
        boolean additive = logger.isAdditive();
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);
        try {
            logger.setAdditive(false);
            logger.setLevel(Level.DEBUG);
            connect(pooled);
            var rewrite = ConnectionRegistry.class.getDeclaredMethod("replaceHostPort", String.class, String.class, int.class);
            rewrite.setAccessible(true);
            assertEquals(URL.replace("localhost", "127.0.0.1:9000"),
                rewrite.invoke(connections, URL, "127.0.0.1", 9000));
            assertTrue(events.list.stream().anyMatch(event -> event.getFormattedMessage().contains("selected")));
            for (var event : events.list) {
                String message = event.getFormattedMessage();
                assertFalse(message.contains("jdbc:dbear-overlap") || message.contains("synthetic-log-marker"),
                    "JDBC URL or embedded token exposed in connection log");
            }
        } finally {
            logger.detachAppender(events);
            logger.setLevel(level);
            logger.setAdditive(additive);
            events.stop();
        }
    }

    public static final class OverlappingDriver extends JDBC {
        private final List<Properties> calls = new CopyOnWriteArrayList<>();
        private boolean reject;

        @Override
        public boolean acceptsURL(String url) {
            return URL.equals(url);
        }

        @Override
        public Connection connect(String url, Properties properties) throws SQLException {
            if (!acceptsURL(url)) {
                return null;
            }
            calls.add((Properties) properties.clone());
            properties.remove("region");
            return reject ? null : new JDBC().connect("jdbc:sqlite::memory:", new Properties());
        }
    }
}

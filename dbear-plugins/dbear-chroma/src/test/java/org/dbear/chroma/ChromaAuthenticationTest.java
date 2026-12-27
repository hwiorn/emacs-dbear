package org.dbear.chroma;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@Isolated("Temporarily sets the default SSL context for the loopback HTTPS fixture")
class ChromaAuthenticationTest {
    @Test
    void sendsOnlyTheSelectedSchemeOnEveryRequest(@TempDir Path directory) throws Exception {
        SSLContext original = SSLContext.getDefault();
        SSLContext tls = loopbackTls(directory);
        var requests = new ConcurrentLinkedQueue<Headers>();
        var server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setHttpsConfigurator(new HttpsConfigurator(tls));
        server.createContext("/api/v2/", exchange -> {
            try (exchange) {
                requests.add(exchange.getRequestHeaders());
                String path = exchange.getRequestURI().getPath();
                String body = path.endsWith("/heartbeat") ? "{\"nanosecond heartbeat\":1}" : "[]";
                byte[] bytes = body.getBytes(UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            SSLContext.setDefault(tls);
            String url = "https://127.0.0.1:" + server.getAddress().getPort();
            var provider = new ChromaProvider();
            for (String user : List.of("agent", "")) {
                try (var connection = provider.connect(url, user, "test:only", null)) {
                    provider.listCollections(connection);
                }
                // Heartbeat, initial database check, then a normal collection request.
                assertEquals(3, requests.size());
                for (Headers headers : requests) {
                    if (user.isEmpty()) {
                        assertEquals(List.of("test:only"), headers.get("x-chroma-token"));
                        assertFalse(headers.containsKey("Authorization"));
                    } else {
                        String basic = "Basic " + Base64.getEncoder().encodeToString("agent:test:only".getBytes(UTF_8));
                        assertEquals(List.of(basic), headers.get("Authorization"));
                        assertFalse(headers.containsKey("x-chroma-token"));
                    }
                }
                requests.clear();
            }
        } finally {
            SSLContext.setDefault(original);
            server.stop(0);
        }
    }

    private static SSLContext loopbackTls(Path directory) throws Exception {
        Path file = directory.resolve("loopback.p12");
        String pass = UUID.randomUUID().toString();
        var keytool = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "keytool").toString(),
                "-genkeypair", "-alias", "loopback", "-keyalg", "EC", "-dname", "CN=localhost",
                "-ext", "SAN=IP:127.0.0.1", "-keystore", file.toString(), "-storetype", "PKCS12",
                "-storepass", pass, "-validity", "1", "-noprompt").start();
        if (!keytool.waitFor(15, TimeUnit.SECONDS)) {
            keytool.destroyForcibly();
            fail("Timed out generating the loopback test certificate");
        }
        assertEquals(0, keytool.exitValue(), "Could not generate the loopback test certificate");
        KeyStore store = KeyStore.getInstance(file.toFile(), pass.toCharArray());
        var keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, pass.toCharArray());
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
        return context;
    }
}

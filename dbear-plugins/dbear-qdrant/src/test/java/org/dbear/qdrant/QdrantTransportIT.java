package org.dbear.qdrant;

import com.github.zafarkhaja.semver.Version;
import io.grpc.Metadata;
import io.grpc.Context;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import io.qdrant.client.grpc.Collections;
import io.qdrant.client.grpc.CollectionsGrpc;
import org.dbear.plugin.api.nosql.NoSqlDriverProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.pf4j.DefaultPluginManager;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QdrantTransportIT {
    private static URL location(Class<?> type) {
        return type.getProtectionDomain().getCodeSource().getLocation();
    }

    @Test
    @Timeout(20)
    void loadsRealShadedPluginAndCallsGrpc(@TempDir Path directory) throws Exception {
        var headers = new AtomicReference<Metadata>();
        var remaining = new AtomicReference<Long>();
        var service = new CollectionsGrpc.CollectionsImplBase() {
            @Override
            public void list(Collections.ListCollectionsRequest request,
                             StreamObserver<Collections.ListCollectionsResponse> response) {
                var deadline = Context.current().getDeadline();
                if (remaining.get() != null) {
                    response.onError(io.grpc.Status.PERMISSION_DENIED.withDescription("synthetic").asRuntimeException());
                    return;
                }
                if (deadline != null) remaining.set(deadline.timeRemaining(TimeUnit.MILLISECONDS));
                response.onNext(Collections.ListCollectionsResponse.getDefaultInstance());
                response.onCompleted();
            }
        };
        var server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
                .addService(service)
                .intercept(new ServerInterceptor() {
                    @Override
                    public <Req, Resp> ServerCall.Listener<Req> interceptCall(
                            ServerCall<Req, Resp> call, Metadata metadata, ServerCallHandler<Req, Resp> next) {
                        headers.set(metadata);
                        return next.startCall(call, metadata);
                    }
                })
                .build().start();
        // Do not let Surefire's unshaded gRPC providers mask a broken service descriptor in the JAR.
        URL[] host = {location(QdrantTransportIT.class), location(NoSqlDriverProvider.class),
                location(DefaultPluginManager.class), location(Version.class), location(LoggerFactory.class)};
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try (var loader = new URLClassLoader(host, ClassLoader.getPlatformClassLoader())) {
            Thread.currentThread().setContextClassLoader(loader);
            loader.loadClass("org.dbear.qdrant.IsolatedProbe")
                    .getMethod("run", Path.class, Path.class, int.class)
                    .invoke(null, directory, Path.of(System.getProperty("qdrant.jar")), server.getPort());
            assertTrue(remaining.get() != null && remaining.get() > 0 && remaining.get() <= 5000);
            assertEquals("synthetic", headers.get().get(Metadata.Key.of("api-key", Metadata.ASCII_STRING_MARSHALLER)));
        } finally {
            Thread.currentThread().setContextClassLoader(original);
            server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        }
    }
}

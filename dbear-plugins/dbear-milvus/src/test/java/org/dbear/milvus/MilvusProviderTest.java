package org.dbear.milvus;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MilvusProviderTest {
    @Test
    void boundsConnectAndRpcDuration() {
        var config = MilvusProvider.connectionConfig("milvus://localhost:19530", null, null, null);
        assertEquals(10_000L, config.getConnectTimeoutMs());
        assertEquals(30_000L, config.getRpcDeadlineMs());
    }
}

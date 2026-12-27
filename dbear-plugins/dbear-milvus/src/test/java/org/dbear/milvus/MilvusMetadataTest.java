package org.dbear.milvus;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.ByteString;
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import io.milvus.grpc.*;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class MilvusMetadataTest {
    @Test
    void dynamicSearchMetadataSurvivesTheSdkAndBridgeSerializer() throws Exception {
        var service = new MilvusServiceGrpc.MilvusServiceImplBase() {
            @Override
            public void connect(ConnectRequest request, StreamObserver<ConnectResponse> observer) {
                observer.onNext(ConnectResponse.newBuilder().setIdentifier(42).build());
                observer.onCompleted();
            }

            @Override
            public void describeCollection(DescribeCollectionRequest request,
                                           StreamObserver<DescribeCollectionResponse> observer) {
                var schema = CollectionSchema.newBuilder().setName("demo").setEnableDynamicField(true)
                    .addFields(FieldSchema.newBuilder().setName("id").setDataType(DataType.VarChar)
                        .setIsPrimaryKey(true).addTypeParams(KeyValuePair.newBuilder().setKey("max_length").setValue("256")))
                    .addFields(FieldSchema.newBuilder().setName("embedding").setDataType(DataType.FloatVector)
                        .addTypeParams(KeyValuePair.newBuilder().setKey("dim").setValue("2")))
                    .addFields(FieldSchema.newBuilder().setName("title").setDataType(DataType.VarChar)
                        .addTypeParams(KeyValuePair.newBuilder().setKey("max_length").setValue("256")));
                observer.onNext(DescribeCollectionResponse.newBuilder().setSchema(schema).build());
                observer.onCompleted();
            }

            @Override
            public void search(SearchRequest request, StreamObserver<SearchResults> observer) {
                var dynamic = ByteString.copyFromUtf8("""
                    {"label":"서울","title":"dynamic","nested":{"list":[true,null,9007199254740993]}}
                    """);
                var data = SearchResultData.newBuilder()
                    .setNumQueries(1).setTopK(1).addTopks(1).addScores(0.75f)
                    .setIds(IDs.newBuilder().setStrId(StringArray.newBuilder().addData("a")))
                    .addOutputFields("title").addOutputFields("$meta")
                    .addFieldsData(FieldData.newBuilder().setFieldName("title").setType(DataType.VarChar)
                        .setScalars(ScalarField.newBuilder().setStringData(StringArray.newBuilder().addData("schema"))))
                    .addFieldsData(FieldData.newBuilder().setFieldName("$meta").setType(DataType.JSON).setIsDynamic(true)
                        .setScalars(ScalarField.newBuilder().setJsonData(JSONArray.newBuilder().addData(dynamic))));
                observer.onNext(SearchResults.newBuilder().setResults(data).build());
                observer.onCompleted();
            }
        };
        var server = NettyServerBuilder.forAddress(new InetSocketAddress("127.0.0.1", 0))
            .addService(service).build().start();
        var provider = new MilvusProvider();
        try (var conn = provider.connect("milvus://127.0.0.1:" + server.getPort(), null, null, null)) {
            var result = provider.search(conn, "demo", new float[]{1f, 0f}, 1);
            var match = result.matches().getFirst();
            assertEquals("a", match.id());
            assertEquals(0.75, match.score());
            var mapper = new ObjectMapper();
            var values = mapper.readTree(mapper.writeValueAsBytes(match.metadata()));
            assertEquals("서울", values.path("label").asText());
            assertEquals("schema", values.path("title").asText());
            assertTrue(values.at("/nested/list/0").asBoolean());
            assertTrue(values.at("/nested/list/1").isNull());
            assertEquals(9007199254740993L, values.at("/nested/list/2").longValue());
            assertFalse(values.has("$meta"));
            assertFalse(values.has("embedding"));
        } finally {
            server.shutdownNow();
            assertTrue(server.awaitTermination(5, TimeUnit.SECONDS));
        }
    }
}

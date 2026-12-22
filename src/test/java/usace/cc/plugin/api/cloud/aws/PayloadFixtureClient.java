package usace.cc.plugin.api.cloud.aws;

import java.io.ByteArrayInputStream;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import usace.cc.plugin.api.Payload;

/** Supply fixture bytes at the transport boundary, retaining the SDK's S3 payload reader. */
public final class PayloadFixtureClient implements S3Client {
    private final byte[] body;

    private PayloadFixtureClient(byte[] body) {
        this.body = body;
    }

    public static Payload read(byte[] body) throws Exception {
        try (var client = new PayloadFixtureClient(body)) {
            return CcStoreS3.readPayload(client, "test-bucket", "job/payload");
        } catch (S3Exception e) {
            if (e.getCause() instanceof com.fasterxml.jackson.databind.JsonMappingException mapping) {
                throw mapping;
            }
            throw e;
        }
    }

    @Override
    public <T> T getObject(GetObjectRequest request, ResponseTransformer<GetObjectResponse, T> handler) {
        try (var input = AbortableInputStream.create(new ByteArrayInputStream(body))) {
            return handler.transform(GetObjectResponse.builder().build(), input);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override public String serviceName() { return "s3"; }
    @Override public void close() {}
}

package usace.cc.plugin.api.cloud.aws;

import java.net.SocketTimeoutException;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import usace.cc.plugin.api.DataStore.DataStoreException;

import static org.junit.jupiter.api.Assertions.*;

class S3FailureTest {
    private final SocketTimeoutException timeout = new SocketTimeoutException();
    private final S3Client client = new S3Client() {
        @Override
        public <T> T getObject(GetObjectRequest request, ResponseTransformer<GetObjectResponse, T> handler) {
            throw SdkClientException.create("Download failed", timeout);
        }

        @Override
        public String serviceName() {
            return "s3";
        }

        @Override
        public void close() {}
    };

    @Test
    void copyRetainsTimeout() {
        var store = new FileStoreS3();
        store.awsS3 = client;
        var failure = assertThrows(DataStoreException.class, () -> store.copy(store, "in", "out"));
        assertSame(timeout, rootCause(failure));
    }

    @Test
    void payloadReadRetainsTimeout() {
        var failure = assertThrows(S3Exception.class,
                () -> CcStoreS3.readPayload(client, "test-bucket", "job/payload"));
        assertSame(timeout, rootCause(failure));
    }

    private static Throwable rootCause(Throwable failure) {
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        return failure;
    }
}

package usace.cc.plugin.api.cloud.aws;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import usace.cc.plugin.api.ObjectState;
import usace.cc.plugin.api.PullObjectInput;
import usace.cc.plugin.api.PutObjectInput;
import usace.cc.plugin.api.StoreType;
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
    private int uploads;
    private byte[] uploaded;
    private final S3Client client = new S3Client() {
        @Override
        public <T> T getObject(GetObjectRequest request, ResponseTransformer<GetObjectResponse, T> handler) {
            throw SdkClientException.create("Download failed", timeout);
        }

        @Override
        public PutObjectResponse putObject(PutObjectRequest request, RequestBody body) {
            uploads++;
            try (var stream = body.contentStreamProvider().newStream()) {
                uploaded = stream.readAllBytes();
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            return PutObjectResponse.builder().build();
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

    @Test
    void missingFilePreventsUploadAndRetryReadsAllBytes(@TempDir Path root) throws Exception {
        var store = new CcStoreS3(client, "bucket", root.toString(), "job");
        var input = new PutObjectInput("file", StoreType.S3, "", "", "bin", ObjectState.LOCAL_DISK, null);
        Path source = Files.createDirectory(root.resolve("job")).resolve("file.bin");

        var failure = assertThrows(DataStoreException.class, () -> store.putObject(input));
        assertInstanceOf(NoSuchFileException.class, failure.getCause());
        assertEquals(0, uploads);

        byte[] bytes = {0, -1, 42};
        Files.write(source, bytes);
        store.putObject(input);
        assertEquals(1, uploads);
        assertArrayEquals(bytes, uploaded);
        Files.delete(source);
    }

    @Test
    void destinationFailureReachesCallerAndRetryWritesBinaryData(@TempDir Path root) throws Exception {
        byte[] bytes = {0, -1, 42};
        var store = new CcStoreS3(new PayloadFixtureClient(bytes), "bucket", "root", "job");
        var input = new PullObjectInput("file", StoreType.S3, "", root.toString(), "bin");
        Path destination = Files.createDirectory(root.resolve("file.bin"));

        var failure = assertThrows(DataStoreException.class, () -> store.pullObject(input));
        assertInstanceOf(IOException.class, failure.getCause());

        Files.delete(destination);
        store.pullObject(input);
        assertArrayEquals(bytes, Files.readAllBytes(destination));
        Files.delete(destination);
    }

    @Test
    void failedDownloadPreservesDestinationAndTimeout(@TempDir Path root) throws Exception {
        var store = new CcStoreS3(client, "bucket", "root", "job");
        var input = new PullObjectInput("file", StoreType.S3, "", root.toString(), "bin");
        Path destination = Files.writeString(root.resolve("file.bin"), "existing");

        var failure = assertThrows(DataStoreException.class, () -> store.pullObject(input));
        assertSame(timeout, rootCause(failure));
        assertEquals("existing", Files.readString(destination));
    }

    private static Throwable rootCause(Throwable failure) {
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        return failure;
    }
}

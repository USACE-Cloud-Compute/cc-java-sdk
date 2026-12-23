package usace.cc.plugin.api.cloud.aws;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import usace.cc.plugin.api.DataStore.DataStoreException;
import usace.cc.plugin.api.GetObjectOutput;
import usace.cc.plugin.api.IOManager;
import usace.cc.plugin.api.ObjectState;
import usace.cc.plugin.api.Payload;
import usace.cc.plugin.api.PullObjectInput;
import usace.cc.plugin.api.PutObjectInput;
import usace.cc.plugin.api.StoreType;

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
        assertEquals(S3FailureKind.TRANSIENT, S3FailureKind.classify(failure));
    }

    @Test
    void payloadReadRetainsTimeout() {
        var failure = assertThrows(S3Exception.class,
                () -> CcStoreS3.readPayload(client, "test-bucket", "job/payload"));
        assertSame(timeout, rootCause(failure));
        assertEquals(S3FailureKind.TRANSIENT, S3FailureKind.classify(failure));
    }

    @Test
    void missingFilePreventsUploadAndRetryReadsAllBytes(@TempDir Path root) throws Exception {
        var store = new CcStoreS3(client, "bucket", "remote", "job");
        var input = new PutObjectInput("file", StoreType.S3, root.resolve("job/file.bin").toString(), "", "bin", ObjectState.LOCAL_DISK, null);
        Path source = Files.createDirectory(root.resolve("job")).resolve("file.bin");

        var failure = assertThrows(DataStoreException.class, () -> store.putObject(input));
        assertInstanceOf(NoSuchFileException.class, failure.getCause());
        assertEquals(S3FailureKind.MISSING_INPUT, S3FailureKind.classify(failure));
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
        assertEquals(S3FailureKind.TRANSIENT, S3FailureKind.classify(failure));
        assertEquals("existing", Files.readString(destination));
    }

    private Payload transfers(FileStoreS3 store) throws IOException {
        var payload = new ObjectMapper().readValue("""
                {"stores":[{"name":"files","params":{"root":"root"}}],
                 "inputs":[{"name":"in","store_name":"files","paths":{"default":"dir"}}],
                 "outputs":[{"name":"out","store_name":"files","paths":{"default":"dir"}}]}
                """, Payload.class);
        payload.getStore("files").orElseThrow().setSession(store);
        return payload;
    }

    @Test
    void missingConfigurationCannotReportSuccessfulCopy(@TempDir Path root) throws Exception {
        var payload = transfers(null);
        String path = root.toString();
        assertThrows(IOManager.InvalidDataSourceException.class,
                () -> payload.copyFilesToLocal("out", "default", path));
        assertThrows(IOException.class, () -> payload.copyFilesToLocal("in", "default", path));
        assertThrows(IOManager.InvalidDataSourceException.class,
                () -> payload.copyFileToRemote("in", "default", path));
        assertThrows(IOManager.InvalidDataStoreException.class,
                () -> payload.copyFileToRemote("out", "default", path));
        assertThrows(IOManager.InvalidDataStoreException.class,
                () -> payload.copyFilesToRemote("out", "default", path));
    }

    @Test
    void clientTimeoutSurvivesStoreAndDirectoryUpload(@TempDir Path root) throws Exception {
        var store = new FileStoreS3();
        store.config = new AWSConfig();
        store.config.aws_bucket = "bucket";
        store.awsS3 = new S3Client() {
            @Override public String serviceName() { return "s3"; }
            @Override public void close() {}
            @Override public PutObjectResponse putObject(PutObjectRequest request, RequestBody body) {
                throw SdkClientException.create("Upload failed", timeout);
            }
        };
        var payload = transfers(store);
        Path file = Files.writeString(root.resolve("file"), "bytes");
        var failure = assertThrows(DataStoreException.class,
                () -> payload.copyFilesToRemote("out", "default", root.toString()));
        assertSame(timeout, rootCause(failure));
        assertEquals(S3FailureKind.TRANSIENT, S3FailureKind.classify(failure));
        Files.delete(file);
    }

    @Test
    void clientTimeoutIsAStoreFailureOnRead() {
        var store = new FileStoreS3();
        store.awsS3 = client;
        var failure = assertThrows(DataStoreException.class, () -> store.get("file"));
        assertSame(timeout, rootCause(failure));
        assertEquals(S3FailureKind.TRANSIENT, S3FailureKind.classify(failure));
    }

    @Test
    void invalidDestinationClosesDownload(@TempDir Path root) throws Exception {
        try (InputStream stream = Files.newInputStream(Files.createFile(root.resolve("file")))) {
            var payload = transfers(new FileStoreS3() {
                @Override public void walk(String path, IOManager.FileVisitor visitor) {
                    visitor.visit(new IOManager.FileObject() {
                        @Override public String name() { return "root/dir/file"; }
                        @Override public GetObjectOutput get() { return new GetObjectOutput(stream, "text/plain"); }
                    });
                }
            });
            assertThrows(InvalidPathException.class, () -> payload.copyFilesToLocal("in", "default", "bad\0"));
            assertThrows(IOException.class, stream::read);
        }
    }

    private static Throwable rootCause(Throwable failure) {
        while (failure.getCause() != null) {
            failure = failure.getCause();
        }
        return failure;
    }
}

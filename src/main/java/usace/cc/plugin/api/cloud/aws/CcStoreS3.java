package usace.cc.plugin.api.cloud.aws;

import usace.cc.plugin.api.internal.Storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import com.fasterxml.jackson.databind.ObjectMapper;

import usace.cc.plugin.api.CcStore;
import usace.cc.plugin.api.DataStore.DataStoreException;
import usace.cc.plugin.api.EnvironmentVariables;
import usace.cc.plugin.api.GetObjectInput;
import usace.cc.plugin.api.Payload;
import usace.cc.plugin.api.PullObjectInput;
import usace.cc.plugin.api.PutObjectInput;
import usace.cc.plugin.api.StoreType;

 /**
 * An implementation of {@link CcStore} that stores and retrieves data from Amazon S3.
 * <p>
 * This class provides cloud-based storage functionality for internal SDK usage using the AWS S3 service.
 * It is intended to serve as a backend implementation of the {@code CcStore} interface.
 * <p>
 * Dependencies such as AWS credentials, region, and bucket configuration are expected
 * to be provided externally, via environment variables, configuration files,
 * or dependency injection.
 *
 * @see CcStore
 */
public class CcStoreS3 implements CcStore {
    String localRootPath;
    String bucket;
    String root;
    String manifestId;
    String payloadId;
    StoreType storeType;
    S3Client awsS3;
    AWSConfig config;

    CcStoreS3(S3Client client, String bucket, String root, String manifestId) {
        this.awsS3 = client;
        this.bucket = bucket;
        this.root = root;
        this.manifestId = manifestId;
        this.storeType = StoreType.S3;
    }

    public CcStoreS3() {
        config = S3Connection.settings(EnvironmentVariables.CC_PROFILE, System.getenv());
        awsS3 = S3Connection.open(config);
        storeType = StoreType.S3;
        manifestId = System.getenv(EnvironmentVariables.CC_MANIFEST_ID);
        payloadId = System.getenv(EnvironmentVariables.CC_PAYLOAD_ID);
        bucket = config.aws_bucket;
        root = System.getenv(EnvironmentVariables.CC_ROOT);
    }
    
    @Override
    public String rootPath() {
        return bucket;
    }

    @Override
    public boolean handlesDataStoreType(StoreType storeType){
        return this.storeType == storeType;
    }

    @Override
    public void putObject(PutObjectInput input) throws DataStoreException {
        String path = Storage.key(root, manifestId, input.getFileName() + "." + input.getFileExtension());
        try {
            RequestBody body = switch (input.getObjectState()) {
                case LOCAL_DISK -> {
                    String source = input.getSourcePath();
                    Path file = source == null || source.isEmpty()
                            ? Path.of(root, manifestId, input.getFileName() + "." + input.getFileExtension())
                            : Path.of(source);
                    // Preserve local read failures before starting a request.
                    try (var ignored = Files.newInputStream(file)) {
                        yield RequestBody.fromFile(file);
                    }
                }
                case MEMORY -> RequestBody.fromBytes(input.getData());
            };
            awsS3.putObject(PutObjectRequest.builder().bucket(bucket).key(path).build(), body);
        } catch (IOException | SdkException e) {
            throw new DataStoreException(e);
        }
    }

    @Override
    public void pullObject(PullObjectInput input) throws DataStoreException {
        String path = Storage.key(root, manifestId, input.getFileName() + "." + input.getFileExtension());
        try {
            Path destination = Storage.resolve(Path.of(input.getDestRootPath()),
                    input.getFileName() + "." + input.getFileExtension());
            if (Files.isDirectory(destination)) throw new IOException("Destination is a directory");
            var request = GetObjectRequest.builder().bucket(bucket).key(path).build();
            awsS3.getObject(request, (response, stream) -> {
                Storage.write(stream, destination);
                return response;
            });
        } catch (Exception e) {
            throw new DataStoreException(e);
        }
    }

    @Override
    public byte[] getObject(GetObjectInput input) throws Exception {
        String path = Storage.key(root, payloadId, input.getFileName() + "." + input.getFileExtension());
        return downloadBytesFromS3(awsS3, bucket, path);
    }

    @Override
    public Payload getPayload() throws S3Exception {
        String filepath = Storage.key(root, payloadId, CcStore.PAYLOAD_FILE_NAME);
        return readPayload(awsS3, bucket, filepath);
    }

    static Payload readPayload(S3Client client, String bucket, String key) {
        try {
            byte[] body = downloadBytesFromS3(client, bucket, key);
            return new ObjectMapper().readValue(body, Payload.class);
        } catch (Exception e) {
            throw S3Exception.builder().message("S3 payload read failed").cause(e).build();
        }
    }

    private static byte[] downloadBytesFromS3(S3Client client, String bucket, String key) throws IOException {
        GetObjectRequest getObjectRequest = GetObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .build();

        ResponseBytes<GetObjectResponse> responseBytes = client.getObject(getObjectRequest, ResponseTransformer.toBytes());
        return responseBytes.asByteArray();
    }
}

package usace.cc.plugin.api.cloud.aws;

import usace.cc.plugin.api.internal.Storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Comparator;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.core.sync.ResponseTransformer;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Object;
//import software.amazon.nio.spi.s3.
import usace.cc.plugin.api.ConnectionDataStore;
import usace.cc.plugin.api.DataStore;
import usace.cc.plugin.api.DataStore.DataStoreException;
import usace.cc.plugin.api.FileStore;
import usace.cc.plugin.api.GetObjectOutput;
import usace.cc.plugin.api.IOManager;
import usace.cc.plugin.api.IOManager.FileVisitor;
import usace.cc.plugin.api.PutObjectOutput;
import usace.cc.plugin.api.StoreType;


public class FileStoreS3 implements FileStore, ConnectionDataStore {
    String bucket;
    String postFix;
    StoreType storeType;
    S3Client awsS3;
    AWSConfig config;
    private static String S3ROOT = "root";

    public static class S3FileObject implements IOManager.FileObject{
        private final S3Object obj;
        private final FileStoreS3 fs;
        private final boolean useAbsolutePath;

        public S3FileObject(FileStoreS3 fs, S3Object obj, boolean useAbsolutePath){
            this.fs=fs;
            this.obj=obj;
            this.useAbsolutePath=useAbsolutePath;
        }

        @Override
        public String name() {
            return this.obj.key();
        }

        @Override
        public GetObjectOutput get() throws DataStoreException{
            return this.fs.get(this.obj.key(),useAbsolutePath);
        }
    }

    public FileStoreS3(){}

    @Override
    public void copy(FileStore destStore, String srcPath, String destPath) throws DataStoreException{
        try (InputStream source = get(srcPath).getContent()) {
            destStore.put(source, destPath);
        } catch (IOException | SdkException e) {
            throw new DataStoreException(e);
        }
    }

    @Override
    public GetObjectOutput get(String path) throws DataStoreException{
        return this.get(path,false);
    }

    private GetObjectOutput get(String path, boolean useAbsolutePath) throws DataStoreException{
        if (!useAbsolutePath){
            path = Storage.key(postFix, Storage.object(path));
        }
        GetObjectRequest request = GetObjectRequest.builder()
            .bucket(bucket)
            .key(path)
            .build();
            
        try {
            ResponseInputStream<GetObjectResponse> responseIs = awsS3.getObject(request, ResponseTransformer.toInputStream());
            var response = responseIs.response();
            return new GetObjectOutput(responseIs, response.contentType());
        } catch (SdkException e) {
           throw new DataStoreException(e);
        } 

    }

    /**
     * Uploads data to the specified path in the S3 storage.
     *
     * @param data The input stream containing the data to upload.
     * @param path The path where the data should be stored in the S3 storage.
     * @return The upload result.
     * @throws DataStoreException if reading or uploading fails
     */
    @Override
    public PutObjectOutput put(InputStream data, String path) throws DataStoreException{
        try {
            String key = Storage.key(postFix, Storage.object(path));
            // Spool unknown lengths for repeatable, fixed-length requests.
            var pending = Files.createTempFile("cc-upload-", ".part");
            try {
                Files.copy(data, pending, StandardCopyOption.REPLACE_EXISTING);
                var request = PutObjectRequest.builder().bucket(config.aws_bucket).key(key).build();
                var response = awsS3.putObject(request, RequestBody.fromFile(pending));
                return new PutObjectOutput(response.eTag(), response.eTag());
            } finally {
                Files.deleteIfExists(pending);
            }
        } catch (IOException | SdkException e) {
            throw new DataStoreException(e);
        }
    }

    /**
     * Deletes a file from the specified path in the S3 storage.
     *
     * @param path The path of the file to delete.
     * @throws DataStoreException if the deletion fails
     */
    @Override
    public void delete(String path) throws DataStoreException {
        DeleteObjectRequest request = DeleteObjectRequest.builder()
            .bucket(config.aws_bucket)
            .key(Storage.key(postFix, Storage.object(path)))
            .build();
            
        try{
            awsS3.deleteObject(request);
        } catch (SdkException e) {
            throw new DataStoreException(e);
        }
    }

    /**
     * Returns the underlying AWS S3 client object.
     *
     * @return The {@link S3Client} client object.
     */
    @Override
    public Object rawSession(){
        return awsS3;
    }
    
    /**
     * Establishes a connection to the S3 storage using provided configuration data.
     *
     * @param ds The {@link DataStore} containing the necessary configuration parameters.
     * @return This instance of {@link FileStoreS3} after establishing the connection.
     * @throws FailedToConnectError If the connection cannot be established.
     */
    @Override
    public ConnectionDataStore connect(DataStore ds) throws FailedToConnectError{
        try {
            Object root = ds.getParameters().get(S3ROOT).orElse(null);
            if (!(root instanceof String prefix)) {
                throw new S3Connection.ConfigurationException("params.root");
            }
            postFix = Storage.key(prefix);
            AWSConfig settings = S3Connection.settings(ds.getDsProfile(), System.getenv());
            awsS3 = S3Connection.open(settings);
            config = settings;
            storeType = StoreType.S3;
            bucket = settings.aws_bucket;
            return this;
        } catch (RuntimeException e) {
            throw new FailedToConnectError(e);
        }
    }

    @Override
    public void walk(String path, FileVisitor visitor) {
        String key = Storage.key(postFix, path);
        String directory = key.isEmpty() ? "" : key + "/";
        var request = ListObjectsV2Request.builder().bucket(bucket).prefix(key).build();
        awsS3.listObjectsV2Paginator(request).contents().stream()
                .filter(obj -> !obj.key().endsWith("/"))
                .filter(obj -> obj.key().equals(key) || obj.key().startsWith(directory))
                .sorted(Comparator.comparing(S3Object::key))
                .forEach(obj -> visitor.visit(new S3FileObject(this, obj, true)));
    }
}

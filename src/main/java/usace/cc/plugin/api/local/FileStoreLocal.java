package usace.cc.plugin.api.local;

import usace.cc.plugin.api.internal.Storage;

import java.io.UncheckedIOException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.LinkOption;
import java.util.Optional;

import usace.cc.plugin.api.ConnectionDataStore;
import usace.cc.plugin.api.DataStore;
import usace.cc.plugin.api.DataStore.DataStoreException;
import usace.cc.plugin.api.EnvironmentVariables;
import usace.cc.plugin.api.FileStore;
import usace.cc.plugin.api.GetObjectOutput;
import usace.cc.plugin.api.IOManager;
import usace.cc.plugin.api.IOManager.FileVisitor;
import usace.cc.plugin.api.PutObjectOutput;
import usace.cc.plugin.api.StoreType;

/**
 * An implementation of {@link FileStore} that stores and retrieves data from the local filesystem.
 * <p>
 * This class provides local file storage functionality as an alternative to S3-based storage.
 * It implements both {@link FileStore} and {@link ConnectionDataStore} interfaces.
 * <p>
 * Configuration is provided via DataStore parameters and environment variables:
 * <ul>
 *   <li>FSB_ROOT_PATH - Base path for storage (required)</li>
 *   <li>DataStore "root" parameter - Subdirectory path relative to base, or absolute path</li>
 * </ul>
 *
 * @see FileStore
 * @see ConnectionDataStore
 */
public class FileStoreLocal implements FileStore, ConnectionDataStore {

    private String basePath;
    private String prefix;
    private StoreType storeType;
    private static final String ROOT_PARAM = "root";
    public static class LocalFileObject implements IOManager.FileObject{
        private final String path;
        private final FileStoreLocal fs;


        public LocalFileObject(FileStoreLocal fs, String path){
            this.fs=fs;
            this.path=path;
        }

        @Override
        public String name() {
            return Storage.key(fs.prefix, path);
        }

        @Override
        public GetObjectOutput get() throws DataStoreException{
            return this.fs.get(this.path);
        }
    }
    public FileStoreLocal() {
        this.storeType = StoreType.FS;
    }

    @Override
    public ConnectionDataStore connect(DataStore ds) throws FailedToConnectError {
        String rootPath = System.getenv(EnvironmentVariables.FSB_ROOT_PATH);
        if (rootPath == null || rootPath.isEmpty()) {
            throw new FailedToConnectError(new IllegalArgumentException(
                "FSB_ROOT_PATH environment variable is required for filesystem storage"));
        }

        // Get the "root" parameter from DataStore params (subdirectory)
        String subPath = null;
        try {
            Optional<String> optParam = ds.getParameters().get(ROOT_PARAM);
            if (optParam.isPresent()) {
                subPath = optParam.get();
            }
        } catch (Exception e) {
            throw new FailedToConnectError(e);
        }

        Path basePath;
        try {
            boolean absolute = subPath != null && Path.of(subPath).isAbsolute();
            prefix = absolute ? "" : Storage.key(subPath);
            basePath = absolute ? Path.of(subPath) : Storage.resolve(Path.of(rootPath), prefix);
        } catch (IllegalArgumentException e) {
            throw new FailedToConnectError(e);
        }
        this.basePath = basePath.toString();

        // Ensure directory exists
        try {
            Files.createDirectories(basePath);
        } catch (IOException e) {
            throw new FailedToConnectError(new Exception("Failed to create directory: " + this.basePath, e));
        }

        return this;
    }

    @Override
    public Object rawSession() {
        return basePath;
    }

    @Override
    public GetObjectOutput get(String path) throws DataStoreException {
        Path fullPath = Storage.resolve(Paths.get(basePath), Storage.object(path));
        try {
            String contentType = Files.probeContentType(fullPath);
            if (contentType == null) {
                contentType = "application/octet-stream";
            }

            return new GetObjectOutput(Files.newInputStream(fullPath), contentType);
        } catch (IOException e) {
            throw new DataStoreException(e);
        }
    }

    @Override
    public PutObjectOutput put(InputStream data, String path) throws DataStoreException {
        Path fullPath = Storage.resolve(Paths.get(basePath), Storage.object(path));
        try {
            // Create parent directories if needed
            Storage.write(data, fullPath);
            return new PutObjectOutput("", "");
        } catch (IOException e) {
            throw new DataStoreException(e);
        }
    }

    @Override
    public void delete(String path) throws DataStoreException {
        Path fullPath = Storage.resolve(Paths.get(basePath), Storage.object(path));
        try {
            Files.deleteIfExists(fullPath);
        } catch (IOException e) {
            throw new DataStoreException(e);
        }
    }

    @Override
    public void copy(FileStore destStore, String srcPath, String destPath) throws DataStoreException {
        Path fullSrcPath = Storage.resolve(Paths.get(basePath), Storage.object(srcPath));
        try (InputStream is = Files.newInputStream(fullSrcPath)) {
            destStore.put(is, destPath);
        } catch (IOException e) {
            throw new DataStoreException(e);
        }
    }
    @Override
    public void walk(String path, FileVisitor visitor) {
        Path fullPath = Storage.resolve(Paths.get(basePath), path);
        Path base = Paths.get(basePath);
        if (Files.notExists(fullPath)) return;
        try (var paths = Files.walk(fullPath)) {
            paths.filter(file -> Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS))
                    .map(file -> Storage.key(base.relativize(file).toString()))
                    .sorted()
                    .forEach(key -> visitor.visit(new LocalFileObject(this, key)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

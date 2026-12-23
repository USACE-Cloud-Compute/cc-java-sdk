package usace.cc.plugin.api;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import usace.cc.plugin.api.DataStore.DataStoreException;
import usace.cc.plugin.api.local.FileStoreLocal;

class DirectoryUploadTest {
    @TempDir Path source;
    private final List<String> changes = new ArrayList<>();
    private final DataStoreException denied = new DataStoreException("denied");

    private class Store extends FileStoreLocal {
        @Override public GetObjectOutput get(String key) throws DataStoreException {
            throw new DataStoreException(new NoSuchFileException(key));
        }

        @Override public PutObjectOutput put(InputStream input, String key) throws DataStoreException {
            changes.add(key);
            if (key.endsWith(".shp")) throw denied;
            return new PutObjectOutput("", "");
        }

        @Override public void delete(String key) throws DataStoreException {
            changes.add("delete " + key);
        }
    }

    @Test
    void failedSnapshotPreventsEveryWrite() throws Exception {
        Files.createFile(source.resolve("a.dbf"));
        Files.createFile(source.resolve("a.shp"));
        var store = new Store() {
            @Override public GetObjectOutput get(String key) throws DataStoreException {
                if (key.endsWith(".shp")) throw denied;
                return super.get(key);
            }
        };
        assertSame(denied, assertThrows(DataStoreException.class,
                () -> DirectoryUpload.publish(store, source, "dir")));
        assertTrue(changes.isEmpty());
    }

    @Test
    void rollbackContinuesAfterCleanupFailure() throws Exception {
        Files.createFile(source.resolve("a.shp"));
        Files.createFile(source.resolve("a.dbf"));
        var cleanup = new DataStoreException("delete failed");
        var store = new Store() {
            @Override public void delete(String key) throws DataStoreException {
                super.delete(key);
                if (key.endsWith(".shp")) throw cleanup;
            }
        };
        var failure = assertThrows(DataStoreException.class,
                () -> DirectoryUpload.publish(store, source, "dir"));
        assertSame(denied, failure);
        assertArrayEquals(new Throwable[]{cleanup}, failure.getSuppressed());
        assertEquals(List.of("dir/a.dbf", "dir/a.shp", "delete dir/a.shp", "delete dir/a.dbf"), changes);
    }
}

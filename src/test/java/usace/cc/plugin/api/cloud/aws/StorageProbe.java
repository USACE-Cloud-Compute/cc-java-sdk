package usace.cc.plugin.api.cloud.aws;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import usace.cc.plugin.api.*;
import usace.cc.plugin.api.DataStore.DataStoreException;
import usace.cc.plugin.api.local.CcStoreLocal;
import usace.cc.plugin.api.local.FileStoreLocal;

import static org.junit.jupiter.api.Assertions.*;

final class StorageProbe {
    private static final byte[] DATA = {0, -1, 42, 10};
    private static final String JOB = """
            {"stores":[{"name":"files","profile":"CC","params":{"root":"models/"}}],
             "inputs":[{"name":"in","store_name":"files","paths":{"default":"dir"}}],
             "outputs":[{"name":"out","store_name":"files","paths":{"default":"dir"}}]}
            """;

    public static void main(String[] args) throws Exception {
        StoreType type = StoreType.valueOf(args[0]);
        Path work = Path.of(System.getenv("FSB_ROOT_PATH"));
        if (type == StoreType.S3) {
            String endpoint = System.getenv("CC_AWS_ENDPOINT");
            assertTrue(endpoint.equals("http://mock:9090") || endpoint.matches("http://127[.]0[.]0[.]1:[0-9]+"));
            assertEquals("sdk-probe", System.getenv("CC_AWS_S3_BUCKET"));
        }
        CcStore cc = type == StoreType.S3 ? new CcStoreS3() : new CcStoreLocal();
        ConnectionDataStore connection = type == StoreType.S3 ? new FileStoreS3() : new FileStoreLocal();
        var mapper = new ObjectMapper();
        connection.connect(mapper.readValue("""
                {"profile":"CC","params":{"root":""}}
                """, DataStore.class));
        FileStore root = (FileStore) connection;
        assertThrows(IllegalArgumentException.class, () -> root.delete("/"));
        root.put(new ByteArrayInputStream(JOB.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "cc/input job/payload");
        root.put(new ByteArrayInputStream(DATA), "cc/input job/data.bin");
        assertArrayEquals(DATA, cc.getObject(new GetObjectInput("data", type, "", "bin")));
        var absent = assertThrows(Exception.class, () -> cc.getObject(new GetObjectInput("missing", type, "", "bin")));
        assertEquals(S3FailureKind.MISSING_INPUT, S3FailureKind.classify(absent));
        Payload job = cc.getPayload();
        Path source = Files.write(work.resolve("source"), DATA);
        for (ObjectState state : ObjectState.values()) {
            String name = "file " + state;
            cc.putObject(new PutObjectInput(name, type, source.toString(), "", "bin", state,
                    state == ObjectState.MEMORY ? DATA : null));
            check(root, "cc/output/" + name + ".bin");
            cc.pullObject(new PullObjectInput(name, type, "", work.toString(), "bin"));
            assertArrayEquals(DATA, Files.readAllBytes(work.resolve(name + ".bin")));
        }

        DataStore ds = job.getStore("files").orElseThrow();
        ConnectionDataStore session = type == StoreType.S3 ? new FileStoreS3() : new FileStoreLocal();
        ds.setSession(session.connect(ds));
        FileStore files = (FileStore) session;
        Path directory = Files.createDirectories(work.resolve("src/nested"));
        for (String ext : List.of("shp", "dbf", "prj")) {
            Files.write(directory.resolve("a." + ext), DATA);
        }
        job.copyFilesToRemote("out", "default", directory.getParent().toString());
        // A failed acknowledgement may arrive after the service commits the object.
        var attempts = new ArrayList<String>();
        ds.setSession(new FileStoreLocal() {
            @Override public GetObjectOutput get(String key) throws DataStoreException {
                return files.get(key);
            }
            @Override public void delete(String key) throws DataStoreException {
                files.delete(key);
            }
            @Override public PutObjectOutput put(InputStream data, String key) throws DataStoreException {
                attempts.add(key);
                var result = files.put(data, key);
                if (attempts.size() == 3) throw new DataStoreException("lost acknowledgement");
                return result;
            }
        });
        Files.writeString(directory.resolve("a.dbf"), "changed");
        Files.writeString(directory.resolve("a.new"), "new");
        Files.writeString(directory.resolve("a.prj"), "changed");
        assertThrows(DataStoreException.class,
                () -> job.copyFilesToRemote("out", "default", directory.getParent().toString()));
        assertEquals(List.of("dir/nested/a.dbf", "dir/nested/a.new", "dir/nested/a.prj",
                "dir/nested/a.prj", "dir/nested/a.dbf"), attempts);
        ds.setSession(session);
        // The listing and download below must still match all original sidecars.
        files.copy(files, "dir\\nested\\a.shp", "dir-other/extra");
        check(root, "models/dir-other/extra");
        var names = new ArrayList<String>();
        files.walk("dir", file -> names.add(file.name()));
        assertEquals(List.of("models/dir/nested/a.dbf", "models/dir/nested/a.prj",
                "models/dir/nested/a.shp"), names);
        job.copyFilesToLocal("in", "default", work.resolve("dst").toString());
        for (String name : names) {
            assertArrayEquals(DATA, Files.readAllBytes(work.resolve("dst").resolve(name.substring("models/dir/".length()))));
        }
        assertThrows(IOManager.InvalidDataSourceException.class,
                () -> job.copyFilesToRemote("in", "default", work.toString()));
        assertThrows(IOManager.InvalidDataSourceException.class,
                () -> job.copyFilesToLocal("out", "default", work.toString()));
        assertThrows(IllegalArgumentException.class, () -> files.delete("../outside"));
        assertThrows(DataStoreException.class, () -> files.put(new InputStream() {
            int count;
            public int read() throws IOException {
                if (++count > 16384) throw new IOException("interrupted");
                return 1;
            }
        }, "dir-other/extra"));
        check(files, "dir-other/extra");
        files.delete("dir-other/extra");
        var missing = assertThrows(DataStoreException.class, () -> files.get("dir-other/extra"));
        assertEquals(S3FailureKind.MISSING_INPUT, S3FailureKind.classify(missing));
        largeTransfer(files, work, cc, type);
        System.out.println("PASS " + type + " on " + System.getProperty("os.name"));
    }

    private static void check(FileStore store, String key) throws Exception {
        try (var stream = store.get(key).getContent()) {
            assertArrayEquals(DATA, stream.readAllBytes());
        }
    }

    private static void largeTransfer(FileStore files, Path work, CcStore cc, StoreType type) throws Exception {
        Path large = work.resolve("large.bin");
        byte[] block = new byte[65536];
        var expected = new CRC32();
        try (var out = Files.newOutputStream(large)) {
            for (int i = 0; i < 2048; i++) {
                block[0] = (byte) i;
                expected.update(block);
                out.write(block);
            }
        }
        try (var in = Files.newInputStream(large)) {
            files.put(in, "large");
        }
        cc.putObject(new PutObjectInput("large cc", type, large.toString(), "", "bin", ObjectState.LOCAL_DISK, null));
        cc.pullObject(new PullObjectInput("large cc", type, "", work.toString(), "bin"));
        assertEquals(-1L, Files.mismatch(large, work.resolve("large cc.bin")));
        var actual = new CRC32();
        try (var in = files.get("large").getContent()) {
            long size = 0;
            for (int n; (n = in.read(block)) != -1; size += n) actual.update(block, 0, n);
            assertEquals(Files.size(large), size);
        }
        assertEquals(expected.getValue(), actual.getValue());
        long peak = java.lang.management.ManagementFactory.getMemoryPoolMXBeans().stream()
                .filter(p -> p.getType() == java.lang.management.MemoryType.HEAP)
                .mapToLong(p -> p.getPeakUsage().getUsed()).sum();
        System.out.println("Sum of heap pool peaks (bytes) " + peak);
    }
}

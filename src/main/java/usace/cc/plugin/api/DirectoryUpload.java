package usace.cc.plugin.api;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import usace.cc.plugin.api.DataStore.DataStoreException;
import usace.cc.plugin.api.cloud.aws.S3FailureKind;
import usace.cc.plugin.api.internal.Storage;
import usace.cc.plugin.api.local.FileStoreLocal;

/** Stage input and original bytes before changing any member of a multi-file output. */
final class DirectoryUpload implements AutoCloseable {
    private record Part(String key, Path input, Path original) {}

    private final FileStore store;
    private final List<Path> temporary = new ArrayList<>();

    private DirectoryUpload(FileStore store) {
        this.store = store;
    }

    static void publish(FileStore store, Path root, String prefix) throws IOException, DataStoreException {
        var sources = new TreeMap<String, Path>();
        try (var paths = Files.walk(root)) {
            for (var it = paths.iterator(); it.hasNext();) {
                Path path = it.next();
                if (Files.isDirectory(path)) continue;
                if (!Files.isRegularFile(path)) throw new IOException("Unreadable or unsupported upload entry");
                String key = Storage.object(Storage.key(prefix, root.relativize(path).toString()));
                if (sources.put(key, path) != null) throw new IOException("Duplicate upload key");
            }
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
        try (var batch = new DirectoryUpload(store)) {
            if (sources.isEmpty()) return;
            if (sources.size() == 1) {
                var entry = sources.firstEntry();
                batch.write(entry.getKey(), entry.getValue());
                return;
            }
            // Subclasses may override put or use a different raw session.
            if (store.getClass() == FileStoreLocal.class && !Storage.key(prefix).isEmpty()) {
                Path base = Path.of((String) ((FileStoreLocal) store).rawSession());
                Path target = Storage.resolve(base, prefix).toAbsolutePath();
                if (Files.notExists(target)) {
                    batch.publishDirectory(target, Storage.key(prefix), sources);
                    return;
                }
            }
            var parts = new ArrayList<Part>();
            for (var entry : sources.entrySet()) {
                Path input = batch.temp();
                try (var out = Files.newOutputStream(input)) {
                    Files.copy(entry.getValue(), out);
                }
                parts.add(new Part(entry.getKey(), input, batch.snapshot(entry.getKey())));
            }
            batch.commit(parts);
        }
    }

    private void publishDirectory(Path target, String prefix, TreeMap<String, Path> sources) throws IOException {
        Files.createDirectories(target.getParent());
        Path pending = Files.createTempDirectory(target.getParent(), ".cc-batch-");
        temporary.add(pending);
        for (var entry : sources.entrySet()) {
            Path output = pending.resolve(entry.getKey().substring(prefix.length() + 1));
            Path parent = pending;
            for (Path segment : pending.relativize(output.getParent())) {
                parent = parent.resolve(segment);
                if (Files.notExists(parent)) {
                    Files.createDirectory(parent);
                    temporary.add(parent);
                }
            }
            temporary.add(output);
            try (var in = Files.newInputStream(entry.getValue())) {
                Files.copy(in, output);
            }
        }
        Files.move(pending, target, StandardCopyOption.ATOMIC_MOVE);
        temporary.clear();
    }

    private Path temp() throws IOException {
        Path path = Files.createTempFile("cc-batch-", ".part");
        temporary.add(path);
        return path;
    }

    private Path snapshot(String key) throws IOException, DataStoreException {
        GetObjectOutput previous;
        try {
            previous = store.get(key);
        } catch (DataStoreException failure) {
            if (S3FailureKind.classify(failure) == S3FailureKind.MISSING_INPUT) return null;
            throw failure;
        }
        try (var in = previous.getContent()) {
            Path path = temp();
            try (var out = Files.newOutputStream(path)) {
                in.transferTo(out);
            }
            return path;
        }
    }

    private void write(String key, Path path) throws IOException, DataStoreException {
        try (var in = Files.newInputStream(path)) {
            store.put(in, key);
        }
    }

    private void commit(List<Part> parts) throws IOException, DataStoreException {
        int attempted = 0;
        try {
            for (Part part : parts) {
                // The service can accept a write before the client sees a timeout.
                attempted++;
                write(part.key(), part.input());
            }
        } catch (IOException | DataStoreException | RuntimeException failure) {
            while (attempted > 0) {
                Part part = parts.get(--attempted);
                try {
                    if (part.original() == null) store.delete(part.key());
                    else write(part.key(), part.original());
                } catch (IOException | DataStoreException | RuntimeException rollback) {
                    if (failure != rollback) failure.addSuppressed(rollback);
                }
            }
            throw failure;
        }
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        for (int i = temporary.size() - 1; i >= 0; i--) {
            try {
                Files.deleteIfExists(temporary.get(i));
            } catch (IOException cleanup) {
                if (failure == null) failure = cleanup;
                else failure.addSuppressed(cleanup);
            }
        }
        if (failure != null) throw failure;
    }
}

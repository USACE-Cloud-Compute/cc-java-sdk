package usace.cc.plugin.api.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.StringJoiner;

public final class Storage {
    private Storage() {}

    /** Join logical components independently of the host filesystem. */
    public static String key(String... parts) {
        var result = new StringJoiner("/");
        for (String part : parts) {
            if (part == null) continue;
            for (String segment : part.split("[/\\\\]+")) {
                if (segment.isEmpty() || segment.equals(".")) continue;
                if (segment.equals("..") || segment.matches("[A-Za-z]:.*")) {
                    throw new IllegalArgumentException("Expected a relative storage key");
                }
                result.add(segment);
            }
        }
        return result.toString();
    }

    public static String object(String path) {
        String key = key(path);
        if (key.isEmpty()) throw new IllegalArgumentException("Expected a nonempty object key");
        return key;
    }

    /** The configured mount is trusted. Object names cannot redirect through symlinks. */
    public static Path resolve(Path base, String... parts) {
        Path path = base;
        for (Path segment : Path.of(key(parts))) {
            path = path.resolve(segment);
            if (Files.isSymbolicLink(path)) {
                throw new IllegalArgumentException("Symbolic link in storage path");
            }
        }
        return path;
    }

    /** Keep an existing file intact when a transfer stops partway through. */
    public static void write(InputStream source, Path target) throws IOException {
        if (Files.isDirectory(target)) throw new IOException("Destination is a directory");
        Path parent = target.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path pending = Files.createTempFile(parent, ".cc-", ".part");
        try {
            Files.copy(source, pending, StandardCopyOption.REPLACE_EXISTING);
            Files.move(pending, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}

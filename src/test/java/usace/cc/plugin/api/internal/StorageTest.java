package usace.cc.plugin.api.internal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class StorageTest {
    @Test
    void keysUsePortableSeparators() {
        assertEquals("prefix/input job/a.bin", Storage.key("/prefix/", "\\input job\\", "a.bin"));
        assertEquals("a.bin", Storage.key("", "/a.bin"));
        assertThrows(IllegalArgumentException.class, () -> Storage.key("root", "..\\escape"));
        assertThrows(IllegalArgumentException.class, () -> Storage.key("root", "C:\\escape"));
        assertThrows(IllegalArgumentException.class, () -> Storage.object("/"));
    }

    @Test
    void interruptedWritePreservesDestinationAndRemovesStagingFile(@TempDir Path root) throws Exception {
        Path file = Files.writeString(root.resolve("original"), "before");
        InputStream broken = new InputStream() {
            int remaining = 8192;
            public int read() throws IOException {
                if (--remaining < 0) throw new IOException("interrupted");
                return 1;
            }
        };
        assertThrows(IOException.class, () -> Storage.write(broken, file));
        assertEquals("before", Files.readString(file));
        try (var entries = Files.list(root)) {
            assertEquals(1, entries.count());
        }
    }
}

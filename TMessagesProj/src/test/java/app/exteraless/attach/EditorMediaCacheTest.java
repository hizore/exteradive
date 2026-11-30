package app.exteraless.attach;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

import static org.junit.Assert.*;

public class EditorMediaCacheTest {
    @Rule public TemporaryFolder storage = new TemporaryFolder();

    @Test public void cancellingASecondPasteCannotDeleteTheFirstPasteOrTheOriginal() throws IOException {
        File cache = storage.newFolder("cache");
        File original = new File(storage.newFolder("Pictures"), "image.png");
        byte[] bytes = {1, 2, 3};
        Files.write(original.toPath(), bytes);
        File first, second;
        try (InputStream in = Files.newInputStream(original.toPath())) {
            first = EditorMediaCache.writeCopy(cache, in, "png");
        }
        try (InputStream in = Files.newInputStream(original.toPath())) {
            second = EditorMediaCache.writeCopy(cache, in, "png");
        }
        assertEquals(cache, first.getParentFile());
        assertEquals(cache, second.getParentFile());
        assertTrue(second.delete());
        assertArrayEquals(bytes, Files.readAllBytes(first.toPath()));
        assertArrayEquals(bytes, Files.readAllBytes(original.toPath()));
        assertArrayEquals(new File[]{original}, original.getParentFile().listFiles());
    }

    @Test public void interruptedOrEmptyProviderLeavesNoPartialCopy() throws IOException {
        File cache = storage.newFolder("cache");
        InputStream interrupted = new InputStream() {
            boolean first = true;
            @Override public int read(byte[] b, int offset, int length) throws IOException {
                if (!first) throw new IOException("provider disconnected");
                first = false;
                b[offset] = 1;
                return 1;
            }
            @Override public int read() { throw new AssertionError(); }
        };
        for (InputStream in : new InputStream[]{interrupted, new ByteArrayInputStream(new byte[0])}) {
            try {
                EditorMediaCache.writeCopy(cache, in, "png");
                fail("Expected an incomplete import to fail");
            } catch (IOException expected) {
                assertArrayEquals(new File[0], cache.listFiles());
            }
        }
    }
}

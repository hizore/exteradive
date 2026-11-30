package app.exteraless.attach;

import android.content.ContentResolver;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.webkit.MimeTypeMap;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** URI imports are working copies, not camera captures. The media cache is outside the gallery. */
public final class EditorMediaCache {
    private EditorMediaCache() {}

    @Nullable
    public static File copy(Uri uri, String fallbackExtension) {
        if (uri == null || AndroidUtilities.isInternalUri(uri)) return null;
        ContentResolver resolver = ApplicationLoader.applicationContext.getContentResolver();
        String extension = fallbackExtension;
        try {
            String mime = resolver.getType(uri);
            if (mime != null && (mime.startsWith("image/") || mime.startsWith("video/"))) {
                String resolved = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                if (resolved != null) extension = resolved;
            }
        } catch (RuntimeException ignored) { /* Some clipboard providers only support reading. */ }

        File copy = null;
        try (AssetFileDescriptor source = resolver.openAssetFileDescriptor(uri, "r")) {
            if (source == null || AndroidUtilities.isInternalUri(source.getParcelFileDescriptor().getFd())) return null;
            File cache = FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE);
            if (cache == null) cache = ApplicationLoader.applicationContext.getCacheDir();
            try (InputStream in = source.createInputStream()) {
                copy = writeCopy(cache, in, extension);
            }
        } catch (IOException | RuntimeException e) {
            if (copy != null) copy.delete();
            FileLog.e(e);
            return null;
        }
        return copy;
    }

    static File writeCopy(File cache, InputStream in, String extension) throws IOException {
        if (cache == null) throw new IOException("Media cache unavailable");
        File file = File.createTempFile("media_", extension == null || extension.isEmpty() ? ".jpg" : "." + extension, cache);
        boolean complete = false;
        try {
            try (FileOutputStream out = new FileOutputStream(file)) {
                byte[] buffer = new byte[16 * 1024];
                int n;
                while ((n = in.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            if (file.length() == 0) throw new IOException("Empty media import");
            complete = true;
            return file;
        } finally {
            if (!complete) file.delete();
        }
    }
}

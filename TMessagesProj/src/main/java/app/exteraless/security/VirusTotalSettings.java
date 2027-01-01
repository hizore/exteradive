package app.exteraless.security;

import android.content.Context;
import android.util.AtomicFile;
import org.telegram.messenger.ApplicationLoader;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Ключ остаётся в приватном каталоге, исключённом из резервных копий Android. */
public final class VirusTotalSettings {
    private VirusTotalSettings() { }
    private static AtomicFile file() {
        Context context = ApplicationLoader.applicationContext;
        return new AtomicFile(new File(context.getNoBackupFilesDir(), "virustotal-api-key"));
    }
    public static synchronized String key() {
        try { return new String(file().readFully(), StandardCharsets.UTF_8).trim(); }
        catch (Exception ignored) { return ""; }
    }
    public static synchronized void save(String value) throws Exception {
        AtomicFile target = file();
        if (value.isEmpty()) { target.delete(); return; }
        if (!value.matches("[a-fA-F0-9]{64}")) throw new IllegalArgumentException("Invalid API key");
        FileOutputStream out = null;
        try {
            out = target.startWrite();
            out.write(value.getBytes(StandardCharsets.UTF_8));
            target.finishWrite(out);
        } catch (Exception error) { target.failWrite(out); throw error; }
    }
}

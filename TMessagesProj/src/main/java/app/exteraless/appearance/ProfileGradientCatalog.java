package app.exteraless.appearance;

import android.content.Context;
import android.os.SystemClock;
import android.util.AtomicFile;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** Read-only snapshot, refreshed independently of which profiles the user visits. */
public final class ProfileGradientCatalog {
    private static final String URL = "https://hizore.github.io/exteradive-profile-catalog/gradients.json";
    private static final long REFRESH_INTERVAL = TimeUnit.HOURS.toMillis(1);
    private static final long RETRY_INTERVAL = TimeUnit.MINUTES.toMillis(15);
    private static final long MAX_CACHE_AGE = TimeUnit.HOURS.toMillis(24);
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> new Thread(r, "Profile gradient catalog"));
    private static final Runnable REFRESH = ProfileGradientCatalog::refresh;
    private static final Runnable EXPIRE = ProfileGradientCatalog::expire;

    private static final class Http {
        private static final OkHttpClient INSTANCE = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .callTimeout(12, TimeUnit.SECONDS)
                .build();
    }

    private record Snapshot(Map<Long, GradientStops> profiles, long expiresAt) {}
    private static final Snapshot EMPTY = new Snapshot(Collections.emptyMap(), 0);
    private static Snapshot snapshot = EMPTY;
    private static Context foregroundContext;
    private static boolean refreshing;
    private static long nextRefresh;
    private static boolean diskRead; // worker only

    private ProfileGradientCatalog() {}

    public static GradientStops get(long userId) {
        return userId > 0 && SystemClock.elapsedRealtime() < snapshot.expiresAt
                ? snapshot.profiles.getOrDefault(userId, GradientStops.AUTO) : GradientStops.AUTO;
    }

    /** Called on the UI thread when entering the unlocked app, never from an individual profile. */
    public static void startRefreshing(Context context) {
        if (foregroundContext != null) return;
        foregroundContext = context.getApplicationContext();
        refresh();
    }

    public static void stopRefreshing() {
        foregroundContext = null;
        AndroidUtilities.cancelRunOnUIThread(REFRESH);
    }

    private static void refresh() {
        AndroidUtilities.cancelRunOnUIThread(REFRESH);
        Context app = foregroundContext;
        if (app == null || refreshing) return;
        long remaining = nextRefresh - SystemClock.elapsedRealtime();
        if (remaining > 0) {
            AndroidUtilities.runOnUIThread(REFRESH, remaining);
            return;
        }
        refreshing = true;
        WORKER.execute(() -> {
            long delay = RETRY_INTERVAL;
            try {
                AtomicFile cache = new AtomicFile(new File(app.getCacheDir(), "published-profile-gradients.json"));
                if (!diskRead) {
                    diskRead = true;
                    try (InputStream input = cache.openRead()) {
                        long age = System.currentTimeMillis() - cache.getBaseFile().lastModified();
                        if (age >= 0 && age < MAX_CACHE_AGE) {
                            publish(parse(readLimited(input)), MAX_CACHE_AGE - age);
                            if (age < REFRESH_INTERVAL) {
                                delay = REFRESH_INTERVAL - age;
                                return;
                            }
                        }
                    } catch (IOException ignored) { // Fetch a clean copy instead of using a broken cache.
                    }
                }
                Request request = new Request.Builder().url(URL).header("Accept", "application/json").build();
                try (Response response = Http.INSTANCE.newCall(request).execute()) {
                    ResponseBody body = response.body();
                    if (response.code() != 200 || body == null || body.contentLength() > ProfileGradientCatalogData.MAX_BYTES) return;
                    byte[] bytes = readLimited(body.byteStream());
                    Map<Long, GradientStops> profiles = parse(bytes);
                    save(cache, bytes);
                    publish(profiles, MAX_CACHE_AGE);
                    delay = REFRESH_INTERVAL;
                }
            } catch (IOException ignored) { // Keep the last valid snapshot for a limited time.
            } finally {
                long wait = delay;
                AndroidUtilities.runOnUIThread(() -> {
                    refreshing = false;
                    nextRefresh = SystemClock.elapsedRealtime() + wait;
                    refresh();
                });
            }
        });
    }

    private static void publish(Map<Long, GradientStops> profiles, long timeLeft) {
        AndroidUtilities.runOnUIThread(() -> {
            long now = SystemClock.elapsedRealtime();
            boolean changed = !snapshot.profiles.equals(profiles) || (!profiles.isEmpty() && now >= snapshot.expiresAt);
            snapshot = profiles.isEmpty() ? EMPTY : new Snapshot(profiles, now + timeLeft);
            AndroidUtilities.cancelRunOnUIThread(EXPIRE);
            if (snapshot != EMPTY) AndroidUtilities.runOnUIThread(EXPIRE, timeLeft);
            if (changed) notifyChanged();
        });
    }

    private static void expire() {
        if (snapshot == EMPTY) return;
        long remaining = snapshot.expiresAt - SystemClock.elapsedRealtime();
        if (remaining > 0) {
            AndroidUtilities.runOnUIThread(EXPIRE, remaining);
        } else {
            snapshot = EMPTY;
            notifyChanged();
        }
    }

    private static void notifyChanged() {
        NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.publishedProfileGradientsChanged);
    }

    private static Map<Long, GradientStops> parse(byte[] bytes) throws IOException {
        return ProfileGradientCatalogData.parse(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString());
    }

    private static byte[] readLimited(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > ProfileGradientCatalogData.MAX_BYTES) throw new IOException("Gradient catalog exceeds size limit");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static void save(AtomicFile cache, byte[] bytes) {
        FileOutputStream output = null;
        try {
            output = cache.startWrite();
            output.write(bytes);
            cache.finishWrite(output);
        } catch (IOException ignored) {
            if (output != null) cache.failWrite(output);
        }
    }
}

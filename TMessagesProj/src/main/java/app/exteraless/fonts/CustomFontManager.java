package app.exteraless.fonts;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.telegram.messenger.ApplicationLoader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Locale;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Единый шрифт для TextView, Canvas и измерения текста во всех модулях приложения. */
public final class CustomFontManager {
    private static final long MAX_BYTES = 32L * 1024 * 1024;
    private static volatile Typeface font;
    private static volatile boolean initialized;
    private static final ConcurrentHashMap<Integer, Typeface> styles = new ConcurrentHashMap<>();
    private static final WeakHashMap<TextView, Typeface> appliedViews = new WeakHashMap<>();

    private CustomFontManager() { }

    private static SharedPreferences prefs() {
        return ApplicationLoader.applicationContext.getSharedPreferences("exteradive_font", Context.MODE_PRIVATE);
    }

    public static boolean enabled() { return prefs().getBoolean("enabled", false); }
    public static boolean hasFont() { return new File(ApplicationLoader.applicationContext.getFilesDir(), "custom-font.ttf").isFile(); }
    public static String name() { return prefs().getString("name", ""); }

    public static void setEnabled(boolean enabled) {
        prefs().edit().putBoolean("enabled", enabled && hasFont()).commit();
        // Изменения вступают в силу после перезапуска, чтобы все кэши Paint и Layout совпадали.
    }

    public static synchronized void initialize() {
        if (initialized || ApplicationLoader.applicationContext == null) return;
        if (enabled()) {
            try { font = Typeface.createFromFile(new File(ApplicationLoader.applicationContext.getFilesDir(), "custom-font.ttf")); }
            catch (RuntimeException ignored) { prefs().edit().putBoolean("enabled", false).apply(); }
        }
        initialized = true;
    }

    public static Typeface resolve(Typeface original) {
        if (!initialized) initialize();
        Typeface base = font;
        if (base == null) return original;
        boolean italic = original != null && original.isItalic();
        int weight = original == null ? 400 : Build.VERSION.SDK_INT >= 28 ? original.getWeight() : original.isBold() ? 700 : 400;
        int key = weight * 2 + (italic ? 1 : 0);
        return styles.computeIfAbsent(key, unused -> Build.VERSION.SDK_INT >= 28
                ? Typeface.create(base, weight, italic)
                : Typeface.create(base, (weight >= 600 ? Typeface.BOLD : 0) | (italic ? Typeface.ITALIC : 0)));
    }

    public static Paint applyPaint(Paint paint) {
        if (paint != null) {
            Typeface old = paint.getTypeface();
            Typeface next = resolve(old);
            if (old != next) paint.setTypeface(next);
        }
        return paint;
    }

    public static void applyView(TextView view) {
        if (font == null) return;
        Typeface current = view.getTypeface();
        Typeface next = resolve(current);
        if (current != next) view.setTypeface(next);
    }

    public static void register(Application application) {
        initialize();
        if (font == null) return;
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            public void onActivityCreated(Activity activity, Bundle state) {
                View decor = activity.getWindow().getDecorView();
                // Охватывает и TextView, созданные системным LayoutInflater из XML.
                decor.getViewTreeObserver().addOnGlobalLayoutListener(() -> visit(decor));
            }
            public void onActivityStarted(Activity a) { }
            public void onActivityResumed(Activity a) { }
            public void onActivityPaused(Activity a) { }
            public void onActivityStopped(Activity a) { }
            public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            public void onActivityDestroyed(Activity a) { }
        });
    }

    private static void visit(View view) {
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            if (appliedViews.get(text) != text.getTypeface() || !appliedViews.containsKey(text)) {
                applyView(text);
                appliedViews.put(text, text.getTypeface());
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) visit(group.getChildAt(i));
        }
    }

    /** Копируем выбранный документ в приватное хранилище без зависимости от URI после перезапуска. */
    public static void importFont(Context context, Uri uri) throws Exception {
        String name = null;
        try (android.database.Cursor cursor = context.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        }
        if (name == null || !name.toLowerCase(Locale.ROOT).endsWith(".ttf")) throw new IllegalArgumentException("TTF required");
        File pending = File.createTempFile("font-", ".ttf", context.getFilesDir());
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(pending)) {
                if (in == null) throw new java.io.IOException("Cannot open font");
                byte[] buffer = new byte[16384];
                long total = 0;
                int count;
                while ((count = in.read(buffer)) != -1) {
                    total += count;
                    if (total > MAX_BYTES) throw new java.io.IOException("Font exceeds 32 MB");
                    out.write(buffer, 0, count);
                }
                out.getFD().sync();
            }
            byte[] magic = new byte[4];
            try (java.io.FileInputStream in = new java.io.FileInputStream(pending)) {
                if (in.read(magic) != 4 || !((magic[0] == 0 && magic[1] == 1 && magic[2] == 0 && magic[3] == 0)
                        || (magic[0] == 't' && magic[1] == 'r' && magic[2] == 'u' && magic[3] == 'e'))) {
                    throw new IllegalArgumentException("Invalid TrueType font");
                }
            }
            Typeface.createFromFile(pending);
            File target = new File(context.getFilesDir(), "custom-font.ttf");
            android.system.Os.rename(pending.getAbsolutePath(), target.getAbsolutePath());
            if (!prefs().edit().putString("name", name).commit()) throw new java.io.IOException("Cannot save font settings");
        } finally { pending.delete(); }
    }
}

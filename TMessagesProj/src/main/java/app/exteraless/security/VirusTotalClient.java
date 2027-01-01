package app.exteraless.security;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** API v3. Отчёты читаются по SHA-256, загрузка выполняется только после подтверждения. */
public final class VirusTotalClient {
    private static final String API = "https://www.virustotal.com/api/v3/";
    public static final long MAX_UPLOAD_BYTES = 650L * 1024 * 1024;
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.MINUTES).callTimeout(6, TimeUnit.MINUTES)
            .followRedirects(false).followSslRedirects(false).build();
    // Общий лимит для параллельных проверок с бесплатным персональным ключом.
    private static final Object RATE_LOCK = new Object();
    private static long nextRequestAt;
    private final String key;
    private volatile Call active;
    private volatile boolean cancelled;

    public static final class ApiException extends IOException {
        public final int status;
        ApiException(int status) { super("VirusTotal HTTP " + status); this.status = status; }
    }

    public VirusTotalClient(String key) { this.key = key; }
    public void cancel() { cancelled = true; Call call = active; if (call != null) call.cancel(); }
    public void checkCancelled() throws IOException {
        if (cancelled || Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
    }

    public String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) { checkCancelled(); digest.update(buffer, 0, count); }
        }
        StringBuilder result = new StringBuilder(64);
        for (byte b : digest.digest()) result.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return result.toString();
    }

    private void awaitRequestSlot() throws Exception {
        while (true) {
            checkCancelled();
            long wait;
            synchronized (RATE_LOCK) {
                long now = android.os.SystemClock.elapsedRealtime();
                wait = nextRequestAt - now;
                if (wait <= 0) {
                    nextRequestAt = now + 16_000;
                    return;
                }
            }
            Thread.sleep(Math.min(wait, 250));
        }
    }

    private JSONObject request(String url, RequestBody body) throws Exception {
        checkCancelled();
        // API-ключ никогда не отправляется на сторонний хост, включая URL загрузки от API.
        okhttp3.HttpUrl parsed = okhttp3.HttpUrl.parse(url);
        if (parsed == null || !"https".equals(parsed.scheme()) || !"www.virustotal.com".equals(parsed.host()) || parsed.port() != 443) {
            throw new IOException("Invalid VirusTotal endpoint");
        }
        awaitRequestSlot();
        Request.Builder builder = new Request.Builder().url(parsed).header("x-apikey", key).header("Accept", "application/json");
        if (body != null) builder.post(body);
        Call call = HTTP.newCall(builder.build());
        active = call;
        checkCancelled();
        try (Response response = call.execute()) {
            if (!response.isSuccessful()) throw new ApiException(response.code());
            ResponseBody responseBody = response.body();
            if (responseBody == null) throw new IOException("Empty response");
            try (okio.BufferedSource source = responseBody.source()) {
                if (source.request(2 * 1024 * 1024 + 1) && source.buffer().size() > 2 * 1024 * 1024) throw new IOException("Response too large");
                return new JSONObject(source.readUtf8());
            }
        } finally { active = null; }
    }

    public JSONObject lookup(String hash) throws Exception {
        try { return request(API + "files/" + hash, null).getJSONObject("data").getJSONObject("attributes"); }
        catch (ApiException error) { if (error.status == 404) return null; throw error; }
    }

    public String upload(File file) throws Exception {
        if (file.length() > MAX_UPLOAD_BYTES) throw new IOException("File exceeds 650 MB");
        String url = API + "files";
        if (file.length() > 32L * 1024 * 1024) url = request(API + "files/upload_url", null).getString("data");
        RequestBody body = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("file", file.getName(), RequestBody.create(MediaType.parse("application/octet-stream"), file)).build();
        return request(url, body).getJSONObject("data").getString("id");
    }

    public JSONObject analysis(String id) throws Exception {
        if (!id.matches("[a-zA-Z0-9_+=:-]+")) throw new IOException("Invalid analysis ID");
        return request(API + "analyses/" + id, null).getJSONObject("data").getJSONObject("attributes");
    }

    public static String detections(JSONObject attributes) {
        JSONObject results = attributes.optJSONObject("last_analysis_results");
        if (results == null) results = attributes.optJSONObject("results");
        if (results == null) return "";
        StringBuilder text = new StringBuilder();
        Iterator<String> keys = results.keys();
        int shown = 0;
        while (keys.hasNext() && shown < 20) {
            String engine = keys.next();
            JSONObject result = results.optJSONObject(engine);
            if (result == null) continue;
            String category = result.optString("category");
            if ("malicious".equals(category) || "suspicious".equals(category)) {
                text.append('\n').append(engine).append(": ").append(result.optString("result", category));
                shown++;
            }
        }
        return text.toString();
    }
}

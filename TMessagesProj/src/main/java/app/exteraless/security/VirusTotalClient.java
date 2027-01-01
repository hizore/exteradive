package app.exteraless.security;

import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.ArrayList;
import java.util.Collections;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.ProtocolException;
import okhttp3.Dns;
import okhttp3.Protocol;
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
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.MINUTES).callTimeout(6, TimeUnit.MINUTES)
            .followRedirects(false).followSslRedirects(false).build();
    // Используем тот же системный маршрут и прокси. Меняем только протокол и порядок
    // адресов, полученных системным DNS. VPN не обходится, сертификаты проверяются.
    private static final OkHttpClient COMPATIBLE_HTTP = HTTP.newBuilder()
            .retryOnConnectionFailure(false).protocols(Collections.singletonList(Protocol.HTTP_1_1))
            .dns(host -> preferIpv4(Dns.SYSTEM.lookup(host))).build();
    private static final OkHttpClient READ_HTTP = HTTP.newBuilder().callTimeout(60, TimeUnit.SECONDS).build();
    private static final OkHttpClient COMPATIBLE_READ_HTTP = COMPATIBLE_HTTP.newBuilder().callTimeout(60, TimeUnit.SECONDS).build();
    private final java.util.function.Consumer<Integer> onRetry;
    private final OkHttpClient readHttp, compatibleReadHttp, uploadHttp;

    static java.util.List<InetAddress> preferIpv4(java.util.List<InetAddress> addresses) {
        java.util.List<InetAddress> sorted = new ArrayList<>(addresses);
        sorted.sort((a, b) -> Boolean.compare(!(a instanceof Inet4Address), !(b instanceof Inet4Address)));
        return sorted;
    }

    // Общий лимит для параллельных проверок с бесплатным персональным ключом.
    private static final Object RATE_LOCK = new Object();
    private static long nextRequestAt;
    private final String key;
    private volatile Call active;
    private volatile boolean cancelled;

    public static final class EndpointException extends ProtocolException {
        EndpointException() { super("Invalid VirusTotal endpoint"); }
    }

    public static final class ApiException extends IOException {
        public final int status;
        public final String code;
        public final int retryAfter;
        ApiException(int status, String code, int retryAfter) {
            super("VirusTotal HTTP " + status);
            this.status = status;
            this.code = code != null && code.matches("[A-Za-z0-9_]{1,80}") ? code : "";
            this.retryAfter = Math.max(0, Math.min(retryAfter, 300));
        }
    }

    public VirusTotalClient(String key) { this(key, ignored -> { }); }
    public VirusTotalClient(String key, java.util.function.Consumer<Integer> onRetry) {
        this(key, onRetry, READ_HTTP, COMPATIBLE_READ_HTTP, COMPATIBLE_HTTP);
    }
    VirusTotalClient(String key, java.util.function.Consumer<Integer> onRetry,
                     OkHttpClient readHttp, OkHttpClient compatibleReadHttp, OkHttpClient uploadHttp) {
        this.key = key; this.onRetry = onRetry;
        this.readHttp = readHttp; this.compatibleReadHttp = compatibleReadHttp; this.uploadHttp = uploadHttp;
    }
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
        return request(url, body, false);
    }

    private JSONObject request(String url, RequestBody body, boolean serverIssuedUpload) throws Exception {
        checkCancelled();
        okhttp3.HttpUrl parsed = normalizeEndpoint(okhttp3.HttpUrl.parse(url), body != null && serverIssuedUpload);
        // Второй официальный хост разрешён только для POST по адресу, полученному
        // от авторизованного /files/upload_url. Поддоменные маски не используются.
        if (!allowedEndpoint(parsed, body != null && serverIssuedUpload)) throw new EndpointException();
        // Повторяем автоматически только GET. POST может уже принять файл до обрыва.
        for (int attempt = 0; ; attempt++) {
            awaitRequestSlot();
            Request.Builder builder = new Request.Builder().url(parsed).header("x-apikey", key)
                    .header("Accept", "application/json").header("User-Agent", "exteradive VirusTotal/1.0");
            if (body != null) builder.post(singleUse(body));
            OkHttpClient transport = body != null ? uploadHttp : attempt == 0 ? readHttp : compatibleReadHttp;
            Call call = transport.newCall(builder.build());
            active = call;
            try {
                checkCancelled();
                try (Response response = call.execute()) {
                    if (!response.isSuccessful()) {
                        String code = "";
                        try {
                            JSONObject error = new JSONObject(response.peekBody(8192).string()).optJSONObject("error");
                            if (error != null) code = error.optString("code");
                        } catch (org.json.JSONException ignored) { }
                        int retryAfter = 0;
                        try { retryAfter = Integer.parseInt(response.header("Retry-After", "0")); }
                        catch (NumberFormatException ignored) { }
                        throw new ApiException(response.code(), code, retryAfter);
                    }
                    ResponseBody responseBody = response.body();
                    if (responseBody == null) throw new ProtocolException("Empty response");
                    try (okio.BufferedSource source = responseBody.source()) {
                        if (source.request(2 * 1024 * 1024 + 1) && source.buffer().size() > 2 * 1024 * 1024)
                            throw new ProtocolException("Response too large");
                        return new JSONObject(source.readUtf8());
                    }
                }
            } catch (IOException error) {
                checkCancelled();
                if (!shouldRetry(error, body != null, attempt)) throw error;
                onRetry.accept(attempt + 1);
                int seconds = error instanceof ApiException ? ((ApiException) error).retryAfter : 0;
                long until = android.os.SystemClock.elapsedRealtime() + seconds * 1000L;
                while (android.os.SystemClock.elapsedRealtime() < until) {
                    checkCancelled(); Thread.sleep(250);
                }
            } finally { active = null; }
        }
    }

    static okhttp3.HttpUrl normalizeEndpoint(okhttp3.HttpUrl url, boolean upload) {
        // В документации upload_url также встречается адрес с http. Для двух
        // официальных хостов повышаем его до HTTPS до создания запроса с ключом.
        // Другие порты и хосты, user-info и фрагменты по-прежнему запрещены.
        if (upload && url != null && "http".equals(url.scheme()) && url.port() == 80
                && url.username().isEmpty() && url.password().isEmpty() && url.fragment() == null
                && ("www.virustotal.com".equals(url.host()) || "bigfiles.virustotal.com".equals(url.host()))) {
            return url.newBuilder().scheme("https").port(443).build();
        }
        return url;
    }

    static boolean allowedEndpoint(okhttp3.HttpUrl url, boolean upload) {
        return url != null && "https".equals(url.scheme()) && url.port() == 443
                && url.username().isEmpty() && url.password().isEmpty() && url.fragment() == null
                && ("www.virustotal.com".equals(url.host())
                    || (upload && "bigfiles.virustotal.com".equals(url.host())));
    }

    private static RequestBody singleUse(RequestBody body) {
        // OkHttp также может повторять POST после HTTP 503 с Retry-After: 0.
        // Однократное тело запрещает такой повтор после отправки файла.
        return new RequestBody() {
            @Override public MediaType contentType() { return body.contentType(); }
            @Override public long contentLength() throws IOException { return body.contentLength(); }
            @Override public void writeTo(okio.BufferedSink sink) throws IOException { body.writeTo(sink); }
            @Override public boolean isOneShot() { return true; }
        };
    }

    static boolean shouldRetry(IOException error, boolean upload, int attempt) {
        if (upload || attempt >= 2 || certificateFailure(error) || error instanceof ProtocolException) return false;
        if (error instanceof ApiException) {
            ApiException api = (ApiException) error;
            return api.retryAfter <= 60 && (api.status == 429 || api.status == 502 || api.status == 503 || api.status == 504);
        }
        // Включает DNS, таймаут, сброс соединения и сбой потока HTTP/2.
        return true;
    }

    private static boolean certificateFailure(Throwable error) {
        // Не повторяем ошибки доверия сертификату и проверки имени сервера.
        for (int depth = 0; error != null && depth < 12; depth++, error = error.getCause()) {
            if (error instanceof java.security.cert.CertificateException || error instanceof javax.net.ssl.SSLPeerUnverifiedException) return true;
        }
        return false;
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
        return request(url, body, file.length() > 32L * 1024 * 1024).getJSONObject("data").getString("id");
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

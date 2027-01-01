package app.exteraless.update;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;

import androidx.core.content.pm.PackageInfoCompat;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.ProtocolException;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

final class GithubUpdateClient {
    private static final int MAX_METADATA_BYTES = 1024 * 1024;
    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    static final class Operation {
        private final Call.Factory calls;
        private boolean cancelled;
        private Call call;

        Operation() {
            this(HTTP);
        }

        Operation(Call.Factory calls) {
            this.calls = calls;
        }

        synchronized void cancel() {
            cancelled = true;
            if (call != null) {
                call.cancel();
            }
        }

        synchronized void ensureActive() throws InterruptedIOException {
            if (cancelled) {
                throw new InterruptedIOException("Update cancelled");
            }
        }

        private synchronized Call prepare(Request request) throws InterruptedIOException {
            ensureActive();
            return call = calls.newCall(request);
        }
    }

    static final class UnsupportedBuildException extends IOException {
    }

    static final class HttpStatusException extends IOException {
        final boolean canUseAlternateRoute;
        final boolean apiQuotaExhausted;

        HttpStatusException(Response response) {
            super("GitHub HTTP " + response.code());
            int code = response.code();
            String retryAfter = response.header("Retry-After");
            boolean retryAllowed = retryAfter == null || retryAfter.equals("0");
            boolean quotaExhausted = "0".equals(response.header("X-RateLimit-Remaining"));
            apiQuotaExhausted = retryAllowed && (code == 403 || code == 429) && quotaExhausted;
            canUseAlternateRoute = retryAllowed && !quotaExhausted
                    && (code == 403 || code == 408 || code == 451 || code == 500 || code == 502 || code == 503 || code == 504);
        }
    }

    static GithubRelease check(Context context, Operation operation, long timeoutMillis)
            throws IOException, PackageManager.NameNotFoundException {
        PackageInfo installed = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        GithubRelease.Abi abi = installedAbi(installed);
        if (abi == null) {
            throw new UnsupportedBuildException();
        }
        long versionCode = PackageInfoCompat.getLongVersionCode(installed);
        pruneCache(context, null, versionCode);
        return checkLatest(abi, versionCode, operation, timeoutMillis);
    }

    static GithubRelease checkLatest(GithubRelease.Abi abi, long versionCode, Operation operation, long timeoutMillis)
            throws IOException {
        long budget = TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        long startedAt = System.nanoTime();
        String metadata;
        try {
            // Reserve part of this check's deadline for the public release page on github.com.
            metadata = readMetadata(request(GithubRelease.LATEST_URL).header("Accept", "application/vnd.github+json").build(),
                    operation, startedAt + budget / 2);
        } catch (IOException primaryError) {
            operation.ensureActive();
            // Going to the public release page does not make another REST request on an exhausted API quota.
            boolean canUseWeb = canUseAlternateRoute(primaryError)
                    || primaryError instanceof HttpStatusException status && status.apiQuotaExhausted;
            if (!canUseWeb || System.nanoTime() - startedAt >= budget) {
                throw primaryError;
            }
            try {
                return checkWeb(abi, versionCode, operation, startedAt + budget);
            } catch (IOException webError) {
                if (webError != primaryError) webError.addSuppressed(primaryError);
                throw webError;
            }
        }
        // An authoritative API response with no eligible release or invalid metadata is not retried.
        return GithubRelease.select(metadata, abi, versionCode);
    }

    private static boolean canUseAlternateRoute(IOException error) {
        if (error instanceof HttpStatusException status) {
            return status.canUseAlternateRoute;
        }
        return error instanceof InterruptedIOException || error instanceof SocketException
                || error instanceof UnknownHostException || error instanceof EOFException || error instanceof ProtocolException;
    }

    private static GithubRelease checkWeb(GithubRelease.Abi abi, long installedVersionCode, Operation operation, long deadline) throws IOException {
        String tag;
        try (Response response = execute(request(GithubRelease.WEB_LATEST_URL).build(), operation, deadline)) {
            if (!response.isRedirect() || response.header("Location") == null) throw new HttpStatusException(response);
            tag = GithubRelease.tagFromWebRedirect(response.header("Location"));
        }
        if (GithubRelease.versionCode(tag) <= installedVersionCode) return null;
        String html = readMetadata(request(GithubRelease.expandedAssetsUrl(tag)).build(), operation, deadline);
        byte[] digest = GithubRelease.webDigest(html, tag, abi);
        // The release page rounds the size. Probe the exact byte count without downloading the APK.
        long size;
        try (Response response = openAsset(GithubRelease.assetUrl(tag, abi), false, true, operation, deadline)) {
            requireBody(response);
            try {
                size = Long.parseLong(response.header("Content-Length"));
            } catch (NumberFormatException error) {
                throw new IOException("Missing exact APK size on GitHub", error);
            }
        }
        return GithubRelease.fromWeb(tag, abi, size, digest, readWebNotes(tag, operation, deadline));
    }

    private static List<String> readWebNotes(String tag, Operation operation, long deadline) throws IOException {
        // README доступен через тот же CDN, что и APK, без обращения к REST API.
        // Отсутствующий README у старого релиза не должен мешать обновлению.
        try (Response response = openAsset(GithubRelease.readmeUrl(tag), false, false, operation, deadline)) {
            return GithubReleaseNotes.summarize(readMetadataBody(requireBody(response)));
        } catch (IOException error) {
            operation.ensureActive();
            return List.of();
        }
    }

    private static String readMetadata(Request request, Operation operation, long deadline) throws IOException {
        try (Response response = execute(request, operation, deadline)) {
            return readMetadataBody(requireBody(response));
        }
    }

    private static String readMetadataBody(ResponseBody body) throws IOException {
        ByteArrayOutputStream json = new ByteArrayOutputStream();
        InputStream input = body.byteStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (json.size() + count > MAX_METADATA_BYTES) {
                throw new IOException("Release response is too large");
            }
            json.write(buffer, 0, count);
        }
        return new String(json.toByteArray(), StandardCharsets.UTF_8);
    }

    static File download(Context context, GithubRelease release, Operation operation, IntConsumer progress)
            throws IOException, PackageManager.NameNotFoundException {
        PackageManager manager = context.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo installed = manager.getPackageInfo(context.getPackageName(), flags);
        if (release.abi != installedAbi(installed) || release.versionCode <= PackageInfoCompat.getLongVersionCode(installed)) {
            throw new GithubRelease.InvalidApkException();
        }
        File directory = cacheDir(context);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Cannot create OTA cache directory");
        }
        File ready = new File(directory, release.versionCode + "-" + release.abi.assetName());
        operation.ensureActive();
        if (ready.isFile()) {
            try (InputStream input = new FileInputStream(ready)) {
                release.copyVerified(input, null, null);
                verifyPackage(manager, installed, flags, release, ready);
                operation.ensureActive();
                return ready;
            } catch (GithubRelease.InvalidApkException ignored) {
                if (!ready.delete()) {
                    throw new IOException("Cannot remove invalid OTA cache entry");
                }
            }
        }

        File partial = File.createTempFile("pending-", ".apk", directory);
        try {
            downloadAsset(release, operation, partial, progress);
            operation.ensureActive();
            verifyPackage(manager, installed, flags, release, partial);
            operation.ensureActive();
            if (!partial.renameTo(ready)) {
                throw new IOException("Cannot store verified update");
            }
            pruneCache(context, ready, release.versionCode);
            return ready;
        } finally {
            partial.delete();
        }
    }

    static void downloadAsset(GithubRelease release, Operation operation, File partial, IntConsumer progress) throws IOException {
        try {
            downloadAssetOnce(release, operation, partial, progress, false);
        } catch (IOException primaryError) {
            operation.ensureActive();
            if (!canUseAlternateRoute(primaryError) && !(primaryError instanceof GithubRelease.IncompleteApkException)) {
                throw primaryError;
            }
            if (progress != null) progress.accept(0);
            try {
                // Start fresh. The REST asset endpoint can issue a new CDN redirect when github.com is unreachable.
                downloadAssetOnce(release, operation, partial, progress, release.apiAssetUrl != null);
            } catch (IOException retryError) {
                if (retryError != primaryError) retryError.addSuppressed(primaryError);
                throw retryError;
            }
        }
    }

    private static void downloadAssetOnce(GithubRelease release, Operation operation, File partial, IntConsumer progress, boolean useApi) throws IOException {
        try (Response response = openAsset(useApi ? release.apiAssetUrl : release.url, useApi, false, operation, 0)) {
            ResponseBody body = requireBody(response);
            final long length = body.contentLength();
            if (length >= 0 && length < release.size) {
                throw new GithubRelease.IncompleteApkException();
            }
            if (length > release.size) {
                throw new GithubRelease.InvalidApkException();
            }
            try (FileOutputStream output = new FileOutputStream(partial)) {
                release.copyVerified(body.byteStream(), output, progress);
            }
        }
    }

    private static GithubRelease.Abi installedAbi(PackageInfo installed) throws IOException {
        // The APK contents, not Build.SUPPORTED_ABIS, identify the channel of a standalone build.
        if (installed.applicationInfo == null || installed.applicationInfo.sourceDir == null || hasSplits(installed)) {
            return null;
        }
        return GithubRelease.Abi.read(new File(installed.applicationInfo.sourceDir));
    }

    private static boolean hasSplits(PackageInfo info) {
        return info.splitNames != null && info.splitNames.length != 0
                || info.applicationInfo != null && info.applicationInfo.splitSourceDirs != null && info.applicationInfo.splitSourceDirs.length != 0;
    }

    private static void verifyPackage(PackageManager manager, PackageInfo installed, int flags, GithubRelease release, File apk) throws IOException {
        PackageInfo candidate = manager.getPackageArchiveInfo(apk.getPath(), flags);
        if (candidate == null || !installed.packageName.equals(candidate.packageName) || hasSplits(candidate)
                || PackageInfoCompat.getLongVersionCode(candidate) != release.versionCode
                || !release.version.equals(candidate.versionName)
                || !sameSigners(signers(installed), signers(candidate)) || GithubRelease.Abi.read(apk) != release.abi) {
            throw new GithubRelease.InvalidApkException();
        }
    }

    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT >= 28) {
            return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
        }
        return info.signatures;
    }

    private static boolean sameSigners(Signature[] installed, Signature[] candidate) {
        return installed != null && candidate != null && installed.length > 0 && installed.length == candidate.length
                && new HashSet<>(Arrays.asList(installed)).equals(new HashSet<>(Arrays.asList(candidate)));
    }

    private static Request.Builder request(String url) {
        return new Request.Builder().url(url).header("User-Agent", "ExteraDive-Updater");
    }

    private static Response execute(Request request, Operation operation, long deadline) throws IOException {
        Call call = operation.prepare(request);
        if (deadline != 0) {
            if (deadline - System.nanoTime() <= 0) throw new InterruptedIOException("GitHub update check timed out");
            call.timeout().deadlineNanoTime(deadline);
        }
        return call.execute();
    }

    private static Response openAsset(String url, boolean api, boolean head, Operation operation, long deadline) throws IOException {
        URI current = URI.create(url);
        for (int i = 0; i < 5; ++i) {
            Request.Builder request = request(current.toString()).header("Accept-Encoding", "identity");
            if (head) request.head();
            if (api && i == 0) request.header("Accept", "application/octet-stream");
            Response response = execute(request.build(), operation, deadline);
            if (!response.isRedirect()) {
                return response;
            }
            String location;
            try (response) {
                location = response.header("Location");
            }
            if (location == null) {
                throw new IOException("Missing GitHub asset redirect");
            }
            try {
                current = current.resolve(location);
            } catch (IllegalArgumentException exception) {
                throw new IOException("Malformed GitHub asset redirect", exception);
            }
            if (!GithubRelease.isAssetRedirect(current)) {
                throw new IOException("Unexpected GitHub asset redirect");
            }
        }
        throw new IOException("Too many GitHub asset redirects");
    }

    private static ResponseBody requireBody(Response response) throws IOException {
        if (response.code() != 200) {
            throw new HttpStatusException(response);
        }
        ResponseBody body = response.body();
        if (body == null) {
            throw new IOException("GitHub response has no body");
        }
        return body;
    }

    private static File cacheDir(Context context) {
        return new File(context.getCacheDir(), "github-updates");
    }

    private static void pruneCache(Context context, File keep, long versionCode) {
        File[] files = cacheDir(context).listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.equals(keep)) {
                continue;
            }
            String name = file.getName();
            if (name.startsWith("pending-") && name.endsWith(".apk")) {
                file.delete();
            } else if (name.matches("[0-9]{1,10}-exteradive-(arm64-v8a|armeabi-v7a)\\.apk")
                    && Long.parseLong(name.substring(0, name.indexOf('-'))) <= versionCode) {
                file.delete();
            }
        }
    }
}

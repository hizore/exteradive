package app.exteraless.update;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Enumeration;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class GithubRelease {
    private static final String API_ROOT = "https://api.github.com/repos/hizore/exteradive/releases/";
    private static final String WEB_ROOT = "https://github.com/hizore/exteradive/releases/";
    static final String LATEST_URL = API_ROOT + "latest";
    static final String WEB_LATEST_URL = WEB_ROOT + "latest";
    private static final Pattern TAG = Pattern.compile("v([0-9]+\\.[0-9]+\\.[0-9]+)-([1-9][0-9]{0,9})");
    private static final Pattern DIGEST = Pattern.compile("sha256:([a-fA-F0-9]{64})");
    private static final Pattern ASSET_ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern ASSET_ROW = Pattern.compile("<li\\b[^>]*>(.*?)</li>", Pattern.DOTALL);
    private static final Pattern ASSET_LINK = Pattern.compile("<a\\b[^>]*?\\shref=\"([^\"]*)\"");
    private static final Pattern CLIPBOARD_DIGEST = Pattern.compile("<clipboard-copy\\s+([^>]*)>");
    private static final Pattern CLIPBOARD_VALUE = Pattern.compile("(?:^|\\s)value=\"([^\"]*)\"");
    private static final long MAX_APK_BYTES = 512L * 1024 * 1024;

    enum Abi {
        ARM64("arm64-v8a", 2, 183), ARMV7("armeabi-v7a", 1, 40);

        final String id;
        private final int elfClass;
        private final int elfMachine;

        Abi(String id, int elfClass, int elfMachine) {
            this.id = id;
            this.elfClass = elfClass;
            this.elfMachine = elfMachine;
        }

        String assetName() {
            return "exteradive-" + id + ".apk";
        }

        static Abi read(File apk) throws IOException {
            Abi result = null;
            try (ZipFile zip = new ZipFile(apk)) {
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    String name = entry.getName();
                    if (entry.isDirectory() || !name.startsWith("lib/") || !name.endsWith(".so")) {
                        continue;
                    }
                    int slash = name.indexOf('/', 4);
                    if (slash < 0 || name.indexOf('/', slash + 1) >= 0) {
                        return null;
                    }
                    String abi = name.substring(4, slash);
                    Abi found = ARM64.id.equals(abi) ? ARM64 : ARMV7.id.equals(abi) ? ARMV7 : null;
                    if (found == null || (result != null && result != found) || !found.matchesElf(zip, entry)) {
                        return null;
                    }
                    result = found;
                }
            }
            return result;
        }

        private boolean matchesElf(ZipFile apk, ZipEntry entry) throws IOException {
            byte[] header = new byte[20];
            try (DataInputStream stream = new DataInputStream(apk.getInputStream(entry))) {
                stream.readFully(header);
            } catch (EOFException exception) {
                return false;
            }
            return header[0] == 0x7f && header[1] == 'E' && header[2] == 'L' && header[3] == 'F'
                    && header[4] == elfClass && header[5] == 1 && header[6] == 1
                    && header[16] == 3 && header[17] == 0 // Little-endian ET_DYN.
                    && ((header[18] & 0xff) | ((header[19] & 0xff) << 8)) == elfMachine;
        }
    }

    static final class MissingAssetException extends IOException {
        final Abi abi;

        MissingAssetException(Abi abi) {
            this.abi = abi;
        }
    }

    static class InvalidApkException extends IOException {
    }

    static final class IncompleteApkException extends InvalidApkException {
    }

    final Abi abi;
    final String version;
    final long versionCode;
    final String url;
    final String apiAssetUrl;
    final long size;
    final List<String> notes;
    private final byte[] sha256;

    private GithubRelease(Abi abi, String version, long versionCode, String url, String apiAssetUrl, long size, byte[] sha256, List<String> notes) {
        this.abi = abi;
        this.version = version;
        this.versionCode = versionCode;
        this.url = url;
        this.apiAssetUrl = apiAssetUrl;
        this.size = size;
        this.notes = notes;
        this.sha256 = sha256;
    }

    static GithubRelease select(String json, Abi abi, long installedVersionCode) throws IOException {
        try {
            JsonObject release = JsonParser.parseString(json).getAsJsonObject();
            if (readFlag(release, "draft") || readFlag(release, "prerelease")) {
                return null;
            }
            String tag = readString(release, "tag_name");
            Matcher tagParts = requireTag(tag);
            long versionCode = Long.parseLong(tagParts.group(2));
            if (versionCode <= installedVersionCode) {
                return null;
            }
            if (!(release.get("assets") instanceof JsonArray assets)) {
                throw new IOException("Missing release assets");
            }
            String assetName = abi.assetName();
            JsonObject apk = null;
            for (JsonElement item : assets) {
                if (item instanceof JsonObject asset && assetName.equals(readString(asset, "name"))) {
                    if (apk != null) {
                        throw new IOException("Duplicate APK asset");
                    }
                    apk = asset;
                }
            }
            if (apk == null || !"uploaded".equals(readString(apk, "state"))) {
                throw new MissingAssetException(abi);
            }

            String url = assetUrl(tag, abi);
            JsonElement sizeEntry = apk.get("size");
            long size = sizeEntry instanceof JsonPrimitive value && value.isNumber() ? Long.parseLong(value.getAsString()) : -1;
            if (!url.equals(readString(apk, "browser_download_url"))) {
                throw new IOException("Invalid APK asset metadata");
            }
            JsonElement idEntry = apk.get("id");
            String id = idEntry instanceof JsonPrimitive value && value.isNumber() ? value.getAsString() : "";
            String apiAssetUrl = ASSET_ID.matcher(id).matches() ? API_ROOT + "assets/" + id : null;
            return new GithubRelease(abi, tagParts.group(1), versionCode, url, apiAssetUrl, requireSize(size),
                    requireDigest(readString(apk, "digest")), GithubReleaseNotes.summarize(readString(release, "body")));
        } catch (JsonParseException | IllegalStateException | NumberFormatException exception) {
            throw new IOException("Invalid GitHub release response", exception);
        }
    }

    static String tagFromWebRedirect(String location) throws IOException {
        String target;
        try {
            target = URI.create(WEB_LATEST_URL).resolve(location).toString();
        } catch (IllegalArgumentException exception) {
            throw new IOException("Malformed GitHub release redirect", exception);
        }
        String prefix = WEB_ROOT + "tag/";
        if (!target.startsWith(prefix)) throw new IOException("Unexpected GitHub release redirect");
        String tag = target.substring(prefix.length());
        requireTag(tag);
        return tag;
    }

    static long versionCode(String tag) throws IOException {
        return Long.parseLong(requireTag(tag).group(2));
    }

    static String expandedAssetsUrl(String tag) {
        return WEB_ROOT + "expanded_assets/" + tag;
    }

    static String assetUrl(String tag, Abi abi) {
        return WEB_ROOT + "download/" + tag + "/" + abi.assetName();
    }

    static String readmeUrl(String tag) {
        return WEB_ROOT + "download/" + tag + "/README.md";
    }

    static byte[] webDigest(String html, String tag, Abi abi) throws IOException {
        // GitHub's expanded_assets fragment binds the full SHA-256 to the exact asset in its own row.
        // Do not accept rounded sizes, source archives or an adjacent ABI's digest.
        String expectedPath = URI.create(assetUrl(tag, abi)).getRawPath();
        Pattern label = Pattern.compile("(?:^|\\s)aria-label=\"Copy to clipboard digest for " + Pattern.quote(abi.assetName()) + "\"");
        byte[] digest = null;
        Matcher rows = ASSET_ROW.matcher(html);
        while (rows.find()) {
            String row = rows.group(1);
            Matcher links = ASSET_LINK.matcher(row);
            while (links.find()) {
                if (!expectedPath.equals(links.group(1))) continue;
                if (digest != null) throw new IOException("Duplicate APK asset");
                Matcher copies = CLIPBOARD_DIGEST.matcher(row);
                while (copies.find()) {
                    String attrs = copies.group(1);
                    if (!label.matcher(attrs).find()) continue;
                    Matcher value = CLIPBOARD_VALUE.matcher(attrs);
                    if (digest != null || !value.find()) throw new IOException("Invalid digest on GitHub release page");
                    digest = requireDigest(value.group(1));
                }
                if (digest == null) throw new IOException("Missing digest on GitHub release page");
            }
        }
        if (digest == null) throw new MissingAssetException(abi);
        return digest;
    }

    static GithubRelease fromWeb(String tag, Abi abi, long size, byte[] digest, List<String> notes) throws IOException {
        Matcher tagParts = requireTag(tag);
        if (digest.length != 32) throw new IOException("Invalid APK digest");
        return new GithubRelease(abi, tagParts.group(1), Long.parseLong(tagParts.group(2)), assetUrl(tag, abi), null,
                requireSize(size), digest, List.copyOf(notes));
    }

    private static Matcher requireTag(String tag) throws IOException {
        Matcher match = TAG.matcher(tag);
        if (!match.matches()) throw new IOException("Invalid release tag");
        return match;
    }

    private static long requireSize(long size) throws IOException {
        if (size <= 0 || size > MAX_APK_BYTES) throw new IOException("Invalid APK size");
        return size;
    }

    private static byte[] requireDigest(String value) throws IOException {
        Matcher digest = DIGEST.matcher(value);
        if (!digest.matches()) throw new IOException("Invalid APK digest");
        byte[] hash = new byte[32];
        String hex = digest.group(1);
        for (int i = 0; i < hash.length; ++i) {
            hash[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return hash;
    }

    private static String readString(JsonObject object, String name) {
        return object.get(name) instanceof JsonPrimitive value && value.isString() ? value.getAsString() : "";
    }

    private static boolean readFlag(JsonObject object, String name) throws IOException {
        if (object.get(name) instanceof JsonPrimitive value && value.isBoolean()) {
            return value.getAsBoolean();
        }
        throw new IOException("Invalid release flag: " + name);
    }

    static boolean isAssetRedirect(URI target) {
        String host = target.getHost();
        return "https".equalsIgnoreCase(target.getScheme()) && target.getRawUserInfo() == null && target.getRawFragment() == null
                && (target.getPort() == -1 || target.getPort() == 443)
                && ("release-assets.githubusercontent.com".equalsIgnoreCase(host) || "objects.githubusercontent.com".equalsIgnoreCase(host));
    }

    // If output is null, verify a previously downloaded APK without rewriting it.
    void copyVerified(InputStream input, OutputStream output, IntConsumer progress) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new AssertionError(exception);
        }
        byte[] buffer = new byte[64 * 1024];
        long received = 0;
        int lastPercent = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            received += count;
            if (received > size) {
                throw new InvalidApkException();
            }
            digest.update(buffer, 0, count);
            if (output != null) {
                output.write(buffer, 0, count);
            }
            int percent = (int) (received * 100 / size);
            if (progress != null && percent > lastPercent) {
                lastPercent = percent;
                progress.accept(percent);
            }
        }
        if (received < size) {
            throw new IncompleteApkException();
        }
        if (!MessageDigest.isEqual(sha256, digest.digest())) {
            throw new InvalidApkException();
        }
    }
}

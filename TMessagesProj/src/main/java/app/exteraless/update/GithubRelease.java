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
    static final String LATEST_URL = "https://api.github.com/repos/hizore/exteradive/releases/latest";
    private static final String DOWNLOAD_ROOT = "https://github.com/hizore/exteradive/releases/download/";
    private static final Pattern TAG = Pattern.compile("v([0-9]+\\.[0-9]+\\.[0-9]+)-([1-9][0-9]{0,9})");
    private static final Pattern DIGEST = Pattern.compile("sha256:([a-fA-F0-9]{64})");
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

    static final class InvalidApkException extends IOException {
    }

    final Abi abi;
    final String version;
    final long versionCode;
    final String url;
    final long size;
    final List<String> notes;
    private final byte[] sha256;

    private GithubRelease(Abi abi, String version, long versionCode, String url, long size, byte[] sha256, List<String> notes) {
        this.abi = abi;
        this.version = version;
        this.versionCode = versionCode;
        this.url = url;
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
            Matcher tagParts = TAG.matcher(tag);
            if (!tagParts.matches()) {
                throw new IOException("Invalid release tag");
            }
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

            String url = DOWNLOAD_ROOT + tag + "/" + assetName;
            Matcher digest = DIGEST.matcher(readString(apk, "digest"));
            JsonElement sizeEntry = apk.get("size");
            long size = sizeEntry instanceof JsonPrimitive value && value.isNumber() ? Long.parseLong(value.getAsString()) : -1;
            if (!url.equals(readString(apk, "browser_download_url")) || !digest.matches() || size <= 0 || size > MAX_APK_BYTES) {
                throw new IOException("Invalid APK asset metadata");
            }
            byte[] hash = new byte[32];
            String hex = digest.group(1);
            for (int i = 0; i < hash.length; ++i) {
                hash[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            }
            return new GithubRelease(abi, tagParts.group(1), versionCode, url, size, hash,
                    GithubReleaseNotes.summarize(readString(release, "body")));
        } catch (JsonParseException | IllegalStateException | NumberFormatException exception) {
            throw new IOException("Invalid GitHub release response", exception);
        }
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
        if (received != size || !MessageDigest.isEqual(sha256, digest.digest())) {
            throw new InvalidApkException();
        }
    }
}

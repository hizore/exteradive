package app.exteraless.update;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.URI;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class GithubReleaseTest {
    private static final String TAG = "v13.4.4-1290";
    private static final String DOWNLOAD_ROOT = "https://github.com/hizore/exteradive/releases/download/" + TAG + "/";
    private static final GithubRelease.Abi V7 = GithubRelease.Abi.ARMV7;
    private static final GithubRelease.Abi V8 = GithubRelease.Abi.ARM64;

    @Rule
    public TemporaryFolder files = new TemporaryFolder();

    @Test
    public void selectsAssetByTheInstalledApkNotByDeviceOrAssetOrder() throws Exception {
        JsonObject release = release(asset(V8), asset(V7));
        for (GithubRelease.Abi abi : GithubRelease.Abi.values()) {
            File installed = apk(Map.of("lib/" + abi.id + "/libtmessages.so", elf(abi)));
            GithubRelease selected = GithubRelease.select(release.toString(), GithubRelease.Abi.read(installed), 1289);
            assertEquals(abi, selected.abi);
            assertEquals(1290, selected.versionCode);
            assertEquals("13.4.4", selected.version);
            assertEquals(DOWNLOAD_ROOT + abi.assetName(), selected.url);
        }
    }

    @Test
    public void readsReleaseNotesWithoutRequiringThemForUpdates() throws Exception {
        JsonObject release = release(asset(V7));
        release.addProperty("body", "## Что нового\n- Новая шторка обновлений\n\n## Сборки\n- APK и хеши");
        GithubRelease selected = GithubRelease.select(release.toString(), V7, 1289);
        assertEquals(List.of("Новая шторка обновлений"), selected.notes);
        assertEquals(V7, selected.abi);
        assertEquals(DOWNLOAD_ROOT + V7.assetName(), selected.url);
        release.addProperty("body", 0);
        assertTrue(GithubRelease.select(release.toString(), V7, 1289).notes.isEmpty());
        release.remove("body");
        assertTrue(GithubRelease.select(release.toString(), V7, 1289).notes.isEmpty());
    }

    @Test
    public void skipsSameAndOlderVersionCodesEvenWhenTheVersionNameIsHigher() throws Exception {
        JsonObject release = release();
        release.addProperty("tag_name", "v99.9.9-1280");
        assertNull(GithubRelease.select(release.toString(), V7, 1289));
        assertNull(GithubRelease.select(release.toString(), V8, 1280));
    }

    @Test
    public void ignoresDraftsAndPrereleases() throws Exception {
        for (String flag : List.of("draft", "prerelease")) {
            JsonObject release = release(asset(V7));
            release.addProperty(flag, true);
            assertNull(GithubRelease.select(release.toString(), V7, 1289));
        }
    }

    @Test
    public void rejectsAnUnversionedTag() {
        JsonObject release = release(asset(V7));
        release.addProperty("tag_name", "v13.4.4");
        assertThrows(IOException.class, () -> GithubRelease.select(release.toString(), V7, 1289));
    }

    @Test
    public void missingAbiNeverFallsBackToTheOtherOne() {
        for (GithubRelease.Abi abi : GithubRelease.Abi.values()) {
            JsonObject release = release(asset(abi == V7 ? V8 : V7));
            GithubRelease.MissingAssetException error = assertThrows(GithubRelease.MissingAssetException.class,
                    () -> GithubRelease.select(release.toString(), abi, 1289));
            assertEquals(abi, error.abi);
        }
    }

    @Test
    public void rejectsIncompleteOrDuplicateAssets() {
        JsonObject partial = asset(V7);
        partial.addProperty("state", "starter");
        assertThrows(GithubRelease.MissingAssetException.class,
                () -> GithubRelease.select(release(partial, asset(V8)).toString(), V7, 1289));
        assertThrows(IOException.class,
                () -> GithubRelease.select(release(asset(V7), asset(V7)).toString(), V7, 1289));
    }

    @Test
    public void requiresGitHubAssetUrlPositiveBoundedSizeAndSha256() {
        JsonObject asset = asset(V7);
        asset.addProperty("browser_download_url", DOWNLOAD_ROOT + V8.assetName());
        assertRejected(asset);
        asset.addProperty("browser_download_url", "https://github.com/another/repo/releases/download/" + TAG + "/" + V7.assetName());
        assertRejected(asset);
        asset = asset(V7);
        asset.remove("digest");
        assertRejected(asset);
        asset = asset(V7);
        asset.addProperty("digest", "sha1:" + "00".repeat(20));
        assertRejected(asset);
        asset = asset(V7);
        for (long size : new long[] {-1, 0, 513L * 1024 * 1024}) {
            asset.addProperty("size", size);
            assertRejected(asset);
        }
    }

    @Test
    public void onlyAllowsHttpsRedirectsToGitHubAssetServers() {
        assertTrue(GithubRelease.isAssetRedirect(URI.create("https://release-assets.githubusercontent.com/path?token=opaque")));
        assertTrue(GithubRelease.isAssetRedirect(URI.create("https://objects.githubusercontent.com/path")));
        assertFalse(GithubRelease.isAssetRedirect(URI.create("http://release-assets.githubusercontent.com/path")));
        assertFalse(GithubRelease.isAssetRedirect(URI.create("https://release-assets.githubusercontent.com:8080/path")));
        assertFalse(GithubRelease.isAssetRedirect(URI.create("https://release-assets.githubusercontent.com.example.org/path")));
    }

    @Test
    public void rejectsApksWithoutOneSupportedNativeAbi() throws IOException {
        assertNull(GithubRelease.Abi.read(apk(Map.of("classes.dex", new byte[16]))));
        assertNull(GithubRelease.Abi.read(apk(Map.of("lib/x86/libtmessages.so", elf(V7)))));
        assertNull(GithubRelease.Abi.read(apk(Map.of("lib/armeabi-v7a/libtmessages.so", elf(V7),
                "lib/arm64-v8a/libtmessages.so", elf(V8)))));
    }

    @Test
    public void checksElfMachineAndClassInsteadOfTrustingTheDirectoryName() throws IOException {
        String path = "lib/armeabi-v7a/libtmessages.so";
        assertNull(GithubRelease.Abi.read(apk(Map.of(path, elf(V8)))));
        assertNull(GithubRelease.Abi.read(apk(Map.of(path, new byte[5]))));
        byte[] wrongMachine = elf(V7);
        wrongMachine[18] = (byte) 183;
        assertNull(GithubRelease.Abi.read(apk(Map.of(path, wrongMachine))));
    }

    @Test
    public void copiesOrChecksTheCompleteMatchingDownload() throws Exception {
        byte[] payload = {1, 2, 3, 4};
        GithubRelease release = releaseForBytes(payload);
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        List<Integer> progress = new ArrayList<>();
        release.copyVerified(new ByteArrayInputStream(payload), result, progress::add);
        assertArrayEquals(payload, result.toByteArray());
        assertEquals(List.of(100), progress);
        release.copyVerified(new ByteArrayInputStream(payload), null, null);
    }

    @Test
    public void rejectsTamperedTruncatedAndOversizedDownloads() throws Exception {
        GithubRelease release = releaseForBytes(new byte[] {1, 2, 3});
        for (byte[] payload : new byte[][] {{1, 2, 9}, {1, 2}, {1, 2, 3, 4}}) {
            assertThrows(GithubRelease.InvalidApkException.class,
                    () -> release.copyVerified(new ByteArrayInputStream(payload), null, null));
        }
    }

    private static void assertRejected(JsonObject asset) {
        assertThrows(IOException.class, () -> GithubRelease.select(release(asset).toString(), V7, 1289));
    }

    private static GithubRelease releaseForBytes(byte[] payload) throws Exception {
        JsonObject asset = asset(V7);
        asset.addProperty("size", payload.length);
        asset.addProperty("digest", "sha256:" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload)));
        return GithubRelease.select(release(asset).toString(), V7, 1289);
    }

    private static JsonObject release(JsonObject... assets) {
        JsonObject release = new JsonObject();
        release.addProperty("tag_name", TAG);
        release.addProperty("draft", false);
        release.addProperty("prerelease", false);
        JsonArray array = new JsonArray();
        for (JsonObject asset : assets) {
            array.add(asset);
        }
        release.add("assets", array);
        return release;
    }

    private static JsonObject asset(GithubRelease.Abi abi) {
        JsonObject asset = new JsonObject();
        asset.addProperty("name", abi.assetName());
        asset.addProperty("browser_download_url", DOWNLOAD_ROOT + abi.assetName());
        asset.addProperty("digest", "sha256:" + "00".repeat(32));
        asset.addProperty("state", "uploaded");
        asset.addProperty("size", 1024);
        return asset;
    }

    private File apk(Map<String, byte[]> entries) throws IOException {
        File apk = files.newFile();
        try (ZipOutputStream output = new ZipOutputStream(new FileOutputStream(apk))) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                output.putNextEntry(new ZipEntry(entry.getKey()));
                output.write(entry.getValue());
                output.closeEntry();
            }
        }
        return apk;
    }

    private static byte[] elf(GithubRelease.Abi abi) {
        byte[] header = new byte[abi == V7 ? 52 : 64];
        header[0] = 0x7f;
        header[1] = 'E';
        header[2] = 'L';
        header[3] = 'F';
        header[4] = (byte) (abi == V7 ? 1 : 2);
        header[5] = 1;
        header[6] = 1;
        header[16] = 3;
        header[18] = (byte) (abi == V7 ? 40 : 183);
        return header;
    }
}

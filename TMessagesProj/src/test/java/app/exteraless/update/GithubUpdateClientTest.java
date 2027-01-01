package app.exteraless.update;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class GithubUpdateClientTest {
    private static final GithubRelease.Abi ABI = GithubRelease.Abi.ARM64;
    private static final String TAG = "v13.4.4-1297";
    private static final String STABLE = "{\"draft\":false,\"prerelease\":false,\"tag_name\":\"v13.4.4-1297\",\"assets\":[]}";
    private static final String TAG_PATH = "/hizore/exteradive/releases/tag/" + TAG;
    private static final String APK_PATH = "/hizore/exteradive/releases/download/" + TAG + "/exteradive-arm64-v8a.apk";
    private static final String APK_URL = "https://github.com" + APK_PATH;
    private static final String API_ASSET_URL = "https://api.github.com/repos/hizore/exteradive/releases/assets/42";
    private static final String CDN = "https://release-assets.githubusercontent.com/github-production-release-asset/42/test";
    private static final String DIGEST = "sha256:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
    private static final byte[] APK_BYTES = "abc".getBytes(StandardCharsets.UTF_8);

    @Rule public TemporaryFolder files = new TemporaryFolder();

    @Test
    public void fallsBackToGitHubWebOnApiDnsTimeoutOrQuotaExhaustion() throws IOException {
        for (int status : new int[] {0, 1, 403, 429}) {
            AtomicInteger calls = new AtomicInteger();
            GithubRelease release = check(operation(chain -> {
                return switch (calls.getAndIncrement()) {
                    case 0 -> {
                        assertUrl(chain, GithubRelease.LATEST_URL);
                        if (status == 0) throw new UnknownHostException();
                        if (status == 1) throw new SocketTimeoutException();
                        yield response(chain, status, "").header("X-RateLimit-Remaining", "0").build();
                    }
                    case 1 -> {
                        assertUrl(chain, GithubRelease.WEB_LATEST_URL);
                        yield redirect(chain, TAG_PATH);
                    }
                    case 2 -> {
                        assertUrl(chain, GithubRelease.expandedAssetsUrl(TAG));
                        yield response(chain, 200, assetRow(ABI.assetName())).build();
                    }
                    case 3 -> {
                        assertUrl(chain, APK_URL);
                        assertEquals("HEAD", chain.request().method());
                        yield redirect(chain, CDN);
                    }
                    case 4 -> {
                        assertUrl(chain, CDN);
                        assertEquals("HEAD", chain.request().method());
                        yield response(chain, 200, "").header("Content-Length", "3").build();
                    }
                    case 5 -> {
                        assertUrl(chain, GithubRelease.readmeUrl(TAG));
                        yield redirect(chain, CDN + "/readme");
                    }
                    case 6 -> {
                        assertUrl(chain, CDN + "/readme");
                        yield response(chain, 200, "## Что нового\n- Описание через резервный путь").build();
                    }
                    default -> throw new AssertionError("Unexpected request");
                };
            }), 1296);
            assertEquals(7, calls.get());
            assertEquals(List.of("Описание через резервный путь"), release.notes);
            assertEquals(1297, release.versionCode);
            assertEquals(3, release.size);
            assertEquals(APK_URL, release.url);
            release.copyVerified(new ByteArrayInputStream(APK_BYTES), null, null);
        }
    }

    @Test
    public void missingBrokenOrOversizedReadmeDoesNotBlockWebUpdate() throws IOException {
        for (int mode = 0; mode < 5; mode++) {
            final int scenario = mode;
            AtomicInteger calls = new AtomicInteger();
            GithubRelease release = check(operation(chain -> switch (calls.getAndIncrement()) {
                case 0 -> response(chain, 403, "").header("X-RateLimit-Remaining", "0").build();
                case 1 -> redirect(chain, TAG_PATH);
                case 2 -> response(chain, 200, assetRow(ABI.assetName())).build();
                case 3 -> response(chain, 200, "").header("Content-Length", "3").build();
                case 4 -> {
                    assertUrl(chain, GithubRelease.readmeUrl(TAG));
                    if (scenario == 0) yield response(chain, 404, "").build();
                    if (scenario == 1) throw new SocketTimeoutException();
                    if (scenario == 2) yield response(chain, 200, "x".repeat(1024 * 1024 + 1)).build();
                    if (scenario == 3) yield redirect(chain, "https://example.net/README.md");
                    yield response(chain, 200, "").build();
                }
                default -> throw new AssertionError("Unexpected request");
            }), 1296);
            assertTrue(release.notes.isEmpty());
            assertEquals(5, calls.get());
            assertEquals(1297, release.versionCode);
            release.copyVerified(new ByteArrayInputStream(APK_BYTES), null, null);
        }
    }

    @Test
    public void cancellingReadmeRequestCancelsTheCheck() {
        AtomicInteger calls = new AtomicInteger();
        GithubUpdateClient.Operation[] running = new GithubUpdateClient.Operation[1];
        running[0] = operation(chain -> switch (calls.getAndIncrement()) {
            case 0 -> response(chain, 503, "").build();
            case 1 -> redirect(chain, TAG_PATH);
            case 2 -> response(chain, 200, assetRow(ABI.assetName())).build();
            case 3 -> response(chain, 200, "").header("Content-Length", "3").build();
            case 4 -> {
                running[0].cancel();
                throw new SocketTimeoutException();
            }
            default -> throw new AssertionError("Unexpected request");
        });
        assertThrows(InterruptedIOException.class, () -> check(running[0], 1296));
        assertEquals(5, calls.get());
    }

    @Test
    public void apiAssetErrorDoesNotFallBackToOtherMetadata() {
        AtomicInteger calls = new AtomicInteger();
        GithubUpdateClient.Operation operation = operation(chain -> {
            assertUrl(chain, GithubRelease.LATEST_URL);
            calls.incrementAndGet();
            return response(chain, 200, STABLE).build();
        });
        assertThrows(GithubRelease.MissingAssetException.class, () -> check(operation, 1296));
        assertEquals(1, calls.get());
    }

    @Test
    public void repeatedServerFailureDoesNotLoop() {
        AtomicInteger calls = new AtomicInteger();
        GithubUpdateClient.Operation operation = operation(chain -> {
            calls.incrementAndGet();
            return response(chain, 503, "").build();
        });
        assertThrows(GithubUpdateClient.HttpStatusException.class, () -> check(operation, 1297));
        assertEquals(2, calls.get());
    }

    @Test
    public void respectsRetryAfterAndDoesNotRetryOtherClientErrors() {
        for (int status : new int[] {403, 404, 429, 503}) {
            AtomicInteger calls = new AtomicInteger();
            GithubUpdateClient.Operation operation = operation(chain -> {
                calls.incrementAndGet();
                Response.Builder reply = response(chain, status, "");
                if (status == 403 || status == 429) reply.header("X-RateLimit-Remaining", "0");
                if (status != 404) reply.header("Retry-After", "60");
                return reply.build();
            });
            assertThrows(GithubUpdateClient.HttpStatusException.class, () -> check(operation, 1297));
            assertEquals(1, calls.get());
        }
    }

    @Test
    public void alreadyInstalledWebReleaseDoesNotProbeAssets() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        assertNull(check(operation(chain -> {
            if (calls.incrementAndGet() == 1) return response(chain, 502, "").build();
            assertUrl(chain, GithubRelease.WEB_LATEST_URL);
            return redirect(chain, "https://github.com" + TAG_PATH);
        }), 1297));
        assertEquals(2, calls.get());
    }

    @Test
    public void webFallbackCannotFollowOtherRepositoriesOrHosts() {
        for (String location : new String[]{"https://example.net" + TAG_PATH, TAG_PATH.replace("hizore", "another"), TAG_PATH + "?prerelease=1"}) {
            AtomicInteger calls = new AtomicInteger();
            assertThrows(IOException.class, () -> check(operation(chain -> {
                if (calls.incrementAndGet() == 1) return response(chain, 502, "").build();
                assertUrl(chain, GithubRelease.WEB_LATEST_URL);
                return redirect(chain, location);
            }), 1296));
            assertEquals(2, calls.get());
        }
    }

    @Test
    public void webDigestMustBelongToExactlyOneMatchingAsset() throws IOException {
        String valid = assetRow(ABI.assetName());
        String otherAbi = assetRow(GithubRelease.Abi.ARMV7.assetName());
        assertEquals(32, GithubRelease.webDigest(otherAbi + valid, TAG, ABI).length);
        assertThrows(GithubRelease.MissingAssetException.class, () -> GithubRelease.webDigest(otherAbi, TAG, ABI));
        assertThrows(IOException.class, () -> GithubRelease.webDigest(valid + valid, TAG, ABI));
        assertThrows(IOException.class, () -> GithubRelease.webDigest(valid.replace("sha256:", "md5:"), TAG, ABI));
        assertThrows(IOException.class, () -> GithubRelease.webDigest(valid.replace("digest for exteradive-arm64", "digest for exteradive-armeabi"), TAG, ABI));
    }

    @Test
    public void downloadUsesGithubAssetApiWhenWebRouteBreaks() throws IOException {
        File partial = files.newFile("pending.part");
        Files.writeString(partial.toPath(), "stale data");
        AtomicInteger calls = new AtomicInteger();
        GithubUpdateClient.downloadAsset(apiRelease(), operation(chain -> {
            return switch (calls.getAndIncrement()) {
                case 0 -> {
                    assertUrl(chain, APK_URL);
                    throw new UnknownHostException();
                }
                case 1 -> {
                    assertUrl(chain, API_ASSET_URL);
                    assertEquals("application/octet-stream", chain.request().header("Accept"));
                    yield redirect(chain, CDN);
                }
                case 2 -> {
                    assertUrl(chain, CDN);
                    assertNull(chain.request().header("Accept"));
                    yield response(chain, 200, "abc").build();
                }
                default -> throw new AssertionError("Unexpected request");
            };
        }), partial, null);
        assertArrayEquals(APK_BYTES, Files.readAllBytes(partial.toPath()));
        assertEquals(3, calls.get());
    }

    @Test
    public void shortDownloadStartsFreshOnce() throws IOException {
        for (boolean lengthKnown : new boolean[] {true, false}) {
            File partial = files.newFile();
            AtomicInteger calls = new AtomicInteger();
            GithubUpdateClient.downloadAsset(apiRelease(), operation(chain -> switch (calls.getAndIncrement()) {
                case 0 -> {
                    assertUrl(chain, APK_URL);
                    yield lengthKnown ? response(chain, 200, "a").build()
                            : response(chain, 200, "").body(ResponseBody.create(null, -1, new Buffer().writeUtf8("a"))).build();
                }
                case 1 -> {
                    assertUrl(chain, API_ASSET_URL);
                    yield response(chain, 200, "abc").build();
                }
                default -> throw new AssertionError("Unexpected request");
            }), partial, null);
            assertArrayEquals(APK_BYTES, Files.readAllBytes(partial.toPath()));
            assertEquals(2, calls.get());
        }
    }

    @Test
    public void downloadRetryStillRequiresCompleteBytesAndMatchingDigest() throws IOException {
        for (String retryBody : new String[] {"ab", "bad"}) {
            File partial = files.newFile();
            AtomicInteger calls = new AtomicInteger();
            assertThrows(GithubRelease.InvalidApkException.class, () -> GithubUpdateClient.downloadAsset(apiRelease(), operation(chain -> {
                return switch (calls.getAndIncrement()) {
                    case 0 -> response(chain, 200, "a").build();
                    case 1 -> {
                        assertUrl(chain, API_ASSET_URL);
                        yield response(chain, 200, retryBody).build();
                    }
                    default -> throw new AssertionError("Unexpected request");
                };
            }), partial, null));
            assertEquals(2, calls.get());
        }
    }

    @Test
    public void downloadNeverRetriesAHashMismatchOrFollowsAnExternalRedirect() throws IOException {
        File partial = files.newFile("pending.part");
        AtomicInteger calls = new AtomicInteger();
        assertThrows(GithubRelease.InvalidApkException.class, () -> GithubUpdateClient.downloadAsset(apiRelease(), operation(chain -> {
            calls.incrementAndGet();
            return response(chain, 200, "bad").build();
        }), partial, null));
        assertThrows(IOException.class, () -> GithubUpdateClient.downloadAsset(apiRelease(), operation(chain -> {
            calls.incrementAndGet();
            return redirect(chain, "https://example.net/package.apk");
        }), partial, null));
        assertThrows(GithubRelease.InvalidApkException.class, () -> GithubUpdateClient.downloadAsset(apiRelease(), operation(chain -> {
            calls.incrementAndGet();
            return response(chain, 200, "longer").build();
        }), partial, null));
        assertEquals(3, calls.get());
    }

    @Test
    public void cancelledCheckNeverStarts() {
        AtomicInteger calls = new AtomicInteger();
        GithubUpdateClient.Operation operation = operation(chain -> {
            calls.incrementAndGet();
            throw new UnknownHostException();
        });
        operation.cancel();
        assertThrows(InterruptedIOException.class, () -> check(operation, 1297));
        assertEquals(0, calls.get());
    }

    @Test
    public void cancellingAnInFlightCallPreventsRetry() {
        AtomicInteger calls = new AtomicInteger();
        GithubUpdateClient.Operation[] running = new GithubUpdateClient.Operation[1];
        running[0] = operation(chain -> {
            calls.incrementAndGet();
            running[0].cancel();
            assertTrue(chain.call().isCanceled());
            throw new SocketTimeoutException();
        });
        assertThrows(InterruptedIOException.class, () -> check(running[0], 1297));
        assertEquals(1, calls.get());
    }

    private static GithubRelease check(GithubUpdateClient.Operation operation, long versionCode) throws IOException {
        return GithubUpdateClient.checkLatest(ABI, versionCode, operation, 8_000);
    }

    private static GithubUpdateClient.Operation operation(Interceptor response) {
        OkHttpClient client = new OkHttpClient.Builder().followRedirects(false).addInterceptor(response).build();
        return new GithubUpdateClient.Operation(client);
    }

    private static void assertUrl(Interceptor.Chain chain, String expected) {
        assertEquals(expected, chain.request().url().toString());
    }

    private static Response redirect(Interceptor.Chain chain, String location) {
        return response(chain, 302, "").header("Location", location).build();
    }

    private static String assetRow(String name) {
        return "<li class=\"Box-row\">\n<a href=\"" + APK_PATH.replace(ABI.assetName(), name) + "\">" + name
                + "</a>\n<clipboard-copy aria-label=\"Copy to clipboard digest for " + name + "\" value=\"" + DIGEST
                + "\"></clipboard-copy>102 MB</li>";
    }

    private static GithubRelease apiRelease() throws IOException {
        String asset = "{\"id\":42,\"state\":\"uploaded\",\"name\":\"" + ABI.assetName() + "\",\"size\":3,\"digest\":\"" + DIGEST
                + "\",\"browser_download_url\":\"" + APK_URL + "\"}";
        return GithubRelease.select(STABLE.replace("[]", "[" + asset + "]"), ABI, 1296);
    }

    private static Response.Builder response(Interceptor.Chain chain, int code, String body) {
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("").body(ResponseBody.create(body, null));
    }
}

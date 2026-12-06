package app.exteraless.update;

import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.util.concurrent.atomic.AtomicInteger;

import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class GithubUpdateClientTest {
    private static final String STABLE = "{\"draft\":false,\"prerelease\":false,\"tag_name\":\"v13.4.4-1297\",\"assets\":[]}";

    @Test
    public void recoversOnceFromTemporaryNetworkFailure() throws IOException {
        for (IOException failure : new IOException[] {new UnknownHostException(), new SocketTimeoutException()}) {
            AtomicInteger calls = new AtomicInteger();
            GithubUpdateClient.Operation operation = operation(chain -> {
                if (calls.incrementAndGet() == 1) throw failure;
                return response(chain, 200, STABLE).build();
            });
            assertNull(check(operation, 1297));
            assertEquals(2, calls.get());
        }
    }

    @Test
    public void recoversFromHttpFailureWithoutRetryingInvalidReleaseMetadata() {
        AtomicInteger calls = new AtomicInteger();
        GithubUpdateClient.Operation operation = operation(chain -> calls.incrementAndGet() == 1
                ? response(chain, 502, "").build() : response(chain, 200, STABLE).build());
        assertThrows(GithubRelease.MissingAssetException.class, () -> check(operation, 1296));
        assertEquals(2, calls.get());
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
    public void respectsRateLimitsAndRetryAfter() {
        for (int status : new int[] {403, 404, 429, 503}) {
            AtomicInteger calls = new AtomicInteger();
            GithubUpdateClient.Operation operation = operation(chain -> {
                calls.incrementAndGet();
                Response.Builder reply = response(chain, status, "");
                return (status == 503 ? reply.header("Retry-After", "60") : reply).build();
            });
            assertThrows(GithubUpdateClient.HttpStatusException.class, () -> check(operation, 1297));
            assertEquals(1, calls.get());
        }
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
        return GithubUpdateClient.checkLatest(GithubRelease.Abi.ARM64, versionCode, operation, 8_000);
    }

    private static GithubUpdateClient.Operation operation(Interceptor response) {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            assertEquals(GithubRelease.LATEST_URL, chain.request().url().toString());
            return response.intercept(chain);
        }).build();
        return new GithubUpdateClient.Operation(client);
    }

    private static Response.Builder response(Interceptor.Chain chain, int code, String body) {
        return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(code).message("").body(ResponseBody.create(body, null));
    }
}

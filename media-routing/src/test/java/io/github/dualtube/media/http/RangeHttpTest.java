package io.github.dualtube.media.http;

import io.github.dualtube.media.ParallelRange;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class RangeHttpTest {
    private static final String URL = "https://r4---sn-zone-z.googlevideo.com/videoplayback?sig=%2B%2F&fallback_count=1";
    private final AtomicReference<Request> requested = new AtomicReference<>();

    private ParallelRange.Source source(int status) {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            requested.set(chain.request());
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(status).message("synthetic").header("Content-Range", "bytes 12-14/20")
                    .header("ETag", "\"v1\"").body(ResponseBody.create(null, new byte[]{3, 4, 5})).build();
        }).build();
        return new RangeHttp(client, "Player UA").create(URL, "\"v1\"");
    }

    @Test public void exactConditionalRangeOnlyNoHeadersFromTheForeground() throws IOException {
        ParallelRange.Source source = source(206);
        try {
            assertEquals(3, source.open(12, 3));
            Request request = requested.get();
            assertEquals(URL, request.url().toString());
            assertEquals("GET", request.method());
            assertEquals("bytes=12-14", request.header("Range"));
            assertEquals("\"v1\"", request.header("If-Range"));
            assertEquals("identity", request.header("Accept-Encoding"));
            assertEquals("Player UA", request.header("User-Agent"));
            assertNull(request.header("Cookie"));
            assertNull(request.header("Authorization"));
            assertEquals(URL, source.url());
            assertEquals("\"v1\"", source.headers().get("etag").get(0));
            byte[] dest = new byte[5];
            assertEquals(3, source.read(dest, 1, 3));
            assertArrayEquals(new byte[]{0, 3, 4, 5, 0}, dest);
        } finally {
            source.close();
        }
    }

    @Test public void rejectsFullResponsesAndAllErrorsAndRedirects() throws IOException {
        for (int status : new int[]{200, 204, 302, 403, 404, 416, 429, 503}) {
            ParallelRange.Source source = source(status);
            try {
                source.open(12, 3);
                fail("accepted " + status);
            } catch (IOException expected) {
                assertFalse(String.valueOf(expected.getMessage()).contains("sig="));
            } finally {
                source.close();
            }
        }
    }

    @Test public void anOverloadedServerCanPauseAllOptionalRequestsForThisAnswer() throws IOException {
        for (String advice : new String[]{"75", "Wed, 21 Oct 2015 07:29:15 GMT"}) {
            OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain ->
                    new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                            .code(advice.equals("75") ? 429 : 503).message("busy")
                            .header("Date", "Wed, 21 Oct 2015 07:28:00 GMT")
                            .header("Retry-After", advice)
                            .body(ResponseBody.create(null, new byte[0])).build()).build();
            ParallelRange.Source source = new RangeHttp(client, "Player UA").create(URL, "\"v1\"");
            try {
                source.open(12, 3);
                fail("accepted an overload response");
            } catch (ParallelRange.Backoff paused) {
                assertEquals(75_000, paused.delayMs);
            } finally {
                source.close();
            }
        }
    }

    @Test public void cancellingBeforeTheWorkerStartsOpensNoSocket() throws IOException {
        ParallelRange.Source source = source(206);
        source.cancel();
        try {
            source.open(12, 3);
            fail();
        } catch (IOException expected) {
            assertNull(requested.get());
        } finally {
            source.close();
        }
    }
}

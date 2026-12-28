package com.newtube.mobile.player;

import android.app.Application;
import android.net.Uri;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import androidx.media3.database.StandaloneDatabaseProvider;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.NoOpCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.github.dualtube.media.ParallelRange;
import io.github.dualtube.media.http.RangeHttp;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE, application = Application.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class DashCdnDataSourceTest {
    private static final Uri URI = Uri.parse("https://rr7---sn-origin.googlevideo.com/videoplayback"
            + "?id=test&itag=247&clen=910000&lmt=501&mn=sn-origin%2Csn-other&fvip=7"
            + "&source=youtube&mime=video%2Fwebm&lsig=a&sig=b");
    private final byte[] file = new byte[910000];
    private final List<DataSpec> opens = new ArrayList<>();
    private final Foreground origin = new Foreground();
    private int transfers;
    private int bytes;
    private int ends;
    private volatile int secondStart;
    private final CountDownLatch tailClosed = new CountDownLatch(1);

    private class Foreground extends BaseDataSource {
        int at;
        DataSpec active;
        Foreground() { super(true); }
        @Override public long open(DataSpec spec) {
            assertNull(active);
            transferInitializing(spec);
            opens.add(spec);
            active = spec;
            at = 0;
            transferStarted(spec);
            return spec.length;
        }
        @Override public int read(byte[] buffer, int offset, int length) {
            // A RAM prefix can beat Robolectric loading OkHttp's classes. Script the happy
            // path explicitly: the helper finishes before the last prefix byte is delivered.
            if (active.position == 31000 && at == 0) {
                try {
                    assertTrue("helper never closed", tailClosed.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException interrupted) {
                    throw new AssertionError(interrupted);
                }
            }
            if (at == active.length) return -1;
            int n = Math.min(length, (int) active.length - at);
            System.arraycopy(file, (int) active.position + at, buffer, offset, n);
            bytesTransferred(n);
            at += n;
            return n;
        }
        @Override public Uri getUri() { return active == null ? null : active.uri; }
        @Override public Map<String, List<String>> getResponseHeaders() {
            Map<String, List<String>> headers = new HashMap<>();
            headers.put("Content-Range", Collections.singletonList("bytes " + active.position + "-"
                    + (active.position + active.length - 1) + "/" + file.length));
            headers.put("ETag", Collections.singletonList("\"same\""));
            return headers;
        }
        @Override public void close() {
            if (active != null) transferEnded();
            active = null;
        }
    }

    private DataSource build() {
        new Random(52).nextBytes(file);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            if (!"r7---sn-other.googlevideo.com".equals(chain.request().url().host())) throw new IOException();
            String[] bounds = chain.request().header("Range").substring(6).split("-");
            secondStart = Integer.parseInt(bounds[0]);
            int end = Integer.parseInt(bounds[1]);
            byte[] part = Arrays.copyOfRange(file, secondStart, end + 1);
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(206).message("partial")
                    .header("Content-Range", "bytes " + secondStart + "-" + end + "/" + file.length)
                    .header("ETag", "\"same\"").body(ResponseBody.create(null, part)).build();
        }).build();
        RangeHttp http = new RangeHttp(client, "test");
        DataSource source = new DashCdnDataSource(origin, (url, validator) -> new ParallelRange.Source() {
            final ParallelRange.Source part = http.create(url, validator);
            @Override public long open(long pos, long length) throws IOException { return part.open(pos, length); }
            @Override public String url() { return part.url(); }
            @Override public Map<String, List<String>> headers() { return part.headers(); }
            @Override public int read(byte[] data, int offset, int n) throws IOException {
                return part.read(data, offset, n);
            }
            @Override public void cancel() { part.cancel(); }
            @Override public void close() throws IOException {
                part.close();
                tailClosed.countDown();
            }
        });
        TransferListener meter = new TransferListener() {
            @Override public void onTransferInitializing(DataSource s, DataSpec spec, boolean network) {}
            @Override public void onTransferStart(DataSource s, DataSpec spec, boolean network) { transfers++; }
            @Override public void onTransferEnd(DataSource s, DataSpec spec, boolean network) { ends++; }
            @Override public void onBytesTransferred(DataSource s, DataSpec spec, boolean network, int count) {
                bytes += count;
            }
        };
        source.addTransferListener(meter);
        source.addTransferListener(meter);
        return source;
    }

    private DataSpec spec(long start, long length, Map<String, String> headers) {
        return new DataSpec.Builder().setUri(URI).setUriPositionOffset(17).setPosition(start)
                .setLength(length).setKey("cache-key").setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION)
                .setHttpRequestHeaders(headers).build();
    }

    private void check(DataSource source, DataSpec spec) throws IOException {
        try {
            assertEquals(spec.length, source.open(spec));
            assertEquals(URI, source.getUri());
            byte[] actual = new byte[(int) spec.length];
            for (int at = 0; at < actual.length;) {
                int n = source.read(actual, at, Math.min(8192, actual.length - at));
                assertTrue(n > 0);
                at += n;
            }
            assertEquals(-1, source.read(actual, 0, 1));
            assertArrayEquals(Arrays.copyOfRange(file, (int) spec.position, (int) (spec.position + spec.length)), actual);
        } finally {
            source.close();
        }
        assertNull(source.getUri());
    }

    @Test public void indexThenMediaSegmentUsesBothNodesAndMeasuresEveryByteOnce() throws IOException {
        DataSource source = build();
        check(source, spec(0, 8192, Collections.emptyMap()));
        check(source, spec(31000, 850002, Collections.emptyMap()));
        assertTrue(secondStart > 31000);
        assertEquals(2, opens.size());
        DataSpec prefix = opens.get(1);
        assertEquals(31000, prefix.position);
        assertEquals(secondStart, prefix.position + prefix.length);
        assertEquals("cache-key", prefix.key);
        assertEquals(17, prefix.uriPositionOffset);
        assertEquals(2, transfers);
        assertEquals(2, ends);
        assertEquals(8192 + 850002, bytes);
    }

    @Test public void aSplitRangeProducesOneReusableMediaCacheEntry() throws Exception {
        File dir = java.nio.file.Files.createTempDirectory("dash-cdn").toFile();
        StandaloneDatabaseProvider db = new StandaloneDatabaseProvider(RuntimeEnvironment.getApplication());
        SimpleCache cache = new SimpleCache(dir, new NoOpCacheEvictor(), db);
        try {
            DataSource http = build();
            DataSource cached = new CacheDataSource.Factory()
                    .setCache(cache)
                    .setCacheKeyFactory(Media3PlayerCache.getCacheKeyFactory())
                    .setUpstreamDataSourceFactory(MediaRepoint.wrap(() -> http))
                    .createDataSource();
            DataSpec index = new DataSpec.Builder().setUri(URI).setLength(8192).build();
            DataSpec segment = new DataSpec.Builder().setUri(URI).setPosition(31000).setLength(850002).build();
            check(cached, index);
            check(cached, segment);
            assertTrue(secondStart > 31000);
            String key = Media3PlayerCache.getCacheKeyFactory().buildCacheKey(segment);
            assertEquals(Collections.singleton(key), cache.getKeys());
            assertTrue(cache.isCached(key, 31000, 850002));
            assertEquals(2, opens.size());
            secondStart = 0;
            check(cached, segment);
            assertEquals(2, opens.size());
            assertEquals(0, secondStart);
            assertEquals(8192 + 850002, bytes);
        } finally {
            cache.release();
            SimpleCache.delete(dir, db);
            db.close();
        }
    }

    @Test public void aRequestWithExplicitHeadersKeepsItsOriginalSpecAndNeverFansOut() throws IOException {
        DataSource source = build();
        check(source, spec(0, 1024, Collections.emptyMap()));
        DataSpec withCookies = spec(1024, 850000, Collections.singletonMap("Cookie", "visitor=private"));
        check(source, withCookies);
        assertSame(withCookies, opens.get(1));
        assertEquals(0, secondStart);
    }
}

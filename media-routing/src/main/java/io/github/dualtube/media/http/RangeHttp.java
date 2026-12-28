package io.github.dualtube.media.http;

import io.github.dualtube.media.ParallelRange;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.Authenticator;
import okhttp3.Call;
import okhttp3.CookieJar;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/** A cancellable, conditional GET for the advertised edge. Never forward foreground credentials. */
public final class RangeHttp implements ParallelRange.Factory {
    private final OkHttpClient client;
    private final String userAgent;

    public RangeHttp(OkHttpClient mediaClient, String userAgent) {
        client = mediaClient.newBuilder()
                .cookieJar(CookieJar.NO_COOKIES).authenticator(Authenticator.NONE)
                .cache(null).followRedirects(false).followSslRedirects(false)
                .callTimeout(8, TimeUnit.SECONDS).build();
        this.userAgent = userAgent;
    }

    @Override public ParallelRange.Source create(String url, String validator) {
        return new Part(url, validator);
    }

    private static long retryDelayMs(Response response) {
        String value = response.header("Retry-After");
        if (value != null && value.matches("[0-9]+")) {
            try {
                return TimeUnit.SECONDS.toMillis(Long.parseLong(value));
            } catch (NumberFormatException tooLarge) {
                return Long.MAX_VALUE;
            }
        }
        Date retry = response.headers().getDate("Retry-After");
        Date date = response.headers().getDate("Date");
        if (retry == null) return 60_000;
        return Math.max(0L, retry.getTime() - (date == null ? System.currentTimeMillis() : date.getTime()));
    }

    private final class Part implements ParallelRange.Source {
        private final String url;
        private final String validator;
        private volatile Call call;
        private volatile boolean cancelled;
        private Response response;
        private InputStream stream;

        Part(String url, String validator) {
            this.url = url;
            this.validator = validator;
        }

        @Override public long open(long position, long length) throws IOException {
            Request request = new Request.Builder().url(url)
                    .header("Range", "bytes=" + position + "-" + (position + length - 1))
                    .header("If-Range", validator)
                    .header("User-Agent", userAgent)
                    .header("Accept-Encoding", "identity")
                    .build();
            call = client.newCall(request);
            if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
            response = call.execute();
            if (response.code() == 429 || response.code() == 503) {
                throw new ParallelRange.Backoff(retryDelayMs(response));
            }
            ResponseBody body = response.body();
            if (response.code() != 206 || body == null) throw new IOException("Expected HTTP 206");
            stream = body.byteStream();
            return body.contentLength() < 0 ? length : body.contentLength();
        }

        @Override public String url() {
            return response.request().url().toString();
        }

        @Override public Map<String, List<String>> headers() {
            return response.headers().toMultimap();
        }

        @Override public int read(byte[] data, int offset, int length) throws IOException {
            return stream.read(data, offset, length);
        }

        @Override public void cancel() {
            cancelled = true;
            Call active = call;
            if (active != null) active.cancel();
        }

        @Override public void close() {
            if (response != null) response.close();
        }
    }
}

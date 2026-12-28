package com.liskovsoft.smartyoutubetv2.common.exoplayer;

import android.net.Uri;

import com.google.android.exoplayer2.upstream.DataSource;
import com.google.android.exoplayer2.upstream.DataSpec;
import com.google.android.exoplayer2.upstream.TransferListener;

import io.github.dualtube.media.ParallelRange;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Static DASH only. Keep the player's original transport and identity for the foreground. */
final class DashCdnDataSource implements DataSource {
    private final DataSource upstream;
    private final ParallelRange ranges;
    private final List<TransferListener> listeners = new ArrayList<>();
    private DataSpec request;

    DashCdnDataSource(DataSource upstream, ParallelRange.Factory helper) {
        this.upstream = upstream;
        ranges = new ParallelRange(helper);
    }

    @Override public void addTransferListener(TransferListener listener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener);
            upstream.addTransferListener(listener);
        }
    }

    @Override public long open(DataSpec spec) throws IOException {
        request = spec;
        boolean plainGet = spec.httpMethod == DataSpec.HTTP_METHOD_GET && spec.httpBody == null
                && spec.httpRequestHeaders.isEmpty() && !spec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP);
        return ranges.open(plainGet ? spec.uri.toString() : null, spec.position, spec.length, foreground);
    }

    @Override public int read(byte[] data, int offset, int length) throws IOException {
        int n = ranges.read(data, offset, length);
        // The upstream transfer stays open. Count accepted alternate bytes once on the loader
        // thread, never count a rejected response or a cancelled download towards ABR.
        if (n > 0 && ranges.readingAlternate()) {
            for (TransferListener listener : listeners) {
                listener.onBytesTransferred(upstream, request, true, n);
            }
        }
        return n;
    }

    @Override public Uri getUri() { return upstream.getUri(); }
    @Override public Map<String, List<String>> getResponseHeaders() { return upstream.getResponseHeaders(); }

    @Override public void close() throws IOException {
        try {
            ranges.close();
        } finally {
            request = null;
        }
    }

    private final ParallelRange.Source foreground = new ParallelRange.Source() {
        @Override public long open(long position, long length) throws IOException {
            return upstream.open(request.subrange(position - request.position, length));
        }

        @Override public String url() {
            Uri uri = upstream.getUri();
            return uri == null ? null : uri.toString();
        }

        @Override public Map<String, List<String>> headers() { return upstream.getResponseHeaders(); }
        @Override public int read(byte[] data, int offset, int length) throws IOException {
            return upstream.read(data, offset, length);
        }
        @Override public void close() throws IOException { upstream.close(); }
        @Override public void cancel() { /* The player interrupts its own loader. */ }
    };
}

package com.liskovsoft.smartyoutubetv2.common.captions;

import java.text.SimpleDateFormat;
import java.util.Locale;

final class RequestPolicy {
    private long updated, pausedUntil;
    private double tokens, rate;
    private int capacity, pauses;

    RequestPolicy(double rate, int capacity, long now) {
        this.rate = rate;
        this.capacity = capacity;
        updated = now;
        tokens = capacity;
    }

    void configure(double nextRate, int nextCapacity, long now) {
        refill(now);
        rate = Math.max(0.01,nextRate);
        capacity = Math.max(1,nextCapacity);
        tokens = Math.min(tokens,capacity);
    }

    private void refill(long now) {
        if (now<=updated) return;
        tokens = Math.min(capacity,tokens+(now-updated)*rate/1000);
        updated = now;
    }

    long take(long now) {
        if (pausedUntil>now) return pausedUntil-now;
        refill(now);
        if (tokens<1) return (long)Math.ceil((1-tokens)*1000/rate);
        tokens--;
        return 0;
    }

    boolean limit(long now, long retryAfter) {
        if (pausedUntil>now) return true;
        if (pauses>=5) return false;
        pausedUntil = now+Math.min(300000,retryAfter>0 ? retryAfter : 5000L<<pauses);
        pauses++;
        tokens = 1;
        updated = pausedUntil;
        return true;
    }

    void recovered() { pauses = 0; }

    static long retryAfter(String header, long now) {
        if (header==null) return 0;
        try {
            return Math.max(0,Math.round(Double.parseDouble(header)*1000));
        } catch (NumberFormatException invalid) {
            try {
                return Math.max(0,new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z",Locale.US).parse(header).getTime()-now);
            } catch (java.text.ParseException ignored) { return 0; }
        }
    }

    static int timeout(int seconds, int characters) {
        return Math.max(5,Math.min(seconds,180))*1000 + (int)Math.min(100000,15L*characters);
    }

    static boolean permanent(int status) { return status>=401 && status<=404; }
}

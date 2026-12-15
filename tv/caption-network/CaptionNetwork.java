package com.liskovsoft.sharedutils.okhttp;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import okhttp3.Dns;
import okhttp3.OkHttpClient;

public final class CaptionNetwork {
    private static volatile boolean strict;

    public static void initialize(boolean ipv4Only) {
        strict = ipv4Only;
    }

    public static boolean ipv4Only() {
        return strict;
    }

    public static List<InetAddress> filter(String host, List<InetAddress> addresses) throws UnknownHostException {
        List<InetAddress> result = new ArrayList<>();
        for (InetAddress address : addresses) {
            if (address instanceof Inet4Address) result.add(address);
        }
        if (result.isEmpty()) throw new UnknownHostException("No IPv4 address for " + host);
        return result;
    }

    public static OkHttpClient.Builder configure(OkHttpClient.Builder builder) {
        if (strict) {
            builder.dns(host -> filter(host, Dns.SYSTEM.lookup(host)));
            builder.addInterceptor(chain -> {
                if (chain.request().url().host().contains(":")) {
                    throw new UnknownHostException("IPv6 disabled");
                }
                return chain.proceed(chain.request());
            });
        }
        return builder;
    }
}

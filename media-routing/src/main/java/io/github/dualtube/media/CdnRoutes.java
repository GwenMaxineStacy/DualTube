package io.github.dualtube.media;

import java.io.UnsupportedEncodingException;
import java.net.URI;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** DASH VOD endpoints belonging to one player response. */
final class CdnRoutes {
    private static final Pattern HOST = Pattern.compile("rr?[0-9]+---(sn-[a-z0-9-]+)\\.googlevideo\\.com");
    private static final Pattern LABEL = Pattern.compile("sn-[a-z0-9-]+[a-z0-9]");
    final List<String> alternates = new ArrayList<>();
    final long total;

    private CdnRoutes(long total) {
        this.total = total;
    }

    static CdnRoutes parse(String url) {
        try {
            if (url == null) return null;
            URI uri = URI.create(url);
            if (!"https".equals(uri.getScheme()) || uri.getHost() == null
                    || !uri.getHost().equals(uri.getRawAuthority())
                    || !"/videoplayback".equals(uri.getRawPath()) || uri.getRawFragment() != null
                    || uri.getRawQuery() == null) return null;
            Matcher hostMatch = HOST.matcher(uri.getHost());
            if (!hostMatch.matches()) return null;
            Map<String, String> query = new HashMap<>();
            for (String pair : uri.getRawQuery().split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) return null;
                String key = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                if (query.put(key, URLDecoder.decode(pair.substring(eq + 1), "UTF-8")) != null) return null;
            }
            String mime = query.get("mime");
            if (!"youtube".equals(query.get("source")) || mime == null || !mime.startsWith("video/")
                    || !present(query, "id") || !present(query, "lsig")
                    || !(present(query, "sig") || present(query, "signature"))
                    || !present(query, "itag") || !present(query, "lmt") || !present(query, "clen")
                    || Long.parseLong(query.get("itag")) <= 0 || Long.parseLong(query.get("lmt")) <= 0
                    || query.containsKey("range") || query.containsKey("sq") || query.containsKey("sabr")
                    || query.containsKey("live") || query.containsKey("otf") || query.containsKey("fallback_count"))
                return null;
            CdnRoutes result = new CdnRoutes(Long.parseLong(query.get("clen")));
            if (result.total <= 0) return null;
            String fvip = query.get("fvip");
            if (fvip == null || !fvip.matches("[0-9]+") || !query.containsKey("mn")) return null;
            String[] networks = query.get("mn").split(",", -1);
            if (!networks[0].equals(hostMatch.group(1))) return null;
            Set<String> seen = new HashSet<>();
            seen.add(networks[0]);
            for (int i = 1; i < networks.length; i++) {
                if (!seen.add(networks[i]) || !LABEL.matcher(networks[i]).matches()) continue;
                String label = "r" + fvip + "---" + networks[i];
                if (label.length() > 63) continue;
                String host = label + ".googlevideo.com";
                result.alternates.add("https://" + host + "/videoplayback?"
                        + uri.getRawQuery() + "&fallback_count=" + i);
            }
            return result.alternates.isEmpty() ? null : result;
        } catch (IllegalArgumentException | UnsupportedEncodingException invalid) {
            return null;
        }
    }

    private static boolean present(Map<String, String> query, String key) {
        String value = query.get(key);
        return value != null && !value.isEmpty();
    }
}

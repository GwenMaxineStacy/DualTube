package com.liskovsoft.smartyoutubetv2.common.captions;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.*;

final class UpdatePolicy {
    static final String[] SOURCES = {"", "https://ghfast.top/", "https://gh-proxy.com/"};
    static final String MOBILE = "io.github.gwenmaxinestacy.dualtube.mobile";
    static final String STABLE = "io.github.gwenmaxinestacy.dualtube.tv";
    static final String BETA = STABLE + ".beta";
    static final int CODE = 114514;
    static final String ROOT = "https://github.com/GwenMaxineStacy/DualTube/releases/";
    static final String MANIFEST = ROOT + "latest/download/history.json";
    private final String app;
    private final boolean arm64;

    UpdatePolicy(String app, boolean arm64) {
        this.app = app;
        this.arm64 = arm64;
    }

    static int compare(String left, String right) {
        String[] first = left.split("\\.");
        String[] second = right.split("\\.");
        for (int index = 0; index < 3; index++) {
            int diff = Integer.parseInt(first[index]) - Integer.parseInt(second[index]);
            if (diff != 0) return diff;
        }
        return 0;
    }

    static final class Release {
        final String version;
        final String url;

        Release(String version, String file) {
            this.version = version;
            url = ROOT + "download/v" + version + "/" + file + ".apk";
        }
    }

    List<Release> parse(String text) throws Exception {
        JSONArray rows = new JSONArray(text);
        Map<String, Release> results = new TreeMap<>((left, right) -> compare(right, left));
        for (int index = 0; index < rows.length(); index++) {
            JSONObject row = rows.optJSONObject(index);
            if (row == null) continue;
            String version = row.optString("versionName");
            if (!app.equals(row.optString("package")) || !Integer.toString(CODE).equals(row.optString("versionCode")) ||
                    !version.matches("(0|[1-9][0-9]{0,7})(\\.(0|[1-9][0-9]{0,7})){2}")) continue;
            String file = app;
            if (arm64 && MOBILE.equals(app) && row.optBoolean("arm64")) file += ".arm64-v8a";
            results.put(version, new Release(version, file));
        }
        return new ArrayList<>(results.values());
    }

    static boolean accepts(String app, long installed, Set<?> signers, String candidate, long code,
                           Set<?> signatures, String current, String version, String selected) {
        return app.equals(candidate) && code == CODE && installed == CODE && !signers.isEmpty()
                && signers.equals(signatures) && version != null && !version.equals(current)
                && (selected == null ? compare(version, current) > 0 : version.equals(selected));
    }
}

package com.liskovsoft.smartyoutubetv2.common.captions;

import java.util.Locale;
import java.util.Set;

final class AudioPolicy {
    static String original(String id, String language) {
        if (language != null && (language.contains("dubbed") || language.contains("descriptive")
                || language.contains("secondary"))) return "";
        String code = "";
        if (id != null && id.endsWith(".4")) code = id.substring(0, id.length() - 2);
        else if (language != null && language.endsWith(" (original)")) code = language.split(" ")[0];
        code = code.split("[-_]", 2)[0].toLowerCase(Locale.ROOT);
        return code.matches("[a-z]{2,3}") && !code.equals("und") ? code : "";
    }

    static int rank(String code, Set<String> preferred, Set<String> blocked, boolean strict) {
        if (blocked.contains(code)) return -1;
        if (preferred.contains(code)) return 0;
        return strict ? -1 : 1;
    }
}

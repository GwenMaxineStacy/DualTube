package com.liskovsoft.smartyoutubetv2.common.captions;

import java.util.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class UpdatePolicyTest {
    private final Set<String> signer = Collections.singleton("installed");
    private final String app = UpdatePolicy.STABLE;

    private boolean accepts(String pkg, int code, Set<String> keys, String version, String selected) {
        return UpdatePolicy.accepts(app, 114514, signer, pkg, code, keys, "1.2.0", version, selected);
    }

    @Test public void sameCodeAutomatic() {
        assertTrue(accepts(app, 114514, signer, "1.10.0", null));
        assertFalse(accepts(app, 114514, signer, "1.2.0", null));
        assertFalse(accepts(app, 114514, signer, "1.1.0", null));
    }

    @Test public void rollbackRequiresExactSelection() {
        assertTrue(accepts(app, 114514, signer, "1.1.0", "1.1.0"));
        assertFalse(accepts(app, 114514, signer, "1.1.0", "1.0.0"));
        assertFalse(accepts(app, 114514, signer, "1.2.0", "1.2.0"));
    }

    @Test public void rejectWrongIdentity() {
        assertFalse(accepts(app, 114513, signer, "1.3.0", "1.3.0"));
        assertFalse(accepts(UpdatePolicy.BETA, 114514, signer, "1.3.0", "1.3.0"));
        assertFalse(accepts(app, 114514, Collections.singleton("other"), "1.3.0", "1.3.0"));
    }

    private String row(String pkg, String version, int code) {
        return "{\"package\":\"" + pkg + "\",\"versionName\":\"" + version +
                "\",\"versionCode\":" + code + ",\"arm64\":true}";
    }

    @Test public void filterAndOrderHistory() throws Exception {
        String older = row(app, "1.2.0", 114514);
        String history = "[" + older + "," + row(app, "1.10.0", 114514) + "," + older + "," +
                row(app, "2.0.0", 114515) + "," + row(app, "../file", 114514) + "," +
                row(UpdatePolicy.MOBILE, "1.4.0", 114514) + "]";
        List<UpdatePolicy.Release> rows = new UpdatePolicy(app, true).parse(history);
        assertEquals(2, rows.size());
        assertEquals("1.10.0", rows.get(0).version);
        assertEquals("1.2.0", rows.get(1).version);
        assertTrue(rows.get(0).url.endsWith("/v1.10.0/io.github.gwenmaxinestacy.dualtube.tv.apk"));
    }

    @Test public void mixedChannelsCannotLeakIntoHistoryOrAutomaticUpdates() throws Exception {
        String history = "[null," + row(app, "4.0.0", 114514) + "," + row(UpdatePolicy.BETA, "5.0.0", 114514)
                + "," + row(UpdatePolicy.MOBILE, "1.0.0", 114514) + "," + row(app, "6.0.0", 114514)
                .replace("114514", "114514.5") + "," + row(app, "7.0.0", 114514).replace("114514", "4295081810") + "]";
        for (String name : Arrays.asList(app, UpdatePolicy.BETA, UpdatePolicy.MOBILE)) {
            List<UpdatePolicy.Release> rows = new UpdatePolicy(name, false).parse(history);
            assertEquals(1, rows.size());
            assertTrue(rows.get(0).url.endsWith("/" + name + ".apk"));
        }
        assertFalse(UpdatePolicy.accepts(app, 114513, signer, app, 114514, signer, "1.0.0", "2.0.0", null));
        assertFalse(UpdatePolicy.accepts(app, 114514, signer, app, 4295081810L, signer, "1.0.0", "2.0.0", null));
    }

    @Test public void githubBeforeMirrors() throws Exception {
        String history = "[" + row(UpdatePolicy.MOBILE, "1.0.0", 114514) + "]";
        assertEquals("", UpdatePolicy.SOURCES[0]);
        assertTrue(UpdatePolicy.SOURCES.length >= 3);
        assertTrue(new UpdatePolicy(UpdatePolicy.MOBILE, true).parse(history).get(0).url.endsWith(".arm64-v8a.apk"));
        assertTrue(new UpdatePolicy(UpdatePolicy.MOBILE, false).parse(history).get(0).url.endsWith(".mobile.apk"));
    }
}

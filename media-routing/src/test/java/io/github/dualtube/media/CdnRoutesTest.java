package io.github.dualtube.media;

import org.junit.Test;

import static org.junit.Assert.*;

public final class CdnRoutesTest {
    static final String HOST = "rr7---sn-zone-a.googlevideo.com";
    static final String QUERY = "?id=abc&itag=315&lmt=1650000000000000&clen=9000000"
            + "&source=youtube&mime=video%2Fwebm&mn=sn-zone-a%2Csn-zone-d%2Csn-zone-k&fvip=7"
            + "&sparams=id%2Citag%2Clmt%2Cclen&sig=A%2FB%2b+C%3D&lsig=Z%2f";
    static final String URL = "https://" + HOST + "/videoplayback" + QUERY;

    @Test public void neverSendMediaParametersToUnrelatedOrUnadvertisedHosts() {
        String[] ineligible = {
                URL.replace("https:", "http:"), URL.replace(HOST, "example.org"),
                URL.replace(HOST, HOST + ".example.org"), URL.replace(HOST, "other@" + HOST),
                URL.replace(HOST, HOST + ":443"), URL.replace(HOST, "rr7---sn-other.googlevideo.com"),
                URL.replace("sn-zone-d%2Csn-zone-k", "sn-a%40outside.test"),
                URL.replace("sn-zone-d%2Csn-zone-k", "sn-a%2Eexample%2Eorg"),
                URL.replace("fvip=7", "fvip=7%3A443"), URL.replace("fvip=7", "other=7"),
                URL + "&%6dn=sn-zone-a%2Csn-fake", URL + "#ignored",
                URL.replace("sn-zone-a%2Csn-zone-d%2Csn-zone-k", "sn-zone-a"),
                URL.replace("sn-zone-d", "sn-zone-a").replace("sn-zone-k", "sn-zone-a"),
                URL.replace("mn=", "missing="), URL.replace(QUERY, ""), "not a URI", null
        };
        for (int i = 0; i < ineligible.length; i++) {
            assertNull("unsafe input " + i, CdnRoutes.parse(ineligible[i]));
        }
    }

    @Test public void onlySignedFixedLengthVodVideoCanBePartitioned() {
        String[] other = {URL + "&sq=1", URL + "&live=1", URL + "&sabr=1", URL + "&otf=1",
                URL + "&range=200-500", URL + "&fallback_count=1", URL.replace("source=youtube", "source=yt_live_broadcast"),
                URL.replace("/videoplayback", "/videoplayback/sq/5"), URL.replace("video%2F", "audio%2F"),
                URL.replace("video%2Fwebm", "text%2Fvtt"), URL.replace("&sig=", "&other="),
                URL.replace("itag=315", "other=315"), URL.replace("id=abc", "id="),
                URL.replace("lmt=1650000000000000", "lmt=not-a-number"), URL.replace("&clen=9000000", ""),
                URL.replace("clen=9000000", "clen=-1"), URL.replace("clen=9000000", "clen=999999999999999999999")
        };
        for (int i = 0; i < other.length; i++) assertNull("non-VOD input " + i, CdnRoutes.parse(other[i]));
        assertNotNull(CdnRoutes.parse(URL.replace("&sig=", "&signature=")));
    }

    @Test public void eachAnswerSuppliesItsOwnNetworksAndKeepsSignedBytesIntact() {
        CdnRoutes routes = CdnRoutes.parse(URL);
        assertNotNull(routes);
        assertEquals(9_000_000L, routes.total);
        assertEquals(2, routes.alternates.size());
        assertEquals("https://r7---sn-zone-d.googlevideo.com/videoplayback" + QUERY + "&fallback_count=1",
                routes.alternates.get(0));
        assertEquals("https://r7---sn-zone-k.googlevideo.com/videoplayback" + QUERY + "&fallback_count=2",
                routes.alternates.get(1));
        String next = URL.replace("sn-zone-d", "sn-network-new").replace("fvip=7", "fvip=11");
        assertTrue(CdnRoutes.parse(next).alternates.get(0).startsWith("https://r11---sn-network-new."));
    }
}

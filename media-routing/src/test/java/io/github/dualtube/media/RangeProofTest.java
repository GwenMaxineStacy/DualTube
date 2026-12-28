package io.github.dualtube.media;

import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public final class RangeProofTest {
    private final Map<String, List<String>> headers = new HashMap<>();

    private String proof() {
        return RangeProof.forPart(headers, 100, 200, 900);
    }

    private void put(String key, String value) {
        headers.put(key, Collections.singletonList(value));
    }

    @Test public void lastModifiedRequiresNoEntityTagAndSufficientServerDateSeparation() {
        put("Content-Range", "bytes 100-299/900");
        put("Last-Modified", "Wed, 21 Oct 2015 07:28:00 GMT");
        assertNull(proof());
        put("Date", "Wed, 21 Oct 2015 07:28:59 GMT");
        assertNull(proof());
        put("Date", "Wed, 21 Oct 2015 07:29:00 GMT");
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT", proof());
        put("Date", "Wed, 21 Oct 2015 07:29:01 GMT");
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT", proof());
        put("ETag", "W/\"weak\"");
        assertNull(proof());
        headers.remove("ETag");
        put("Last-Modified", "Wed, 21 Oct 2015 07:28:00 GMT trailing");
        assertNull(proof());
        put("Last-Modified", "Wed, 32 Oct 2015 07:28:00 GMT");
        assertNull(proof());
    }

    @Test public void acceptsOnlyTheRequestedSpanOfTheSameUnencodedFile() {
        put("eTag", "\"version-7\"");
        assertNull(proof());
        put("content-Range", "bytes 100-299/900");
        put("Content-Length", "200");
        String expected = proof();
        assertNotNull(expected);
        for (String wrong : new String[]{"bytes 99-298/900", "bytes 101-300/900", "bytes 100-299/*",
                "bytes 100-299/901", "bytes 100-300/900", "bytes */900", "bytes 100-299/900, 350-360/900"}) {
            put("content-Range", wrong);
            assertNull(wrong, proof());
        }
        put("content-Range", "bytes 100-299/900");
        put("Content-Length", "199");
        assertNull(proof());
        put("Content-Length", "200");
        put("Content-Encoding", "gzip");
        assertNull(proof());
        put("Content-Encoding", "identity");
        assertEquals(expected, proof());
        put("eTag", "\"version-8\"");
        assertNotEquals(expected, proof());
        put("eTag", "W/\"version-7\"");
        assertNull(proof());
        put("eTag", "bogus");
        assertNull(proof());
        put("eTag", "\"version-7\"");
        put("Content-Range", "bytes 99-298/900");
        assertNull(proof());
    }
}

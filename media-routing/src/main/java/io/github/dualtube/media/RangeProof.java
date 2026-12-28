package io.github.dualtube.media;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** Identifies the exact, uncompressed representation being joined. */
final class RangeProof {
    static String forPart(Map<String, List<String>> headers, long start, long length, long total) {
        if (start < 0 || length <= 0 || total - start < length || total <= 0) return null;
        String expected = "bytes " + start + "-" + (start + length - 1) + "/" + total;
        if (!expected.equalsIgnoreCase(one(headers, "Content-Range"))) return null;
        String size = one(headers, "Content-Length");
        String encoding = one(headers, "Content-Encoding");
        if (size != null && !Long.toString(length).equals(size)) return null;
        if (encoding != null && !"identity".equalsIgnoreCase(encoding)) return null;

        String tag = one(headers, "ETag");
        if (tag != null) return tag.matches("\"[!#-~\\x80-\\xff]*\"") ? tag : null;

        // RFC 9110 §8.8.2.2: no ETag, canonical HTTP dates and conservative clock separation.
        String modified = one(headers, "Last-Modified");
        String date = one(headers, "Date");
        if (date == null || modified == null || date.length() != 29 || modified.length() != 29) return null;
        SimpleDateFormat http = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        http.setLenient(false);
        http.setTimeZone(TimeZone.getTimeZone("GMT"));
        try {
            long age = http.parse(date).getTime() - http.parse(modified).getTime();
            return age >= 60_000 ? modified : null;
        } catch (ParseException invalid) {
            return null;
        }
    }

    // null means absent. Repeated/empty fields must fail validation, even across case variants.
    private static String one(Map<String, List<String>> headers, String name) {
        String found = null;
        for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
            if (!name.equalsIgnoreCase(entry.getKey())) continue;
            List<String> values = entry.getValue();
            if (found != null || values == null || values.size() != 1 || values.get(0) == null) return "";
            found = values.get(0).trim();
        }
        return found;
    }
}

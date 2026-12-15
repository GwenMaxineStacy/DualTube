package com.liskovsoft.smartyoutubetv2.common.captions;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class CaptionLines {
    static boolean sameWords(String original, String result) {
        return original.replaceAll("[\\p{P}\\s]", "").equalsIgnoreCase(result.replaceAll("[\\p{P}\\s]", ""));
    }

    static List<String> times(String source) {
        List<String> times = new ArrayList<>();
        Matcher matcher = Pattern.compile("(?m)^([0-9:.]+)\\s+-->|<p\\s[^>]*?begin=\"([^\"]+)\"").matcher(source);
        while (matcher.find()) times.add(matcher.group(1) == null ? matcher.group(2) : matcher.group(1));
        return times;
    }

    private static final Pattern PARAGRAPH = Pattern.compile("(?s)<p(?:\\s[^>]*)?>(.*?)</p>");

    static List<String> parse(String source) {
        List<String> lines = new ArrayList<>();
        if (source.contains("WEBVTT")) {
            for (String block : source.replace("\r", "").split("\n\n+")) {
                int arrow = block.indexOf("-->");
                int start = arrow < 0 ? -1 : block.indexOf('\n', arrow);
                if (start >= 0) add(lines, block.substring(start + 1));
            }
        } else {
            Matcher matcher = PARAGRAPH.matcher(source);
            while (matcher.find()) add(lines, matcher.group(1));
        }
        return lines;
    }

    private static void add(List<String> lines, String text) {
        String clean = clean(text);
        if (!clean.isEmpty() && clean.length() <= 2000) lines.add(clean);
    }

    static String clean(String text) {
        return text.replaceAll("<br\\s*/?>", "\n").replaceAll("<[^>]+>", "")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&amp;", "&").trim();
    }

    static int find(List<String> lines, String text, int start) {
        for (int index = start; index < lines.size(); index++) {
            if (lines.get(index).equals(text)) return index;
        }
        int exact = lines.indexOf(text);
        if (exact >= 0) return exact;
        String flat = text.replaceAll("\\s+", " ");
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).replaceAll("\\s+", " ").equals(flat)) return index;
        }
        return -1;
    }
}

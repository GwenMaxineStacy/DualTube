package com.liskovsoft.smartyoutubetv2.common.captions;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Timeline {
    static int boundary(List<Cue> source, int start, int width) {
        return CueStore.boundary(source,start,width);
    }

    static List<Cue> nextChunk(List<Cue> source, java.util.Set<Cue> processed, long time, float speed) {
        for (int start=0; start<source.size();) {
            Cue first=source.get(start);
            if (first.start>time+60000*speed) break;
            int end=boundary(source,start,60000);
            if (source.get(end-1).end>time && !processed.contains(first)) {
                return source.subList(start,end);
            }
            start=end;
        }
        return java.util.Collections.emptyList();
    }
    static final class Cue {
        final long start, end;
        final String text;
        String translated;
        Cue(long start, long end, String text) {
            this.start = start;
            this.end = end;
            this.text = text;
        }
    }

    private static final Pattern VTT = Pattern.compile("(?ms)^([\\d:.]+)\\s+-->\\s+([\\d:.]+)[^\\n]*\\n(.+?)(?=\\n\\n|\\z)");
    private static final Pattern TTML = Pattern.compile("(?s)<p\\s+([^>]+)>(.*?)</p>");
    private static final Pattern TIME = Pattern.compile("(begin|end|dur)=[\"']([^\"']+)[\"']");

    static long millis(String value) {
        if (value.endsWith("ms")) return Math.round(Double.parseDouble(value.substring(0, value.length()-2)));
        if (value.endsWith("s")) value = value.substring(0, value.length()-1);
        double total = 0;
        for (String part : value.split(":")) total = total * 60 + Double.parseDouble(part);
        return Math.round(total * 1000);
    }

    static List<Cue> read(String input) {
        List<Cue> result = new ArrayList<>();
        boolean vtt = input.contains("WEBVTT");
        Matcher match = (vtt ? VTT : TTML).matcher(input.replace("\r", ""));
        while (match.find()) {
            try {
                long start = -1, end = -1, duration = -1;
                if (vtt) {
                    start = millis(match.group(1));
                    end = millis(match.group(2));
                } else {
                    Matcher attributes = TIME.matcher(match.group(1));
                    while (attributes.find()) {
                        long time = millis(attributes.group(2));
                        switch (attributes.group(1)) {
                            case "begin": start = time; break;
                            case "end": end = time; break;
                            case "dur": duration = time; break;
                        }
                    }
                    if (end < 0) end = start + duration;
                }
                String text = CaptionLines.clean(match.group(vtt ? 3 : 2)).replaceAll("\\s+", " ");
                if (start < 0 || end <= start || text.isEmpty() || text.length() > 2000) continue;
                if (!result.isEmpty()) {
                    Cue previous = result.get(result.size()-1);
                    if (start < previous.start) continue;
                    if (start <= previous.end+20 && text.equals(previous.text)
                            && (end-start <= 100 || previous.end-previous.start <= 100 || start < previous.end)) {
                        result.set(result.size()-1,new Cue(previous.start,Math.max(end,previous.end),text));
                        continue;
                    }
                    if (start <= previous.end+20 && text.startsWith(previous.text + " ")) text = text.substring(previous.text.length()+1);
                }
                result.add(new Cue(start, end, text));
            } catch (NumberFormatException ignored) {
                continue;
            }
        }
        return result;
    }

    static boolean fits(Cue left, Cue right) {
        if (right.start - left.end > 1000 || right.end - left.start > 10000) return false;
        if (left.end-left.start < 1000 || right.end-right.start < 1000) return true;
        String joined = left.text + " " + right.text;
        return joined.split("\\s+").length <= 15 && joined.replaceAll("[^\\u3040-\\u9fff\\uac00-\\ud7af]", "").length() <= 30;
    }

    private static String words(String text) {
        return text.replaceAll("[\\p{P}\\s]", "").toLowerCase(Locale.ROOT);
    }

    static List<Cue> align(List<Cue> input, List<String> sentences) {
        List<Cue> output = new ArrayList<>();
        StringBuilder source = new StringBuilder();
        List<Long> starts = new ArrayList<>();
        List<Long> ends = new ArrayList<>();
        for (Cue cue : input) {
            String clean = words(cue.text);
            if (clean.isEmpty()) throw new IllegalArgumentException();
            source.append(clean);
            for (int index = 0; index < clean.length(); index++) {
                starts.add(cue.start + (cue.end-cue.start)*index/clean.length());
                ends.add(cue.start + (cue.end-cue.start)*(index+1)/clean.length());
            }
        }
        int cursor = 0;
        for (String sentence : sentences) {
            String clean = words(sentence);
            int limit = cursor+clean.length();
            if (clean.isEmpty() || limit > source.length() || !source.substring(cursor,limit).equals(clean))
                throw new IllegalArgumentException();
            for (int index = cursor+1; index < limit; index++) {
                if (starts.get(index)-ends.get(index-1)>1000) throw new IllegalArgumentException();
            }
            long begin = starts.get(cursor);
            long end = ends.get(limit-1);
            if (end <= begin) throw new IllegalArgumentException();
            output.add(new Cue(begin,end,sentence));
            cursor = limit;
        }
        if (cursor != source.length()) throw new IllegalArgumentException();
        return output;
    }

    static List<Cue> group(List<Cue> lines) {
        List<Cue> groups = new ArrayList<>();
        for (Cue next : lines) {
            if (!groups.isEmpty()) {
                Cue prior = groups.get(groups.size()-1);
                if (fits(prior, next) && !next.text.matches("^[\\[(♪].*")
                        && (!prior.text.matches(".*[,.。！？!?；;…؟۔][\"”']?$") || prior.end-prior.start < 1000)) {
                    String separator = prior.text.matches(".*[\\u3040-\\u9fff]$") ? "" : " ";
                    groups.set(groups.size()-1, new Cue(prior.start, Math.max(prior.end, next.end), prior.text + separator + next.text));
                    continue;
                }
            }
            groups.add(next);
        }
        return groups;
    }

    static int at(List<Cue> cues, long time) {
        int left = 0, right = cues.size();
        while (left < right) {
            int mid = (left + right) >>> 1;
            if (cues.get(mid).start <= time) left = mid + 1;
            else right = mid;
        }
        return left > 0 && cues.get(left-1).end > time ? left-1 : -1;
    }

    static String clock(long time) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d,%03d", time/3600000, time/60000%60, time/1000%60, time%1000);
    }
}

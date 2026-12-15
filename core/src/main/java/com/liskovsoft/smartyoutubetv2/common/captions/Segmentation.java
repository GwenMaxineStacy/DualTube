package com.liskovsoft.smartyoutubetv2.common.captions;

import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;
import java.util.*;
import java.util.regex.*;
import org.json.JSONObject;

final class Segmentation {
    private static final Set<String> BREAKS = new HashSet<>(Arrays.asList((
            "actually also although and anyway as basically because but eventually frankly honestly hopefully however if instead just like literally " +
            "maybe meanwhile nevertheless nonetheless now okay or otherwise perhaps personally probably right since so suddenly then therefore though thus unless until well while").split(" ")));
    private static final Pattern STAMP = Pattern.compile("(\\d+)\\s*-->\\s*(\\d+)");
    private static final Pattern END = Pattern.compile("[,.。?？！!；;…؟۔\\n]$");
    private final boolean characters;
    private final String space;

    Segmentation(String language) {
        boolean joined = language.matches("^(zh|yue|ja|th|lo|km|my).*");
        space = joined ? "" : " ";
        characters = joined || language.startsWith("ko");
    }

    private int size(String text) {
        return characters ? text.length() : text.trim().isEmpty() ? 0 : text.trim().split("\\s+").length;
    }

    private boolean boundary(Cue left, Cue right) {
        return right.start-left.end > 1000 || (!right.text.isEmpty() && "[(♪".indexOf(right.text.charAt(0)) >= 0);
    }

    private Cue join(Cue left, Cue right) {
        return new Cue(left.start,right.end,left.text+space+right.text);
    }

    private List<Cue> pass(List<Cue> lines, boolean pauses) {
        List<Cue> result = new ArrayList<>();
        Cue current = null;
        int count = 0;
        int length = 0;
        for (Cue line : lines) {
            String text = line.text.replaceFirst("^>>\\s*","").replace(">>"," ").trim();
            if (text.isEmpty()) continue;
            int combined = length + size(space) + size(text);
            Cue next = new Cue(line.start,line.end,text);
            if (current == null || boundary(current,line) || END.matcher(current.text).find()
                    || combined > (characters ? 30 : 15)
                    || pauses && count > 1 && BREAKS.contains(line.text.toLowerCase(Locale.ROOT).split("\\s+",2)[0])) {
                if (current != null) result.add(current);
                current = next;
                count = 1;
                length = size(text);
            } else {
                current = join(current,next);
                length = combined;
                count++;
            }
        }
        if (current != null) result.add(current);
        return result;
    }

    List<Cue> optimizeResponse(List<Cue> source, List<Cue> response) {
        List<Cue> repaired = new ArrayList<>();
        int cursor = 0;
        for (Cue line : response) {
            if (size(line.text) <= (characters ? 30 : 20)) {
                repaired.add(line);
                continue;
            }
            while (cursor < source.size() && source.get(cursor).end <= line.start) cursor++;
            int start = cursor;
            while (cursor < source.size() && source.get(cursor).start < line.end) cursor++;
            List<Cue> original = source.subList(start,cursor);
            if (original.isEmpty() || original.get(0).start < line.start
                    || original.get(original.size()-1).end > line.end
                    || !retainsWords(original,Collections.singletonList(line))) return optimize(source);
            repaired.addAll(original);
        }
        return optimize(repaired);
    }

    List<Cue> optimize(List<Cue> lines) {
        List<Cue> parts = pass(lines,false);
        int oversized = 0;
        for (Cue part : parts) if (part.text.length() > 250) oversized++;
        if (oversized*5 > parts.size()) parts = pass(lines,true);
        List<Cue> output = new ArrayList<>();
        int minimum = characters ? 15 : 11;
        int maximum = characters ? 25 : 20;
        for (int index=0; index<parts.size(); index++) {
            Cue current = parts.get(index);
            while (size(current.text)<minimum && index+1<parts.size()) {
                Cue next = parts.get(index+1);
                if (boundary(current,next) || size(current.text)+size(space)+size(next.text)>maximum) break;
                current = join(current,next);
                index++;
            }
            output.add(current);
        }
        for (int index=output.size()-1; index>0; index--) {
            Cue right = output.get(index);
            Cue left = output.get(index-1);
            if (size(right.text)<minimum && !boundary(left,right)
                    && size(left.text)+size(space)+size(right.text)<=maximum) {
                output.set(index-1,join(left,right));
                output.remove(index);
            }
        }
        return output;
    }

    static String encode(List<Cue> lines) {
        StringBuilder result = new StringBuilder("[");
        for (Cue line : lines) {
            String text = line.text.replaceAll("\\s+"," ").trim();
            if (text.isEmpty()) continue;
            if (result.length()>1) result.append(',');
            result.append("{\"s\":").append(line.start).append(",\"e\":").append(line.end)
                    .append(",\"t\":").append(JSONObject.quote(text)).append('}');
        }
        return result.append(']').toString();
    }

    static List<Cue> parse(String response) {
        List<Cue> output = new ArrayList<>();
        if (response == null) return output;
        String[] rows = clean(response).split("\\r?\\n");
        for (int index=0; index<rows.length;) {
            Matcher stamp = STAMP.matcher(rows[index++].trim());
            if (!stamp.matches()) continue;
            StringBuilder text = new StringBuilder();
            while (index<rows.length && !rows[index].trim().isEmpty() && !rows[index].contains("-->")) {
                if (text.length()>0) text.append('\n');
                text.append(rows[index++].trim());
            }
            try {
                if (text.length()>0) output.add(new Cue(Long.parseLong(stamp.group(1)),Long.parseLong(stamp.group(2)),text.toString()));
            } catch (NumberFormatException invalid) {
                return Collections.emptyList();
            }
        }
        return output;
    }

    static String clean(String text) {
        return text.replaceAll("(?is)<(think|thinking|reasoning)>.*?</\\1>","").trim()
                .replaceFirst("(?i)^```(?:json|vtt|webvtt|markdown)?\\s*","").replaceFirst("\\s*```$","").trim();
    }

    static boolean covers(List<Cue> input, List<Cue> output) {
        if (input.isEmpty() || output.isEmpty()) return false;
        long first = input.get(0).start, last = first;
        for (Cue line : input) last = Math.max(last,line.end);
        long previous = first;
        for (Cue line : output) {
            if (line.start<previous || line.end>last || line.end-line.start<=1) return false;
            previous = line.end;
        }
        int cursor = 0;
        for (int index=0; index<input.size(); index++) {
            long covered = input.get(index).start, end = input.get(index).end;
            while (index+1<input.size() && input.get(index+1).start-end<=2000)
                end = Math.max(end,input.get(++index).end);
            while (cursor<output.size() && output.get(cursor).end<=covered) cursor++;
            while (cursor<output.size() && output.get(cursor).start<end) {
                Cue span = output.get(cursor);
                if (span.start-covered>2000) return false;
                covered = Math.max(covered,span.end);
                if (covered>=end) break;
                cursor++;
            }
            if (end-covered>2000) return false;
        }
        return true;
    }

    static boolean retainsWords(List<Cue> input, List<Cue> output) {
        StringBuilder before = new StringBuilder(), after = new StringBuilder();
        for (Cue line : input) before.append(line.text);
        for (Cue line : output) after.append(line.text);
        return CaptionLines.sameWords(before.toString().replace(">>",""),after.toString().replace(">>",""));
    }

    static void replace(List<Cue> track, List<Cue> chunk, List<Cue> replacement) {
        long start = chunk.get(0).start, end = chunk.get(chunk.size()-1).end;
        Iterator<Cue> iterator = track.iterator();
        while (iterator.hasNext()) {
            Cue item = iterator.next();
            if (item.end>start && item.start<end) iterator.remove();
        }
        track.addAll(replacement);
        Collections.sort(track,(left,right) -> Long.compare(left.start,right.start));
    }
}

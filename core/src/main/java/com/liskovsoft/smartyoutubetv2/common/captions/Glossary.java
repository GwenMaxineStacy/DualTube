package com.liskovsoft.smartyoutubetv2.common.captions;

import java.util.*;
import java.util.regex.*;

final class Glossary {
    static final class Entry {
        String source, target, language, scope;
        boolean enabled, exact;
        Entry(String[] fields) {
            source = normalize(fields[0]);
            target = fields[1].trim();
            language = fields.length>2 ? fields[2].trim() : "";
            scope = fields.length>3 ? fields[3].trim() : "";
            enabled = fields.length<=4 || !"false".equalsIgnoreCase(fields[4]);
            exact = fields.length>5 && Boolean.parseBoolean(fields[5]);
        }
        String row() {
            StringBuilder result = new StringBuilder();
            for (String value : new String[]{source,target,language,scope,String.valueOf(enabled),String.valueOf(exact)}) {
                if (result.length()>0) result.append(',');
                result.append('"').append(value.replace("\"","\"\"")).append('"');
            }
            return result.toString();
        }
    }

    private static String normalize(String text) {
        return text.replaceAll("[\\u200b-\\u200d\\ufeff]","").replaceAll("[\\s\\p{Z}]+"," ").trim();
    }

    static List<Entry> parse(String text) {
        List<Entry> result = new ArrayList<>();
        for (String row : text.split("\\r?\\n")) {
            if (row.trim().isEmpty()) continue;
            List<String> fields = new ArrayList<>();
            if (!row.startsWith("\"") && row.contains("=")) fields.addAll(Arrays.asList(row.split("=",2)));
            else {
                StringBuilder part = new StringBuilder();
                boolean quoting = false;
                for (int index=0; index<row.length(); index++) {
                    char item = row.charAt(index);
                    if (item=='"') {
                        if (quoting && index+1<row.length() && row.charAt(index+1)=='"') {
                            part.append('"');
                            index++;
                        } else quoting=!quoting;
                    } else if (item==',' && !quoting) {
                        fields.add(part.toString());
                        part.setLength(0);
                    } else part.append(item);
                }
                if (quoting) throw new IllegalArgumentException();
                fields.add(part.toString());
            }
            if (fields.size()<2 || fields.size()>6) throw new IllegalArgumentException();
            Entry entry = new Entry(fields.toArray(new String[0]));
            if (entry.source.isEmpty() || entry.target.isEmpty()) throw new IllegalArgumentException();
            if (!entry.source.equalsIgnoreCase("source") || !entry.target.equalsIgnoreCase("target")) result.add(entry);
        }
        return result;
    }

    static String csv(List<Entry> entries) {
        StringBuilder output = new StringBuilder("source,target,language,scope,enabled,exact");
        for (Entry entry : entries) output.append('\n').append(entry.row());
        return output.toString();
    }

    private final List<Entry> terms;
    Glossary(String text, String target, String videoId) {
        String url = videoId==null ? "" : "https://www.youtube.com/watch?v="+videoId;
        Map<String,Entry> index = new LinkedHashMap<>();
        for (String row : text.split("\\r?\\n")) {
            try {
                for (Entry entry : parse(row)) {
                    if (!entry.enabled || !entry.language.isEmpty() && !entry.language.equalsIgnoreCase(target)
                            && !TranslationRules.same(entry.language,target)) continue;
                    if (!entry.scope.isEmpty() && (url.isEmpty() || !url.matches(Pattern.quote(entry.scope).replace("*","\\E.*\\Q")))) continue;
                    index.put(entry.exact ? "="+entry.source : "~"+entry.source.toLowerCase(Locale.ROOT),entry);
                }
            } catch (IllegalArgumentException ignored) {}
        }
        terms = new ArrayList<>(index.values());
        Collections.sort(terms,(left,right) -> left.source.length()!=right.source.length()
                ? right.source.length()-left.source.length() : Boolean.compare(right.exact,left.exact));
    }

    private static boolean word(int code) {
        return (Character.isLetterOrDigit(code) || code=='_') &&
                !(code>=0x3040 && code<=0x9fff || code>=0xac00 && code<=0xd7af);
    }

    String match(String input) {
        String text = normalize(input);
        Set<String> matched = new LinkedHashSet<>();
        for (int offset=0; offset<text.length();) {
            int length = 1;
            for (Entry entry : terms) {
                int end = offset+entry.source.length();
                if (!text.regionMatches(!entry.exact,offset,entry.source,0,entry.source.length())) continue;
                if (offset>0 && word(text.codePointBefore(offset)) && word(text.codePointAt(offset))) continue;
                if (end<text.length() && word(text.codePointAt(end)) && word(text.codePointBefore(end))) continue;
                matched.add(entry.source+" = "+entry.target);
                length = entry.source.length();
                break;
            }
            offset += length;
        }
        StringBuilder result = new StringBuilder();
        for (String term : matched) result.append(term).append('\n');
        return result.toString();
    }
}

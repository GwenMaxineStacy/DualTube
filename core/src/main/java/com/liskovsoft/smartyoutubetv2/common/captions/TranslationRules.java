package com.liskovsoft.smartyoutubetv2.common.captions;

import java.util.*;
import java.util.regex.*;
import com.liskovsoft.smartyoutubetv2.common.captions.Timeline.Cue;

final class TranslationRules {
    static final String RULES = "Translate each numbered caption into {{targetLanguage}}. Keep tone, names, speaker intent and line breaks. "
            +"Translate even sentence fragments. Do not transfer text between segments.";
    static final String CONTENT = "Title: {{webTitle}}\nDescription: {{webDescription}}\nSummary: {{videoSummary}}\n\n{{input}}";
    private static final Pattern TOKEN = Pattern.compile("\\{\\{(targetLanguage|webTitle|webDescription|videoSummary|input)\\}\\}");
    private static final Pattern MARKER = Pattern.compile("(?m)^[ \\t]*\\[(\\d+)\\][ \\t]*\\r?$");
    private static final Pattern INLINE = Pattern.compile("(?m)^[ \\t]*\\[(\\d+)\\][ \\t]?");

    static String tag(String input) {
        String tag = input.trim().toLowerCase(Locale.ROOT).replace('_','-').split("\\.",2)[0];
        if (tag.matches("简中|简体中文|中文|中文[（(]简体[）)]|simplified chinese|chinese")) return "zh-hans";
        if (tag.matches("繁中|繁體中文|繁体中文|traditional chinese")) return "zh-hant";
        if (tag.equals("english") || tag.equals("英语")) return "en";
        if (tag.equals("日本語") || tag.equals("日语")) return "ja";
        if (tag.equals("韩语") || tag.equals("한국어")) return "ko";
        tag = tag.replaceFirst("^zh-yue\\b","yue").replaceFirst("^cmn\\b","zh");
        if (!tag.matches("[a-z]{2,3}(-[a-z0-9]+)*") || tag.equals("und")) return "";
        String base = tag.split("-",2)[0];
        Matcher explicit = Pattern.compile("-([a-z]{4})\\b").matcher(tag);
        if (explicit.find()) return base+"-"+explicit.group(1);
        if (base.equals("zh")) return tag.matches("zh-(tw|hk|mo)\\b.*") ? "zh-hant" : "zh-hans";
        if (base.equals("sr")) return "sr-cyrl";
        return base;
    }

    static boolean same(String source, String target) {
        String left = tag(source), right = tag(target);
        if (left.isEmpty() || right.isEmpty()) return false;
        if (android.os.Build.VERSION.SDK_INT>=24) return Script.equal(left,right);
        return left.equals(right);
    }

    @android.annotation.TargetApi(24)
    private static final class Script {
        static boolean equal(String left, String right) {
            android.icu.util.ULocale first = android.icu.util.ULocale.addLikelySubtags(android.icu.util.ULocale.forLanguageTag(left));
            android.icu.util.ULocale second = android.icu.util.ULocale.addLikelySubtags(android.icu.util.ULocale.forLanguageTag(right));
            return first.getLanguage().equals(second.getLanguage()) && first.getScript().equals(second.getScript());
        }
    }

    static String replace(String template, String target, String title, String description, String summary, String input) {
        Matcher tokens = TOKEN.matcher(template);
        StringBuffer result = new StringBuffer();
        while (tokens.find()) {
            String value;
            switch (tokens.group(1)) {
                case "targetLanguage": value=target; break;
                case "webTitle": value=title.isEmpty() ? "No title available" : title; break;
                case "webDescription": value=description.isEmpty() ? "No description available" : description; break;
                case "videoSummary": value=summary.isEmpty() ? "No summary available" : summary; break;
                default: value=input;
            }
            tokens.appendReplacement(result,Matcher.quoteReplacement(value));
        }
        return tokens.appendTail(result).toString();
    }

    static List<String> parse(String reply) {
        List<String> result = new ArrayList<>();
        if (reply==null) return result;
        reply = reply.trim();
        Matcher marker = (MARKER.matcher(reply.split("\\r?\\n",2)[0]).matches() ? MARKER : INLINE).matcher(reply);
        int offset = 0, expected = 1;
        while (marker.find()) {
            String body = reply.substring(offset,marker.start()).trim();
            if (offset==0 && !body.isEmpty()) return Collections.emptyList();
            if (offset>0) result.add(body.replaceAll("(?m)^[ \\t]*%%[ \\t]*\\r?\\n?","").trim());
            if (!marker.group(1).replaceFirst("^0+(?!$)","").equals(String.valueOf(expected++))) return Collections.emptyList();
            offset = marker.end();
        }
        result.add(offset==0 ? reply : reply.substring(offset).replaceAll("(?m)^[ \\t]*%%[ \\t]*\\r?\\n?","").trim());
        return result;
    }

    static String transcript(List<Cue> lines) {
        StringBuilder result = new StringBuilder();
        for (Cue line : lines) {
            String text = line.text.replaceAll("[\\u200b-\\u200d\\ufeff]","").trim();
            if (text.isEmpty()) continue;
            if (result.length()>0) result.append('\n');
            result.append(text);
        }
        return result.toString();
    }

    static String identity(String text) {
        String clean = text.replaceAll("\\s+"," ").trim();
        if (clean.length()>3000) clean = clean.substring(0,Character.isHighSurrogate(clean.charAt(2999)) ? 2999 : 3000);
        return TranslationCache.key(clean);
    }

    static String sample(String text) {
        if (text.length()<=24000) return text;
        String[] lines = text.split("\n",-1);
        int window = (lines.length+7)/8;
        StringBuilder result = new StringBuilder();
        for (int start=0; start<lines.length; start+=window) {
            StringBuilder run = new StringBuilder();
            for (int index=start; index<Math.min(lines.length,start+window); index++) {
                if (run.length()+(run.length()==0 ? 0 : 1)+lines[index].length()>(24000-14)/8) break;
                if (run.length()>0) run.append('\n');
                run.append(lines[index]);
            }
            if (run.length()==0) continue;
            if (result.length()>0) result.append("\n\n");
            result.append(run);
        }
        return result.toString();
    }

    static String noHeading(String text) {
        return text.replaceFirst("^\\s*#{1,6}\\s[^\\n]*(?:\\n|$)","").trim();
    }
}

package com.liskovsoft.smartyoutubetv2.common.captions;

import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.Set;

public final class AudioPolicy {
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

    public interface Listener { void refreshVolume(); }
    private static final java.util.WeakHashMap<Listener,Boolean> listeners=new java.util.WeakHashMap<>();

    public static void listen(Listener listener, boolean active) {
        if (active) listeners.put(listener,true);
        else listeners.remove(listener);
    }

    public static void changed() {
        for (Listener listener : new java.util.ArrayList<>(listeners.keySet())) listener.refreshVolume();
    }

    public static float outputVolume(float manual) {
        return manual > 0 ? Math.min(1f, manual) : 0f;
    }

    public static float gain(Float db) {
        if (db==null || db.isNaN() || db.isInfinite()) return 1;
        float correction=Math.max(-30,Math.min(6,target()+14-db));
        return (float)Math.pow(10,correction/20.0);
    }
    public static final String[] MODES={"智能优选","最高码率优先","Opus 优先","AAC 优先","原版自动选择"};
    public static final int LEGACY=4;

    public static int mode() {
        return CaptionSettings.prefs==null ? 0 : CaptionSettings.prefs.getInt("audioMode",0);
    }

    public static void setMode(int value) {
        CaptionSettings.prefs.edit().putInt("audioMode",value).apply();
    }

    public static final int[] TARGETS={-20,-18,-16,-14};

    public static int target() {
        return CaptionSettings.prefs==null ? -14 : CaptionSettings.prefs.getInt("loudnessTarget",-14);
    }

    public static void setTarget(int value) {
        CaptionSettings.prefs.edit().putInt("loudnessTarget",value).apply();
        changed();
    }

    public static boolean boosted(String id) {
        return id!=null && id.contains("-vb");
    }

    private static int codec(String name) {
        if (name==null) return 0;
        String lower=name.toLowerCase(Locale.ROOT);
        if (lower.contains("opus")) return 2;
        if (lower.contains("mp4a") || lower.contains("aac")) return 3;
        return 0;
    }

    public static boolean better(int mode, String candidate, int rate, String current, int currentRate) {
        if (mode==LEGACY) return false;
        int next=codec(candidate), previous=codec(current);
        if ((mode==2 || mode==3) && (next==mode)!=(previous==mode)) return next==mode;
        return rate>currentRate || rate==currentRate && next==2 && previous!=2;
    }

    public static boolean prefer(int mode, String id, String codec, int rate, String currentId, String currentCodec, int currentRate) {
        if (mode==LEGACY) return false;
        if (boosted(id)!=boosted(currentId)) return !boosted(id);
        if (mode==0 && codec(codec)!=codec(currentCodec) && (codec(codec)==0 || codec(currentCodec)==0)) return false;
        return better(mode,codec,rate,currentCodec,currentRate);
    }

    public static void amplify(ByteBuffer input, ByteBuffer output, float boost) {
        while (input.remaining()>=2) {
            int sample=Math.round(input.getShort()*boost);
            output.putShort((short)Math.min(32767,Math.max(-32768,sample)));
        }
        output.put(input);
    }
}

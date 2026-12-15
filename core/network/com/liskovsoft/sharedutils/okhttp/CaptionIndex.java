package com.liskovsoft.sharedutils.okhttp;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import okhttp3.Interceptor;
import okhttp3.Response;
import org.json.JSONArray;
import org.json.JSONObject;

public final class CaptionIndex implements Interceptor {
    private static final Map<String,String> defaults = new LinkedHashMap<>();

    public static synchronized String get(String video) {
        return defaults.get(video);
    }

    public static int resolve(JSONObject renderer, int count) {
        JSONArray audio = renderer.optJSONArray("audioTracks");
        if (audio == null) return -1;
        JSONObject selected = audio.optJSONObject(renderer.optInt("defaultAudioTrackIndex",0));
        if (selected == null) selected = audio.optJSONObject(0);
        if (selected == null) return -1;
        int index = selected.optInt("defaultCaptionTrackIndex",-1);
        if (index < 0) return -1;
        JSONArray indices = selected.optJSONArray("captionTrackIndices");
        if (indices != null) {
            boolean absolute = false;
            for (int position=0; position<indices.length(); position++) {
                if (indices.optInt(position,-1)==index) absolute=true;
            }
            if (!absolute) index=indices.optInt(index,-1);
        }
        return index>=0 && index<count ? index : -1;
    }

    @Override public Response intercept(Chain chain) throws IOException {
        Response response=chain.proceed(chain.request());
        if (!response.isSuccessful() || !chain.request().url().encodedPath().endsWith("/player")) return response;
        try {
            JSONObject player=new JSONObject(response.peekBody(4194304).string());
            JSONObject captions=player.optJSONObject("captions");
            if (captions==null) return response;
            JSONObject renderer=captions.getJSONObject("playerCaptionsTracklistRenderer");
            JSONArray tracks=renderer.getJSONArray("captionTracks");
            int index=resolve(renderer,tracks.length());
            if (index<0) return response;
            String id=tracks.getJSONObject(index).getString("vssId");
            String video=player.getJSONObject("videoDetails").getString("videoId");
            synchronized (CaptionIndex.class) {
                defaults.put(video,id);
                if (defaults.size()>128) defaults.remove(defaults.keySet().iterator().next());
            }
        } catch (org.json.JSONException | IOException ignored) {
            return response;
        }
        return response;
    }
}

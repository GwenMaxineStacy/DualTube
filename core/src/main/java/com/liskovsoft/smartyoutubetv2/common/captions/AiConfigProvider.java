package com.liskovsoft.smartyoutubetv2.common.captions;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;

import org.json.JSONObject;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicReference;

public final class AiConfigProvider extends ContentProvider {
    private final AtomicReference<String> state = new AtomicReference<>("idle");

    private static void requireShell() {
        if (Binder.getCallingUid() != 2000) throw new SecurityException("ADB shell only");
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        requireShell();
        if (!"/config".equals(uri.getPath()) || !"w".equals(mode)) throw new FileNotFoundException();
        try {
            synchronized (state) {
                if ("pending".equals(state.get())) throw new FileNotFoundException("Busy");
                ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
                state.set("pending");
                new Thread(() -> receive(pipe[0]), "AiConfig").start();
                return pipe[1];
            }
        } catch (IOException failure) {
            throw new FileNotFoundException("Cannot open configuration pipe");
        }
    }

    private void receive(ParcelFileDescriptor reader) {
        try (InputStream input = new ParcelFileDescriptor.AutoCloseInputStream(reader)) {
            byte[] bytes = new byte[16385];
            int size = 0;
            while (size < bytes.length) {
                int count = input.read(bytes, size, bytes.length - size);
                if (count < 0) break;
                size += count;
            }
            if (size == bytes.length) throw new IOException();
            JSONObject config = parse(new String(bytes, 0, size, "UTF-8"));
            String base = config.getString("base").trim();
            String model = config.getString("model").trim();
            String key = config.getString("key").trim();
            new Handler(Looper.getMainLooper()).post(() -> {
                android.content.SharedPreferences.Editor editor = settings().edit()
                        .putString("base", base).putString("model", model)
                        .putString("protocol",config.optString("protocol","chat"))
                        .putString("aiHeaders",config.optString("headers","{}"))
                        .putString("key", key).putBoolean("introduced", true);
                if (config.has("target")) editor.putString("target",config.optString("target").trim());
                if (config.has("timeout")) editor.putInt("timeout",config.optInt("timeout"));
                editor.apply();
                if (CaptionSettings.prefs != null) CaptionTranslator.reload();
                state.set("applied");
            });
        } catch (Exception invalid) {
            state.set("rejected");
        }
    }

    static JSONObject parse(String text) throws Exception {
        JSONObject config = new JSONObject(text);
        java.util.Iterator<String> names = config.keys();
        while (names.hasNext()) {
            if (!java.util.Arrays.asList("base","model","key","protocol","headers","target","timeout").contains(names.next()))
                throw new IllegalArgumentException();
        }
        AiProtocol protocol = AiProtocol.from(config.has("protocol") ? config.getString("protocol") : "chat");
        if (config.has("headers")) AiProtocol.headers(config.getJSONObject("headers"),new okhttp3.Request.Builder());
        if (config.has("target") && (!(config.get("target") instanceof String) || config.getString("target").trim().isEmpty()))
            throw new IllegalArgumentException();
        if (config.has("timeout") && (!(config.get("timeout") instanceof Integer) || config.getInt("timeout")<5 || config.getInt("timeout")>180))
            throw new IllegalArgumentException();
        for (String field : new String[]{"base", "model", "key"}) {
            Object value = config.get(field);
            if (!(value instanceof String) || ((String) value).matches("(?s).*\\p{Cntrl}.*")) {
                throw new IllegalArgumentException();
            }
        }
        if (CaptionSettings.serviceBase(config.getString("base")) == null
                || (protocol == AiProtocol.GEMINI && !config.getString("model").matches("(models/)?[a-zA-Z0-9_.-]+"))
                || config.getString("model").trim().isEmpty()
                || !config.getString("key").matches("[!-~]*")) throw new IllegalArgumentException();
        return config;
    }

    private android.content.SharedPreferences settings() {
        return getContext().getSharedPreferences("custom_caption_api",android.content.Context.MODE_PRIVATE);
    }

    @Override public Bundle call(String method, String arg, Bundle extras) {
        requireShell();
        if (!"status".equals(method)) throw new UnsupportedOperationException();
        Bundle result = new Bundle();
        result.putString("state", state.get());
        android.content.SharedPreferences prefs = settings();
        result.putBoolean("configured", !prefs.getString("model","").isEmpty()
                && CaptionSettings.serviceBase(prefs.getString("base","")) != null);
        result.putString("protocol",prefs.getString("protocol","chat"));
        return result;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        throw new UnsupportedOperationException();
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String where, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String where, String[] args) { throw new UnsupportedOperationException(); }
}

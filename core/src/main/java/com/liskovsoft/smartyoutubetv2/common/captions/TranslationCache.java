package com.liskovsoft.smartyoutubetv2.common.captions;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;

final class TranslationCache {
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final long TTL = TimeUnit.DAYS.toMillis(7);
    private static final int MAX_BYTES = 512 * 1024;
    private final File directory;
    private int writes;

    TranslationCache(File root) {
        this(root,null);
    }

    TranslationCache(File root, File legacy) {
        directory = new File(root, "caption-responses-v2");
        if (legacy!=null && !directory.exists()) {
            new File(legacy,directory.getName()).renameTo(directory);
        }
        prune();
    }

    static String key(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                byte[] bytes = part.getBytes(UTF8);
                for (int shift = 24; shift >= 0; shift -= 8) digest.update((byte)(bytes.length >>> shift));
                digest.update(bytes);
            }
            StringBuilder result = new StringBuilder(64);
            for (byte item : digest.digest()) {
                result.append(Character.forDigit((item >>> 4) & 15, 16)).append(Character.forDigit(item & 15, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException error) {
            throw new AssertionError(error);
        }
    }

    static boolean fresh(long timestamp, long now) {
        return timestamp > now - TTL && timestamp <= now;
    }

    String read(String key) {
        File file = new File(directory, key);
        if (!file.isFile()) return null;
        if (fresh(file.lastModified(), System.currentTimeMillis())) {
            try (DataInputStream input = new DataInputStream(new FileInputStream(file))) {
                int size = input.readInt();
                if (size > 0 && size <= MAX_BYTES && file.length() == size + 70L) {
                    byte[] bytes = new byte[size];
                    input.readFully(bytes);
                    String value = new String(bytes, UTF8);
                    if (input.readUTF().equals(key(key,value))) return value;
                }
            } catch (IOException ignored) {}
        }
        file.delete();
        return null;
    }

    void put(String key, String value) {
        byte[] bytes = value.getBytes(UTF8);
        if (bytes.length == 0 || bytes.length > MAX_BYTES || (!directory.isDirectory() && !directory.mkdirs())) return;
        File pending = new File(directory, key + ".tmp");
        try {
            try (DataOutputStream output = new DataOutputStream(new FileOutputStream(pending))) {
                output.writeInt(bytes.length);
                output.write(bytes);
                output.writeUTF(key(key,value));
            }
            if (pending.renameTo(new File(directory, key)) && ++writes >= 32) prune();
        } catch (IOException ignored) {
        } finally {
            pending.delete();
        }
    }

    void remove(String key) {
        new File(directory, key).delete();
    }

    boolean clear(String prefix) {
        boolean cleared = true;
        File[] files = directory.listFiles();
        if (files != null) for (File file : files)
            if (file.getName().startsWith(prefix) && !file.delete()) cleared = false;
        return cleared;
    }

    private void prune() {
        writes = 0;
        File[] files = directory.listFiles();
        if (files == null) return;
        long now = System.currentTimeMillis();
        Arrays.sort(files, (left, right) -> Long.compare(right.lastModified(), left.lastModified()));
        long total = 0;
        for (File file : files) {
            if (file.getName().endsWith(".tmp") || !fresh(file.lastModified(), now)
                    || (total += Math.max(4096L, file.length())) > 32L * 1024 * 1024) file.delete();
        }
    }
}

package dev.minis.shortlite.data;

import android.content.Context;
import android.util.LruCache;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 两级缓存：进程内 LRU + 应用私有目录 JSON 文件。
 * 约定：所有方法都在后台线程调用；内存命中可在主线程读取。
 */
public final class CacheStore {

    public static final long TTL_CATEGORY = 24 * 60 * 60 * 1000L;
    public static final long TTL_LIST = 10 * 60 * 1000L;

    private static final int MEMORY_ENTRIES = 32;

    private final File dir;
    private final LruCache<String, Entry> memory = new LruCache<>(MEMORY_ENTRIES);

    private static final class Entry {
        final long savedAt;
        final JSONObject value;

        Entry(long savedAt, JSONObject value) {
            this.savedAt = savedAt;
            this.value = value;
        }
    }

    public CacheStore(Context context) {
        dir = new File(context.getApplicationContext().getCacheDir(), "shortlite_store");
        if (!dir.exists()) dir.mkdirs();
    }

    public synchronized JSONObject getFresh(String key, long ttlMs) {
        Entry entry = load(key);
        if (entry == null) return null;
        if (ttlMs > 0 && System.currentTimeMillis() - entry.savedAt > ttlMs) return null;
        return entry.value;
    }

    public synchronized JSONObject getStale(String key) {
        Entry entry = load(key);
        return entry == null ? null : entry.value;
    }

    public synchronized void put(String key, JSONObject value) {
        if (value == null) return;
        long now = System.currentTimeMillis();
        memory.put(key, new Entry(now, value));
        File file = fileOf(key);
        File temp = new File(file.getAbsolutePath() + ".tmp");
        try {
            JSONObject wrapper = new JSONObject();
            wrapper.put("savedAt", now);
            wrapper.put("value", value);
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(wrapper.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (!temp.renameTo(file)) {
                // 某些文件系统 rename 失败时退化为覆盖写。
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(wrapper.toString().getBytes(StandardCharsets.UTF_8));
                }
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        } catch (Exception ignored) {
            // 缓存失败不影响主流程。
        }
    }

    public long sizeBytes() {
        long total = 0;
        File[] files = dir.listFiles();
        if (files == null) return 0;
        for (File f : files) total += f.length();
        return total;
    }

    public synchronized void clear() {
        memory.evictAll();
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private Entry load(String key) {
        Entry cached = memory.get(key);
        if (cached != null) return cached;
        File file = fileOf(key);
        if (!file.exists()) return null;
        try (InputStream in = new FileInputStream(file); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                if (out.size() > 4 * 1024 * 1024) return null;
                out.write(buffer, 0, count);
            }
            JSONObject wrapper = new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
            Entry entry = new Entry(wrapper.optLong("savedAt", 0), wrapper.optJSONObject("value"));
            memory.put(key, entry);
            return entry;
        } catch (Exception ignored) {
            return null;
        }
    }

    private File fileOf(String key) {
        StringBuilder safe = new StringBuilder();
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            safe.append(Character.isLetterOrDigit(c) ? c : '_');
        }
        return new File(dir, safe + ".json");
    }
}

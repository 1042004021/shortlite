package dev.minis.shortlite.data;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.minis.shortlite.model.VideoItem;

/**
 * 信息流记忆：按「入口 + 分类」保存已加载列表、下一页页码和最后停留的视频，
 * 同时记录近期已看过的视频，用于跨会话去重，避免重复刷到同一条。
 */
public final class FeedMemory {

    /** 单个入口的恢复快照。 */
    public static final class State {
        public final List<VideoItem> items;
        public final int page;
        public final int positionId;
        public final long savedAt;

        State(List<VideoItem> items, int page, int positionId, long savedAt) {
            this.items = items;
            this.page = page;
            this.positionId = positionId;
            this.savedAt = savedAt;
        }
    }

    private static final int MAX_ITEMS = 150;
    private static final int MAX_FEEDS = 8;
    private static final int MAX_SEEN = 800;
    private static final long SEEN_TTL_MS = 7L * 24 * 60 * 60 * 1000;

    private final File stateFile;
    private final File seenFile;
    private final JSONObject feeds = new JSONObject();
    private final LinkedHashMap<Integer, Long> seen = new LinkedHashMap<>();
    private boolean loaded;

    public FeedMemory(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "shortlite");
        if (!dir.exists()) dir.mkdirs();
        stateFile = new File(dir, "feed_state.json");
        seenFile = new File(dir, "feed_seen.json");
    }

    public synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        loadFeeds();
        loadSeen();
    }

    public synchronized State load(String key) {
        if (key == null) return null;
        ensureLoaded();
        JSONObject entry = feeds.optJSONObject(key);
        if (entry == null) return null;
        JSONArray array = entry.optJSONArray("items");
        if (array == null) return null;
        List<VideoItem> items = new ArrayList<>();
        for (int i = 0; i < array.length() && items.size() < MAX_ITEMS; i++) {
            VideoItem item = VideoItem.fromStoreJson(array.optJSONObject(i));
            if (item != null && item.id > 0) items.add(item);
        }
        if (items.isEmpty()) return null;
        return new State(items,
                Math.max(2, entry.optInt("page", 2)),
                entry.optInt("posId", 0),
                entry.optLong("savedAt", 0));
    }

    /** 保存当前入口的列表与位置；围绕停留位置截取窗口，避免文件无限膨胀。 */
    public void save(String key, List<VideoItem> items, int page, int positionId) {
        if (key == null || items == null) return;
        synchronized (this) {
            ensureLoaded();
            try {
                int index = -1;
                for (int i = items.size() - 1; i >= 0; i--) {
                    if (items.get(i).id == positionId) {
                        index = i;
                        break;
                    }
                }
                if (index < 0) index = Math.max(0, items.size() - 1);
                int from = Math.max(0, index - 30);
                int to = Math.min(items.size(), from + MAX_ITEMS);
                JSONArray array = new JSONArray();
                for (int i = from; i < to; i++) {
                    array.put(items.get(i).toStoreJson());
                }
                JSONObject entry = new JSONObject();
                entry.put("items", array);
                entry.put("page", Math.max(2, page));
                entry.put("posId", positionId);
                entry.put("savedAt", System.currentTimeMillis());
                feeds.put(key, entry);
                pruneFeeds();
                write(stateFile, feeds.toString());
            } catch (Exception ignored) {
                // 记忆写盘失败只影响下次启动的续播，不阻断播放。
            }
        }
    }

    /** 是否在有效期内看过，用于过滤重复内容。 */
    public synchronized boolean isSeen(int videoId) {
        if (videoId <= 0) return false;
        ensureLoaded();
        pruneSeen();
        return seen.containsKey(videoId);
    }

    public void markSeen(int videoId) {
        if (videoId <= 0) return;
        synchronized (this) {
            ensureLoaded();
            pruneSeen();
            seen.remove(videoId);
            seen.put(videoId, System.currentTimeMillis());
            while (seen.size() > MAX_SEEN) {
                Iterator<Integer> iterator = seen.keySet().iterator();
                if (!iterator.hasNext()) break;
                iterator.next();
                iterator.remove();
            }
            JSONObject object = new JSONObject();
            try {
                for (Map.Entry<Integer, Long> entry : seen.entrySet()) {
                    object.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                write(seenFile, object.toString());
            } catch (Exception ignored) {
                // 去重集合写盘失败仅影响下次启动。
            }
        }
    }

    private void loadFeeds() {
        String text = read(stateFile);
        if (text.isEmpty()) return;
        try {
            JSONObject object = new JSONObject(text);
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = object.optJSONObject(key);
                if (entry != null) feeds.put(key, entry);
            }
        } catch (Exception ignored) {
            // 文件损坏时按空记忆处理。
        }
    }

    private void loadSeen() {
        String text = read(seenFile);
        if (text.isEmpty()) return;
        try {
            JSONObject object = new JSONObject(text);
            Iterator<String> keys = object.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                try {
                    seen.put(Integer.parseInt(key), object.optLong(key, 0));
                } catch (NumberFormatException ignored) {
                    // 跳过非法 key。
                }
            }
        } catch (Exception ignored) {
            // 文件损坏时按空集合处理。
        }
    }

    private void pruneFeeds() {
        while (feeds.length() > MAX_FEEDS) {
            String oldestKey = null;
            long oldest = Long.MAX_VALUE;
            Iterator<String> keys = feeds.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = feeds.optJSONObject(key);
                long savedAt = entry == null ? 0 : entry.optLong("savedAt", 0);
                if (savedAt < oldest) {
                    oldest = savedAt;
                    oldestKey = key;
                }
            }
            if (oldestKey == null) return;
            feeds.remove(oldestKey);
        }
    }

    private void pruneSeen() {
        long deadline = System.currentTimeMillis() - SEEN_TTL_MS;
        Iterator<Map.Entry<Integer, Long>> iterator = seen.entrySet().iterator();
        while (iterator.hasNext()) {
            if (iterator.next().getValue() < deadline) iterator.remove();
        }
    }

    private static String read(File file) {
        if (!file.exists()) return "";
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static void write(File file, String text) {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // 写盘失败不影响内存态。
        }
    }
}

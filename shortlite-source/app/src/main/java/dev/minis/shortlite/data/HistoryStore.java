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
import java.util.List;

import dev.minis.shortlite.model.VideoItem;

/** 观看历史：本地 JSON，最多 60 条，去重后置顶。 */
public final class HistoryStore {

    public interface Listener {
        void onChanged();
    }

    private static final int MAX_ITEMS = 60;

    private final File file;
    private final List<VideoItem> items = new ArrayList<>();
    private final List<Listener> listeners = new ArrayList<>();
    private boolean loaded;

    public HistoryStore(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "shortlite");
        if (!dir.exists()) dir.mkdirs();
        file = new File(dir, "history.json");
    }

    public synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        if (!file.exists()) return;
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            JSONArray array = new JSONArray(new String(out.toByteArray(), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length() && items.size() < MAX_ITEMS; i++) {
                VideoItem item = VideoItem.fromStoreJson(array.optJSONObject(i));
                if (item != null && item.id > 0) items.add(item);
            }
        } catch (Exception ignored) {
            // 历史损坏时直接重建，不影响播放。
        }
    }

    public synchronized List<VideoItem> list() {
        ensureLoaded();
        return new ArrayList<>(items);
    }

    public void record(VideoItem item) {
        if (item == null || item.id <= 0) return;
        synchronized (this) {
            ensureLoaded();
            items.removeIf(existing -> existing.id == item.id);
            items.add(0, item);
            while (items.size() > MAX_ITEMS) items.remove(items.size() - 1);
            save();
        }
        notifyChanged();
    }

    public void clear() {
        synchronized (this) {
            items.clear();
            save();
        }
        notifyChanged();
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void save() {
        JSONArray array = new JSONArray();
        for (VideoItem item : items) array.put(item.toStoreJson());
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(array.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // 写盘失败仅影响下次启动的历史。
        }
    }

    private void notifyChanged() {
        final java.util.List<Listener> snapshot = new ArrayList<>(listeners);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            for (Listener listener : snapshot) listener.onChanged();
        });
    }
}

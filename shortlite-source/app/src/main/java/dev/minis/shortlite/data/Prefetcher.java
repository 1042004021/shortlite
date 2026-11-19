package dev.minis.shortlite.data;

import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.minis.shortlite.Api;
import dev.minis.shortlite.model.VideoItem;

/**
 * 播放地址预取器：can/watch + 播放密钥一次解析，结果只放内存（含签名地址，禁止落盘）。
 * 单线程串行，避免游客会话被并发请求打乱。
 */
public final class Prefetcher {

    public static final long TTL_MS = 5 * 60 * 1000L;

    public interface Callback {
        void onResult(Result result);
    }

    public static final class Result {
        public final int videoId;
        public final boolean ok;
        public final String url;
        public final Map<String, String> headers;
        public final String message;
        final long at;

        Result(int videoId, boolean ok, String url, Map<String, String> headers, String message) {
            this.videoId = videoId;
            this.ok = ok;
            this.url = url;
            this.headers = headers == null ? Collections.<String, String>emptyMap() : headers;
            this.message = message == null ? "" : message;
            this.at = System.currentTimeMillis();
        }
    }

    private final Api api;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<Integer, Result> cache = new LruCache<>(24);
    private final Set<Integer> inflight = Collections.synchronizedSet(new HashSet<Integer>());
    private final Map<Integer, List<Callback>> waiting = new HashMap<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** 当前播放页专用通道：不排在邻居预取后面。 */
    private final ExecutorService urgent = Executors.newSingleThreadExecutor();

    public Prefetcher(Api api) {
        this.api = api;
    }

    public Result cached(int videoId) {
        Result result = cache.get(videoId);
        if (result == null) return null;
        if (!result.ok) return null;
        if (System.currentTimeMillis() - result.at > TTL_MS) {
            cache.remove(videoId);
            return null;
        }
        return result;
    }

    public void request(final int videoId, final Callback callback) {
        request(videoId, callback, false);
    }

    /** 当前激活页：优先解析，避免被邻居预取拖慢。 */
    public void requestNow(final int videoId, final Callback callback) {
        request(videoId, callback, true);
    }

    public void invalidate(int videoId) {
        cache.remove(videoId);
    }

    private void request(final int videoId, final Callback callback, boolean urgentLane) {
        Result hit = cached(videoId);
        if (hit != null) {
            AppLog.i("播放", "命中预取地址 id=" + videoId);
            if (callback != null) main.post(() -> callback.onResult(hit));
            return;
        }
        synchronized (waiting) {
            List<Callback> list = waiting.get(videoId);
            if (list == null) {
                list = new ArrayList<>();
                waiting.put(videoId, list);
            }
            if (callback != null) list.add(callback);
            if (!inflight.add(videoId)) return;
        }
        (urgentLane ? urgent : io).submit(() -> {
            Result result;
            long startedAt = System.currentTimeMillis();
            try {
                JSONObject play = api.play(videoId);
                if (!play.optBoolean("allowed")) {
                    result = new Result(videoId, false, null, null,
                            play.optString("message", "当前游客不能观看"));
                } else {
                    result = new Result(videoId, true, play.optString("url", ""),
                            api.mediaHeaders(), "");
                }
            } catch (Exception e) {
                String message = e.getMessage();
                if (message == null || message.isEmpty() || message.length() > 160
                        || message.contains("://")) {
                    message = "获取播放地址失败（" + e.getClass().getSimpleName() + "）";
                }
                result = new Result(videoId, false, null, null, message);
            }
            AppLog.i("播放", "解析播放地址 id=" + videoId + " 结果=" + (result.ok ? "成功" : result.message)
                    + " 耗时=" + (System.currentTimeMillis() - startedAt) + "ms"
                    + " 请求头=" + (result.headers == null ? "-" : result.headers.keySet()));
            if (result.ok && result.url != null && !result.url.isEmpty()) cache.put(videoId, result);
            final Result finalResult = result;
            List<Callback> callbacks;
            synchronized (waiting) {
                callbacks = waiting.remove(videoId);
                inflight.remove(videoId);
            }
            if (callbacks != null && !callbacks.isEmpty()) {
                main.post(() -> {
                    for (Callback cb : callbacks) cb.onResult(finalResult);
                });
            }
        });
    }

    /** 预取当前条之后的若干条，滑入时无需再等网络。 */
    public void prefetch(List<VideoItem> items, int fromIndex, int count) {
        if (items == null) return;
        for (int i = fromIndex + 1; i <= fromIndex + count && i < items.size(); i++) {
            VideoItem item = items.get(i);
            if (item != null && item.id > 0 && cached(item.id) == null) {
                request(item.id, null);
            }
        }
    }

    public void clear() {
        cache.evictAll();
    }
}

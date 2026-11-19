package dev.minis.shortlite.data;

import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.minis.shortlite.Api;
import dev.minis.shortlite.model.VideoItem;

/**
 * 下载任务管理：解析签名 m3u8 → HLS 下载 → 本地 .ts/.mp4 → 离线播放/导出。
 * 只在应用进程内串行执行，任务与进度持久化到应用私有目录。
 */
public final class DownloadStore {

    public static final String STATUS_QUEUED = "queued";
    public static final String STATUS_DOWNLOADING = "downloading";
    public static final String STATUS_DONE = "done";
    public static final String STATUS_FAILED = "failed";
    public static final String STATUS_CANCELED = "canceled";

    public interface Listener {
        void onChanged();
    }

    public interface ExportCallback {
        void onResult(boolean ok, String message);
    }

    public static final class Task {
        public final int videoId;
        public String title = "";
        public String author = "";
        public String cover = "";
        public long durationSec;
        public String status = STATUS_QUEUED;
        public int progress;
        public String path = "";
        public String error = "";
        public long bytes;
        public long createdAt;
        JSONObject rawVideo;
        String domain = "";
        String authDomain = "";

        Task(int videoId) {
            this.videoId = videoId;
            this.createdAt = System.currentTimeMillis();
        }

        public boolean running() {
            return STATUS_QUEUED.equals(status) || STATUS_DOWNLOADING.equals(status);
        }

        public VideoItem toVideoItem() {
            if (rawVideo == null) return null;
            return VideoItem.from(rawVideo, domain, authDomain);
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("videoId", videoId);
                o.put("title", title);
                o.put("author", author);
                o.put("cover", cover);
                o.put("durationSec", durationSec);
                o.put("status", status);
                o.put("progress", progress);
                o.put("path", path);
                o.put("error", error);
                o.put("bytes", bytes);
                o.put("createdAt", createdAt);
                o.put("domain", domain);
                o.put("authDomain", authDomain);
                if (rawVideo != null) o.put("raw", rawVideo);
            } catch (Exception ignored) {
            }
            return o;
        }

        static Task fromJson(JSONObject o) {
            Task task = new Task(o.optInt("videoId", 0));
            task.title = o.optString("title", "");
            task.author = o.optString("author", "");
            task.cover = o.optString("cover", "");
            task.durationSec = o.optLong("durationSec", 0);
            task.status = o.optString("status", STATUS_QUEUED);
            task.progress = o.optInt("progress", 0);
            task.path = o.optString("path", "");
            task.error = o.optString("error", "");
            task.bytes = o.optLong("bytes", 0);
            task.createdAt = o.optLong("createdAt", System.currentTimeMillis());
            task.domain = o.optString("domain", "");
            task.authDomain = o.optString("authDomain", "");
            task.rawVideo = o.optJSONObject("raw");
            // 进程被杀时残留的进行中任务统一转为失败，可手动重试。
            if (task.running()) {
                task.status = STATUS_FAILED;
                task.error = "上次下载未完成";
            }
            return task;
        }
    }

    private final Context context;
    private final Api api;
    private final File dir;
    private final File indexFile;
    private final List<Task> tasks = new ArrayList<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Set<Integer> cancelRequested = Collections.synchronizedSet(new HashSet<Integer>());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    public DownloadStore(Context context, Api api) {
        this.context = context.getApplicationContext();
        this.api = api;
        File base = new File(this.context.getFilesDir(), "shortlite");
        dir = new File(base, "downloads");
        if (!dir.exists()) dir.mkdirs();
        indexFile = new File(base, "downloads.json");
        load();
    }

    public List<Task> tasks() {
        synchronized (tasks) {
            return new ArrayList<>(tasks);
        }
    }

    public Task find(int videoId) {
        synchronized (tasks) {
            for (Task task : tasks) {
                if (task.videoId == videoId) return task;
            }
            return null;
        }
    }

    public void enqueue(final VideoItem item) {
        if (item == null || item.id <= 0) return;
        synchronized (tasks) {
            Task existing = find(item.id);
            if (existing != null) {
                if (existing.running() || STATUS_DONE.equals(existing.status)) return;
                existing.status = STATUS_QUEUED;
                existing.progress = 0;
                existing.error = "";
                existing.title = item.displayTitle();
                existing.author = item.displayAuthor();
                existing.cover = item.coverUrl();
                existing.durationSec = item.durationSec;
                existing.rawVideo = item.raw;
                existing.domain = item.domain;
                existing.authDomain = item.authDomain;
                save();
                notifyChanged();
                io.submit(() -> run(existing));
                return;
            }
            Task task = new Task(item.id);
            task.title = item.displayTitle();
            task.author = item.displayAuthor();
            task.cover = item.coverUrl();
            task.durationSec = item.durationSec;
            task.rawVideo = item.raw;
            task.domain = item.domain;
            task.authDomain = item.authDomain;
            tasks.add(0, task);
            save();
            notifyChanged();
            io.submit(() -> run(task));
        }
    }

    private void run(final Task task) {
        synchronized (tasks) {
            if (STATUS_CANCELED.equals(task.status) || cancelRequested.contains(task.videoId)) {
                cancelRequested.remove(task.videoId);
                task.status = STATUS_CANCELED;
                save();
                notifyChanged();
                return;
            }
            task.status = STATUS_DOWNLOADING;
            task.progress = 0;
            task.error = "";
            AppLog.i("下载", "开始下载 id=" + task.videoId + " 标题长度=" + task.title.length());
            notifyChanged();
        }
        try {
            JSONObjectHolder holder = resolvePlayUrl(task.videoId);
            if (holder == null) {
                fail(task, "下载前观看校验未通过");
                return;
            }
            AppLog.i("下载", "已获取播放地址 id=" + task.videoId + " 请求头=" + holder.headers.keySet());
            HlsDownloader.Result result = HlsDownloader.download(
                    holder.url, holder.headers, dir, String.valueOf(task.videoId),
                    (percent, downloaded, done, total) -> updateProgress(task, percent, downloaded),
                    () -> cancelRequested.contains(task.videoId));
            synchronized (tasks) {
                if (cancelRequested.contains(task.videoId)) {
                    //noinspection ResultOfMethodCallIgnored
                    result.file.delete();
                    task.status = STATUS_CANCELED;
                    task.progress = 0;
                } else {
                    task.status = STATUS_DONE;
                    task.progress = 100;
                    task.bytes = result.bytes;
                    task.path = result.file.getAbsolutePath();
                }
                cancelRequested.remove(task.videoId);
                save();
            }
            AppLog.i("下载", "下载完成 id=" + task.videoId + " 大小=" + task.bytes
                    + " 状态=" + task.status);
            notifyChanged();
        } catch (HlsDownloader.CanceledException e) {
            synchronized (tasks) {
                task.status = STATUS_CANCELED;
                task.progress = 0;
                cancelRequested.remove(task.videoId);
                save();
            }
            notifyChanged();
        } catch (Exception e) {
            String message = e.getMessage();
            AppLog.e("下载", "下载失败 id=" + task.videoId, e);
            if (message == null || message.isEmpty() || message.length() > 120) {
                message = "下载失败（" + e.getClass().getSimpleName() + "）";
            }
            fail(task, message);
        }
    }

    private static final class JSONObjectHolder {
        final String url;
        final Map<String, String> headers;

        JSONObjectHolder(String url, Map<String, String> headers) {
            this.url = url;
            this.headers = headers;
        }
    }

    private JSONObjectHolder resolvePlayUrl(int videoId) throws Exception {
        org.json.JSONObject play = api.play(videoId);
        if (!play.optBoolean("allowed")) return null;
        String url = play.optString("url", "");
        if (url.isEmpty()) throw new IOException("播放地址为空");
        return new JSONObjectHolder(url, api.mediaHeaders());
    }

    private void updateProgress(Task task, int percent, long downloaded) {
        boolean changed;
        synchronized (tasks) {
            changed = task.progress != percent;
            task.progress = percent;
            task.bytes = downloaded;
        }
        if (changed) notifyChanged();
    }

    private void fail(Task task, String message) {
        synchronized (tasks) {
            task.status = STATUS_FAILED;
            task.error = message == null ? "" : message;
            save();
        }
        notifyChanged();
    }

    public void cancel(int videoId) {
        cancelRequested.add(videoId);
        synchronized (tasks) {
            Task task = find(videoId);
            if (task != null && STATUS_QUEUED.equals(task.status)) {
                task.status = STATUS_CANCELED;
                task.error = "";
                save();
                cancelRequested.remove(videoId);
                notifyChanged();
            }
        }
    }

    /** 删除任务与本地文件；进行中的任务会先取消。 */
    public void remove(int videoId) {
        cancel(videoId);
        synchronized (tasks) {
            for (int i = tasks.size() - 1; i >= 0; i--) {
                Task task = tasks.get(i);
                if (task.videoId != videoId) continue;
                if (!task.path.isEmpty()) {
                    //noinspection ResultOfMethodCallIgnored
                    new File(task.path).delete();
                }
                tasks.remove(i);
            }
            save();
        }
        notifyChanged();
    }

    public void export(final Task task, final ExportCallback callback) {
        if (task == null || task.path.isEmpty()) {
            if (callback != null) callback.onResult(false, "文件不存在");
            return;
        }
        io.submit(() -> {
            boolean ok;
            String message;
            try {
                File source = new File(task.path);
                if (!source.exists()) throw new IOException("文件不存在");
                String extension = task.path.endsWith(".mp4") ? ".mp4" : ".ts";
                String name = safeName(task.title) + "_" + task.videoId + extension;
                String mime = ".mp4".equals(extension) ? "video/mp4" : "video/mp2t";
                if (Build.VERSION.SDK_INT >= 29) {
                    writeToMediaStore(source, name, mime);
                } else {
                    writeToPublicDir(source, name);
                }
                ok = true;
                message = "已导出到 Movies/ShortLite";
            } catch (Exception e) {
                ok = false;
                message = e.getMessage() == null ? "导出失败" : e.getMessage();
            }
            final boolean resultOk = ok;
            final String resultMessage = message;
            main.post(() -> {
                if (callback != null) callback.onResult(resultOk, resultMessage);
            });
        });
    }

    private void writeToMediaStore(File source, String name, String mime) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Video.Media.MIME_TYPE, mime);
        values.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/ShortLite");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);
        Uri uri = context.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("无法创建媒体记录");
        try {
            try (InputStream in = new FileInputStream(source);
                 OutputStream out = context.getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException("无法写入媒体库");
                copy(in, out);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Video.Media.IS_PENDING, 0);
            context.getContentResolver().update(uri, done, null, null);
        } catch (IOException e) {
            context.getContentResolver().delete(uri, null, null);
            throw e;
        }
    }

    @SuppressWarnings("deprecation")
    private void writeToPublicDir(File source, String name) throws IOException {
        File movies = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
        File targetDir = new File(movies, "ShortLite");
        if (!targetDir.exists() && !targetDir.mkdirs()) throw new IOException("无法创建导出目录");
        File target = new File(targetDir, name);
        try (InputStream in = new FileInputStream(source);
             OutputStream out = new FileOutputStream(target)) {
            copy(in, out);
        }
        MediaScannerConnection.scanFile(context, new String[]{target.getAbsolutePath()}, null, null);
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
    }

    private static String safeName(String title) {
        String value = title == null || title.trim().isEmpty() ? "video" : title.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length() && sb.length() < 48; i++) {
            char c = value.charAt(i);
            if (Character.isLetterOrDigit(c) || c == '-' || c == '_') sb.append(c);
            else if (c == ' ' || c == '.') sb.append('_');
        }
        return sb.length() == 0 ? "video" : sb.toString();
    }

    private void load() {
        if (!indexFile.exists()) return;
        try (InputStream in = new FileInputStream(indexFile);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
            JSONArray array = new JSONArray(new String(out.toByteArray(), StandardCharsets.UTF_8));
            synchronized (tasks) {
                for (int i = 0; i < array.length(); i++) {
                    JSONObject o = array.optJSONObject(i);
                    if (o == null) continue;
                    Task task = Task.fromJson(o);
                    if (task.videoId > 0) tasks.add(task);
                }
            }
        } catch (Exception ignored) {
            // 索引损坏时以空列表继续。
        }
    }

    private void save() {
        JSONArray array = new JSONArray();
        synchronized (tasks) {
            for (Task task : tasks) array.put(task.toJson());
        }
        File temp = new File(indexFile.getAbsolutePath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(array.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return;
        }
        if (!temp.renameTo(indexFile)) {
            try (FileOutputStream out = new FileOutputStream(indexFile)) {
                out.write(array.toString().getBytes(StandardCharsets.UTF_8));
            } catch (Exception ignored) {
            }
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
        }
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void notifyChanged() {
        main.post(() -> {
            for (Listener listener : new ArrayList<>(listeners)) listener.onChanged();
        });
    }
}

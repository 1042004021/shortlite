package dev.minis.shortlite.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

import dev.minis.shortlite.Api;
import dev.minis.shortlite.R;
import dev.minis.shortlite.model.VideoItem;

/**
 * 封面加载器：服务端封面是「前 100 字节用固定串 XOR」的私有格式，
 * 这里先原样下载，再按原 App 规则还原，落盘后交给 Glide 显示。
 * 还原规则来自原 App 分析：明文 PNG/GIF/JPEG 直通，其余用 "2020-zq3-888" 循环 XOR 前 100 字节。
 */
public final class CoverLoader {

    private static final byte[] XOR_KEY = "2020-zq3-888".getBytes(StandardCharsets.US_ASCII);
    private static final int XOR_PREFIX = 100;
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private final Context context;
    private final Api api;
    private final File dir;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final Set<Integer> inflight = Collections.synchronizedSet(new HashSet<Integer>());
    /** 同一会话只取一次图片请求头，封面线程池不重复联网。 */
    private volatile Map<String, String> cachedHeaders;

    public CoverLoader(Context context, Api api) {
        this.context = context.getApplicationContext();
        this.api = api;
        File base = new File(this.context.getCacheDir(), "covers");
        if (!base.exists()) base.mkdirs();
        dir = base;
    }

    /** 按视频对象加载封面：优先 authDomain + coverImg，失败再换其它组合。 */
    public void load(ImageView view, VideoItem item) {
        if (view == null) return;
        if (item == null || item.id <= 0) {
            view.setImageResource(R.drawable.bg_cover_placeholder);
            return;
        }
        load(view, item.id, candidates(item));
    }

    public void load(ImageView view, int videoId, List<String> urls) {
        if (view == null || videoId <= 0) return;
        final File file = fileFor(videoId);
        final String tag = "cover:" + videoId;
        view.setTag(tag);
        if (file.exists() && file.length() > 0) {
            show(view, file);
            return;
        }
        view.setImageResource(R.drawable.bg_cover_placeholder);
        if (urls == null || urls.isEmpty()) {
            AppLog.w("封面", "没有可用地址 id=" + videoId);
            return;
        }
        final List<String> snapshot = new ArrayList<>(urls);
        if (!inflight.add(videoId)) return;
        io.submit(() -> {
            boolean ok = false;
            String lastError = "未知";
            for (String url : snapshot) {
                try {
                    byte[] raw = download(url);
                    byte[] image = decode(raw);
                    String kind = kindOf(image);
                    if ("unknown".equals(kind)) {
                        lastError = "还原后不是可识别图片 头部=" + hexHead(image, 8);
                        continue;
                    }
                    write(file, image);
                    AppLog.i("封面", "加载成功 id=" + videoId + " 格式=" + kind
                            + " 大小=" + image.length);
                    ok = true;
                    break;
                } catch (Exception e) {
                    lastError = e.getClass().getSimpleName()
                            + (e.getMessage() == null ? "" : ":" + e.getMessage());
                }
            }
            inflight.remove(videoId);
            if (!ok) AppLog.w("封面", "加载失败 id=" + videoId + " 原因=" + lastError);
            final boolean success = ok;
            final String reason = lastError;
            main.post(() -> {
                if (success) {
                    if (tag.equals(view.getTag())) show(view, file);
                } else if (tag.equals(view.getTag())) {
                    view.setImageResource(R.drawable.bg_cover_placeholder);
                    AppLog.w("封面", "已回退占位图 id=" + videoId + " 原因=" + reason);
                }
            });
        });
    }

    private void show(ImageView view, File file) {
        Glide.with(view.getContext())
                .load(file)
                .placeholder(R.drawable.bg_cover_placeholder)
                .error(R.drawable.bg_cover_placeholder)
                .diskCacheStrategy(DiskCacheStrategy.NONE)
                .centerCrop()
                .into(view);
    }

    /** 清理封面文件缓存（我的 → 清理缓存时调用）。 */
    public void clear() {
        io.submit(() -> {
            File[] files = dir.listFiles();
            if (files == null) return;
            for (File f : files) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        });
    }

    private File fileFor(int videoId) {
        return new File(dir, videoId + ".img");
    }

    private static void write(File file, byte[] data) throws IOException {
        File temp = new File(file.getAbsolutePath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(data);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
        if (!temp.renameTo(file)) throw new IOException("封面缓存写入失败");
    }

    private byte[] download(String url) throws Exception {
        HttpsURLConnection connection = null;
        try {
            connection = (HttpsURLConnection) new URL(upgrade(url)).openConnection();
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(12000);
            connection.setReadTimeout(15000);
            connection.setUseCaches(false);
            connection.setRequestProperty("User-Agent", Api.USER_AGENT);
            Map<String, String> headers = imageHeaders();
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    connection.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }
            int code = connection.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);
            int declared = connection.getContentLength();
            if (declared > MAX_BYTES) throw new IOException("图片超过大小限制");
            try (InputStream in = connection.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (out.size() > MAX_BYTES - count) throw new IOException("图片超过大小限制");
                    out.write(buffer, 0, count);
                }
                return out.toByteArray();
            }
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private Map<String, String> imageHeaders() {
        Map<String, String> headers = cachedHeaders;
        if (headers != null) return headers;
        try {
            headers = api.imageHeaders();
            cachedHeaders = headers;
            AppLog.i("封面", "图片请求头已缓存");
            return headers;
        } catch (Exception e) {
            AppLog.w("封面", "图片请求头获取失败，仅用 UA：" + e.getMessage());
            return null;
        }
    }

    private static String upgrade(String url) {
        if (url == null) return "";
        String clean = url.trim();
        if (clean.startsWith("http://")) return "https://" + clean.substring(7);
        return clean;
    }

    /** 原 App 的解析顺序：authImgDomain + coverImg[0] 优先，其余作为回退。 */
    private static List<String> candidates(VideoItem item) {
        List<String> out = new ArrayList<>();
        addCandidate(out, item.authDomain, item.cover);
        addCandidate(out, item.authDomain, item.authCover);
        addCandidate(out, item.domain, item.cover);
        addCandidate(out, item.domain, item.authCover);
        return out;
    }

    private static void addCandidate(List<String> out, String base, String path) {
        if (base == null || path == null) return;
        String b = base.trim();
        String p = path.trim();
        if (b.isEmpty() || p.isEmpty()) return;
        if (p.startsWith("http://") || p.startsWith("https://")) {
            String url = upgrade(p);
            if (!out.contains(url)) out.add(url);
            return;
        }
        if (b.startsWith("http://")) b = "https://" + b.substring(7);
        if (!b.startsWith("https://")) return;
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        String url = b + "/" + (p.startsWith("/") ? p.substring(1) : p);
        if (!out.contains(url)) out.add(url);
    }

    /** 还原封面字节：明文 PNG/GIF/JPEG 原样返回，其余 XOR 前 100 字节。 */
    public static byte[] decode(byte[] data) {
        if (data == null || data.length == 0) return data;
        byte[] prefix = Arrays.copyOf(data, XOR_PREFIX);
        boolean png = prefix.length > 7
                && prefix[1] == 0x50 && prefix[2] == 0x4e && prefix[3] == 0x47
                && prefix[4] == 0x0d && prefix[5] == 0x0a && prefix[6] == 0x1a
                && prefix[7] == 0x0a;
        boolean gif = prefix[0] == 0x47 && prefix[1] == 0x49 && prefix[2] == 0x46;
        boolean jpeg = (prefix[0] & 0xff) == 0xff && (prefix[1] & 0xff) == 0xd8
                && (prefix[2] & 0xff) == 0xff;
        byte[] out = data.clone();
        if (png || gif || jpeg) return out;
        int n = Math.min(XOR_PREFIX, out.length);
        for (int i = 0; i < n; i++) {
            out[i] = (byte) (out[i] ^ XOR_KEY[i % XOR_KEY.length]);
        }
        return out;
    }

    private static String kindOf(byte[] data) {
        if (data == null || data.length < 4) return "unknown";
        if (data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data.length > 11 && data[8] == 'W' && data[9] == 'E' && data[10] == 'B'
                && data[11] == 'P') return "webp";
        if ((data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8) return "jpeg";
        if ((data[0] & 0xff) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') return "png";
        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F') return "gif";
        return "unknown";
    }

    private static String hexHead(byte[] data, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(count, data.length); i++) {
            sb.append(String.format("%02x", data[i]));
        }
        return sb.toString();
    }

    /** 供本地自检：还原后能否被系统解码。 */
    public static boolean decodable(byte[] data) {
        Bitmap bitmap = null;
        try {
            bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
            return bitmap != null;
        } catch (Exception e) {
            return false;
        } finally {
            if (bitmap != null) bitmap.recycle();
        }
    }

    public static byte[] keyBytes() {
        return XOR_KEY.clone();
    }
}

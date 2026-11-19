package dev.minis.shortlite.data;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 轻量 HLS 下载器：支持 master/media playlist、相对地址、AES-128 分片解密和 EXT-X-MAP。
 * 只处理 HTTPS，跟随最多 5 次重定向且不降级协议。不写入 token 或地址日志。
 */
public final class HlsDownloader {

    private static final int MAX_PLAYLIST_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SEGMENT_BYTES = 256 * 1024 * 1024;
    private static final int MAX_SEGMENTS = 4000;
    private static final int CONNECT_TIMEOUT = 15000;
    private static final int READ_TIMEOUT = 25000;

    public interface Progress {
        void onProgress(int percent, long downloadedBytes, int doneSegments, int totalSegments);
    }

    public interface Cancel {
        boolean isCanceled();
    }

    public static final class CanceledException extends IOException {
        CanceledException() {
            super("下载已取消");
        }
    }

    public static final class Result {
        public final File file;
        public final long bytes;
        public final int segments;
        public final boolean fragmentedMp4;

        Result(File file, long bytes, int segments, boolean fragmentedMp4) {
            this.file = file;
            this.bytes = bytes;
            this.segments = segments;
            this.fragmentedMp4 = fragmentedMp4;
        }
    }

    private static final class KeyInfo {
        final String method;
        final String uri;
        final byte[] iv;

        KeyInfo(String method, String uri, byte[] iv) {
            this.method = method;
            this.uri = uri;
            this.iv = iv;
        }
    }

    private HlsDownloader() {
    }

    public static Result download(String playlistUrl, Map<String, String> headers, File directory,
                                 String baseName, Progress progress, Cancel cancel) throws IOException {
        if (directory == null) throw new IOException("下载目录不可用");
        if (!directory.exists() && !directory.mkdirs()) throw new IOException("无法创建下载目录");
        String url = playlistUrl;
        String text = fetchText(url, headers);
        for (int depth = 0; depth < 3 && text.contains("#EXT-X-STREAM-INF"); depth++) {
            String variant = pickBestVariant(text, url);
            if (variant == null) throw new IOException("播放列表没有可用码率");
            url = variant;
            text = fetchText(url, headers);
        }
        if (!text.contains("#EXTINF") && !text.contains("#EXT-X-MAP")) {
            throw new IOException("不是可下载的 HLS 播放列表");
        }

        AppLog.i("下载", "解析播放列表 类型=" + (text.contains("#EXT-X-STREAM-INF") ? "master" : "media"));
        List<String> segments = new ArrayList<>();
        KeyInfo key = null;
        String mapUrl = null;
        long mediaSequence = 0;
        String[] lines = text.split("\\r?\\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                try {
                    mediaSequence = Long.parseLong(line.substring(line.indexOf(':') + 1).trim());
                } catch (NumberFormatException ignored) {
                    mediaSequence = 0;
                }
            } else if (line.startsWith("#EXT-X-KEY:")) {
                Map<String, String> attrs = parseAttributes(line.substring(line.indexOf(':') + 1));
                String method = attrs.get("METHOD");
                if (method == null) method = "NONE";
                if ("NONE".equalsIgnoreCase(method)) {
                    key = null;
                } else if ("AES-128".equalsIgnoreCase(method)) {
                    String uri = attrs.get("URI");
                    if (uri == null || uri.isEmpty()) throw new IOException("加密播放列表缺少密钥地址");
                    key = new KeyInfo(method, resolve(url, stripQuotes(uri)), parseIv(attrs.get("IV")));
                } else {
                    throw new IOException("暂不支持 " + method + " 加密方式");
                }
            } else if (line.startsWith("#EXT-X-MAP:")) {
                Map<String, String> attrs = parseAttributes(line.substring(line.indexOf(':') + 1));
                String uri = attrs.get("URI");
                if (uri != null && !uri.isEmpty()) mapUrl = resolve(url, stripQuotes(uri));
            } else if (!line.startsWith("#")) {
                segments.add(resolve(url, line));
                if (segments.size() > MAX_SEGMENTS) throw new IOException("播放列表分片过多");
            }
        }
        if (segments.isEmpty()) throw new IOException("播放列表没有分片");

        AppLog.i("下载", "分片数=" + segments.size() + " 加密=" + (key == null ? "无" : key.method)
                + " fMP4=" + (mapUrl != null));
        boolean fmp4 = mapUrl != null;
        String extension = fmp4 ? ".mp4" : ".ts";
        File target = new File(directory, baseName + extension);
        File part = new File(directory, baseName + extension + ".part");
        //noinspection ResultOfMethodCallIgnored
        part.delete();

        Map<String, byte[]> keyCache = new HashMap<>();
        long downloaded = 0;
        long lastReport = 0;
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(part), 64 * 1024)) {
            if (mapUrl != null) {
                byte[] init = fetchBytes(mapUrl, headers, MAX_SEGMENT_BYTES);
                out.write(init);
                downloaded += init.length;
            }
            for (int i = 0; i < segments.size(); i++) {
                if (cancel != null && cancel.isCanceled()) throw new CanceledException();
                byte[] data = fetchBytes(segments.get(i), headers, MAX_SEGMENT_BYTES);
                if (key != null) {
                    byte[] aesKey = keyCache.get(key.uri);
                    if (aesKey == null) {
                        aesKey = fetchBytes(key.uri, headers, 1024);
                        if (aesKey.length != 16) throw new IOException("AES 密钥长度无效");
                        keyCache.put(key.uri, aesKey);
                    }
                    byte[] iv = key.iv != null ? key.iv : sequenceIv(mediaSequence + i);
                    data = decryptAes128(data, aesKey, iv);
                }
                out.write(data);
                downloaded += data.length;
                int percent = (int) ((i + 1) * 100L / segments.size());
                long now = System.currentTimeMillis();
                if (progress != null && (now - lastReport > 300 || i == segments.size() - 1)) {
                    lastReport = now;
                    progress.onProgress(percent, downloaded, i + 1, segments.size());
                }
            }
            out.flush();
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            AppLog.e("下载", "写入分片失败", e);
            throw e;
        } catch (RuntimeException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new IOException("下载数据异常：" + e.getClass().getSimpleName(), e);
        }

        //noinspection ResultOfMethodCallIgnored
        target.delete();
        if (!part.renameTo(target)) {
            throw new IOException("无法写入下载文件");
        }
        return new Result(target, downloaded, segments.size(), fmp4);
    }

    private static String pickBestVariant(String text, String baseUrl) throws IOException {
        String[] lines = text.split("\\r?\\n");
        long bestBandwidth = -1;
        String best = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].trim();
            if (!line.startsWith("#EXT-X-STREAM-INF:")) continue;
            long bandwidth = -1;
            Map<String, String> attrs = parseAttributes(line.substring(line.indexOf(':') + 1));
            String value = attrs.get("BANDWIDTH");
            if (value != null) {
                try {
                    bandwidth = Long.parseLong(value.trim());
                } catch (NumberFormatException ignored) {
                    bandwidth = -1;
                }
            }
            for (int j = i + 1; j < lines.length; j++) {
                String candidate = lines[j].trim();
                if (candidate.isEmpty() || candidate.startsWith("#")) continue;
                if (bandwidth > bestBandwidth) {
                    bestBandwidth = bandwidth;
                    best = resolve(baseUrl, candidate);
                }
                break;
            }
        }
        return best;
    }

    private static Map<String, String> parseAttributes(String line) {
        Map<String, String> result = new HashMap<>();
        StringBuilder token = new StringBuilder();
        boolean inQuotes = false;
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') inQuotes = !inQuotes;
            if (c == ',' && !inQuotes) {
                tokens.add(token.toString());
                token.setLength(0);
            } else {
                token.append(c);
            }
        }
        if (token.length() > 0) tokens.add(token.toString());
        for (String item : tokens) {
            int eq = item.indexOf('=');
            if (eq <= 0) continue;
            result.put(item.substring(0, eq).trim(), stripQuotes(item.substring(eq + 1).trim()));
        }
        return result;
    }

    private static String stripQuotes(String value) {
        if (value == null) return null;
        String v = value.trim();
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            v = v.substring(1, v.length() - 1);
        }
        return v;
    }

    private static byte[] parseIv(String value) throws IOException {
        if (value == null || value.isEmpty()) return null;
        String hex = value.trim();
        if (hex.startsWith("0x") || hex.startsWith("0X")) hex = hex.substring(2);
        if (hex.length() != 32) throw new IOException("AES IV 格式无效");
        byte[] iv = new byte[16];
        for (int i = 0; i < 16; i++) {
            try {
                iv[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
            } catch (NumberFormatException e) {
                throw new IOException("AES IV 格式无效");
            }
        }
        return iv;
    }

    private static byte[] sequenceIv(long sequence) {
        byte[] iv = new byte[16];
        for (int i = 15; i >= 0 && sequence > 0; i--) {
            iv[i] = (byte) (sequence & 0xFF);
            sequence >>= 8;
        }
        return iv;
    }

    private static byte[] decryptAes128(byte[] data, byte[] key, byte[] iv) throws IOException {
        try {
            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(iv));
            return cipher.doFinal(data);
        } catch (Exception e) {
            throw new IOException("分片解密失败", e);
        }
    }

    private static String resolve(String base, String reference) throws IOException {
        try {
            URL url = new URL(new URL(base), reference);
            if (!"https".equalsIgnoreCase(url.getProtocol())) throw new IOException("仅支持 HTTPS 媒体地址");
            return url.toString();
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("播放地址格式无效");
        }
    }

    private static String fetchText(String url, Map<String, String> headers) throws IOException {
        return new String(fetchBytes(url, headers, MAX_PLAYLIST_BYTES), StandardCharsets.UTF_8);
    }

    private static byte[] fetchBytes(String url, Map<String, String> headers, int maxBytes) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return fetchOnce(url, headers, maxBytes);
            } catch (CanceledException e) {
                throw e;
            } catch (IOException e) {
                last = e;
                if (e instanceof java.io.FileNotFoundException) throw e;
            }
        }
        throw last == null ? new IOException("媒体请求失败") : last;
    }

    private static byte[] fetchOnce(String url, Map<String, String> headers, int maxBytes) throws IOException {
        String current = url;
        for (int redirect = 0; redirect < 5; redirect++) {
            HttpURLConnection connection = null;
            try {
                URL parsed = new URL(current);
                if (!"https".equalsIgnoreCase(parsed.getProtocol())) throw new IOException("仅支持 HTTPS 媒体地址");
                connection = (HttpURLConnection) parsed.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(CONNECT_TIMEOUT);
                connection.setReadTimeout(READ_TIMEOUT);
                connection.setUseCaches(false);
                connection.setRequestProperty("Accept", "*/*");
                if (headers != null) {
                    for (Map.Entry<String, String> entry : headers.entrySet()) {
                        String key = entry.getKey();
                        String value = entry.getValue();
                        if (key == null || value == null) continue;
                        if ("Host".equalsIgnoreCase(key) || "Content-Length".equalsIgnoreCase(key)) continue;
                        if (!safeHeader(key) || !safeHeader(value)) continue;
                        connection.setRequestProperty(key, value);
                    }
                }
                int status = connection.getResponseCode();
                if (status >= 300 && status < 400) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("媒体重定向缺少地址");
                    current = resolve(current, location);
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new IOException("媒体请求失败（HTTP " + status + "）");
                }
                int declared = connection.getContentLength();
                if (declared > maxBytes) throw new IOException("媒体文件超过大小限制");
                try (InputStream in = connection.getInputStream();
                     ByteArrayOutputStream out = new ByteArrayOutputStream(
                             declared > 0 ? Math.min(declared, 64 * 1024) : 8192)) {
                    byte[] buffer = new byte[16 * 1024];
                    int count;
                    while ((count = in.read(buffer)) != -1) {
                        if (out.size() > maxBytes - count) throw new IOException("媒体文件超过大小限制");
                        out.write(buffer, 0, count);
                    }
                    return out.toByteArray();
                }
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        throw new IOException("媒体重定向次数过多");
    }

    private static boolean safeHeader(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 32 || c == 127) return false;
        }
        return true;
    }

    public static String humanSize(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }
}

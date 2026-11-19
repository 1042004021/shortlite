package dev.minis.shortlite.data;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 应用内运行日志：记录网络、播放、下载的关键步骤，方便真机排障。
 * 写入前统一脱敏：完整地址只保留主机名，token/sign/authKey 等参数一律打码。
 */
public final class AppLog {

    private static final int MAX_MEMORY = 500;
    private static final long MAX_FILE_BYTES = 512 * 1024L;
    private static final int MAX_MESSAGE = 800;

    private static final Pattern URL = Pattern.compile(
            "([a-zA-Z][a-zA-Z0-9+.-]*://)([^/\\s?#]+)[^\\s]*");
    private static final Pattern SECRET = Pattern.compile(
            "(?i)(token|sign|signature|authkey|auth_key|auth|key|nonce|ts|cookie)=(?!\\*\\*\\*)[^&\\s,;\"'}]+");
    private static final Pattern BEARER = Pattern.compile("(?i)(bearer\\s+)[A-Za-z0-9._-]{12,}");

    private static AppLog instance;

    private final File file;
    private final File rotated;
    private final ArrayDeque<String> lines = new ArrayDeque<>();
    private final SimpleDateFormat timeFormat =
            new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    private AppLog(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "shortlite");
        if (!dir.exists()) dir.mkdirs();
        file = new File(dir, "app.log");
        rotated = new File(dir, "app.log.1");
        loadTail();
    }

    public static synchronized AppLog init(Context context) {
        if (instance == null) instance = new AppLog(context);
        return instance;
    }

    public static AppLog get() {
        return instance;
    }

    public static void i(String tag, String message) {
        write("I", tag, message, null);
    }

    public static void w(String tag, String message) {
        write("W", tag, message, null);
    }

    public static void e(String tag, String message, Throwable error) {
        write("E", tag, message, error);
    }

    private static void write(String level, String tag, String message, Throwable error) {
        String safeTag = tag == null ? "App" : tag;
        String safeMessage = sanitize(message == null ? "" : message);
        if (safeMessage.length() > MAX_MESSAGE) {
            safeMessage = safeMessage.substring(0, MAX_MESSAGE) + "…";
        }
        AppLog log = instance;
        if (log == null) return;
        String line = log.timeFormat.format(new Date()) + " " + level + "/" + safeTag
                + ": " + safeMessage;
        if (error != null) line += "\n" + stack(error);
        log.append(line);
        // 同步输出到 logcat，接电脑时也能抓。
        if ("E".equals(level)) Log.e("ShortLite", safeTag + ": " + safeMessage);
        else if ("W".equals(level)) Log.w("ShortLite", safeTag + ": " + safeMessage);
        else Log.i("ShortLite", safeTag + ": " + safeMessage);
    }

    private synchronized void append(String line) {
        lines.addLast(line);
        while (lines.size() > MAX_MEMORY) lines.removeFirst();
        try {
            if (file.length() > MAX_FILE_BYTES) {
                if (rotated.exists() && !rotated.delete()) {
                    // 删不掉就继续写当前文件，避免丢日志。
                } else if (!file.renameTo(rotated)) {
                    // 重命名失败时截断，保证文件不会无限增长。
                    try (FileOutputStream out = new FileOutputStream(file)) {
                        out.write(new byte[0]);
                    }
                }
            }
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
            // 日志写盘失败不能影响主流程。
        }
    }

    public synchronized List<String> tail() {
        return new ArrayList<>(lines);
    }

    public synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        for (String line : lines) sb.append(line).append('\n');
        return sb.toString();
    }

    public synchronized void clear() {
        lines.clear();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(new byte[0]);
        } catch (Exception ignored) {
            // 清空失败时至少内存列表已清空。
        }
    }

    /** 启动时只加载文件尾部，避免超大日志拖慢启动。 */
    private synchronized void loadTail() {
        if (!file.exists()) return;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            ArrayDeque<String> loaded = new ArrayDeque<>();
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("  at ") && !loaded.isEmpty()) {
                    loaded.addLast(loaded.removeLast() + "\n" + line);
                    continue;
                }
                loaded.addLast(line);
                while (loaded.size() > MAX_MEMORY) loaded.removeFirst();
            }
            lines.addAll(loaded);
        } catch (Exception ignored) {
            // 日志文件损坏时从空开始。
        }
    }

    private static String stack(Throwable error) {
        StringBuilder sb = new StringBuilder();
        Throwable current = error;
        int depth = 0;
        while (current != null && depth < 3) {
            sb.append(depth == 0 ? "" : " 由 ").append(current.getClass().getSimpleName());
            String message = current.getMessage();
            if (message != null && !message.isEmpty()) {
                sb.append(": ").append(sanitize(message));
            }
            StackTraceElement[] frames = current.getStackTrace();
            for (int i = 0; i < frames.length && i < 6; i++) {
                sb.append("\n  at ").append(frames[i].toString());
            }
            current = current.getCause();
            depth++;
        }
        return sb.toString();
    }

    /** 完整地址只保留 scheme+host；敏感查询参数与 Bearer 值打码。 */
    public static String sanitize(String text) {
        if (text == null || text.isEmpty()) return "";
        String result = URL.matcher(text).replaceAll("$1$2/…");
        result = SECRET.matcher(result).replaceAll("$1=***");
        result = BEARER.matcher(result).replaceAll("$1***");
        return result;
    }
}

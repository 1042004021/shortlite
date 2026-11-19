package dev.minis.shortlite;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.HttpsURLConnection;

import dev.minis.shortlite.data.AppLog;

/**
 * Synchronous port of short-video-lite/client.py; call network methods off the UI thread.
 * Uses only server-issued guest credentials and requires literal canWatch=true.
 * The hosting manifest MUST retain android:allowBackup="false" (already set in this app)
 * and android:usesCleartextTraffic="false". Never log tokens, returned URLs or headers.
 * Media players must use HTTPS and must not forward credential headers across origins.
 */
public final class Api {
    public static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 16; Mobile; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36;SuiRui/tt/ver=1.4.9";
    private static final String PREFS = "shortlite_guest_private";
    private static final int MAX_BODY = 8 * 1024 * 1024;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
    private static final String[] ROOTS = {"t5jrp0ov.work", "t9ds6oaj.work", "lv6gj9b1.work", "qg74b2wp.work"};
    private static final String[] CONFIG_URLS = {"https://d15beepu2m390g.cloudfront.net/crks.json", "https://d14h9uiumg9hy6.cloudfront.net/crks.json"};
    private static final String[] FALLBACKS = {"https://kas.izubgjvmvb.shop", "https://kps.xqxstvkzsj.shop", "https://kts.fmlcokrzci.shop"};

    /** Set through login(base); direct changes are rejected until a new login. */
    public String base = "", token = "";
    private final SharedPreferences prefs;
    private final String deviceId;
    private String boundBase = "", boundToken = "";
    private String playKey = "", mediaReferer = "", imageReferer = "";
    private long playExpire = 0, clockOffsetMs = 0;
    /** 签名密钥与来源配置各自单飞，避免并发重复请求；网络 I/O 不持有 Api 监视器。 */
    private final Object keyLock = new Object();
    private final Object refererLock = new Object();
    private boolean keyRefreshing, refererRefreshing;

    /** 一次请求的会话快照：拿到后在锁外做网络 I/O。 */
    private static final class Session {
        final String base, token;
        final Map<String, String> headers;

        Session(String base, String token, Map<String, String> headers) {
            this.base = base;
            this.token = token;
            this.headers = headers;
        }
    }

    static final class PlayKey {
        final String value;
        final long offsetMs;

        PlayKey(String value, long offsetMs) {
            this.value = value;
            this.offsetMs = offsetMs;
        }
    }

    public static final class ApiException extends IOException {
        public ApiException(String message) { super(message); }
    }

    /** Does not perform network I/O. No Activity reference is retained. */
    public Api(Context context) {
        if (context == null) throw new IllegalArgumentException("Context 不能为空");
        Context app = context.getApplicationContext();
        prefs = (app == null ? context : app).getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String id = prefs.getString("device_id", "");
        if (id == null || !id.matches("[a-f0-9]{32}")) id = UUID.randomUUID().toString().replace("-", "");
        deviceId = id;
        try {
            String saved = prefs.getString("base", "");
            if (saved != null && !saved.isEmpty()) {
                base = checkedBase(saved);
                String savedToken = prefs.getString("token", "");
                if (savedToken != null && safeHeader(savedToken)) token = savedToken;
            }
        } catch (ApiException ignored) {
            base = "";
            token = "";
        }
        boundBase = base;
        boundToken = token;
        if (!prefs.edit().putString("device_id", deviceId).commit())
            throw new IllegalStateException("无法保存私有游客设备标识");
    }

    public synchronized JSONObject login(String requestedBase) throws ApiException {
        AppLog.i("接口", "开始建立游客会话");
        String next = requestedBase == null || requestedBase.trim().isEmpty()
                ? boundBase : checkedBase(requestedBase);
        if (next.isEmpty()) next = discover();
        else if (next.equals(boundBase) && !boundToken.isEmpty()) {
            base = boundBase;
            token = boundToken;
            requireSession();
            return connectionResult(base);
        }
        // Never carry a token or referer to a different origin/line.
        base = next;
        token = "";
        boundBase = next;
        boundToken = "";
        resetPlayback();
        save();
        long seconds = System.currentTimeMillis() / 1000L;
        String seed = String.format(Locale.US, "%08x", seconds).substring(0, 8)
                + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        int index = (int) (seconds % 8L);
        byte[] key = new StringBuilder(seed.substring(index, index + 16)).reverse().toString().getBytes(StandardCharsets.UTF_8);
        try {
            JSONObject plain = new JSONObject().put("deviceId", deviceId).put("code", "")
                    .put("ttb", String.valueOf(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length()))));
            String enc = Base64.encodeToString(crypt(Cipher.ENCRYPT_MODE, "AES/ECB/PKCS5Padding", key, plain.toString().getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
            JSONObject response = object(http(base + "/api/user/traveler/" + seed + "/login", headers(false), new JSONObject().put("encStr", enc), 12000));
            if (response.optInt("code", -1) != 200 || !(response.opt("data") instanceof String))
                throw new ApiException("游客会话建立失败（业务码 " + response.optInt("code", -1) + "）");
            JSONObject user = new JSONObject(new String(crypt(Cipher.DECRYPT_MODE, "AES/ECB/PKCS5Padding", key,
                    decode64(response.getString("data"))), StandardCharsets.UTF_8));
            Object issued = user.opt("token");
            if (!(issued instanceof String) || ((String) issued).isEmpty() || !safeHeader((String) issued))
                throw new ApiException("游客响应缺少有效 token");
            token = (String) issued;
            boundToken = token;
            save();
            AppLog.i("接口", "游客会话建立成功");
            return new JSONObject().put("connected", true).put("base", base);
        } catch (JSONException e) {
            AppLog.e("接口", "游客登录响应格式无效", e);
            throw new ApiException("游客登录响应格式无效");
        } catch (GeneralSecurityException e) {
            AppLog.e("接口", "游客握手加解密失败", e);
            throw new ApiException("游客握手加解密失败");
        }
    }

    public JSONObject categories() throws ApiException {
        return request("/api/video/shortClassifyList", null);
    }

    public JSONObject videos(int page, int loadType, String classifyId) throws ApiException {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("pageSize", "15");
        params.put("page", String.valueOf(Math.max(1, page)));
        params.put("loadType", String.valueOf(loadType));
        if (classifyId != null && !classifyId.trim().isEmpty()) {
            try {
                params.put("classifyId", String.valueOf(Integer.parseInt(classifyId.trim())));
            } catch (NumberFormatException e) { throw new ApiException("分类 ID 必须为整数"); }
            params.put("loadType", "5");
        }
        return request("/api/video/list", params);
    }

    public JSONObject play(int id) throws ApiException {
        Session session = session();
        AppLog.i("播放", "请求观看权限 id=" + id);
        Map<String, String> params = new LinkedHashMap<>();
        params.put("videoId", String.valueOf(id));
        JSONObject response = request(session, "/api/video/can/watch", params);
        JSONObject data = response.optJSONObject("data");
        try {
            if (response.optInt("code", -1) != 200 || data == null || !Boolean.TRUE.equals(data.opt("canWatch"))) {
                return new JSONObject().put("allowed", false).put("url", JSONObject.NULL)
                        .put("reasonType", data == null || data.opt("reasonType") == null ? JSONObject.NULL : data.opt("reasonType"))
                        .put("message", "服务器未允许当前游客观看此视频");
            }
            PlayKey key = ensurePlayKey();
            String url = signPlayUrl(session.base, session.token, key.value, data,
                    System.currentTimeMillis() + key.offsetMs, UUID.randomUUID().toString());
            AppLog.i("播放", "观看权限通过 id=" + id + " 地址已签名");
            return new JSONObject().put("allowed", true).put("url", url);
        } catch (JSONException e) { throw new ApiException("播放响应格式无效"); }
    }

    /** Sensitive headers: use only for the authorized HTTPS media request. */
    public Map<String, String> mediaHeaders() throws ApiException {
        ensureReferers();
        String referer;
        synchronized (this) { referer = mediaReferer; }
        return baseHeaders(referer);
    }

    /**
     * 图片请求头：原 App 的图片 Referer 来自同一接口的 data.imageReferer，
     * 与视频 referer 不一定相同，缺失时回退到视频 referer。
     */
    public Map<String, String> imageHeaders() throws ApiException {
        ensureReferers();
        String referer;
        synchronized (this) { referer = imageReferer.isEmpty() ? mediaReferer : imageReferer; }
        return baseHeaders(referer);
    }

    private Map<String, String> baseHeaders(String referer) {
        Map<String, String> result = new LinkedHashMap<>();
        result.put("User-Agent", USER_AGENT);
        result.put("app-version", "1.4.9");
        result.put("hr", "ver=2.0.0");
        result.put("dt-device-type", "Android");
        if (referer != null && !referer.isEmpty()) result.put("Referer", referer);
        return result;
    }

    /** 一次性读取媒体与图片两套 Referer：缓存命中直接返回，并发时共用一次网络请求。 */
    private void ensureReferers() throws ApiException {
        synchronized (refererLock) {
            long deadline = System.currentTimeMillis() + 20000;
            while (true) {
                synchronized (this) {
                    if (!mediaReferer.isEmpty() && !imageReferer.isEmpty()) return;
                }
                long now = System.currentTimeMillis();
                if (!refererRefreshing) {
                    refererRefreshing = true;
                    break;
                }
                long wait = deadline - now;
                if (wait <= 0) throw new ApiException("来源配置准备超时，请重试");
                try {
                    refererLock.wait(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ApiException("来源配置准备被中断");
                }
            }
        }
        try {
            Session session = session();
            // 此接口同样可能返回 encData，必须经过统一响应解密后再读取 data。
            JSONObject response = request(session, "/api/m3u8/player/referer", null);
            JSONObject data = response.optJSONObject("data");
            if (response.optInt("code", -1) != 200 || data == null) {
                throw new ApiException("来源配置响应无效（业务码 "
                        + response.optInt("code", -1) + "）");
            }
            if (response.optInt("code", -1) == 200 && data != null) {
                Object media = data.opt("referer");
                Object image = data.opt("imageReferer");
                synchronized (this) {
                    if (media instanceof String && !((String) media).isEmpty()) {
                        if (!safeHeader((String) media)) throw new ApiException("媒体 Referer 包含非法字符");
                        mediaReferer = (String) media;
                    }
                    if (image instanceof String && !((String) image).isEmpty()) {
                        if (!safeHeader((String) image)) throw new ApiException("图片 Referer 包含非法字符");
                        imageReferer = (String) image;
                    }
                }
                AppLog.i("播放", "来源配置已解密（网络） 媒体Referer="
                        + (!mediaReferer.isEmpty() ? "有" : "无")
                        + " 图片Referer=" + (!imageReferer.isEmpty() ? "有" : "无"));
            }
        } finally {
            synchronized (refererLock) {
                refererRefreshing = false;
                refererLock.notifyAll();
            }
        }
    }

    private void resetPlayback() {
        synchronized (keyLock) {
            playKey = "";
            playExpire = 0;
            clockOffsetMs = 0;
        }
        synchronized (this) {
            mediaReferer = "";
            imageReferer = "";
        }
    }

    private void save() throws ApiException {
        if (!prefs.edit().putString("device_id", deviceId).putString("base", boundBase)
                .putString("token", boundToken).commit()) {
            token = "";
            boundToken = "";
            resetPlayback();
            throw new ApiException("无法保存私有游客会话");
        }
    }

    private void requireSession() throws ApiException {
        if (!boundBase.equals(base) || !boundToken.equals(token))
            throw new ApiException("线路或凭据被直接修改，请通过 login(base) 建立游客会话");
        if (base.isEmpty()) throw new ApiException("尚未设置 API 线路，请先登录");
        checkedBase(base);
        if (token.isEmpty()) throw new ApiException("尚未建立游客会话，请先登录");
    }

    private Session session() throws ApiException {
        synchronized (this) {
            requireSession();
            return new Session(base, token, headers(true));
        }
    }

    private JSONObject request(String path, Map<String, String> params) throws ApiException {
        return request(session(), path, params);
    }

    private JSONObject request(Session session, String path, Map<String, String> params)
            throws ApiException {
        String url = session.base + path;
        if (params != null && !params.isEmpty()) url += "?" + query(params);
        long startedAt = System.currentTimeMillis();
        JSONObject response;
        try {
            response = object(http(url, session.headers, null, 12000));
        } catch (ApiException e) {
            AppLog.e("接口", "请求失败 " + path + " 参数=" + (params == null ? "无" : params.keySet()),
                    e);
            throw e;
        }
        AppLog.i("接口", "请求 " + path + " 参数=" + (params == null ? "无" : params.keySet())
                + " 业务码=" + response.optInt("code", -1)
                + " 耗时=" + (System.currentTimeMillis() - startedAt) + "ms");
        Object encrypted = response.opt("encData");
        if (encrypted instanceof String && !((String) encrypted).isEmpty()) {
            if (session.token.length() < 18) throw new ApiException("游客会话无效，不能解析加密响应");
            byte[] key = session.token.substring(2, 18).getBytes(StandardCharsets.UTF_8);
            if (key.length != 16) throw new ApiException("游客会话无效，不能解析加密响应");
            try {
                String text = new String(crypt(Cipher.DECRYPT_MODE, "AES/CBC/PKCS5Padding", key,
                        decode64((String) encrypted)), StandardCharsets.UTF_8);
                response.put("data", parseJson(text));
                response.remove("encData");
            } catch (GeneralSecurityException e) {
                throw new ApiException("游客响应解密失败，请重新登录");
            } catch (JSONException e) { throw new ApiException("加密响应中的 JSON 无效"); }
        }
        return response;
    }

    /** 签名密钥单飞刷新：同一时刻只有一个网络请求，其余调用等待结果。 */
    private PlayKey ensurePlayKey() throws ApiException {
        synchronized (keyLock) {
            long deadline = System.currentTimeMillis() + 20000;
            while (true) {
                long now = System.currentTimeMillis();
                if (!playKey.isEmpty() && now < playExpire) {
                    return new PlayKey(playKey, clockOffsetMs);
                }
                if (!keyRefreshing) {
                    keyRefreshing = true;
                    break;
                }
                long wait = deadline - now;
                if (wait <= 0) throw new ApiException("播放签名密钥准备超时，请重试");
                try {
                    keyLock.wait(wait);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new ApiException("播放签名密钥准备被中断");
                }
            }
        }
        try {
            Session session = session();
            JSONObject response = request(session, "/api/v2/m3u8/play/signKey", null);
            JSONObject data = response.optJSONObject("data");
            Object value = data == null ? null : data.opt("signKey");
            if (response.optInt("code", -1) != 200 || !(value instanceof String) || ((String) value).isEmpty())
                throw new ApiException("未获取到当前游客会话的播放签名密钥");
            String nextKey = (String) value;
            response = request(session, "/api/v2/m3u8/play/time", null);
            data = response.optJSONObject("data");
            long offset = 0;
            if (data != null) {
                long milliseconds = data.optLong("unixMilliseconds", 0);
                if (milliseconds == 0) milliseconds = data.optLong("timestamp", 0) * 1000L;
                if (milliseconds > 0) offset = milliseconds - System.currentTimeMillis();
            }
            synchronized (keyLock) {
                playKey = nextKey;
                playExpire = System.currentTimeMillis() + 86400000L;
                clockOffsetMs = offset;
                return new PlayKey(playKey, clockOffsetMs);
            }
        } finally {
            synchronized (keyLock) {
                keyRefreshing = false;
                keyLock.notifyAll();
            }
        }
    }

    /** Same signing input/order as Python, with Java URLEncoder-compatible escaping. */
    public static String signPlayUrl(String base, String token, String key, JSONObject canWatchData,
                                     long nowMs, String nonce) throws ApiException {
        if (canWatchData == null || !Boolean.TRUE.equals(canWatchData.opt("canWatch")))
            throw new ApiException("服务器未允许观看");
        Object rawPath = canWatchData.opt("videoUrl");
        String path = rawPath instanceof String ? (String) rawPath : "";
        if (path.isEmpty() || token == null || token.isEmpty() || key == null || key.isEmpty())
            throw new ApiException("播放参数不完整");
        String ts = String.valueOf(nowMs / 1000L);
        if (nonce == null || nonce.isEmpty()) nonce = UUID.randomUUID().toString();
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = hex(mac.doFinal((path + token + ts + nonce).getBytes(StandardCharsets.UTF_8)));
            Map<String, String> params = new LinkedHashMap<>();
            params.put("path", path);
            params.put("token", token);
            params.put("ts", ts);
            params.put("nonce", nonce);
            params.put("sign", signature);
            Object authKey = canWatchData.opt("authKey");
            if (authKey != null && authKey != JSONObject.NULL && !String.valueOf(authKey).isEmpty())
                params.put("authKey", String.valueOf(authKey));
            return checkedBase(base) + "/api/v2/m3u8/play?" + query(params);
        } catch (GeneralSecurityException e) { throw new ApiException("播放签名计算失败"); }
    }

    private Map<String, String> headers(boolean authenticated) throws ApiException {
        String t = String.valueOf(System.currentTimeMillis());
        Map<String, String> result = new LinkedHashMap<>();
        result.put("Accept", "application/json");
        result.put("Content-Type", "application/json");
        result.put("device", "Android");
        result.put("systemName", "Android");
        result.put("sdk_version", "1.0.4");
        result.put("appVersion", "1.4.9");
        result.put("deviceId", deviceId);
        result.put("t", t);
        try { result.put("s", hex(MessageDigest.getInstance("MD5").digest(t.substring(3, 8).getBytes(StandardCharsets.UTF_8)))); }
        catch (GeneralSecurityException e) { throw new ApiException("设备请求签名计算失败"); }
        result.put("User-Agent", USER_AGENT);
        if (authenticated && !token.isEmpty()) result.put("aut", token);
        return result;
    }

    private static String discover() throws ApiException {
        AppLog.i("接口", "开始自动发现线路");
        Map<String, String> publicHeaders = new LinkedHashMap<>();
        publicHeaders.put("User-Agent", USER_AGENT);
        for (String root : ROOTS) {
            int length = 1 + RANDOM.nextInt(7);
            StringBuilder sub = new StringBuilder();
            for (int i = 0; i < length; i++) sub.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            String candidate = "https://" + sub + "." + root;
            try {
                if (object(http(candidate + "/api/sys/live", publicHeaders, null, 6000)).optInt("code", -1) == 200)
                    return candidate;
            } catch (ApiException ignored) { /* No sensitive request/response logging. */ }
        }
        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        for (String config : CONFIG_URLS) {
            try {
                Object data = http(config, publicHeaders, null, 12000);
                if (data instanceof JSONArray) {
                    JSONArray values = (JSONArray) data;
                    for (int i = 0; i < values.length(); i++) {
                        Object value = values.opt(i);
                        if (value instanceof String) candidates.add((String) value);
                    }
                }
            } catch (ApiException ignored) { }
        }
        for (String fallback : FALLBACKS) candidates.add(fallback);
        for (String value : candidates) {
            try {
                String candidate = checkedBase(value);
                // Fallback protocol only requires successful HTTP and JSON, not business code.
                http(candidate + "/api/sys/live", publicHeaders, null, 6000);
                return candidate;
            } catch (ApiException ignored) { }
        }
        AppLog.w("接口", "自动发现线路失败");
        throw new ApiException("未发现可用线路；请手动填写原应用当前使用的 HTTPS API 线路");
    }

    /** HTTPS only, no userinfo/query/fragment; preserves an optional base path. */
    public static String checkedBase(String value) throws ApiException {
        if (value == null) throw new ApiException("请输入完整的 HTTPS API 线路地址");
        String clean = value.trim();
        checkedHttpsUrl(clean);
        try {
            URI uri = new URI(clean);
            if (uri.getRawQuery() != null || uri.getRawFragment() != null)
                throw new ApiException("API 线路不能包含查询参数或片段");
            while (clean.endsWith("/")) clean = clean.substring(0, clean.length() - 1);
            return clean;
        } catch (java.net.URISyntaxException e) { throw new ApiException("API 线路地址格式无效"); }
    }

    public static URL checkedHttpsUrl(String value) throws ApiException {
        try {
            if (value == null || !safeHeader(value) || value.indexOf('\\') >= 0)
                throw new ApiException("URL 必须是有效的 HTTPS 地址");
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getHost().isEmpty() || uri.getRawUserInfo() != null
                    || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535)
                throw new ApiException("仅支持不含账户信息或片段的 HTTPS 地址");
            return uri.toURL();
        } catch (java.net.URISyntaxException | java.net.MalformedURLException e) {
            throw new ApiException("URL 地址格式无效");
        }
    }

    private static boolean safeHeader(String value) {
        if (value == null) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 32 || c == 127) return false;
        }
        return true;
    }

    private static Object http(String url, Map<String, String> headers, JSONObject body, int timeout) throws ApiException {
        HttpURLConnection connection = null;
        try {
            URL checked = checkedHttpsUrl(url);
            connection = (HttpURLConnection) checked.openConnection();
            if (!(connection instanceof HttpsURLConnection)) throw new ApiException("拒绝非 TLS API 请求");
            // Refuse ALL redirects, including same-origin: never replay guest headers or POST bodies.
            // Use platform TLS trust and hostname verification; do not install permissive verifiers.
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(timeout);
            connection.setReadTimeout(timeout);
            connection.setUseCaches(false);
            connection.setRequestMethod(body == null ? "GET" : "POST");
            if (headers != null) for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (!safeHeader(entry.getKey()) || !safeHeader(entry.getValue())) throw new ApiException("请求头包含非法字符");
                connection.setRequestProperty(entry.getKey(), entry.getValue());
            }
            if (body != null) {
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(payload.length);
                try (OutputStream out = connection.getOutputStream()) { out.write(payload); }
            }
            int status = connection.getResponseCode();
            if (status >= 300 && status < 400) throw new ApiException("API 线路发生重定向，已阻止发送游客凭据；请手动更新 HTTPS 线路");
            if (status < 200 || status >= 300)
                throw new ApiException("HTTP " + status + errorDetail(connection));
            int declared = connection.getContentLength();
            if (declared > MAX_BODY) throw new ApiException("服务响应超过 8 MiB 限制");
            try (InputStream in = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (out.size() > MAX_BODY - count) throw new ApiException("服务响应超过 8 MiB 限制");
                    out.write(buffer, 0, count);
                }
                return parseJson(new String(out.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (ApiException e) { throw e; }
        catch (IOException e) { throw new ApiException("网络连接失败：" + e.getClass().getSimpleName()); }
        catch (SecurityException e) { throw new ApiException("缺少网络权限或系统拒绝连接"); }
        finally { if (connection != null) connection.disconnect(); }
    }

    /** 非成功状态时读取有限长度的错误正文，脱敏后附在异常里便于定位。 */
    private static String errorDetail(HttpURLConnection connection) {
        InputStream error = null;
        try {
            error = connection.getErrorStream();
            if (error == null) return "";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            int count;
            int total = 0;
            while (total < 512 && (count = error.read(buffer)) != -1) {
                out.write(buffer, 0, count);
                total += count;
            }
            String text = new String(out.toByteArray(), StandardCharsets.UTF_8)
                    .replaceAll("\\s+", " ").trim();
            if (text.isEmpty()) return "";
            text = AppLog.sanitize(text);
            if (text.length() > 140) text = text.substring(0, 140) + "…";
            return "：" + text;
        } catch (Exception e) {
            return "";
        } finally {
            if (error != null) {
                try { error.close(); } catch (IOException ignored) { }
            }
        }
    }

    private JSONObject connectionResult(String line) throws ApiException {
        try { return new JSONObject().put("connected", true).put("base", line); }
        catch (JSONException e) { throw new ApiException("连接结果格式错误"); }
    }

    private static JSONObject object(Object value) throws ApiException {
        if (!(value instanceof JSONObject)) throw new ApiException("API 响应不是 JSON 对象");
        return (JSONObject) value;
    }

    private static Object parseJson(String text) throws ApiException {
        try {
            JSONTokener tokener = new JSONTokener(text);
            Object result = tokener.nextValue();
            if (tokener.nextClean() != 0) throw new JSONException("trailing content");
            return result;
        } catch (JSONException e) { throw new ApiException("服务返回非 JSON 内容，可能是线路失效或验证页"); }
    }

    private static byte[] decode64(String value) throws ApiException {
        try { return Base64.decode(value, Base64.DEFAULT); }
        catch (IllegalArgumentException e) { throw new ApiException("服务返回无效 Base64 加密数据"); }
    }

    private static byte[] crypt(int mode, String transformation, byte[] key, byte[] input) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(transformation);
        SecretKeySpec secret = new SecretKeySpec(key, "AES");
        if (transformation.contains("/CBC/")) cipher.init(mode, secret, new IvParameterSpec(key));
        else cipher.init(mode, secret);
        return cipher.doFinal(input);
    }

    private static String hex(byte[] bytes) {
        char[] digits = "0123456789abcdef".toCharArray();
        char[] result = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            result[i * 2] = digits[(bytes[i] & 255) >>> 4];
            result[i * 2 + 1] = digits[bytes[i] & 15];
        }
        return new String(result);
    }

    private static String query(Map<String, String> params) throws ApiException {
        StringBuilder result = new StringBuilder();
        try {
            for (Map.Entry<String, String> entry : params.entrySet()) {
                if (result.length() > 0) result.append('&');
                result.append(URLEncoder.encode(entry.getKey(), "UTF-8")).append('=')
                        .append(URLEncoder.encode(entry.getValue(), "UTF-8"));
            }
        } catch (java.io.UnsupportedEncodingException impossible) { throw new ApiException("系统不支持 UTF-8"); }
        return result.toString();
    }
}

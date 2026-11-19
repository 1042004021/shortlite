package dev.minis.shortlite.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 列表接口返回的视频条目。字段按 2026-11-19 只读探测确认：
 * videoId/title/coverImg/domain/nickName/playTime/fakeWatchNum/fakeLikes/commentNum/tagTitles。
 * 缺失字段一律走安全兜底，不臆造数据。
 */
public final class VideoItem {

    public final int id;
    public final String title;
    public final String author;
    public final String cover;
    public final String authCover;
    public final String domain;
    public final String authDomain;
    public final long durationSec;
    public final long playCount;
    public final long likeCount;
    public final long favoriteCount;
    public final long shareCount;
    public final long commentCount;
    public final int videoType;
    public final List<String> tags;
    public final boolean shortDrama;
    public final JSONObject raw;

    private VideoItem(int id, String title, String author, String cover, String authCover,
                      String domain, String authDomain, long durationSec, long playCount,
                      long likeCount, long favoriteCount, long shareCount, long commentCount,
                      int videoType, List<String> tags, boolean shortDrama, JSONObject raw) {
        this.id = id;
        this.title = title;
        this.author = author;
        this.cover = cover;
        this.authCover = authCover;
        this.domain = domain;
        this.authDomain = authDomain;
        this.durationSec = durationSec;
        this.playCount = playCount;
        this.likeCount = likeCount;
        this.favoriteCount = favoriteCount;
        this.shareCount = shareCount;
        this.commentCount = commentCount;
        this.videoType = videoType;
        this.tags = tags;
        this.shortDrama = shortDrama;
        this.raw = raw;
    }

    public static VideoItem from(JSONObject v, String domain, String authDomain) {
        if (v == null) {
            return new VideoItem(0, "", "", "", "", "", "", 0, 0, 0, 0, 0, 0, 0,
                    Collections.<String>emptyList(), false, new JSONObject());
        }
        int id = v.optInt("videoId", v.optInt("id", 0));
        String title = v.optString("title", "").trim();
        if (title.isEmpty()) title = v.optString("videoTitle", "").trim();
        String author = v.optString("nickName", "").trim();
        List<String> tags = new ArrayList<>();
        JSONArray tagArray = v.optJSONArray("tagTitles");
        if (tagArray != null) {
            for (int i = 0; i < tagArray.length() && tags.size() < 6; i++) {
                String t = tagArray.optString(i, "").trim();
                if (!t.isEmpty() && !tags.contains(t)) tags.add(t);
            }
        }
        return new VideoItem(
                id,
                title,
                author,
                firstOf(v.optJSONArray("coverImg")),
                firstOf(v.optJSONArray("authCoverImg")),
                domain == null ? "" : domain,
                authDomain == null ? "" : authDomain,
                v.optLong("playTime", 0),
                v.optLong("fakeWatchNum", v.optLong("watchNum", 0)),
                v.optLong("fakeLikes", v.optLong("likeNum", 0)),
                v.optLong("fakeFavorites", v.optLong("favoriteNum", 0)),
                v.optLong("fakeShareNum", v.optLong("shareNum", 0)),
                v.optLong("commentNum", 0),
                v.optInt("videoType", 0),
                tags,
                v.optBoolean("shortDrama", false),
                v);
    }

    private static String firstOf(JSONArray array) {
        if (array == null || array.length() == 0) return "";
        String first = array.optString(0, "").trim();
        return first.startsWith("http") ? first : first;
    }

    /** 封面地址：相对路径拼域名，http 强制升级 https，失败返回空由 UI 占位。 */
    public String coverUrl() {
        String url = resolve(domain, cover);
        if (url.isEmpty()) url = resolve(authDomain.isEmpty() ? domain : authDomain, authCover);
        return url;
    }

    public String authCoverUrl() {
        return resolve(authDomain.isEmpty() ? domain : authDomain, authCover);
    }

    private static String resolve(String base, String path) {
        if (path == null) return "";
        String p = path.trim();
        if (p.isEmpty()) return "";
        if (p.startsWith("http://")) p = "https://" + p.substring(7);
        if (p.startsWith("https://")) return p;
        if (base == null) return "";
        String b = base.trim();
        if (b.isEmpty()) return "";
        if (b.startsWith("http://")) b = "https://" + b.substring(7);
        if (!b.startsWith("https://")) return "";
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        if (p.startsWith("/")) p = p.substring(1);
        return b + "/" + p;
    }

    public String displayTitle() {
        return title.isEmpty() ? "视频 " + id : title;
    }

    public String displayAuthor() {
        return author.isEmpty() ? "未知作者" : author;
    }

    public String tagsText() {
        if (tags.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String t : tags) {
            if (sb.length() > 0) sb.append(" · ");
            sb.append('#').append(t);
        }
        return sb.toString();
    }

    /** 历史与下载使用的精简序列化，保留原始条目以便恢复。 */
    public JSONObject toStoreJson() {
        JSONObject wrapper = new JSONObject();
        try {
            wrapper.put("v", raw);
            wrapper.put("d", domain);
            wrapper.put("ad", authDomain);
        } catch (Exception ignored) {
            // JSONObject.put 仅在 key 为空时抛错，这里 key 固定。
        }
        return wrapper;
    }

    public static VideoItem fromStoreJson(JSONObject wrapper) {
        if (wrapper == null) return null;
        JSONObject v = wrapper.optJSONObject("v");
        if (v == null) return null;
        return from(v, wrapper.optString("d", ""), wrapper.optString("ad", ""));
    }

    /** 列表响应：兼容 data.data 数组与 data 直接数组。 */
    public static final class Page {
        public final List<VideoItem> items;
        public final String domain;
        public final String authDomain;

        Page(List<VideoItem> items, String domain, String authDomain) {
            this.items = items;
            this.domain = domain;
            this.authDomain = authDomain;
        }
    }

    public static Page parsePage(JSONObject response) {
        List<VideoItem> items = new ArrayList<>();
        String domain = "";
        String authDomain = "";
        Object data = response == null ? null : response.opt("data");
        JSONArray array = null;
        if (data instanceof JSONObject) {
            JSONObject object = (JSONObject) data;
            domain = object.optString("domain", "");
            authDomain = object.optString("authDomain", object.optString("authImgDomain", ""));
            array = object.optJSONArray("data");
        } else if (data instanceof JSONArray) {
            array = (JSONArray) data;
        }
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject v = array.optJSONObject(i);
                if (v == null) continue;
                if (v.optBoolean("ad") || v.optBoolean("isAd")) continue;
                VideoItem item = from(v, domain, authDomain);
                if (item.id > 0) items.add(item);
            }
        }
        return new Page(items, domain, authDomain);
    }
}

package dev.minis.shortlite.model;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 短视频分类。 */
public final class Category {
    public final String id;
    public final String title;
    public final int videoNum;

    public Category(String id, String title, int videoNum) {
        this.id = id;
        this.title = title;
        this.videoNum = videoNum;
    }

    public static List<Category> parse(JSONObject response) {
        List<Category> result = new ArrayList<>();
        if (response == null) return result;
        Object data = response.opt("data");
        JSONArray array = null;
        if (data instanceof JSONObject) array = ((JSONObject) data).optJSONArray("data");
        else if (data instanceof JSONArray) array = (JSONArray) data;
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            JSONObject c = array.optJSONObject(i);
            if (c == null) continue;
            String id = c.optString("classifyId", "").trim();
            String title = c.optString("classifyTitle", "").trim();
            if (id.isEmpty() || title.isEmpty()) continue;
            result.add(new Category(id, title, c.optInt("videoNum", 0)));
        }
        return result;
    }
}

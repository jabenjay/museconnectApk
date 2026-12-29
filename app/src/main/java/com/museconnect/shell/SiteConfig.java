package com.museconnect.shell;

import android.text.TextUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class SiteConfig {

    public static class Bookmark {
        public String title;
        public String url;

        public Bookmark(String title, String url) {
            this.title = title;
            this.url = url;
        }

        public JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("title", title != null ? title : "");
                obj.put("url", url != null ? url : "");
            } catch (Exception ignored) {
            }
            return obj;
        }

        public static Bookmark fromJson(JSONObject obj) {
            if (obj == null) return null;
            String t = obj.optString("title", "");
            String u = obj.optString("url", "");
            if (TextUtils.isEmpty(u)) return null;
            return new Bookmark(TextUtils.isEmpty(t) ? u : t, u);
        }
    }

    public String id = UUID.randomUUID().toString();
    public String name = "MuseConnect";
    public String url = "";
    public String lanUrl = "";
    public boolean useLan = false;
    public String token = "";
    public String lastUrl = "";
    public int zoomPercent = 100;
    public boolean desktopUa = false;
    public boolean ignoreSsl = false;
    public String customCss = "";
    public boolean forceSelectText = false;
    public boolean compactChatHeader = true;
    public String bgColor = "";
    public List<Bookmark> bookmarks = new ArrayList<>();

    public String getActiveBaseUrl() {
        if (useLan && !TextUtils.isEmpty(lanUrl)) {
            return lanUrl;
        }
        return !TextUtils.isEmpty(url) ? url : lanUrl;
    }

    public boolean hasDualUrls() {
        return !TextUtils.isEmpty(url) && !TextUtils.isEmpty(lanUrl);
    }

    public String getDisplayName() {
        if (!TextUtils.isEmpty(name)) {
            return name;
        }
        return !TextUtils.isEmpty(url) ? url : "未命名站点";
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("name", name);
            obj.put("url", url);
            obj.put("lanUrl", lanUrl);
            obj.put("useLan", useLan);
            obj.put("token", token);
            obj.put("lastUrl", lastUrl);
            obj.put("zoomPercent", zoomPercent);
            obj.put("desktopUa", desktopUa);
            obj.put("ignoreSsl", ignoreSsl);
            obj.put("customCss", customCss);
            obj.put("forceSelectText", forceSelectText);
            obj.put("compactChatHeader", compactChatHeader);
            obj.put("bgColor", bgColor);
            JSONArray bmArr = new JSONArray();
            if (bookmarks != null) {
                for (Bookmark b : bookmarks) {
                    if (b != null) bmArr.put(b.toJson());
                }
            }
            obj.put("bookmarks", bmArr);
        } catch (Exception ignored) {
        }
        return obj;
    }

    public static SiteConfig fromJson(JSONObject obj) {
        if (obj == null) return null;
        SiteConfig s = new SiteConfig();
        s.id = obj.optString("id", UUID.randomUUID().toString());
        s.name = obj.optString("name", "MuseConnect");
        s.url = obj.optString("url", "");
        s.lanUrl = obj.optString("lanUrl", "");
        s.useLan = obj.optBoolean("useLan", false);
        s.token = obj.optString("token", "");
        s.lastUrl = obj.optString("lastUrl", "");
        s.zoomPercent = obj.optInt("zoomPercent", 100);
        if (s.zoomPercent < 50 || s.zoomPercent > 200) s.zoomPercent = 100;
        s.desktopUa = obj.optBoolean("desktopUa", false);
        s.ignoreSsl = obj.optBoolean("ignoreSsl", false);
        s.customCss = obj.optString("customCss", "");
        s.forceSelectText = obj.optBoolean("forceSelectText", false);
        s.compactChatHeader = obj.optBoolean("compactChatHeader", true);
        s.bgColor = obj.optString("bgColor", "");
        JSONArray bmArr = obj.optJSONArray("bookmarks");
        if (bmArr != null) {
            for (int i = 0; i < bmArr.length(); i++) {
                Bookmark b = Bookmark.fromJson(bmArr.optJSONObject(i));
                if (b != null) s.bookmarks.add(b);
            }
        }
        return s;
    }
}

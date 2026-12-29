package com.museconnect.shell;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.text.TextUtils;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

public class SiteStore {

    public static final int THEME_SYSTEM = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;

    private static final String PREFS_NAME = "museconnect_prefs";
    private static final String KEY_SITES = "sites_json";
    private static final String KEY_ACTIVE_SITE_ID = "active_site_id";
    private static final String KEY_IMMERSIVE = "immersive_mode_v2";
    private static final String KEY_THEME_MODE = "theme_mode";
    private static final String KEY_WEB_THEME_COLOR = "web_theme_color";
    private static final String KEY_AUTO_HIDE_BAR = "auto_hide_top_bar";
    private static final String KEY_KEEP_SCREEN_ON = "keep_screen_on";
    private static final String KEY_APP_LOCK = "app_lock_enabled";
    private static final String KEY_KEEP_ALIVE = "keep_alive_enabled";
    private static final String KEY_MAX_CACHE_MB = "max_image_cache_mb";
    public static final int DEFAULT_MAX_CACHE_MB = 64;
    public static final int MIN_MAX_CACHE_MB = 32;
    public static final int MAX_MAX_CACHE_MB = 2048;

    // 旧版字段（用于自动平滑迁移）
    private static final String LEGACY_SERVER_URL = "server_url";
    private static final String LEGACY_ADMIN_TOKEN = "admin_token";
    private static final String LEGACY_IGNORE_SSL = "ignore_ssl";
    private static final String LEGACY_LAST_URL = "last_url";

    private final SharedPreferences prefs;

    public SiteStore(Context context) {
        this.prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        migrateIfNeeded();
    }

    private void migrateIfNeeded() {
        if (prefs.contains(KEY_SITES)) {
            return;
        }
        String legacyUrl = prefs.getString(LEGACY_SERVER_URL, "").trim();
        if (TextUtils.isEmpty(legacyUrl)) {
            return;
        }
        SiteConfig site = new SiteConfig();
        Uri uri = Uri.parse(legacyUrl);
        site.name = !TextUtils.isEmpty(uri.getHost()) ? uri.getHost() : "MuseConnect";
        site.url = legacyUrl;
        site.token = prefs.getString(LEGACY_ADMIN_TOKEN, "").trim();
        site.ignoreSsl = prefs.getBoolean(LEGACY_IGNORE_SSL, false);
        site.lastUrl = prefs.getString(LEGACY_LAST_URL, "").trim();
        List<SiteConfig> list = new ArrayList<>();
        list.add(site);
        saveSites(list);
        setActiveSiteId(site.id);
    }

    public List<SiteConfig> loadSites() {
        List<SiteConfig> list = new ArrayList<>();
        String raw = prefs.getString(KEY_SITES, "");
        if (TextUtils.isEmpty(raw)) {
            return list;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                SiteConfig s = SiteConfig.fromJson(arr.optJSONObject(i));
                if (s != null) list.add(s);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public void saveSites(List<SiteConfig> sites) {
        JSONArray arr = new JSONArray();
        for (SiteConfig s : sites) {
            if (s != null) arr.put(s.toJson());
        }
        prefs.edit().putString(KEY_SITES, arr.toString()).apply();
    }

    public void upsertSite(SiteConfig site) {
        List<SiteConfig> list = loadSites();
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(site.id)) {
                list.set(i, site);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            list.add(site);
        }
        saveSites(list);
    }

    public void deleteSite(String siteId) {
        List<SiteConfig> list = loadSites();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id.equals(siteId)) {
                list.remove(i);
            }
        }
        saveSites(list);
        if (siteId.equals(getActiveSiteId())) {
            setActiveSiteId(list.isEmpty() ? "" : list.get(0).id);
        }
    }

    public SiteConfig getActiveSite() {
        List<SiteConfig> list = loadSites();
        if (list.isEmpty()) {
            return null;
        }
        String activeId = getActiveSiteId();
        for (SiteConfig s : list) {
            if (s.id.equals(activeId)) {
                return s;
            }
        }
        setActiveSiteId(list.get(0).id);
        return list.get(0);
    }

    public String getActiveSiteId() {
        return prefs.getString(KEY_ACTIVE_SITE_ID, "");
    }

    public void setActiveSiteId(String id) {
        prefs.edit().putString(KEY_ACTIVE_SITE_ID, id != null ? id : "").apply();
    }

    // 默认 false：不隐藏通知栏/状态栏
    public boolean isImmersive() {
        return prefs.getBoolean(KEY_IMMERSIVE, false);
    }

    public void setImmersive(boolean value) {
        prefs.edit().putBoolean(KEY_IMMERSIVE, value).apply();
    }

    public int getThemeMode() {
        return prefs.getInt(KEY_THEME_MODE, THEME_SYSTEM);
    }

    public void setThemeMode(int mode) {
        prefs.edit().putInt(KEY_THEME_MODE, mode).apply();
    }

    public String getWebThemeColor() {
        return prefs.getString(KEY_WEB_THEME_COLOR, "青苔翠");
    }

    public void setWebThemeColor(String name) {
        prefs.edit().putString(KEY_WEB_THEME_COLOR, name != null ? name : "青苔翠").apply();
    }

    public String getThemeLabel() {
        switch (getThemeMode()) {
            case THEME_LIGHT:
                return "浅色（白）";
            case THEME_DARK:
                return "深色（黑）";
            default:
                return "跟随系统";
        }
    }

    public boolean isAutoHideTopBar() {
        return prefs.getBoolean(KEY_AUTO_HIDE_BAR, false);
    }

    public void setAutoHideTopBar(boolean value) {
        prefs.edit().putBoolean(KEY_AUTO_HIDE_BAR, value).apply();
    }

    public boolean isKeepScreenOn() {
        return prefs.getBoolean(KEY_KEEP_SCREEN_ON, false);
    }

    public void setKeepScreenOn(boolean value) {
        prefs.edit().putBoolean(KEY_KEEP_SCREEN_ON, value).apply();
    }

    public boolean isAppLockEnabled() {
        return prefs.getBoolean(KEY_APP_LOCK, false);
    }

    public void setAppLockEnabled(boolean value) {
        prefs.edit().putBoolean(KEY_APP_LOCK, value).apply();
    }

    // 默认开启后台保活前台服务，减少切出 App 后断开重连
    public boolean isKeepAliveEnabled() {
        return prefs.getBoolean(KEY_KEEP_ALIVE, true);
    }

    public void setKeepAliveEnabled(boolean value) {
        prefs.edit().putBoolean(KEY_KEEP_ALIVE, value).apply();
    }

    // 图片磁盘缓存上限（MB），默认 64MB，达到上限后按最早访问时间滚动淘汰
    public int getMaxCacheMb() {
        int val = prefs.getInt(KEY_MAX_CACHE_MB, DEFAULT_MAX_CACHE_MB);
        return Math.max(MIN_MAX_CACHE_MB, Math.min(MAX_MAX_CACHE_MB, val));
    }

    public void setMaxCacheMb(int mb) {
        int clamped = Math.max(MIN_MAX_CACHE_MB, Math.min(MAX_MAX_CACHE_MB, mb));
        prefs.edit().putInt(KEY_MAX_CACHE_MB, clamped).apply();
    }
}

package com.museconnect.shell;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class UpdateChecker {

    private static final String DEFAULT_REPO = "jabenjay/museconnectApk";
    private static final String PREFS_NAME = "museconnect_prefs";
    private static final String KEY_IGNORED_VERSION = "ignored_update_version";

    public static void check(Activity activity, boolean manual) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final String currentVersion = getCurrentVersionName(activity);

        new Thread(() -> {
            try {
                JSONObject json = fetchLatestRelease(currentVersion);
                if (json == null) {
                    if (manual) {
                        mainHandler.post(() -> toast(activity, "仓库暂未发布正式 Release（当前 v" + currentVersion + "）"));
                    }
                    return;
                }

                String tagName = json.optString("tag_name", "").trim();
                String latestClean = normalizeVersion(tagName);
                String htmlUrl = json.optString("html_url", "");
                String notes = json.optString("body", "").trim();

                if (TextUtils.isEmpty(latestClean)) {
                    if (manual) {
                        mainHandler.post(() -> toast(activity, "未检测到有效版本号"));
                    }
                    return;
                }

                if (compareVersions(latestClean, normalizeVersion(currentVersion)) <= 0) {
                    if (manual) {
                        mainHandler.post(() -> toast(activity, "当前已是最新版本（v" + currentVersion + "）"));
                    }
                    return;
                }

                SharedPreferences prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
                if (!manual && latestClean.equals(prefs.getString(KEY_IGNORED_VERSION, ""))) {
                    return;
                }

                String apkUrl = "";
                String apkName = "MuseConnect-v" + latestClean + ".apk";
                JSONArray assets = json.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String name = a.optString("name", "");
                        if (name.toLowerCase().endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", "");
                            apkName = name;
                            break;
                        }
                    }
                }

                final String finalApkUrl = apkUrl;
                final String finalApkName = apkName;
                final String finalHtmlUrl = htmlUrl;
                final String finalNotes = TextUtils.isEmpty(notes) ? "暂无更新说明。" : notes;

                mainHandler.post(() -> {
                    if (activity.isFinishing() || activity.isDestroyed()) return;
                    SiteStore store = new SiteStore(activity);
                    int mode = store.getThemeMode();
                    boolean dark;
                    if (mode == SiteStore.THEME_DARK) {
                        dark = true;
                    } else if (mode == SiteStore.THEME_LIGHT) {
                        dark = false;
                    } else {
                        int night = activity.getResources().getConfiguration().uiMode
                                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
                        dark = night == android.content.res.Configuration.UI_MODE_NIGHT_YES;
                    }
                    TgUi.Sheet dlg = TgUi.createCenterDialog(activity, dark, "发现新版本", true);
                    android.widget.LinearLayout badgeRow = new android.widget.LinearLayout(activity);
                    badgeRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                    badgeRow.setPadding(0, 0, 0, TgUi.dp(activity, 10));
                    badgeRow.addView(TgUi.createBadgePill(activity, dark, "v" + currentVersion + " → v" + latestClean));
                    dlg.content.addView(badgeRow);
                    TgUi.addDialogMessage(dlg.content, dark, finalNotes);

                    android.widget.Button ignoreBtn = TgUi.createPillButton(activity, dark, "忽略", TgUi.BTN_NEUTRAL);
                    ignoreBtn.setOnClickListener(v -> {
                        prefs.edit().putString(KEY_IGNORED_VERSION, latestClean).apply();
                        dlg.dismiss();
                    });
                    android.widget.Button laterBtn = TgUi.createPillButton(activity, dark, "稍后", TgUi.BTN_NEUTRAL);
                    laterBtn.setOnClickListener(v -> dlg.dismiss());
                    android.widget.Button updateBtn = TgUi.createPillButton(activity, dark, "立即更新", TgUi.BTN_PRIMARY);
                    updateBtn.setOnClickListener(v -> {
                        dlg.dismiss();
                        if (!TextUtils.isEmpty(finalApkUrl)) {
                            downloadApk(activity, finalApkUrl, finalApkName);
                        } else if (!TextUtils.isEmpty(finalHtmlUrl)) {
                            openBrowser(activity, finalHtmlUrl);
                        }
                    });
                    TgUi.addFooterButton(dlg, ignoreBtn, 0f, 0);
                    TgUi.addFooterButton(dlg, laterBtn, 0f, 8);
                    TgUi.addFooterButton(dlg, updateBtn, 0f, 8);
                    dlg.show();
                });
            } catch (Exception e) {
                if (manual) {
                    mainHandler.post(() -> toast(activity, "检查更新失败：" + e.getMessage()));
                }
            }
        }).start();
    }

    private static JSONObject fetchLatestRelease(String currentVersion) throws Exception {
        String latest = httpGet("https://api.github.com/repos/" + DEFAULT_REPO + "/releases/latest", currentVersion);
        if (latest != null) {
            return new JSONObject(latest);
        }
        String list = httpGet("https://api.github.com/repos/" + DEFAULT_REPO + "/releases?per_page=1", currentVersion);
        if (list != null) {
            JSONArray arr = new JSONArray(list);
            if (arr.length() > 0) {
                return arr.getJSONObject(0);
            }
        }
        return null;
    }

    private static String httpGet(String urlStr, String currentVersion) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "MuseConnectShell/" + currentVersion);
            int code = conn.getResponseCode();
            if (code == 404) {
                return null;
            }
            if (code < 200 || code >= 300) {
                throw new RuntimeException("HTTP " + code);
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            try (InputStream is = conn.getInputStream()) {
                int n;
                while ((n = is.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                }
            }
            return bos.toString("UTF-8");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void downloadApk(Activity activity, String url, String filename) {
        try {
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.setTitle(filename);
            req.setDescription("正在下载 MuseConnect 更新包");
            req.setMimeType("application/vnd.android.package-archive");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename);
            DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(req);
                toast(activity, "已开始下载：" + filename + "（请在通知栏点击安装）");
                return;
            }
        } catch (Exception ignored) {
        }
        openBrowser(activity, url);
    }

    private static void openBrowser(Activity activity, String url) {
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException ignored) {
        }
    }

    private static String getCurrentVersionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName != null ? info.versionName : "1.0.0";
        } catch (Exception e) {
            return "1.0.0";
        }
    }

    private static String normalizeVersion(String v) {
        if (v == null) return "";
        String s = v.trim();
        if (s.startsWith("v") || s.startsWith("V")) {
            s = s.substring(1);
        }
        int dash = s.indexOf('-');
        if (dash > 0) {
            s = s.substring(0, dash);
        }
        return s;
    }

    private static int compareVersions(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int na = 0, nb = 0;
            try { if (i < pa.length) na = Integer.parseInt(pa[i]); } catch (NumberFormatException ignored) {}
            try { if (i < pb.length) nb = Integer.parseInt(pb[i]); } catch (NumberFormatException ignored) {}
            if (na != nb) return Integer.compare(na, nb);
        }
        return 0;
    }

    private static void toast(Context context, String msg) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show();
    }
}

package com.museconnect.shell;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private static final String ACTION_SETTINGS = "com.museconnect.shell.ACTION_SETTINGS";
    private static final String PREFS_NAME = "museconnect_prefs";
    private static final String KEY_SERVER_URL = "server_url";
    private static final String KEY_ADMIN_TOKEN = "admin_token";
    private static final String KEY_IMMERSIVE = "immersive_mode";
    private static final String KEY_IGNORE_SSL = "ignore_ssl";
    private static final String KEY_LAST_URL = "last_url";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_AUDIO_PERMISSION = 1002;

    private SharedPreferences prefs;
    private FrameLayout rootLayout;
    private WebView webView;
    private ProgressBar progressBar;
    private ValueCallback<Uri[]> filePathCallback;
    private PermissionRequest pendingWebPermission;
    private long lastBackPressMs = 0L;
    private long lastSettingsTapMs = 0L;
    private int cornerTapCount = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        setupEdgeToEdgeWindow();
        buildUi();
        configureWebView();
        applyImmersiveMode();

        if (isSettingsIntent(getIntent())) {
            showSettingsDialog(false);
        }

        String serverUrl = getSavedUrl();
        if (TextUtils.isEmpty(serverUrl)) {
            showSettingsDialog(true);
        } else {
            String startUrl = getSavedLastUrl();
            loadServerUrl(TextUtils.isEmpty(startUrl) ? serverUrl : startUrl);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (isSettingsIntent(intent)) {
            showSettingsDialog(false);
        }
    }

    private boolean isSettingsIntent(Intent intent) {
        return intent != null && ACTION_SETTINGS.equals(intent.getAction());
    }

    private void setupEdgeToEdgeWindow() {
        Window window = getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
        }
    }

    private void buildUi() {
        rootLayout = new FrameLayout(this);
        rootLayout.setBackgroundColor(Color.parseColor("#0F1115"));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0F1115"));
        FrameLayout.LayoutParams webParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        );
        rootLayout.addView(webView, webParams);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams progParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(2)
        );
        progParams.gravity = Gravity.TOP;
        rootLayout.addView(progressBar, progParams);

        // 右上角极小透明热区：快速连点 5 次可唤出设置菜单（不遮挡界面、无悬浮按钮）
        View hiddenTrigger = new View(this);
        FrameLayout.LayoutParams triggerParams = new FrameLayout.LayoutParams(dp(44), dp(44));
        triggerParams.gravity = Gravity.TOP | Gravity.END;
        hiddenTrigger.setOnClickListener(v -> {
            long now = System.currentTimeMillis();
            if (now - lastSettingsTapMs > 1200) {
                cornerTapCount = 0;
            }
            lastSettingsTapMs = now;
            cornerTapCount++;
            if (cornerTapCount >= 5) {
                cornerTapCount = 0;
                showQuickMenu();
            }
        });
        rootLayout.addView(hiddenTrigger, triggerParams);

        // 适配软键盘 (IME) 与安全区，防止聊天输入框被键盘遮挡
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            rootLayout.setOnApplyWindowInsetsListener((v, insets) -> {
                boolean immersive = prefs.getBoolean(KEY_IMMERSIVE, true);
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                int topPad = immersive ? 0 : bars.top;
                int bottomPad = Math.max(ime.bottom, immersive ? 0 : bars.bottom);
                v.setPadding(bars.left, topPad, bars.right, bottomPad);
                return insets;
            });
        }

        setContentView(rootLayout);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setUserAgentString(settings.getUserAgentString() + " MuseConnectShell/1.0");
        webView.addJavascriptInterface(new ImageBridge(), "MuseImageBridge");

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    if (isImageUrl(uri.toString())) {
                        openImageViewer(uri.toString());
                        return true;
                    }
                    String savedHost = getSavedHost();
                    if (!TextUtils.isEmpty(savedHost) && savedHost.equalsIgnoreCase(uri.getHost())) {
                        return false;
                    }
                    // 外部链接交给系统浏览器打开
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    } catch (ActivityNotFoundException ignored) {
                    }
                    return true;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (ActivityNotFoundException ignored) {
                }
                return true;
            }

            @Override
            public void doUpdateVisitedHistory(WebView view, String url, boolean isReload) {
                super.doUpdateVisitedHistory(view, url, isReload);
                saveLastUrlIfMatchesServer(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                saveLastUrlIfMatchesServer(url);
                CookieManager.getInstance().flush();
                tryAutofillToken(view);
                injectImageClickInterceptor(view);
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                if (prefs.getBoolean(KEY_IGNORE_SSL, false)) {
                    handler.proceed();
                } else {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("SSL 证书提示")
                            .setMessage("当前服务器证书未受系统信任，是否继续访问？")
                            .setPositiveButton("继续", (d, w) -> handler.proceed())
                            .setNegativeButton("取消", (d, w) -> handler.cancel())
                            .show();
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    Toast.makeText(MainActivity.this,
                            "页面加载失败：" + error.getDescription() + "（长按桌面图标可修改服务器地址）",
                            Toast.LENGTH_LONG).show();
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                try {
                    Intent intent = params.createIntent();
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                    return true;
                } catch (ActivityNotFoundException e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "未找到文件选择器", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }

            @Override
            public void onPermissionRequest(PermissionRequest request) {
                List<String> needed = new ArrayList<>();
                for (String res : request.getResources()) {
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res)) {
                        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                                != PackageManager.PERMISSION_GRANTED) {
                            needed.add(Manifest.permission.RECORD_AUDIO);
                        }
                    }
                }
                if (needed.isEmpty()) {
                    request.grant(request.getResources());
                } else {
                    pendingWebPermission = request;
                    requestPermissions(needed.toArray(new String[0]), REQ_AUDIO_PERMISSION);
                }
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimetype, long contentLength) {
                if (isImageDownload(url, mimetype, contentDisposition)) {
                    openImageViewer(url);
                    return;
                }
                try {
                    DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                    req.setMimeType(mimetype);
                    String cookies = CookieManager.getInstance().getCookie(url);
                    if (cookies != null) {
                        req.addRequestHeader("Cookie", cookies);
                    }
                    req.addRequestHeader("User-Agent", userAgent);
                    String filename = URLUtil.guessFileName(url, contentDisposition, mimetype);
                    req.setTitle(filename);
                    req.setNotificationVisibility(
                            DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                    );
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename);
                    DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    if (dm != null) {
                        dm.enqueue(req);
                        Toast.makeText(MainActivity.this, "开始下载：" + filename, Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "下载启动失败", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    /**
     * 若用户在设置中保存了 ADMIN_TOKEN，则在登录框出现时自动填入，减少手机端重复粘贴操作。
     */
    private void tryAutofillToken(WebView view) {
        String token = prefs.getString(KEY_ADMIN_TOKEN, "").trim();
        if (TextUtils.isEmpty(token)) {
            return;
        }
        String escaped = token
                .replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\n", "")
                .replace("\r", "");
        String js = "(function(){"
                + "var inputs=document.querySelectorAll('input[type=\"password\"],input[name*=\"token\" i],input[placeholder*=\"token\" i],input[placeholder*=\"令牌\" i]');"
                + "if(inputs.length>0 && !inputs[0].value){"
                + "var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;"
                + "setter.call(inputs[0],'" + escaped + "');"
                + "inputs[0].dispatchEvent(new Event('input',{bubbles:true}));"
                + "inputs[0].dispatchEvent(new Event('change',{bubbles:true}));"
                + "}"
                + "})();";
        view.evaluateJavascript(js, null);
    }

    private void applyImmersiveMode() {
        boolean immersive = prefs.getBoolean(KEY_IMMERSIVE, true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                if (immersive) {
                    controller.hide(WindowInsets.Type.systemBars());
                    controller.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    );
                } else {
                    controller.show(WindowInsets.Type.systemBars());
                }
            }
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (immersive) {
                flags |= View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
        rootLayout.requestApplyInsets();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveMode();
        }
    }

    private void showQuickMenu() {
        String[] items = new String[]{
                "刷新页面",
                "回到首页",
                "服务器与 Token 设置",
                prefs.getBoolean(KEY_IMMERSIVE, true) ? "退出全屏（显示状态栏）" : "进入全屏（隐藏状态栏）",
                "清除缓存并重新加载"
        };
        new AlertDialog.Builder(this)
                .setTitle("MuseConnect")
                .setItems(items, (dialog, which) -> {
                    switch (which) {
                        case 0:
                            webView.reload();
                            break;
                        case 1:
                            String home = getSavedUrl();
                            if (!TextUtils.isEmpty(home)) {
                                saveLastUrlIfMatchesServer(home);
                                loadServerUrl(home);
                            }
                            break;
                        case 2:
                            showSettingsDialog(false);
                            break;
                        case 3:
                            boolean next = !prefs.getBoolean(KEY_IMMERSIVE, true);
                            prefs.edit().putBoolean(KEY_IMMERSIVE, next).apply();
                            applyImmersiveMode();
                            break;
                        case 4:
                            webView.clearCache(true);
                            webView.reload();
                            break;
                    }
                })
                .show();
    }

    private void showSettingsDialog(boolean required) {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        container.setPadding(pad, dp(12), pad, 0);

        TextView urlLabel = new TextView(this);
        urlLabel.setText("服务器地址（支持 http/https）");
        container.addView(urlLabel);

        EditText urlInput = new EditText(this);
        urlInput.setHint("http://192.168.1.10:8080");
        urlInput.setSingleLine(true);
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setText(getSavedUrl());
        container.addView(urlInput);

        TextView tokenLabel = new TextView(this);
        tokenLabel.setText("管理员 Token（可选，用于登录框自动填入）");
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        labelParams.topMargin = dp(12);
        container.addView(tokenLabel, labelParams);

        EditText tokenInput = new EditText(this);
        tokenInput.setHint("留空则手动在网页输入");
        tokenInput.setSingleLine(true);
        tokenInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        tokenInput.setText(prefs.getString(KEY_ADMIN_TOKEN, ""));
        container.addView(tokenInput);

        CheckBox immersiveBox = new CheckBox(this);
        immersiveBox.setText("沉浸全屏（隐藏系统状态栏和导航栏）");
        immersiveBox.setChecked(prefs.getBoolean(KEY_IMMERSIVE, true));
        container.addView(immersiveBox);

        CheckBox sslBox = new CheckBox(this);
        sslBox.setText("信任自签名 HTTPS 证书（内网反代常用）");
        sslBox.setChecked(prefs.getBoolean(KEY_IGNORE_SSL, false));
        container.addView(sslBox);

        TextView tip = new TextView(this);
        tip.setText("提示：长按桌面图标点击「服务器设置」，或快速连点右上角 5 次可重新打开此设置。");
        tip.setTextSize(12);
        tip.setPadding(0, dp(8), 0, 0);
        container.addView(tip);

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("连接 MuseConnect")
                .setView(container)
                .setCancelable(!required)
                .setPositiveButton("保存并打开", null);

        if (!required) {
            builder.setNegativeButton("取消", null);
        }

        AlertDialog dialog = builder.create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String normalized = normalizeUrl(urlInput.getText().toString().trim());
            if (TextUtils.isEmpty(normalized)) {
                urlInput.setError("请输入有效地址");
                return;
            }
            String oldServer = getSavedUrl();
            SharedPreferences.Editor editor = prefs.edit()
                    .putString(KEY_SERVER_URL, normalized)
                    .putString(KEY_ADMIN_TOKEN, tokenInput.getText().toString().trim())
                    .putBoolean(KEY_IMMERSIVE, immersiveBox.isChecked())
                    .putBoolean(KEY_IGNORE_SSL, sslBox.isChecked());
            if (!normalized.equals(oldServer)) {
                editor.remove(KEY_LAST_URL);
            }
            editor.apply();
            applyImmersiveMode();
            loadServerUrl(normalized);
            dialog.dismiss();
        });
    }

    private String normalizeUrl(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return "";
        }
        String url = raw;
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }
        Uri uri = Uri.parse(url);
        if (TextUtils.isEmpty(uri.getHost())) {
            return "";
        }
        return url;
    }

    private String getSavedUrl() {
        return prefs.getString(KEY_SERVER_URL, "").trim();
    }

    private String getSavedHost() {
        String url = getSavedUrl();
        if (TextUtils.isEmpty(url)) {
            return "";
        }
        return Uri.parse(url).getHost();
    }

    private String getSavedLastUrl() {
        String lastUrl = prefs.getString(KEY_LAST_URL, "").trim();
        if (TextUtils.isEmpty(lastUrl)) {
            return "";
        }
        return isSameServerHost(lastUrl) ? lastUrl : "";
    }

    private boolean isSameServerHost(String candidateUrl) {
        if (TextUtils.isEmpty(candidateUrl)) {
            return false;
        }
        Uri candidate = Uri.parse(candidateUrl);
        String scheme = candidate.getScheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return false;
        }
        String savedHost = getSavedHost();
        return !TextUtils.isEmpty(savedHost) && savedHost.equalsIgnoreCase(candidate.getHost());
    }

    private void saveLastUrlIfMatchesServer(String url) {
        if (isSameServerHost(url)) {
            prefs.edit().putString(KEY_LAST_URL, url).apply();
        }
    }

    private void loadServerUrl(String url) {
        webView.loadUrl(url);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    ClipData clip = data.getClipData();
                    results = new Uri[clip.getItemCount()];
                    for (int i = 0; i < clip.getItemCount(); i++) {
                        results[i] = clip.getItemAt(i).getUri();
                    }
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_AUDIO_PERMISSION && pendingWebPermission != null) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                pendingWebPermission.grant(pendingWebPermission.getResources());
            } else {
                pendingWebPermission.deny();
            }
            pendingWebPermission = null;
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            showQuickMenu();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) {
            webView.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPressMs < 1800) {
            super.onBackPressed();
        } else {
            lastBackPressMs = now;
            Toast.makeText(this, "再按一次返回退出", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            saveLastUrlIfMatchesServer(webView.getUrl());
        }
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (webView != null) {
            saveLastUrlIfMatchesServer(webView.getUrl());
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }


    private class ImageBridge {
        @JavascriptInterface
        public void openImage(String url) {
            if (TextUtils.isEmpty(url)) return;
            runOnUiThread(() -> openImageViewer(url));
        }
    }

    private void openImageViewer(String url) {
        if (isFinishing() || isDestroyed() || TextUtils.isEmpty(url)) {
            return;
        }
        String ua = webView != null ? webView.getSettings().getUserAgentString() : "";
        String referer = webView != null ? webView.getUrl() : getSavedUrl();
        boolean ignoreSsl = prefs.getBoolean(KEY_IGNORE_SSL, false);
        new ImageViewerDialog(this, url, ua, referer, ignoreSsl).show();
    }

    private boolean isImageUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        Uri uri = Uri.parse(url);
        String path = uri.getPath();
        if (TextUtils.isEmpty(path)) return false;
        String lower = path.toLowerCase();
        return lower.endsWith(".webp")
                || lower.endsWith(".png")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".gif")
                || lower.endsWith(".bmp")
                || lower.endsWith(".avif")
                || lower.endsWith(".heic");
    }

    private boolean isImageDownload(String url, String mimetype, String contentDisposition) {
        if (!TextUtils.isEmpty(mimetype) && mimetype.toLowerCase().startsWith("image/")) {
            return true;
        }
        if (isImageUrl(url)) {
            return true;
        }
        if (!TextUtils.isEmpty(contentDisposition)) {
            String lower = contentDisposition.toLowerCase();
            return lower.contains(".webp") || lower.contains(".png")
                    || lower.contains(".jpg") || lower.contains(".jpeg")
                    || lower.contains(".gif") || lower.contains(".avif");
        }
        return false;
    }

    private void injectImageClickInterceptor(WebView view) {
        String js = "(function(){"
                + "if(window.__museImgHooked) return;"
                + "window.__museImgHooked = true;"
                + "var imgRe = /\\.(webp|png|jpe?g|gif|bmp|avif|heic)(\\?|#|$)/i;"
                + "document.addEventListener('click', function(e){"
                + "  var t = e.target;"
                + "  var a = t && t.closest ? t.closest('a[href]') : null;"
                + "  if(a && a.href && imgRe.test(a.href)){"
                + "    e.preventDefault(); e.stopPropagation();"
                + "    window.MuseImageBridge.openImage(a.href);"
                + "    return;"
                + "  }"
                + "  if(t && t.tagName === 'IMG'){"
                + "    var src = t.currentSrc || t.src || '';"
                + "    if(src && /^https?:\\/\\//i.test(src) && t.naturalWidth > 80 && t.naturalHeight > 80){"
                + "      e.preventDefault(); e.stopPropagation();"
                + "      window.MuseImageBridge.openImage(src);"
                + "    }"
                + "  }"
                + "}, true);"
                + "})();";
        view.evaluateJavascript(js, null);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

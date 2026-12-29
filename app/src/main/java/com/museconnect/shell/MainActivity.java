package com.museconnect.shell;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.DownloadManager;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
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
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebHistoryItem;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {

    private static final String ACTION_SETTINGS = "com.museconnect.shell.ACTION_SETTINGS";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_AUDIO_PERMISSION = 1002;
    private static final int REQ_CREDENTIAL_LOCK = 1003;
    private static final int REQ_NOTIFY_PERMISSION = 1004;
    private static final int MAX_LOG_ENTRIES = 120;

    private SiteStore store;
    private SiteConfig currentSite;
    private String defaultUserAgent = "";

    private LinearLayout rootLayout;
    private LinearLayout topBar;
    private View topBarDivider;
    private TextView backBtnView;
    private TextView siteTitleView;
    private TextView netBadgeView;
    private TextView menuBtnView;
    private WebView webView;
    private ProgressBar progressBar;
    private View revealBarStrip;

    private ValueCallback<Uri[]> filePathCallback;
    private PermissionRequest pendingWebPermission;
    private long lastBackPressMs = 0L;
    private boolean appNeedsUnlock = false;
    private boolean unlockInProgress = false;
    private boolean wasStoppedInBackground = false;
    private final List<String> debugLogs = new ArrayList<>();
    private final SimpleDateFormat logTimeFmt = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new SiteStore(this);
        currentSite = store.getActiveSite();

        setupEdgeToEdgeWindow();
        buildUi();
        configureWebView();
        applyTheme();
        applyGlobalFlags();
        applyImmersiveMode();

        if (store.isAppLockEnabled()) {
            appNeedsUnlock = true;
        }

        if (isSettingsIntent(getIntent())) {
            showSettingsHomeDialog();
        }

        if (currentSite == null || TextUtils.isEmpty(currentSite.getActiveBaseUrl())) {
            showSiteEditorDialog(null, true);
        } else {
            applySiteConfig(currentSite);
            loadUrl(getStartUrlForSite(currentSite));
        }

        // 启动后台保活前台服务，减少切出 App 后断开重连
        syncKeepAliveService();

        // 启动时静默检查 GitHub Release 是否有新版本
        UpdateChecker.check(this, false);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (isSettingsIntent(intent)) {
            showSettingsHomeDialog();
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (store.getThemeMode() == SiteStore.THEME_SYSTEM) {
            applyTheme();
        }
    }

    private boolean isSettingsIntent(Intent intent) {
        return intent != null && ACTION_SETTINGS.equals(intent.getAction());
    }

    private boolean isDarkTheme() {
        int mode = store.getThemeMode();
        if (mode == SiteStore.THEME_DARK) return true;
        if (mode == SiteStore.THEME_LIGHT) return false;
        int night = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    private int colorSurface() {
        return isDarkTheme() ? Color.parseColor("#161920") : Color.parseColor("#F8FAFC");
    }

    private int colorBackground() {
        return isDarkTheme() ? Color.parseColor("#0F1115") : Color.parseColor("#FFFFFF");
    }

    private int colorDivider() {
        return isDarkTheme() ? Color.parseColor("#252A36") : Color.parseColor("#E2E8F0");
    }

    private int colorTextPrimary() {
        return isDarkTheme() ? Color.parseColor("#F3F4F6") : Color.parseColor("#0F172A");
    }

    private int colorTextSecondary() {
        return isDarkTheme() ? Color.parseColor("#9CA3AF") : Color.parseColor("#64748B");
    }

    private int colorAccent() {
        return isDarkTheme() ? Color.parseColor("#93C5FD") : Color.parseColor("#2563EB");
    }

    private int dialogTheme() {
        return isDarkTheme()
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }

    private void setupEdgeToEdgeWindow() {
        Window window = getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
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
        rootLayout = new LinearLayout(this);
        rootLayout.setOrientation(LinearLayout.VERTICAL);

        // 精简顶栏：左侧返回（长按看历史）、中间站点切换、右侧菜单
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(4), 0, dp(4), 0);
        rootLayout.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
        ));

        backBtnView = new TextView(this);
        backBtnView.setText("‹ 返回");
        backBtnView.setTextSize(15);
        backBtnView.setSingleLine(true);
        backBtnView.setGravity(Gravity.CENTER);
        backBtnView.setPadding(dp(12), dp(8), dp(10), dp(8));
        backBtnView.setOnClickListener(v -> {
            if (webView != null && webView.canGoBack()) {
                webView.goBack();
            } else {
                Toast.makeText(this, "已经是第一页了", Toast.LENGTH_SHORT).show();
            }
        });
        backBtnView.setOnLongClickListener(v -> {
            showHistoryDialog();
            return true;
        });
        topBar.addView(backBtnView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        LinearLayout centerBtn = new LinearLayout(this);
        centerBtn.setOrientation(LinearLayout.HORIZONTAL);
        centerBtn.setGravity(Gravity.CENTER);
        centerBtn.setPadding(dp(6), dp(4), dp(6), dp(4));
        centerBtn.setOnClickListener(v -> showSiteSwitcherDialog());
        topBar.addView(centerBtn, new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f
        ));

        siteTitleView = new TextView(this);
        siteTitleView.setText("MuseConnect ▾");
        siteTitleView.setTextSize(14);
        siteTitleView.setTypeface(null, Typeface.BOLD);
        siteTitleView.setSingleLine(true);
        siteTitleView.setEllipsize(TextUtils.TruncateAt.END);
        centerBtn.addView(siteTitleView);

        netBadgeView = new TextView(this);
        netBadgeView.setTextSize(10);
        netBadgeView.setPadding(dp(5), dp(1), dp(5), dp(1));
        netBadgeView.setVisibility(View.GONE);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        badgeLp.leftMargin = dp(4);
        centerBtn.addView(netBadgeView, badgeLp);

        menuBtnView = new TextView(this);
        menuBtnView.setText("菜单 ≡");
        menuBtnView.setTextSize(14);
        menuBtnView.setSingleLine(true);
        menuBtnView.setGravity(Gravity.CENTER);
        menuBtnView.setPadding(dp(10), dp(8), dp(12), dp(8));
        menuBtnView.setOnClickListener(v -> showMenuDialog());
        topBar.addView(menuBtnView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        topBarDivider = new View(this);
        rootLayout.addView(topBarDivider, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(1))
        ));

        FrameLayout webContainer = new FrameLayout(this);
        rootLayout.addView(webContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
        ));

        webView = new WebView(this);
        webContainer.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams progParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(2)
        );
        progParams.gravity = Gravity.TOP;
        webContainer.addView(progressBar, progParams);

        revealBarStrip = new View(this);
        revealBarStrip.setVisibility(View.GONE);
        revealBarStrip.setOnClickListener(v -> setTopBarVisible(true));
        FrameLayout.LayoutParams stripLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(16)
        );
        stripLp.gravity = Gravity.TOP;
        webContainer.addView(revealBarStrip, stripLp);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            rootLayout.setOnApplyWindowInsetsListener((v, insets) -> {
                boolean immersive = store.isImmersive();
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                Insets cutout = insets.getInsets(WindowInsets.Type.displayCutout());
                int topPad = immersive ? cutout.top : Math.max(bars.top, cutout.top);
                int bottomPad = Math.max(ime.bottom, immersive ? 0 : bars.bottom);
                v.setPadding(bars.left, topPad, bars.right, bottomPad);
                return insets;
            });
        }

        setContentView(rootLayout);
    }

    private void applyTheme() {
        boolean dark = isDarkTheme();
        int surface = colorSurface();
        int bg = colorBackground();
        int text = colorTextPrimary();
        int accent = colorAccent();

        if (topBar != null) topBar.setBackgroundColor(surface);
        if (topBarDivider != null) topBarDivider.setBackgroundColor(colorDivider());
        if (backBtnView != null) backBtnView.setTextColor(text);
        if (siteTitleView != null) siteTitleView.setTextColor(text);
        if (menuBtnView != null) menuBtnView.setTextColor(text);
        if (netBadgeView != null) netBadgeView.setTextColor(accent);

        int webBg = bg;
        if (currentSite != null && !TextUtils.isEmpty(currentSite.bgColor)) {
            webBg = parseColorSafe(currentSite.bgColor, bg);
        }
        if (rootLayout != null) rootLayout.setBackgroundColor(surface);
        if (webView != null) webView.setBackgroundColor(webBg);

        Window window = getWindow();
        window.setStatusBarColor(surface);
        window.setNavigationBarColor(surface);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = window.getInsetsController();
            if (c != null) {
                int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(dark ? 0 : lightBars, lightBars);
            }
        } else {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            if (dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            decor.setSystemUiVisibility(flags);
        }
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
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        defaultUserAgent = settings.getUserAgentString() + " MuseConnectShell/1.0";
        settings.setUserAgentString(defaultUserAgent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);
        }

        webView.addJavascriptInterface(new ImageBridge(), "MuseImageBridge");

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);

        webView.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (!store.isAutoHideTopBar()) return;
            int dy = scrollY - oldScrollY;
            if (dy > dp(14) && topBar.getVisibility() == View.VISIBLE) {
                setTopBarVisible(false);
            } else if (dy < -dp(12) && topBar.getVisibility() != View.VISIBLE) {
                setTopBarVisible(true);
            }
        });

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
                    String activeHost = getActiveSiteHost();
                    if (!TextUtils.isEmpty(activeHost) && activeHost.equalsIgnoreCase(uri.getHost())) {
                        return false;
                    }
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
                saveLastUrlIfMatchesCurrentSite(url);
                if (currentSite != null && currentSite.compactChatHeader) {
                    injectCompactChatHeader(view);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                saveLastUrlIfMatchesCurrentSite(url);
                CookieManager.getInstance().flush();
                tryAutofillToken(view);
                injectImageClickInterceptor(view);
                injectSiteEnhancements(view);
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                appendLog("SSL", "证书错误: " + error.getUrl());
                if (currentSite != null && currentSite.ignoreSsl) {
                    handler.proceed();
                } else {
                    new AlertDialog.Builder(MainActivity.this, dialogTheme())
                            .setTitle("SSL 证书提示")
                            .setMessage("当前服务器证书未受系统信任，是否继续访问？")
                            .setPositiveButton("继续", (d, w) -> handler.proceed())
                            .setNegativeButton("取消", (d, w) -> handler.cancel())
                            .show();
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                appendLog("ERR", (request.isForMainFrame() ? "[主页面] " : "")
                        + error.getDescription() + " @ " + request.getUrl());
                if (request.isForMainFrame()) {
                    Toast.makeText(MainActivity.this,
                            "页面加载失败：" + error.getDescription() + "（点右上角「菜单」可切换或修改地址）",
                            Toast.LENGTH_LONG).show();
                }
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                            WebResourceResponse errorResponse) {
                if (errorResponse != null && errorResponse.getStatusCode() >= 400) {
                    appendLog("HTTP " + errorResponse.getStatusCode(), String.valueOf(request.getUrl()));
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
            public boolean onConsoleMessage(ConsoleMessage consoleMessage) {
                if (consoleMessage != null) {
                    ConsoleMessage.MessageLevel lvl = consoleMessage.messageLevel();
                    if (lvl == ConsoleMessage.MessageLevel.ERROR
                            || lvl == ConsoleMessage.MessageLevel.WARNING) {
                        appendLog(lvl.name(), consoleMessage.message()
                                + " (" + consoleMessage.lineNumber() + ")");
                    }
                }
                return super.onConsoleMessage(consoleMessage);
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
                    appendLog("DL", "下载启动失败: " + e.getMessage());
                    Toast.makeText(MainActivity.this, "下载启动失败", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void applySiteConfig(SiteConfig site) {
        if (site == null) return;
        if (siteTitleView != null) {
            siteTitleView.setText(site.getDisplayName() + " ▾");
        }
        if (netBadgeView != null) {
            if (site.hasDualUrls()) {
                netBadgeView.setText(site.useLan ? "内网" : "公网");
                netBadgeView.setVisibility(View.VISIBLE);
            } else {
                netBadgeView.setVisibility(View.GONE);
            }
        }
        if (webView != null) {
            WebSettings ws = webView.getSettings();
            ws.setTextZoom(site.zoomPercent);
            ws.setUserAgentString(site.desktopUa
                    ? "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36 MuseConnectShell/1.0"
                    : defaultUserAgent);
        }
        applyTheme();
    }

    private void applyGlobalFlags() {
        if (store.isKeepScreenOn()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        if (!store.isAutoHideTopBar()) {
            setTopBarVisible(true);
        }
    }

    private void setTopBarVisible(boolean visible) {
        if (topBar == null || topBarDivider == null || revealBarStrip == null) return;
        topBar.setVisibility(visible ? View.VISIBLE : View.GONE);
        topBarDivider.setVisibility(visible ? View.VISIBLE : View.GONE);
        revealBarStrip.setVisibility(visible ? View.GONE : View.VISIBLE);
    }

    private void injectSiteEnhancements(WebView view) {
        if (currentSite == null) return;
        StringBuilder css = new StringBuilder();
        if (!TextUtils.isEmpty(currentSite.customCss)) {
            css.append(currentSite.customCss.trim()).append(" ");
        }
        if (currentSite.forceSelectText) {
            css.append("*{-webkit-user-select:text!important;user-select:text!important;-webkit-touch-callout:default!important;} ");
        }
        if (css.length() > 0) {
            String escapedCss = css.toString()
                    .replace("\\", "\\\\")
                    .replace("'", "\\'")
                    .replace("\n", " ")
                    .replace("\r", " ");
            String js = "(function(){"
                    + "var id='__muse_custom_css';"
                    + "var el=document.getElementById(id);"
                    + "if(!el){el=document.createElement('style');el.id=id;document.head.appendChild(el);}"
                    + "el.textContent='" + escapedCss + "';"
                    + "})();";
            view.evaluateJavascript(js, null);
        }
        if (currentSite.compactChatHeader) {
            injectCompactChatHeader(view);
        }
    }

    /**
     * 针对 MuseConnect 手机端群聊页：通过几何位置（getBoundingClientRect）精准定位双排顶栏，
     * 并用 inline !important 强制改为单排（覆盖 Tailwind w-full / flex-wrap / flex-col）。
     */
    private void injectCompactChatHeader(WebView view) {
        String js = "(function(){"
                + "if(window.__museCompactApply){ window.__museCompactApply(); return; }"
                + "var modeRe=/多轮接力|并行回复|顺序接力|提及或全员|主持人/;"
                + "function setImp(el, prop, val){ if(el && el.style) el.style.setProperty(prop, val, 'important'); }"
                + "function findModeControl(){"
                + "  var nodes=document.querySelectorAll('button,[role=combobox],select');"
                + "  var best=null;"
                + "  for(var i=0;i<nodes.length;i++){"
                + "    var el=nodes[i];"
                + "    var t=(el.innerText||el.textContent||'').trim();"
                + "    if(!t || t.length>14 || !modeRe.test(t)) continue;"
                + "    var r=el.getBoundingClientRect();"
                + "    if(r.width<20 || r.height<16 || r.top>260) continue;"
                + "    if(!best || r.top<best.getBoundingClientRect().top) best=el;"
                + "  }"
                + "  return best;"
                + "}"
                + "function apply(){"
                + "  var modeBtn=findModeControl();"
                + "  if(!modeBtn) return false;"
                + "  var mr=modeBtn.getBoundingClientRect();"
                + "  var header=null;"
                + "  var ctrlBranch=modeBtn;"
                + "  var titleBranch=null;"
                + "  var cur=modeBtn.parentElement;"
                + "  for(var depth=0; depth<6 && cur && cur!==document.body; depth++){"
                + "    var cr=cur.getBoundingClientRect();"
                + "    if(cr.height>180) break;"
                + "    var hasTextAbove=false;"
                + "    var kids=cur.children;"
                + "    if(kids.length>=2){"
                + "      for(var j=0;j<kids.length;j++){"
                + "        var k=kids[j];"
                + "        if(k.contains(modeBtn)) { ctrlBranch=k; continue; }"
                + "        var kt=(k.innerText||'').trim();"
                + "        var kr=k.getBoundingClientRect();"
                + "        if(kt.length>0 && kt.indexOf('实时连接')===-1 && kr.height>10 && kr.bottom<=mr.bottom+8 && kr.top<mr.top+10){"
                + "          titleBranch=k;"
                + "          hasTextAbove=true;"
                + "          break;"
                + "        }"
                + "      }"
                + "    }"
                + "    if(hasTextAbove && cur.innerText.indexOf('实时连接')===-1){ header=cur; break; }"
                + "    cur=cur.parentElement;"
                + "  }"
                + "  if(!header) return false;"
                + "  if(header.getAttribute('data-muse-compact')==='1') return true;"
                + "  var beforeH=Math.round(header.getBoundingClientRect().height);"
                + "  header.setAttribute('data-muse-compact','1');"
                + "  setImp(header,'display','flex');"
                + "  setImp(header,'flex-direction','row');"
                + "  setImp(header,'flex-wrap','nowrap');"
                + "  setImp(header,'align-items','center');"
                + "  setImp(header,'justify-content','space-between');"
                + "  setImp(header,'gap','6px');"
                + "  setImp(header,'padding-top','6px');"
                + "  setImp(header,'padding-bottom','6px');"
                + "  setImp(header,'height','auto');"
                + "  setImp(header,'min-height','40px');"
                + "  if(titleBranch){"
                + "    setImp(titleBranch,'flex','1 1 0%');"
                + "    setImp(titleBranch,'min-width','0');"
                + "    setImp(titleBranch,'width','auto');"
                + "    setImp(titleBranch,'margin','0');"
                + "    setImp(titleBranch,'flex-wrap','nowrap');"
                + "    setImp(titleBranch,'overflow','hidden');"
                + "    setImp(titleBranch,'white-space','nowrap');"
                + "  }"
                + "  if(ctrlBranch && ctrlBranch!==header){"
                + "    setImp(ctrlBranch,'flex','0 0 auto');"
                + "    setImp(ctrlBranch,'width','auto');"
                + "    setImp(ctrlBranch,'max-width','none');"
                + "    setImp(ctrlBranch,'margin','0');"
                + "    setImp(ctrlBranch,'padding','0');"
                + "    setImp(ctrlBranch,'display','flex');"
                + "    setImp(ctrlBranch,'flex-direction','row');"
                + "    setImp(ctrlBranch,'flex-wrap','nowrap');"
                + "    setImp(ctrlBranch,'align-items','center');"
                + "    setImp(ctrlBranch,'gap','4px');"
                + "  }"
                + "  var walk=modeBtn.parentElement;"
                + "  while(walk && walk!==header){"
                + "    setImp(walk,'width','auto');"
                + "    setImp(walk,'flex','0 0 auto');"
                + "    setImp(walk,'flex-wrap','nowrap');"
                + "    setImp(walk,'flex-direction','row');"
                + "    setImp(walk,'display','flex');"
                + "    setImp(walk,'align-items','center');"
                + "    walk=walk.parentElement;"
                + "  }"
                + "  setImp(modeBtn,'height','30px');"
                + "  setImp(modeBtn,'min-height','30px');"
                + "  setImp(modeBtn,'padding-left','8px');"
                + "  setImp(modeBtn,'padding-right','6px');"
                + "  setImp(modeBtn,'font-size','12px');"
                + "  setImp(modeBtn,'white-space','nowrap');"
                + "  setImp(modeBtn,'flex-shrink','0');"
                + "  var afterH=Math.round(header.getBoundingClientRect().height);"
                + "  console.warn('[CompactHeader] ' + header.tagName + ' kids=' + header.children.length + ' ' + beforeH + 'px->' + afterH + 'px');"
                + "  return true;"
                + "}"
                + "window.__museCompactApply=apply;"
                + "apply();"
                + "var tries=0;"
                + "var tmr=setInterval(function(){ tries++; apply(); if(tries>=20) clearInterval(tmr); }, 400);"
                + "var pending=false;"
                + "var obs=new MutationObserver(function(){"
                + "  if(pending) return;"
                + "  pending=true;"
                + "  setTimeout(function(){ pending=false; apply(); }, 200);"
                + "});"
                + "obs.observe(document.body||document.documentElement,{childList:true,subtree:true});"
                + "})();";
        view.evaluateJavascript(js, null);
    }

    private void tryAutofillToken(WebView view) {
        if (currentSite == null || TextUtils.isEmpty(currentSite.token)) {
            return;
        }
        String escaped = currentSite.token
                .replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\n", "")
                .replace("\r", "");
        String js = "(function(){"
                + "if(window.__museAutoLoginDone) return;"
                + "var token='" + escaped + "';"
                + "function findInput(){"
                + "  var el=document.querySelector('input[type=\"password\"],input[name*=\"token\" i],input[placeholder*=\"token\" i],input[placeholder*=\"令牌\" i]');"
                + "  if(el) return el;"
                + "  var labels=document.querySelectorAll('label,div,span,p');"
                + "  for(var i=0;i<labels.length;i++){"
                + "    var t=(labels[i].innerText||'').trim();"
                + "    if(t==='管理员 Token'||t==='管理员Token'||t.indexOf('管理员 Token')!==-1){"
                + "      var p=labels[i].parentElement;"
                + "      for(var k=0;k<3 && p;k++){"
                + "        var inp=p.querySelector('input');"
                + "        if(inp) return inp;"
                + "        p=p.parentElement;"
                + "      }"
                + "    }"
                + "  }"
                + "  return null;"
                + "}"
                + "function findSubmitBtn(){"
                + "  var btns=document.querySelectorAll('button');"
                + "  for(var i=0;i<btns.length;i++){"
                + "    var bt=(btns[i].innerText||'').trim();"
                + "    if(bt.indexOf('进入控制台')!==-1 || bt==='登录' || bt==='登入' || /sign\\s*in|log\\s*in/i.test(bt)){"
                + "      return btns[i];"
                + "    }"
                + "  }"
                + "  return document.querySelector('button[type=\"submit\"]');"
                + "}"
                + "function attempt(){"
                + "  if(window.__museAutoLoginDone) return true;"
                + "  var input=findInput();"
                + "  if(!input) return false;"
                + "  var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;"
                + "  if(!input.value){"
                + "    input.focus();"
                + "    setter.call(input, token);"
                + "    input.dispatchEvent(new Event('input',{bubbles:true}));"
                + "    input.dispatchEvent(new Event('change',{bubbles:true}));"
                + "  }"
                + "  window.__museAutoLoginDone=true;"
                + "  setTimeout(function(){"
                + "    var btn=findSubmitBtn();"
                + "    if(btn && !btn.disabled){ btn.click(); }"
                + "    else if(input.form){ input.form.submit(); }"
                + "  }, 150);"
                + "  return true;"
                + "}"
                + "if(attempt()) return;"
                + "var tries=0;"
                + "var timer=setInterval(function(){"
                + "  tries++;"
                + "  if(attempt() || tries>=25){ clearInterval(timer); }"
                + "}, 350);"
                + "})();";
        view.evaluateJavascript(js, null);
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

    private void applyImmersiveMode() {
        boolean immersive = store.isImmersive();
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
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
            if (immersive) {
                flags |= View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            } else {
                flags |= isDarkTheme() ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
        if (rootLayout != null) {
            rootLayout.requestApplyInsets();
        }
    }

    // ==================== 通用分类弹窗构建器 ====================

    private LinearLayout createSheetContainer(Dialog dialog, String title) {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(colorSurface());
        int hPad = dp(16);
        root.setPadding(hPad, dp(16), hPad, dp(14));
        scroll.addView(root);

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(17);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(colorTextPrimary());
        tvTitle.setPadding(dp(4), 0, dp(4), dp(8));
        root.addView(tvTitle);

        dialog.setContentView(scroll);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(colorSurface()));
            w.setLayout((int) (getResources().getDisplayMetrics().widthPixels * 0.88f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return root;
    }

    private void addSectionHeader(LinearLayout parent, String label) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(colorAccent());
        tv.setPadding(dp(4), dp(12), dp(4), dp(4));
        parent.addView(tv);
    }

    private void addMenuRow(LinearLayout parent, String label, String subtitle, Runnable action, Dialog dialog, boolean danger) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(11), dp(6), dp(11));
        row.setOnClickListener(v -> {
            if (dialog != null) dialog.dismiss();
            action.run();
        });

        TextView main = new TextView(this);
        main.setText(label);
        main.setTextSize(15);
        main.setTextColor(danger ? Color.parseColor("#EF4444") : colorTextPrimary());
        row.addView(main, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = new TextView(this);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(colorTextSecondary());
            row.addView(sub);
        }
        parent.addView(row);

        View div = new View(this);
        div.setBackgroundColor(colorDivider());
        parent.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
    }

    // ==================== 精简分类菜单 ====================

    private void showMenuDialog() {
        Dialog dialog = new Dialog(this, dialogTheme());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = createSheetContainer(dialog, "菜单");

        addSectionHeader(root, "站点与导航");
        addMenuRow(root, "切换 / 添加站点", currentSite != null ? currentSite.getDisplayName() : "",
                this::showSiteSwitcherDialog, dialog, false);
        if (currentSite != null && currentSite.hasDualUrls()) {
            addMenuRow(root, currentSite.useLan ? "切换到公网地址" : "切换到内网地址",
                    currentSite.useLan ? "当前内网" : "当前公网", () -> {
                        currentSite.useLan = !currentSite.useLan;
                        currentSite.lastUrl = "";
                        store.upsertSite(currentSite);
                        applySiteConfig(currentSite);
                        loadUrl(currentSite.getActiveBaseUrl());
                    }, dialog, false);
        }
        addMenuRow(root, "刷新当前页", "", () -> { if (webView != null) webView.reload(); }, dialog, false);
        addMenuRow(root, "回到首页", "", () -> {
            if (currentSite != null) {
                currentSite.lastUrl = currentSite.getActiveBaseUrl();
                store.upsertSite(currentSite);
                loadUrl(currentSite.getActiveBaseUrl());
            }
        }, dialog, false);
        addMenuRow(root, "书签", currentSite != null && !currentSite.bookmarks.isEmpty()
                ? currentSite.bookmarks.size() + " 个" : "", this::showBookmarksDialog, dialog, false);
        if (webView != null && webView.canGoForward()) {
            addMenuRow(root, "前进 ›", "", () -> webView.goForward(), dialog, false);
        }

        addSectionHeader(root, "常用工具");
        addMenuRow(root, "复制当前链接", "", () -> {
            String cur = webView != null ? webView.getUrl() : "";
            if (!TextUtils.isEmpty(cur)) {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("url", cur));
                    Toast.makeText(this, "已复制当前链接", Toast.LENGTH_SHORT).show();
                }
            }
        }, dialog, false);
        addMenuRow(root, "在系统浏览器打开", "", () -> {
            String cur = webView != null ? webView.getUrl() : "";
            if (!TextUtils.isEmpty(cur)) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(cur)));
                } catch (ActivityNotFoundException ignored) {
                }
            }
        }, dialog, false);

        addSectionHeader(root, "系统");
        addMenuRow(root, "设置", "外观 · 站点 · 安全 · 更新", this::showSettingsHomeDialog, dialog, false);

        dialog.show();
    }

    // ==================== 分类设置页 ====================

    private void showSettingsHomeDialog() {
        Dialog dialog = new Dialog(this, dialogTheme());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = createSheetContainer(dialog, "设置");

        addSectionHeader(root, "外观与显示");
        addMenuRow(root, "主题", store.getThemeLabel(), this::showThemePickerDialog, dialog, false);
        addMenuRow(root, "隐藏通知栏（沉浸全屏）", store.isImmersive() ? "已开启" : "已关闭", () -> {
            store.setImmersive(!store.isImmersive());
            applyImmersiveMode();
            showSettingsHomeDialog();
        }, dialog, false);
        addMenuRow(root, "顶栏自动隐藏", store.isAutoHideTopBar() ? "已开启" : "已关闭", () -> {
            store.setAutoHideTopBar(!store.isAutoHideTopBar());
            applyGlobalFlags();
            showSettingsHomeDialog();
        }, dialog, false);
        addMenuRow(root, "屏幕常亮", store.isKeepScreenOn() ? "已开启" : "已关闭", () -> {
            store.setKeepScreenOn(!store.isKeepScreenOn());
            applyGlobalFlags();
            showSettingsHomeDialog();
        }, dialog, false);

        addSectionHeader(root, "当前站点");
        addMenuRow(root, "编辑站点信息", "网址 / 内网 / Token / CSS",
                () -> showSiteEditorDialog(currentSite, false), dialog, false);
        addMenuRow(root, "网页缩放比例", (currentSite != null ? currentSite.zoomPercent : 100) + "%",
                this::showZoomDialog, dialog, false);
        addMenuRow(root, "浏览器标识（UA）", (currentSite != null && currentSite.desktopUa) ? "电脑版" : "手机版", () -> {
            if (currentSite == null) return;
            currentSite.desktopUa = !currentSite.desktopUa;
            store.upsertSite(currentSite);
            applySiteConfig(currentSite);
            if (webView != null) webView.reload();
            showSettingsHomeDialog();
        }, dialog, false);
        addMenuRow(root, "解除文字选择限制", (currentSite != null && currentSite.forceSelectText) ? "已开启" : "已关闭", () -> {
            if (currentSite == null) return;
            currentSite.forceSelectText = !currentSite.forceSelectText;
            store.upsertSite(currentSite);
            if (webView != null) injectSiteEnhancements(webView);
            showSettingsHomeDialog();
        }, dialog, false);
        addMenuRow(root, "紧凑群聊顶栏", (currentSite != null && currentSite.compactChatHeader) ? "已开启" : "已关闭", () -> {
            if (currentSite == null) return;
            currentSite.compactChatHeader = !currentSite.compactChatHeader;
            store.upsertSite(currentSite);
            if (webView != null) webView.reload();
            showSettingsHomeDialog();
        }, dialog, false);
        addMenuRow(root, "退出当前站点 / 重新登录", "", this::showLogoutConfirmDialog, dialog, true);

        addSectionHeader(root, "后台保活");
        addMenuRow(root, "后台常驻保活", store.isKeepAliveEnabled() ? "已开启" : "已关闭", () -> {
            store.setKeepAliveEnabled(!store.isKeepAliveEnabled());
            syncKeepAliveService();
            Toast.makeText(this, store.isKeepAliveEnabled()
                    ? "已开启后台保活" : "已关闭后台保活", Toast.LENGTH_SHORT).show();
            showSettingsHomeDialog();
        }, dialog, false);
        addMenuRow(root, "忽略电池优化", isIgnoringBatteryOptimizations() ? "已放行" : "点此放行",
                this::requestIgnoreBatteryOptimizations, dialog, false);
        addMenuRow(root, "系统后台权限设置", "允许自启动/后台活动",
                this::openAppDetailsSettings, dialog, false);

        addSectionHeader(root, "安全与诊断");
        addMenuRow(root, "应用锁（指纹/密码）", store.isAppLockEnabled() ? "已开启" : "已关闭", () -> {
            store.setAppLockEnabled(!store.isAppLockEnabled());
            Toast.makeText(this, store.isAppLockEnabled()
                    ? "已开启应用锁" : "已关闭应用锁", Toast.LENGTH_SHORT).show();
            showSettingsHomeDialog();
        }, dialog, false);
        addMenuRow(root, "调试日志", debugLogs.size() + " 条", this::showDebugLogDialog, dialog, false);

        addSectionHeader(root, "关于");
        addMenuRow(root, "关于与检查更新", "v" + getVersionName(), this::showAboutDialog, dialog, false);

        dialog.show();
    }

    private void showThemePickerDialog() {
        String[] labels = new String[]{"跟随系统（默认）", "浅色（白）", "深色（黑）"};
        int checked = store.getThemeMode();
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("选择主题")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    store.setThemeMode(which);
                    applyTheme();
                    applyImmersiveMode();
                    d.dismiss();
                    Toast.makeText(this, "已切换为：" + labels[which], Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void syncKeepAliveService() {
        if (store.isKeepAliveEnabled()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY_PERMISSION);
            }
            KeepAliveService.start(this);
        } else {
            KeepAliveService.stop(this);
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        }
        return true;
    }

    private void requestIgnoreBatteryOptimizations() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        openAppDetailsSettings();
    }

    private void openAppDetailsSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Exception ignored) {
        }
    }

    private String getVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "1.1.0";
        }
    }

    private void showAboutDialog() {
        String msg = "应用名称：MuseConnect\n"
                + "当前版本：v" + getVersionName() + "\n"
                + "项目仓库：github.com/jabenjay/museconnectApk\n"
                + "说明：超轻量零第三方依赖全屏 WebView 外壳，支持多站点切换、内/公网双地址、图片放大预览、页面持久化与自动检查更新。";
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("关于与更新")
                .setMessage(msg)
                .setPositiveButton("检查更新", (d, w) -> UpdateChecker.check(this, true))
                .setNeutralButton("打开仓库", (d, w) -> {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW,
                                Uri.parse("https://github.com/jabenjay/museconnectApk")));
                    } catch (ActivityNotFoundException ignored) {
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    // ==================== 站点切换与编辑 ====================

    private void showSiteSwitcherDialog() {
        List<SiteConfig> sites = store.loadSites();
        List<String> labels = new ArrayList<>();
        for (SiteConfig s : sites) {
            String prefix = (currentSite != null && s.id.equals(currentSite.id)) ? "✓ " : "   ";
            String tag = s.hasDualUrls() ? (s.useLan ? " [内网]" : " [公网]") : "";
            labels.add(prefix + s.getDisplayName() + tag);
        }
        labels.add("+ 添加新站点");
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("切换站点")
                .setItems(labels.toArray(new String[0]), (dialog, which) -> {
                    if (which == sites.size()) {
                        showSiteEditorDialog(null, false);
                    } else {
                        switchToSite(sites.get(which));
                    }
                })
                .setNeutralButton("管理当前站点", (d, w) -> {
                    if (currentSite != null) {
                        showSiteEditorDialog(currentSite, false);
                    }
                })
                .show();
    }

    private void switchToSite(SiteConfig site) {
        if (site == null) return;
        saveCurrentWebUrlToSite();
        currentSite = site;
        store.setActiveSiteId(site.id);
        applySiteConfig(site);
        setTopBarVisible(true);
        if (webView != null) {
            webView.clearHistory();
        }
        loadUrl(getStartUrlForSite(site));
    }

    private void showSiteEditorDialog(SiteConfig existing, boolean required) {
        final boolean isNew = (existing == null);
        final SiteConfig target = isNew ? new SiteConfig() : existing;

        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(12), pad, dp(12));
        scroll.addView(box);

        EditText nameInput = addLabeledInput(box, "站点名称", "MuseConnect", target.name,
                InputType.TYPE_CLASS_TEXT, false);
        EditText urlInput = addLabeledInput(box, "主地址（公网或默认地址）", "https://example.com 或 http://192.168.1.10:8080",
                target.url, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        EditText lanInput = addLabeledInput(box, "备用内网地址（可选）",
                "http://192.168.1.10:8080", target.lanUrl,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        EditText tokenInput = addLabeledInput(box, "管理员 Token（可选，自动填入登录框）",
                "留空则手动登录", target.token,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, false);
        EditText bgInput = addLabeledInput(box, "自定义网页底色（可选 HEX，留空跟随主题）", "留空跟随系统/主题",
                target.bgColor, InputType.TYPE_CLASS_TEXT, false);
        EditText cssInput = addLabeledInput(box, "自定义注入 CSS（可选）",
                "footer, .banner { display: none !important; }", target.customCss,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);

        CheckBox sslBox = new CheckBox(this);
        sslBox.setText("信任自签名 HTTPS 证书");
        sslBox.setChecked(target.ignoreSsl);
        box.addView(sslBox);

        CheckBox deskBox = new CheckBox(this);
        deskBox.setText("默认使用电脑版 UA");
        deskBox.setChecked(target.desktopUa);
        box.addView(deskBox);

        CheckBox selBox = new CheckBox(this);
        selBox.setText("强制允许长按选择/复制文字");
        selBox.setChecked(target.forceSelectText);
        box.addView(selBox);

        if (!isNew && !required) {
            View sep = new View(this);
            sep.setBackgroundColor(colorDivider());
            LinearLayout.LayoutParams sepLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1
            );
            sepLp.topMargin = dp(12);
            sepLp.bottomMargin = dp(10);
            box.addView(sep, sepLp);

            Button logoutBtn = new Button(this);
            logoutBtn.setText("退出此站点 / 重新登录");
            logoutBtn.setAllCaps(false);
            logoutBtn.setTextColor(Color.WHITE);
            logoutBtn.setBackgroundColor(Color.parseColor("#B91C1C"));
            box.addView(logoutBtn, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
            ));

            Button delBtn = new Button(this);
            delBtn.setText("删除此站点");
            delBtn.setAllCaps(false);
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
            );
            delLp.topMargin = dp(8);
            box.addView(delBtn, delLp);

            AlertDialog dialog = new AlertDialog.Builder(this, dialogTheme())
                    .setTitle("编辑站点")
                    .setView(scroll)
                    .setPositiveButton("保存并打开", null)
                    .setNegativeButton("取消", null)
                    .create();
            logoutBtn.setOnClickListener(v -> {
                dialog.dismiss();
                showLogoutConfirmDialog();
            });
            delBtn.setOnClickListener(v -> {
                dialog.dismiss();
                store.deleteSite(target.id);
                currentSite = store.getActiveSite();
                if (currentSite == null) {
                    showSiteEditorDialog(null, true);
                } else {
                    applySiteConfig(currentSite);
                    loadUrl(getStartUrlForSite(currentSite));
                }
            });
            showSaveDialog(dialog, target, nameInput, urlInput, lanInput, tokenInput, bgInput, cssInput, sslBox, deskBox, selBox);
            return;
        }

        AlertDialog.Builder b = new AlertDialog.Builder(this, dialogTheme())
                .setTitle(isNew ? "添加站点" : "编辑站点")
                .setView(scroll)
                .setCancelable(!required)
                .setPositiveButton("保存并打开", null);
        if (!required) {
            b.setNegativeButton("取消", null);
        }
        showSaveDialog(b.create(), target, nameInput, urlInput, lanInput, tokenInput, bgInput, cssInput, sslBox, deskBox, selBox);
    }

    private void showSaveDialog(AlertDialog dialog, SiteConfig target,
                                EditText nameInput, EditText urlInput, EditText lanInput,
                                EditText tokenInput, EditText bgInput, EditText cssInput,
                                CheckBox sslBox, CheckBox deskBox, CheckBox selBox) {
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String mainUrl = normalizeUrl(urlInput.getText().toString().trim());
            String lanUrl = normalizeUrl(lanInput.getText().toString().trim());
            if (TextUtils.isEmpty(mainUrl) && TextUtils.isEmpty(lanUrl)) {
                urlInput.setError("请至少输入一个有效网址");
                return;
            }
            String oldBase = target.getActiveBaseUrl();
            String nm = nameInput.getText().toString().trim();
            if (TextUtils.isEmpty(nm)) {
                String fallback = !TextUtils.isEmpty(mainUrl) ? mainUrl : lanUrl;
                nm = Uri.parse(fallback).getHost();
            }
            target.name = nm;
            target.url = mainUrl;
            target.lanUrl = lanUrl;
            if (TextUtils.isEmpty(target.lanUrl)) target.useLan = false;
            target.token = tokenInput.getText().toString().trim();
            target.bgColor = bgInput.getText().toString().trim();
            target.customCss = cssInput.getText().toString().trim();
            target.ignoreSsl = sslBox.isChecked();
            target.desktopUa = deskBox.isChecked();
            target.forceSelectText = selBox.isChecked();
            if (!target.getActiveBaseUrl().equals(oldBase)) {
                target.lastUrl = "";
            }
            store.upsertSite(target);
            store.setActiveSiteId(target.id);
            currentSite = target;
            applySiteConfig(target);
            loadUrl(target.getActiveBaseUrl());
            dialog.dismiss();
        });
    }

    private EditText addLabeledInput(LinearLayout parent, String label, String hint,
                                     String value, int inputType, boolean multiLine) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(8);
        parent.addView(tv, lp);

        EditText et = new EditText(this);
        et.setHint(hint);
        et.setText(value != null ? value : "");
        et.setInputType(inputType);
        et.setSingleLine(!multiLine);
        if (multiLine) {
            et.setMinLines(2);
            et.setMaxLines(5);
        }
        parent.addView(et);
        return et;
    }

    // ==================== 书签 / 历史 / 缩放 / 日志 / 退出 ====================

    private void showBookmarksDialog() {
        if (currentSite == null) return;
        List<String> labels = new ArrayList<>();
        labels.add("+ 收藏当前页面");
        for (SiteConfig.Bookmark b : currentSite.bookmarks) {
            labels.add(b.title);
        }
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("常用页面书签")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        addCurrentPageBookmark();
                    } else {
                        SiteConfig.Bookmark b = currentSite.bookmarks.get(which - 1);
                        new AlertDialog.Builder(this, dialogTheme())
                                .setTitle(b.title)
                                .setMessage(b.url)
                                .setPositiveButton("打开", (dd, ww) -> loadUrl(b.url))
                                .setNegativeButton("删除", (dd, ww) -> {
                                    currentSite.bookmarks.remove(which - 1);
                                    store.upsertSite(currentSite);
                                    Toast.makeText(this, "已删除书签", Toast.LENGTH_SHORT).show();
                                })
                                .setNeutralButton("取消", null)
                                .show();
                    }
                })
                .show();
    }

    private void addCurrentPageBookmark() {
        if (currentSite == null || webView == null) return;
        String curUrl = webView.getUrl();
        if (TextUtils.isEmpty(curUrl)) return;
        EditText titleInput = new EditText(this);
        titleInput.setSingleLine(true);
        String defaultTitle = webView.getTitle();
        titleInput.setText(!TextUtils.isEmpty(defaultTitle) ? defaultTitle : curUrl);
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("收藏当前页面")
                .setView(titleInput)
                .setPositiveButton("保存", (d, w) -> {
                    String t = titleInput.getText().toString().trim();
                    currentSite.bookmarks.add(new SiteConfig.Bookmark(TextUtils.isEmpty(t) ? curUrl : t, curUrl));
                    store.upsertSite(currentSite);
                    Toast.makeText(this, "已加入书签", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showHistoryDialog() {
        if (webView == null) return;
        WebBackForwardList list = webView.copyBackForwardList();
        if (list == null || list.getSize() == 0) {
            Toast.makeText(this, "暂无浏览历史", Toast.LENGTH_SHORT).show();
            return;
        }
        int curIdx = list.getCurrentIndex();
        List<String> labels = new ArrayList<>();
        final List<Integer> offsets = new ArrayList<>();
        for (int i = list.getSize() - 1; i >= 0; i--) {
            WebHistoryItem item = list.getItemAtIndex(i);
            String mark = (i == curIdx) ? "● " : "   ";
            String t = !TextUtils.isEmpty(item.getTitle()) ? item.getTitle() : item.getUrl();
            labels.add(mark + t);
            offsets.add(i - curIdx);
        }
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("浏览历史")
                .setItems(labels.toArray(new String[0]), (d, which) -> {
                    int step = offsets.get(which);
                    if (step != 0 && webView.canGoBackOrForward(step)) {
                        webView.goBackOrForward(step);
                    }
                })
                .show();
    }

    private void showZoomDialog() {
        if (currentSite == null) return;
        final int[] levels = new int[]{75, 85, 100, 115, 130, 150};
        String[] labels = new String[]{"75%", "85%", "100%（默认）", "115%", "130%", "150%"};
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("网页缩放比例")
                .setItems(labels, (d, which) -> {
                    currentSite.zoomPercent = levels[which];
                    store.upsertSite(currentSite);
                    applySiteConfig(currentSite);
                    Toast.makeText(this, "已设为 " + levels[which] + "%", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private void showDebugLogDialog() {
        String content;
        if (debugLogs.isEmpty()) {
            content = "暂无报错或警告日志。";
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = debugLogs.size() - 1; i >= 0; i--) {
                sb.append(debugLogs.get(i)).append("\n");
            }
            content = sb.toString();
        }
        ScrollView scroll = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        int pad = dp(16);
        tv.setPadding(pad, pad, pad, pad);
        scroll.addView(tv);

        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("调试日志")
                .setView(scroll)
                .setPositiveButton("复制全部", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("logs", content));
                        Toast.makeText(this, "已复制日志", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("清空", (d, w) -> debugLogs.clear())
                .setNegativeButton("关闭", null)
                .show();
    }

    private void appendLog(String tag, String msg) {
        String line = "[" + logTimeFmt.format(new Date()) + "] " + tag + ": " + msg;
        if (debugLogs.size() >= MAX_LOG_ENTRIES) {
            debugLogs.remove(0);
        }
        debugLogs.add(line);
    }

    private void showLogoutConfirmDialog() {
        String[] choices = new String[]{
                "仅退出登录（保留当前网址，重新登录）",
                "清空当前站点网址与登录状态（重新输入网站）"
        };
        new AlertDialog.Builder(this, dialogTheme())
                .setTitle("退出当前站点")
                .setItems(choices, (dialog, which) -> clearWebSession(which == 1))
                .setNegativeButton("取消", null)
                .show();
    }

    private void clearWebSession(boolean resetServerUrl) {
        CookieManager cm = CookieManager.getInstance();
        cm.removeAllCookies(null);
        cm.flush();
        WebStorage.getInstance().deleteAllData();
        if (webView != null) {
            webView.clearCache(true);
            webView.clearHistory();
            webView.loadUrl("about:blank");
        }
        if (currentSite != null) {
            currentSite.lastUrl = "";
            if (resetServerUrl) {
                currentSite.url = "";
                currentSite.lanUrl = "";
                currentSite.token = "";
                store.deleteSite(currentSite.id);
                currentSite = store.getActiveSite();
            } else {
                store.upsertSite(currentSite);
            }
        }
        if (currentSite == null || TextUtils.isEmpty(currentSite.getActiveBaseUrl())) {
            Toast.makeText(this, "已退出并清空网址，请重新设置", Toast.LENGTH_SHORT).show();
            showSiteEditorDialog(null, true);
        } else {
            Toast.makeText(this, "已退出登录，正在重新加载", Toast.LENGTH_SHORT).show();
            applySiteConfig(currentSite);
            loadUrl(currentSite.getActiveBaseUrl());
        }
    }

    // ==================== 指纹 / 应用锁 ====================

    private void maybePromptUnlock() {
        if (!store.isAppLockEnabled() || !appNeedsUnlock || unlockInProgress) {
            return;
        }
        unlockInProgress = true;
        if (webView != null) webView.setVisibility(View.INVISIBLE);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            BiometricPrompt prompt = new BiometricPrompt.Builder(this)
                    .setTitle("解锁 MuseConnect")
                    .setSubtitle("请验证身份以继续访问控制台")
                    .setNegativeButton("退出", getMainExecutor(), (d, w) -> {
                        unlockInProgress = false;
                        finish();
                    })
                    .build();
            prompt.authenticate(new CancellationSignal(), getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            appNeedsUnlock = false;
                            unlockInProgress = false;
                            if (webView != null) webView.setVisibility(View.VISIBLE);
                        }

                        @Override
                        public void onAuthenticationError(int errorCode, CharSequence errString) {
                            unlockInProgress = false;
                            if (webView != null) webView.setVisibility(View.VISIBLE);
                            if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS
                                    || errorCode == BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT) {
                                appNeedsUnlock = false;
                                Toast.makeText(MainActivity.this, "设备未录入生物识别，已跳过", Toast.LENGTH_SHORT).show();
                            } else {
                                finish();
                            }
                        }
                    });
        } else {
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isDeviceSecure()) {
                Intent i = km.createConfirmDeviceCredentialIntent("解锁 MuseConnect", "请验证锁屏密码");
                if (i != null) {
                    startActivityForResult(i, REQ_CREDENTIAL_LOCK);
                    return;
                }
            }
            appNeedsUnlock = false;
            unlockInProgress = false;
            if (webView != null) webView.setVisibility(View.VISIBLE);
        }
    }

    // ==================== URL & 生命周期辅助 ====================

    private String normalizeUrl(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        String url = raw;
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "http://" + url;
        }
        Uri uri = Uri.parse(url);
        return TextUtils.isEmpty(uri.getHost()) ? "" : url;
    }

    private String getActiveSiteHost() {
        if (currentSite == null) return "";
        String base = currentSite.getActiveBaseUrl();
        return TextUtils.isEmpty(base) ? "" : Uri.parse(base).getHost();
    }

    private String getStartUrlForSite(SiteConfig site) {
        if (site == null) return "";
        if (!TextUtils.isEmpty(site.lastUrl) && isSameHost(site.lastUrl, site.getActiveBaseUrl())) {
            return site.lastUrl;
        }
        return site.getActiveBaseUrl();
    }

    private boolean isSameHost(String urlA, String urlB) {
        if (TextUtils.isEmpty(urlA) || TextUtils.isEmpty(urlB)) return false;
        Uri a = Uri.parse(urlA);
        Uri b = Uri.parse(urlB);
        String s = a.getScheme();
        if (!"http".equalsIgnoreCase(s) && !"https".equalsIgnoreCase(s)) return false;
        return !TextUtils.isEmpty(a.getHost()) && a.getHost().equalsIgnoreCase(b.getHost());
    }

    private void saveLastUrlIfMatchesCurrentSite(String url) {
        if (currentSite == null || TextUtils.isEmpty(url)) return;
        if (isSameHost(url, currentSite.getActiveBaseUrl())) {
            if (!url.equals(currentSite.lastUrl)) {
                currentSite.lastUrl = url;
                store.upsertSite(currentSite);
            }
        }
    }

    private void saveCurrentWebUrlToSite() {
        if (webView != null) {
            saveLastUrlIfMatchesCurrentSite(webView.getUrl());
        }
    }

    private void loadUrl(String url) {
        if (webView != null && !TextUtils.isEmpty(url)) {
            webView.loadUrl(url);
        }
    }

    private int parseColorSafe(String hex, int fallback) {
        try {
            return Color.parseColor(hex);
        } catch (Exception e) {
            return fallback;
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            applyImmersiveMode();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (wasStoppedInBackground && store.isAppLockEnabled()) {
            appNeedsUnlock = true;
            wasStoppedInBackground = false;
        }
        if (webView != null) {
            webView.onResume();
            webView.resumeTimers();
        }
        maybePromptUnlock();
    }

    @Override
    protected void onPause() {
        saveCurrentWebUrlToSite();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onStop() {
        saveCurrentWebUrlToSite();
        wasStoppedInBackground = true;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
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
        } else if (requestCode == REQ_CREDENTIAL_LOCK) {
            unlockInProgress = false;
            if (resultCode == Activity.RESULT_OK) {
                appNeedsUnlock = false;
                if (webView != null) webView.setVisibility(View.VISIBLE);
            } else {
                finish();
            }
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
            showMenuDialog();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPressMs < 1800) {
            moveTaskToBack(true);
        } else {
            lastBackPressMs = now;
            Toast.makeText(this, "再按一次返回后台（保持连接）", Toast.LENGTH_SHORT).show();
        }
    }

    private class ImageBridge {
        @JavascriptInterface
        public void openImage(String url) {
            if (TextUtils.isEmpty(url)) return;
            runOnUiThread(() -> openImageViewer(url));
        }
    }

    private void openImageViewer(String url) {
        if (isFinishing() || isDestroyed() || TextUtils.isEmpty(url)) return;
        String ua = webView != null ? webView.getSettings().getUserAgentString() : "";
        String referer = webView != null ? webView.getUrl() : (currentSite != null ? currentSite.getActiveBaseUrl() : "");
        boolean ignoreSsl = currentSite != null && currentSite.ignoreSsl;
        new ImageViewerDialog(this, url, ua, referer, ignoreSsl).show();
    }

    private boolean isImageUrl(String url) {
        if (TextUtils.isEmpty(url)) return false;
        Uri uri = Uri.parse(url);
        String path = uri.getPath();
        if (TextUtils.isEmpty(path)) return false;
        String lower = path.toLowerCase();
        return lower.endsWith(".webp") || lower.endsWith(".png")
                || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".gif") || lower.endsWith(".bmp")
                || lower.endsWith(".avif") || lower.endsWith(".heic");
    }

    private boolean isImageDownload(String url, String mimetype, String contentDisposition) {
        if (!TextUtils.isEmpty(mimetype) && mimetype.toLowerCase().startsWith("image/")) {
            return true;
        }
        if (isImageUrl(url)) return true;
        if (!TextUtils.isEmpty(contentDisposition)) {
            String lower = contentDisposition.toLowerCase();
            return lower.contains(".webp") || lower.contains(".png")
                    || lower.contains(".jpg") || lower.contains(".jpeg")
                    || lower.contains(".gif") || lower.contains(".avif");
        }
        return false;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

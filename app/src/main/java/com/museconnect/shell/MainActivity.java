package com.museconnect.shell;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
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
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import org.json.JSONArray;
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
    private TextView siteTitleView;
    private TextView netBadgeView;
    private ImageView menuBtnView;
    private WebView webView;
    private ProgressBar progressBar;
    private View revealBarStrip;
    private boolean topBarFusedHidden = false;
    private FrameLayout splashOverlay;
    private View splashIconBadge;
    private android.animation.ObjectAnimator splashPulseX;
    private android.animation.ObjectAnimator splashPulseY;
    private boolean splashDismissed = false;
    private boolean splashDismissScheduled = false;
    private long splashShownAt = 0L;
    private String pendingRestoreUrl = null;
    private boolean restoreUrlAttempted = false;
    private String lastWebThemeLabel = "";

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
            dismissSplashNow();
            showSiteEditorDialog(null, true);
        } else {
            if (!TextUtils.isEmpty(currentSite.lastUrl)) {
                pendingRestoreUrl = currentSite.lastUrl;
            }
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
        return TgUi.card(isDarkTheme());
    }

    private int colorBackground() {
        return TgUi.bg(isDarkTheme());
    }

    private int colorDivider() {
        return TgUi.divider(isDarkTheme());
    }

    private int colorTextPrimary() {
        return TgUi.textPrimary(isDarkTheme());
    }

    private int colorTextSecondary() {
        return TgUi.textSecondary(isDarkTheme());
    }

    private int colorAccent() {
        return TgUi.accent(isDarkTheme());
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

        // 精简顶栏：左侧对称留白、中间站点切换、右侧三横杠菜单图标
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(4), 0, dp(4), 0);
        topBar.setVisibility(View.GONE);
        rootLayout.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(44)
        ));

        View leftSpacer = new View(this);
        topBar.addView(leftSpacer, new LinearLayout.LayoutParams(
                dp(44),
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

        menuBtnView = new ImageView(this);
        menuBtnView.setImageResource(R.drawable.ic_menu_bars);
        menuBtnView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        menuBtnView.setPadding(dp(9), dp(9), dp(9), dp(9));
        menuBtnView.setContentDescription("菜单");
        menuBtnView.setOnClickListener(v -> showMenuDialog());
        topBar.addView(menuBtnView, new LinearLayout.LayoutParams(
                dp(44),
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        topBarDivider = new View(this);
        topBarDivider.setVisibility(View.GONE);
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

        webView = new WebView(this) {
            @Override
            protected void onWindowVisibilityChanged(int visibility) {
                if (visibility != View.VISIBLE
                        && store != null
                        && store.isKeepAliveEnabled()
                        && !isFinishing()
                        && !isDestroyed()) {
                    super.onWindowVisibilityChanged(View.VISIBLE);
                    return;
                }
                super.onWindowVisibilityChanged(visibility);
            }
        };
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

        FrameLayout outer = new FrameLayout(this);
        outer.addView(rootLayout, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        boolean dark = isDarkTheme();
        splashOverlay = new FrameLayout(this);
        splashOverlay.setBackgroundColor(TgUi.bg(dark));
        splashOverlay.setClickable(true);
        splashOverlay.setFocusable(true);

        LinearLayout splashCenter = new LinearLayout(this);
        splashCenter.setOrientation(LinearLayout.VERTICAL);
        splashCenter.setGravity(Gravity.CENTER_HORIZONTAL);

        FrameLayout iconCard = new FrameLayout(this);
        iconCard.setBackground(TgUi.roundRect(Color.parseColor("#0F766E"), dp(22), Color.TRANSPARENT, 0));
        ImageView iconImg = new ImageView(this);
        iconImg.setImageResource(R.drawable.ic_launcher_foreground);
        iconImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iconCard.addView(iconImg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        splashIconBadge = iconCard;
        splashCenter.addView(iconCard, new LinearLayout.LayoutParams(dp(76), dp(76)));

        TextView splashTitle = new TextView(this);
        splashTitle.setText("MuseConnect");
        splashTitle.setTextSize(17);
        splashTitle.setTypeface(null, Typeface.BOLD);
        splashTitle.setTextColor(TgUi.textPrimary(dark));
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.topMargin = dp(16);
        splashCenter.addView(splashTitle, stLp);

        ProgressBar splashSpinner = new ProgressBar(this);
        splashSpinner.setIndeterminate(true);
        splashSpinner.setIndeterminateTintList(
                android.content.res.ColorStateList.valueOf(TgUi.accent(dark)));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(dp(22), dp(22));
        spLp.topMargin = dp(20);
        splashCenter.addView(splashSpinner, spLp);

        FrameLayout.LayoutParams scLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        );
        splashOverlay.addView(splashCenter, scLp);

        outer.addView(splashOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));

        splashShownAt = android.os.SystemClock.elapsedRealtime();
        startSplashPulse();
        // 兜底：最多 6.5 秒后自动收起启动动画，防止断网或异常地址卡住
        if (splashOverlay != null) {
            splashOverlay.postDelayed(this::dismissSplashNow, 6500L);
        }

        setContentView(outer);
    }

    private static final String[] WEB_THEME_NAMES = new String[]{
            "青苔翠", "靛蓝深空", "极光紫鸢", "暖砂琥珀", "石墨极简", "绯霞玫瑰"
    };
    private static final String[] WEB_THEME_DARK_HEX = new String[]{
            "#00A884", "#3B82F6", "#8774E1", "#F59E0B", "#9CA3AF", "#EC4899"
    };
    private static final String[] WEB_THEME_LIGHT_HEX = new String[]{
            "#059669", "#2563EB", "#7C3AED", "#D97706", "#4B5563", "#DB2777"
    };

    private int getWebThemeIndex(String name) {
        if (name != null) {
            for (int i = 0; i < WEB_THEME_NAMES.length; i++) {
                if (WEB_THEME_NAMES[i].equals(name)) return i;
            }
        }
        return 0; // 默认青苔翠
    }

    private void syncThemeAccent() {
        int idx = getWebThemeIndex(store.getWebThemeColor());
        TgUi.setCustomAccent(
                Color.parseColor(WEB_THEME_DARK_HEX[idx]),
                Color.parseColor(WEB_THEME_LIGHT_HEX[idx])
        );
    }

    private void applyWebAccentCss() {
        if (webView == null) return;
        boolean dark = isDarkTheme();
        int idx = getWebThemeIndex(store.getWebThemeColor());
        String hex = dark ? WEB_THEME_DARK_HEX[idx] : WEB_THEME_LIGHT_HEX[idx];
        String css = ""
                + ":root{--tg-accent:" + hex + "!important;--accent:" + hex + "!important;}"
                + ".chat-message-own .chat-bubble,.gc-message-own .gc-bubble,.message-own .bubble{"
                + "background:" + hex + "!important;color:#FFFFFF!important;}"
                + ".chat-message-own .chat-bubble a,.gc-message-own .gc-bubble a{color:#FFFFFF!important;text-decoration:underline!important;}"
                + ".gc-send-button,.chat-send-button,.chat-composer button[type=submit],.gc-composer-box button[type=submit]{"
                + "background:" + hex + "!important;color:#FFFFFF!important;}"
                + ".gc-composer-box:focus-within,.chat-composer:focus-within{border-color:" + hex + "!important;}";
        String esc = css.replace("\\", "\\\\").replace("'", "\\'").replace("\n", "");
        webView.evaluateJavascript(
                "(function(){try{"
                        + "var id='__muse_accent_override';"
                        + "var el=document.getElementById(id);"
                        + "if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}"
                        + "el.textContent='" + esc + "';"
                        + "}catch(e){}})();",
                null
        );
    }

    private void applyTheme() {
        syncThemeAccent();
        boolean dark = isDarkTheme();
        int surface = colorSurface();
        int bg = colorBackground();
        int text = colorTextPrimary();
        int accent = colorAccent();

        if (topBar != null) topBar.setBackgroundColor(surface);
        if (topBarDivider != null) topBarDivider.setBackgroundColor(colorDivider());
        if (siteTitleView != null) siteTitleView.setTextColor(text);
        if (menuBtnView != null) menuBtnView.setColorFilter(text);
        if (netBadgeView != null) {
            netBadgeView.setTextColor(accent);
            netBadgeView.setBackground(TgUi.roundRect(TgUi.accentSoft(dark), dp(999), Color.TRANSPARENT, 0));
        }
        if (progressBar != null) {
            progressBar.setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
            progressBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.TRANSPARENT));
        }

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
        applyWebAccentCss();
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
        webView.addJavascriptInterface(new ShellBridge(), "MuseShell");

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setVerticalScrollBarEnabled(false);
        webView.setHorizontalScrollBarEnabled(false);

        webView.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (true) return; // 原生顶栏已永久移除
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
                    boolean dark = isDarkTheme();
                    TgUi.Sheet dlg = TgUi.createCenterDialog(MainActivity.this, dark, "SSL 证书提示", false);
                    TgUi.addDialogMessage(dlg.content, dark, "当前服务器证书未受系统信任，是否继续访问？");
                    Button cancelBtn = TgUi.createPillButton(MainActivity.this, dark, "取消", TgUi.BTN_NEUTRAL);
                    cancelBtn.setOnClickListener(v -> { dlg.dismiss(); handler.cancel(); });
                    Button okBtn = TgUi.createPillButton(MainActivity.this, dark, "继续访问", TgUi.BTN_DANGER);
                    okBtn.setOnClickListener(v -> { dlg.dismiss(); handler.proceed(); });
                    TgUi.addFooterButton(dlg, cancelBtn, 0f, 0);
                    TgUi.addFooterButton(dlg, okBtn, 0f, 8);
                    dlg.show();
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
                    progressBar.setProgress(100);
                    progressBar.animate().alpha(0f).setDuration(220)
                            .withEndAction(() -> {
                                progressBar.setVisibility(View.GONE);
                                progressBar.setAlpha(1f);
                            }).start();
                } else {
                    progressBar.animate().cancel();
                    progressBar.setAlpha(1f);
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
        setTopBarVisible(false);
    }

    private void setTopBarVisible(boolean visible) {
        // 原生顶栏已永久隐藏/移除，始终保持 GONE
        if (topBar != null) topBar.setVisibility(View.GONE);
        if (topBarDivider != null) topBarDivider.setVisibility(View.GONE);
        if (revealBarStrip != null) revealBarStrip.setVisibility(View.GONE);
    }

    private void startSplashPulse() {
        if (splashIconBadge == null || splashDismissed) return;
        splashPulseX = android.animation.ObjectAnimator.ofFloat(splashIconBadge, "scaleX", 1f, 1.07f, 1f);
        splashPulseY = android.animation.ObjectAnimator.ofFloat(splashIconBadge, "scaleY", 1f, 1.07f, 1f);
        android.animation.ObjectAnimator sx = splashPulseX;
        android.animation.ObjectAnimator sy = splashPulseY;
        sx.setDuration(1100);
        sy.setDuration(1100);
        sx.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        sy.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        sx.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        sy.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        sx.start();
        sy.start();
    }

    private void scheduleDismissSplash() {
        if (splashDismissed || splashDismissScheduled || splashOverlay == null) return;
        splashDismissScheduled = true;
        long elapsed = android.os.SystemClock.elapsedRealtime() - splashShownAt;
        long minHold = 550L;
        long delay = Math.max(220L, minHold - elapsed);
        splashOverlay.postDelayed(this::dismissSplashNow, delay);
    }

    private void dismissSplashNow() {
        if (splashDismissed || splashOverlay == null) return;
        splashDismissed = true;
        if (splashPulseX != null) { splashPulseX.cancel(); splashPulseX = null; }
        if (splashPulseY != null) { splashPulseY.cancel(); splashPulseY = null; }
        final FrameLayout overlay = splashOverlay;
        overlay.animate()
                .alpha(0f)
                .scaleX(1.04f)
                .scaleY(1.04f)
                .setDuration(260)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f))
                .withEndAction(() -> {
                    overlay.setVisibility(View.GONE);
                    overlay.setClickable(false);
                    overlay.setFocusable(false);
                })
                .start();
    }

    private void setTopBarFusedHidden(boolean fused) {
        if (fused && !splashDismissed) {
            // 若自动登录后跳回了根路径，趁启动动画遮挡时直接跳回上次退出前的页面
            if (!restoreUrlAttempted && !TextUtils.isEmpty(pendingRestoreUrl) && webView != null) {
                String cur = webView.getUrl();
                if (!TextUtils.isEmpty(cur) && !cur.equals(pendingRestoreUrl)) {
                    String base = currentSite != null ? currentSite.getActiveBaseUrl() : "";
                    String curNorm = cur.replaceAll("/+$", "");
                    String baseNorm = base.replaceAll("/+$", "");
                    if (curNorm.equals(baseNorm) || curNorm.equals(baseNorm + "/#") || curNorm.equals(baseNorm + "/overview")) {
                        restoreUrlAttempted = true;
                        webView.loadUrl(pendingRestoreUrl);
                        return;
                    }
                }
                restoreUrlAttempted = true;
            }
            scheduleDismissSplash();
        }
        if (topBarFusedHidden == fused) return;
        topBarFusedHidden = fused;
        if (fused) {
            setTopBarVisible(false);
        } else {
            setTopBarVisible(true);
        }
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
                    + "if(!el){el=document.createElement('style');el.id=id;var p=document.head||document.documentElement;if(p)p.appendChild(el);else return;}"
                    + "el.textContent='" + escapedCss + "';"
                    + "})();";
            view.evaluateJavascript(js, null);
        }
        if (currentSite.compactChatHeader) {
            injectCompactChatHeader(view);
        }
    }

    /**
     * 基于 MuseConnect 完整官方源码类名（console.css / chat.css / group-chat.css）与
     * Telegram Web A 官方设计令牌（Ajaxy/telegram-tt DESIGN.md / Message.scss / _variables.scss / _composer-primitives.scss），
     * 将整个 App 所有页面（总览、对话台、群聊、审批、设置、日志、抽屉、弹窗、登录页）统一重构为完整 Telegram 风格，
     * 并把「切换站点」与「App 菜单」无缝融合进网页顶栏（非控制台登录页自动恢复原生顶栏兜底）。
     */
    private void injectCompactChatHeader(WebView view) {
        String css = ""
                + "@media (max-width: 900px) {"
                /* 全局 Telegram Web A 官方色板与基础变量映射（自动联动全站 13 个页面） */
                + ":root{"
                + "--tg-wall:#e6ece6;"
                + "--tg-wall-dot:rgba(74,142,58,0.12);"
                + "--tg-bar:#FFFFFF;"
                + "--tg-surface-sec:#F4F4F5;"
                + "--tg-border:#DADCE0;"
                + "--tg-border-input:#DADCE0;"
                + "--tg-bubble-in:#FFFFFF;"
                + "--tg-bubble-in-fg:#000000;"
                + "--tg-bubble-out:#E1FFC7;"
                + "--tg-bubble-out-fg:#000000;"
                + "--tg-meta:#707579;"
                + "--tg-meta-own:rgba(63,140,0,0.8);"
                + "--tg-pill:rgba(0,0,0,0.25);"
                + "--tg-pill-fg:#FFFFFF;"
                + "--tg-composer-bg:#FFFFFF;"
                + "--tg-accent:#3390EC;"
                + "--tg-shadow:0 1px 2px rgba(114,114,114,0.25);"
                + "--primary:#3390EC!important;"
                + "--ring:#3390EC!important;"
                + "--selected:rgba(51,144,236,0.12)!important;"
                + "--selected-border:rgba(51,144,236,0.28)!important;"
                + "--border:#DADCE0!important;"
                + "--border-strong:#C4C9CE!important;"
                + "--radius-xl:14px!important;"
                + "--radius-nested:10px!important;"
                + "}"
                + "html.dark,body.dark,[data-theme='dark'],[data-mode='dark']{"
                + "--tg-wall:#0F0F0F;"
                + "--tg-wall-dot:rgba(72,87,97,0.22);"
                + "--tg-bar:#212121;"
                + "--tg-surface-sec:#0F0F0F;"
                + "--tg-border:#303030;"
                + "--tg-border-input:#5B5B5A;"
                + "--tg-bubble-in:#212121;"
                + "--tg-bubble-in-fg:#FFFFFF;"
                + "--tg-bubble-out:#766AC8;"
                + "--tg-bubble-out-fg:#FFFFFF;"
                + "--tg-meta:#AAAAAA;"
                + "--tg-meta-own:rgba(255,255,255,0.65);"
                + "--tg-pill:rgba(0,0,0,0.50);"
                + "--tg-pill-fg:#FFFFFF;"
                + "--tg-composer-bg:#212121;"
                + "--tg-accent:#8774E1;"
                + "--tg-shadow:0 1px 2px rgba(16,16,16,0.61);"
                + "--primary:#8774E1!important;"
                + "--ring:#8774E1!important;"
                + "--selected:rgba(135,116,225,0.22)!important;"
                + "--selected-border:rgba(135,116,225,0.38)!important;"
                + "--border:#303030!important;"
                + "--border-strong:#5B5B5A!important;"
                + "}"
                /* 1. 全局控制台顶栏 (.topbar) */
                + ".topbar,[data-muse-topbar='1']{"
                + "flex:0 0 42px!important;min-height:42px!important;height:42px!important;"
                + "padding:0 8px!important;gap:6px!important;"
                + "background:var(--tg-bar)!important;border-bottom:0.5px solid var(--tg-border)!important;"
                + "}"
                + ".topbar-start,.topbar-end{gap:6px!important;}"
                + ".topbar .mobile-menu{width:30px!important;height:30px!important;margin-left:0!important;border-radius:999px!important;}"
                + ".topbar .breadcrumb-page,.topbar h1,[data-muse-topbar='1'] h1,[data-muse-topbar='1'] h2{"
                + "font-size:14px!important;font-weight:650!important;line-height:1.2!important;color:var(--tg-bubble-in-fg)!important;"
                + "}"
                + ".topbar button,[data-muse-topbar='1'] button{min-height:28px!important;height:28px!important;border-radius:999px!important;}"
                + ".topbar svg,[data-muse-topbar='1'] svg{width:16px!important;height:16px!important;}"
                /* 2. 全局侧栏抽屉 (.sidebar / .nav-drawer / .chat-drawer) */
                + ".sidebar,.nav-drawer,.chat-drawer{"
                + "background:var(--tg-bar)!important;padding:12px 10px!important;"
                + "}"
                + ".main-nav{gap:4px!important;margin-top:10px!important;}"
                + ".main-nav a{"
                + "min-height:36px!important;padding:5px 10px!important;font-size:13px!important;"
                + "border-radius:10px!important;border:0!important;"
                + "}"
                + ".main-nav a[aria-current='page']{"
                + "background:var(--selected)!important;color:var(--tg-accent)!important;font-weight:650!important;border:0!important;"
                + "}"
                + ".nav-footer .logout{height:34px!important;border-radius:10px!important;font-size:13px!important;}"
                + ".main-nav a,.chat-tree [role='treeitem'],.topbar button,.gc-icon-button,.gc-send,.action-button{transition:background-color .16s ease,opacity .16s ease,transform .14s ease!important;}"
                + ".session-create .session-create-button{"
                + "height:36px!important;border-radius:12px!important;font-size:13px!important;"
                + "background:var(--tg-surface-sec)!important;border:0.5px solid var(--tg-border)!important;"
                + "}"
                + ".session-filter{"
                + "border-radius:999px!important;padding:0 12px!important;background:var(--tg-surface-sec)!important;"
                + "border:0.5px solid var(--tg-border)!important;"
                + "}"
                + ".session-filter input{height:34px!important;font-size:13px!important;}"
                + ".chat-tree [role='treeitem']{"
                + "min-height:38px!important;border-radius:12px!important;border:0!important;font-size:13px!important;"
                + "}"
                + ".chat-tree [role='treeitem'][aria-selected='true']{"
                + "background:var(--selected)!important;color:var(--tg-accent)!important;font-weight:650!important;border:0!important;"
                + "}"
                /* 3. 全局业务页面 (.page / .panel / .settings-card / .info-card / .gate-card) */
                + ".page{"
                + "padding:12px 10px 22px!important;background:var(--tg-surface-sec)!important;font-size:13px!important;"
                + "}"
                + ".page h1{font-size:17px!important;font-weight:700!important;line-height:1.25!important;}"
                + ".page h2{font-size:14.5px!important;font-weight:650!important;line-height:1.3!important;}"
                + ".page h3{font-size:13.5px!important;font-weight:600!important;line-height:1.35!important;}"
                + ".page p,.page li,.page label{font-size:13px!important;line-height:1.45!important;}"
                + ".panel,.settings-card,.info-card,.error-boundary-card,.gate-card,.empty-state{"
                + "border-radius:14px!important;background:var(--tg-bar)!important;"
                + "border:0.5px solid var(--tg-border)!important;box-shadow:var(--tg-shadow)!important;"
                + "}"
                + ".info-card{padding:10px 12px!important;}"
                + ".settings-card{gap:12px!important;padding:12px 14px!important;}"
                + ".page .action-button,.conversation .action-button{"
                + "border-radius:12px!important;min-height:32px!important;font-size:12.5px!important;font-weight:650!important;"
                + "}"
                + ".status-badge{border-radius:999px!important;font-size:11px!important;padding:2px 8px!important;}"
                + ".select-trigger,.select-content,.menu-surface{border-radius:12px!important;}"
                + ".select-item{border-radius:8px!important;font-size:13px!important;}"
                + ".page input:not([type='checkbox']):not([type='radio']),.page select{"
                + "font-size:13px!important;min-height:34px!important;border-radius:10px!important;"
                + "border-color:var(--tg-border-input)!important;"
                + "}"
                + ".page textarea{font-size:13px!important;border-radius:12px!important;border-color:var(--tg-border-input)!important;}"
                + ".page table{font-size:12px!important;}"
                + ".page th,.page td{padding:5px 7px!important;}"
                + ".page pre,.page code{font-size:11.5px!important;}"
                /* 4. 对话台 (chat.css 官方类名) —— 完全 Telegram 化 */
                + ".conversation-header{"
                + "flex-wrap:nowrap!important;min-height:40px!important;height:40px!important;"
                + "padding:0 8px!important;gap:6px!important;"
                + "background:var(--tg-bar)!important;border-bottom:0.5px solid var(--tg-border)!important;"
                + "}"
                + ".conversation-heading{gap:5px!important;min-width:0!important;flex:1 1 0px!important;}"
                + ".conversation-heading h1{"
                + "font-size:13.5px!important;font-weight:650!important;color:var(--tg-bubble-in-fg)!important;"
                + "}"
                + ".conversation-actions{gap:4px!important;flex:0 0 auto!important;flex-wrap:nowrap!important;align-items:center!important;}"
                + ".conversation-actions button,.conversation-actions .select-trigger,.conversation .mobile-sessions{"
                + "width:auto!important;min-width:28px!important;max-width:none!important;"
                + "min-height:28px!important;height:28px!important;padding:0 9px!important;"
                + "white-space:nowrap!important;flex:0 0 auto!important;flex-wrap:nowrap!important;"
                + "display:inline-flex!important;align-items:center!important;justify-content:center!important;gap:3px!important;"
                + "border-radius:999px!important;font-size:12px!important;line-height:1!important;"
                + "}"
                + ".conversation-actions button *,.conversation-actions .select-trigger *{white-space:nowrap!important;}"
                + ".conversation .refresh-messages,.conversation-actions .refresh-messages{"
                + "width:28px!important;min-width:28px!important;height:28px!important;padding:0!important;border-radius:999px!important;"
                + "}"
                + ".conversation .mobile-sessions{"
                + "width:auto!important;min-width:auto!important;height:28px!important;padding:0 10px!important;"
                + "border-radius:999px!important;white-space:nowrap!important;flex:0 0 auto!important;"
                + "display:inline-flex!important;align-items:center!important;justify-content:center!important;gap:3px!important;"
                + "}"
                + ".conversation-header svg{width:16px!important;height:16px!important;}"
                + ".chat-viewport,.gc-viewport{"
                + "background-color:var(--tg-wall)!important;"
                + "background-image:radial-gradient(var(--tg-wall-dot) 1px,transparent 1px)!important;"
                + "background-size:20px 20px!important;"
                + "}"
                + ".chat-timeline{gap:6px!important;padding:10px 8px 12px!important;}"
                + ".chat-date{"
                + "align-self:center!important;justify-content:center!important;gap:0!important;margin:4px 0 8px!important;"
                + "padding:2px 10px!important;border-radius:999px!important;font-size:11px!important;font-weight:600!important;"
                + "background:var(--tg-pill)!important;color:var(--tg-pill-fg)!important;"
                + "}"
                + ".chat-date::before,.chat-date::after{display:none!important;}"
                + ".chat-message{align-items:flex-end!important;gap:6px!important;}"
                + ".message-avatar,.system-avatar{width:28px!important;height:28px!important;border-radius:999px!important;}"
                + ".message-main{display:flex!important;flex-direction:column!important;align-items:flex-start!important;max-width:86%!important;}"
                + ".chat-message-own .message-main{align-items:flex-end!important;max-width:88%!important;}"
                + ".message-meta{gap:2px 6px!important;margin-bottom:2px!important;padding-inline:2px!important;font-size:11px!important;color:var(--tg-meta)!important;}"
                + ".chat-message-own .message-meta{color:var(--tg-meta-own)!important;}"
                + ".message-actions{gap:0!important;}"
                + ".message-actions button{width:24px!important;height:24px!important;border-radius:999px!important;opacity:0.72!important;}"
                + ".chat-bubble{"
                + "width:fit-content!important;max-width:100%!important;min-width:0!important;align-self:flex-start!important;"
                + "padding:6px 10px 7px!important;border:0!important;border-radius:15px 15px 15px 6px!important;"
                + "background:var(--tg-bubble-in)!important;color:var(--tg-bubble-in-fg)!important;"
                + "box-shadow:var(--tg-shadow)!important;"
                + "}"
                + ".chat-message-own .chat-bubble{"
                + "width:fit-content!important;max-width:100%!important;min-width:0!important;align-self:flex-end!important;"
                + "padding:6px 11px 7px!important;border:0!important;border-radius:15px 15px 6px 15px!important;"
                + "background:var(--tg-bubble-out)!important;color:var(--tg-bubble-out-fg)!important;"
                + "box-shadow:var(--tg-shadow)!important;"
                + "}"
                + ".chat-message-own .chat-bubble .chat-bubble-content,"
                + ".chat-message-own .chat-bubble :not(pre):not(code):not(button):not(svg):not(path):not([class*='file']):not([class*='attach']):not([class*='download']){"
                + "background:transparent!important;background-color:transparent!important;border:0!important;box-shadow:none!important;"
                + "color:var(--tg-bubble-out-fg)!important;"
                + "}"
                + ".chat-bubble .chat-bubble-content{"
                + "background:transparent!important;background-color:transparent!important;border:0!important;box-shadow:none!important;"
                + "padding:0!important;margin:0!important;font-size:14.5px!important;line-height:1.45!important;"
                + "}"
                + ".chat-message-own .chat-bubble p,.chat-message-own .chat-bubble-content p,.chat-bubble-content p{margin:0!important;padding:0!important;}"
                + ".chat-message-own .message-main>div:not(.message-meta):not(.message-actions):not(.chat-bubble){background:transparent!important;border:0!important;box-shadow:none!important;}"
                + ".chat-commentary .chat-bubble-content{color:var(--tg-meta)!important;font-size:13px!important;}"
                + ".composer-foot{"
                + "padding:6px 8px max(8px,env(safe-area-inset-bottom))!important;"
                + "background:var(--tg-wall)!important;border-top:0!important;"
                + "}"
                + ".composer-width .chat-composer{"
                + "display:flex!important;flex-direction:row!important;flex-wrap:nowrap!important;"
                + "align-items:center!important;gap:4px!important;"
                + "min-height:46px!important;padding:4px 4px 4px 8px!important;border-radius:24px!important;"
                + "border:0.5px solid var(--tg-border-input)!important;"
                + "background:var(--tg-composer-bg)!important;box-shadow:var(--tg-shadow)!important;"
                + "}"
                + ".composer-width .chat-composer textarea{flex:1 1 0px!important;min-width:0!important;}"
                + ".composer-width .chat-composer .composer-actions,.composer-width .chat-composer .composer-row{display:contents!important;}"
                + ".composer-width .chat-composer .add-attachment{order:-1!important;flex:0 0 auto!important;}"
                + ".composer-width .chat-composer button[type='submit'],.composer-width .chat-composer button[aria-label*='发送']{order:2!important;flex:0 0 auto!important;}"
                + ".composer-width .chat-composer:focus-within{"
                + "border-color:var(--tg-accent)!important;box-shadow:0 0 0 1px var(--tg-accent),var(--tg-shadow)!important;"
                + "}"
                + ".chat-composer .add-attachment{width:34px!important;height:34px!important;border-radius:999px!important;align-self:center!important;}"
                + ".chat-composer textarea{padding:6px 4px!important;margin:0!important;min-height:36px!important;max-height:120px!important;font-size:15px!important;line-height:24px!important;box-sizing:border-box!important;align-self:center!important;color:var(--tg-bubble-in-fg)!important;}"
                + ".chat-composer textarea:placeholder-shown{height:36px!important;min-height:36px!important;max-height:36px!important;padding:6px 4px!important;overflow:hidden!important;}"
                + ".chat-composer textarea::placeholder{font-size:12.5px!important;white-space:nowrap!important;overflow:hidden!important;text-overflow:ellipsis!important;line-height:24px!important;}"
                + ".chat-composer button[type='submit'],.chat-composer button[aria-label*='发送']{"
                + "width:40px!important;height:40px!important;border-radius:999px!important;"
                + "background:var(--tg-accent)!important;color:#FFFFFF!important;border:0!important;"
                + "}"
                + ".chat-composer button[type='submit'] svg,.chat-composer button[aria-label*='发送'] svg{"
                + "color:#FFFFFF!important;stroke:#FFFFFF!important;"
                + "}"
                + ".thinking-row,.gc-thinking-row{"
                + "align-self:flex-start!important;padding:3px 10px!important;border-radius:999px!important;"
                + "background:var(--tg-bubble-in)!important;color:var(--tg-meta)!important;box-shadow:var(--tg-shadow)!important;"
                + "}"
                /* 5. 群聊页 (group-chat.css 官方类名) —— 单排顶栏 + 实时连接内联 + 气泡 + 胶囊输入 */
                + ".gc-header{"
                + "flex-wrap:nowrap!important;gap:6px!important;min-height:40px!important;height:40px!important;"
                + "padding:0 8px!important;background:var(--tg-bar)!important;"
                + "border-bottom:0.5px solid var(--tg-border)!important;"
                + "}"
                + ".gc-heading{flex:1 1 0px!important;min-width:0!important;flex-wrap:nowrap!important;gap:5px!important;}"
                + ".gc-heading h1{font-size:13.5px!important;font-weight:650!important;flex:0 1 auto!important;color:var(--tg-bubble-in-fg)!important;"
                + "overflow:hidden!important;text-overflow:ellipsis!important;white-space:nowrap!important;}"
                + ".gc-member-chips{display:none!important;}"
                + ".gc-head-actions{flex:0 0 auto!important;flex-wrap:nowrap!important;gap:3px!important;}"
                + ".gc-quick-mode>span{display:none!important;}"
                + ".gc-quick-mode .gc-select{"
                + "width:auto!important;max-width:104px!important;min-height:26px!important;height:26px!important;"
                + "padding:1px 7px!important;font-size:11.5px!important;line-height:1.2!important;"
                + "border-radius:999px!important;border:0.5px solid var(--tg-border)!important;"
                + "background:var(--tg-composer-bg)!important;color:var(--tg-bubble-in-fg)!important;"
                + "}"
                + ".gc-icon-button,.gc-mobile-groups{width:28px!important;min-width:28px!important;height:28px!important;padding:0!important;flex:0 0 auto!important;border-radius:999px!important;color:var(--tg-meta)!important;display:inline-flex!important;align-items:center!important;justify-content:center!important;}"
                + ".gc-icon-button svg,.gc-mobile-groups svg{width:16px!important;height:16px!important;}"
                + ".gc-stop-button{display:none!important;}"
                + ".gc-stream-status{"
                + "display:inline-flex!important;align-items:center!important;gap:4px!important;flex:0 0 auto!important;"
                + "padding:0!important;margin:0!important;font-size:11px!important;white-space:nowrap!important;"
                + "line-height:1.2!important;background:transparent!important;border:0!important;color:var(--tg-meta)!important;"
                + "}"
                + ".gc-stream-dot{width:5px!important;height:5px!important;}"
                + ".gc-timeline{gap:6px!important;padding:10px 8px 12px!important;}"
                + ".gc-message-entry{gap:6px!important;}"
                + ".gc-date{"
                + "align-self:center!important;justify-content:center!important;gap:0!important;margin:4px 0!important;"
                + "padding:2px 10px!important;border-radius:999px!important;font-size:11px!important;font-weight:600!important;"
                + "background:var(--tg-pill)!important;color:var(--tg-pill-fg)!important;"
                + "}"
                + ".gc-date::before,.gc-date::after{display:none!important;}"
                + ".gc-system span{"
                + "padding:2px 10px!important;border-radius:999px!important;font-size:11px!important;"
                + "background:var(--tg-pill)!important;color:var(--tg-pill-fg)!important;"
                + "}"
                + ".gc-message{align-items:flex-end!important;gap:6px!important;}"
                + ".gc-message-main{display:flex!important;flex-direction:column!important;align-items:flex-start!important;max-width:86%!important;}"
                + ".gc-message-own .gc-message-main{align-items:flex-end!important;max-width:88%!important;}"
                + ".gc-message-meta{gap:2px 6px!important;margin-bottom:2px!important;padding-inline:2px!important;font-size:11px!important;color:var(--tg-meta)!important;}"
                + ".gc-message-own .gc-message-meta{color:var(--tg-meta-own)!important;}"
                + ".gc-message-actions{gap:0!important;}"
                + ".gc-message-actions button{width:24px!important;height:24px!important;border-radius:999px!important;opacity:0.72!important;}"
                + ".gc-bubble{"
                + "width:fit-content!important;max-width:100%!important;min-width:0!important;align-self:flex-start!important;"
                + "padding:5px 10px 6px!important;line-height:1.45!important;border:0!important;"
                + "border-radius:15px 15px 15px 6px!important;"
                + "background:var(--tg-bubble-in)!important;color:var(--tg-bubble-in-fg)!important;"
                + "box-shadow:var(--tg-shadow)!important;"
                + "}"
                + ".gc-message-own .gc-bubble{"
                + "width:fit-content!important;max-width:100%!important;min-width:0!important;align-self:flex-end!important;"
                + "border:0!important;border-radius:15px 15px 6px 15px!important;"
                + "background:var(--tg-bubble-out)!important;color:var(--tg-bubble-out-fg)!important;"
                + "box-shadow:var(--tg-shadow)!important;"
                + "}"
                + ".gc-message-im .gc-bubble{"
                + "border:0!important;background:var(--tg-bubble-in)!important;color:var(--tg-bubble-in-fg)!important;"
                + "box-shadow:var(--tg-shadow)!important;"
                + "}"
                + ".gc-markdown{font-size:14.5px!important;}"
                + ".gc-markdown>*+*{margin-top:4px!important;}"
                + ".gc-markdown pre{border-radius:10px!important;}"
                + ".gc-composer{"
                + "padding:6px 8px max(8px,env(safe-area-inset-bottom))!important;"
                + "background:var(--tg-wall)!important;border-top:0!important;"
                + "}"
                + ".gc-composer-box{"
                + "align-items:center!important;gap:4px!important;min-height:48px!important;"
                + "padding:4px 4px 4px 8px!important;border-radius:24px!important;"
                + "border:0.5px solid var(--tg-border-input)!important;"
                + "background:var(--tg-composer-bg)!important;box-shadow:var(--tg-shadow)!important;"
                + "}"
                + ".gc-composer-box:focus-within{border-color:var(--tg-accent)!important;box-shadow:0 0 0 1px var(--tg-accent),var(--tg-shadow)!important;}"
                + ".gc-composer-box button{align-self:center!important;display:inline-flex!important;align-items:center!important;justify-content:center!important;}"
                + ".gc-composer-input{"
                + "padding:6px 4px!important;margin:0!important;min-height:36px!important;font-size:15px!important;line-height:24px!important;max-height:120px!important;"
                + "box-sizing:border-box!important;align-self:center!important;color:var(--tg-bubble-in-fg)!important;"
                + "}"
                + ".gc-composer-input:placeholder-shown{height:36px!important;min-height:36px!important;max-height:36px!important;padding:6px 4px!important;overflow:hidden!important;}"
                + ".gc-composer-input::placeholder{font-size:12.5px!important;white-space:nowrap!important;overflow:hidden!important;text-overflow:ellipsis!important;line-height:24px!important;}"
                + ".gc-send{"
                + "width:40px!important;height:40px!important;border-radius:999px!important;"
                + "background:var(--tg-accent)!important;color:#FFFFFF!important;border:0!important;"
                + "}"
                + ".gc-send svg{color:#FFFFFF!important;stroke:#FFFFFF!important;}"
                + ".gc-composer-note{display:none!important;}"
                + ".gc-draft-files{padding:0 4px!important;margin-bottom:5px!important;}"
                + ".gc-mention-popover{border-radius:14px!important;left:8px!important;right:8px!important;}"
                + ".gc-mention-option{flex-wrap:nowrap!important;min-height:36px!important;padding:5px 8px!important;gap:8px!important;}"
                + ".gc-mention-option>*:not(small){flex:0 0 auto!important;white-space:nowrap!important;}"
                + ".gc-mention-option small{flex:1 1 0px!important;min-width:0!important;overflow:hidden!important;text-overflow:ellipsis!important;white-space:nowrap!important;text-align:right!important;}"
                + ".gc-backdrop,.gc-drawer-backdrop,.gc-overlay,.chat-backdrop,.chat-drawer-backdrop,.drawer-backdrop,.nav-backdrop,.sidebar-backdrop,.mobile-backdrop,.scrim,[class*='backdrop'],[class*='scrim']{background:transparent!important;background-color:transparent!important;backdrop-filter:none!important;-webkit-backdrop-filter:none!important;}"
                + "dialog::backdrop{background:transparent!important;backdrop-filter:none!important;}"
                + ".topbar-end button[aria-label*='深色'],.topbar-end button[aria-label*='浅色'],.topbar-end button[aria-label*='亮色'],.topbar-end button[aria-label*='暗色'],.topbar-end button[aria-label*='夜间'],.topbar-end button[aria-label*='日间'],.topbar-end button[title*='深色'],.topbar-end button[title*='浅色'],.topbar-end button[title*='亮色'],.topbar-end button[title*='暗色'],.topbar-end button[aria-label*='dark' i],.topbar-end button[aria-label*='light' i],.topbar-end button[title*='dark' i],.topbar-end button[title*='light' i]{display:none!important;}"
                + "}";
        String js = "(function(){"
                + "var id='muse-telegram-theme';"
                + "var el=document.getElementById(id);"
                + "if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}"
                + "var target=\"" + css + "\";"
                + "if(el.textContent!==target){el.textContent=target;}"
                + "function mkIconBtn(id,label,paths,cb){"
                + "  var b=document.getElementById(id);"
                + "  if(b) return b;"
                + "  b=document.createElement('button');"
                + "  b.id=id; b.type='button'; b.setAttribute('aria-label',label); b.title=label;"
                + "  b.style.cssText='display:inline-flex;align-items:center;justify-content:center;flex:0 0 auto;width:28px;height:28px;padding:0;margin:0;border:0;border-radius:999px;background:transparent;color:var(--tg-meta,#707579);cursor:pointer;';"
                + "  var svg=document.createElementNS('http://www.w3.org/2000/svg','svg');"
                + "  svg.setAttribute('viewBox','0 0 24 24'); svg.setAttribute('width','16'); svg.setAttribute('height','16');"
                + "  svg.setAttribute('fill','none'); svg.setAttribute('stroke','currentColor');"
                + "  svg.setAttribute('stroke-width','2'); svg.setAttribute('stroke-linecap','round'); svg.setAttribute('stroke-linejoin','round');"
                + "  for(var i=0;i<paths.length;i++){"
                + "    var p=document.createElementNS('http://www.w3.org/2000/svg',paths[i][0]);"
                + "    for(var k in paths[i][1]){ p.setAttribute(k, paths[i][1][k]); }"
                + "    svg.appendChild(p);"
                + "  }"
                + "  b.appendChild(svg);"
                + "  b.addEventListener('click',function(e){ e.stopPropagation(); e.preventDefault(); cb(); });"
                + "  return b;"
                + "}"
                + "function findGlobalTopBar(gcHeader){"
                + "  var direct=document.querySelector('.topbar');"
                + "  if(direct) return direct;"
                + "  var cands=document.querySelectorAll('header,[role=banner]');"
                + "  var best=null, bestTop=9999;"
                + "  for(var i=0;i<cands.length;i++){"
                + "    var c=cands[i];"
                + "    if(gcHeader && (c===gcHeader || c.contains(gcHeader) || gcHeader.contains(c))) continue;"
                + "    if(c.classList && (c.classList.contains('gc-header') || c.classList.contains('conversation-header'))) continue;"
                + "    var r=c.getBoundingClientRect();"
                + "    if(r.width>=window.innerWidth*0.75 && r.height>=32 && r.height<=84 && r.top>=-4 && r.top<=28){"
                + "      if(r.top<bestTop){ bestTop=r.top; best=c; }"
                + "    }"
                + "  }"
                + "  return best;"
                + "}"
                + "function findRightContainer(bar){"
                + "  if(!bar) return null;"
                + "  if(bar.getAttribute('data-muse-topbar')!=='1'){ bar.setAttribute('data-muse-topbar','1'); }"
                + "  var end=bar.querySelector('.topbar-end');"
                + "  if(end) return end;"
                + "  var btns=bar.querySelectorAll('button,a,[role=button]');"
                + "  var rightmost=null, maxR=-1;"
                + "  for(var j=0;j<btns.length;j++){"
                + "    var bj=btns[j];"
                + "    if(bj.id==='muse-native-menu-btn' || bj.id==='muse-native-site-btn') continue;"
                + "    var br=bj.getBoundingClientRect();"
                + "    if(br.width>0 && br.right>maxR){ maxR=br.right; rightmost=bj; }"
                + "  }"
                + "  return (rightmost && rightmost.parentElement) ? rightmost.parentElement : bar;"
                + "}"
                + "function syncButtons(){"
                + "  if(!window.MuseShell) return;"
                + "  var gcHeader=document.querySelector('.gc-header');"
                + "  var gcActions=document.querySelector('.gc-head-actions');"
                + "  var globalBar=findGlobalTopBar(gcHeader);"
                + "  var topRight=findRightContainer(globalBar);"
                + "  if(!topRight && !gcActions){"
                + "    window.MuseShell.setFused(false);"
                + "    return;"
                + "  }"
                + "  var siteBtn=mkIconBtn('muse-native-site-btn','切换站点',["
                + "    ['circle',{cx:'12',cy:'12',r:'9'}],"
                + "    ['path',{d:'M3.6 9h16.8M3.6 15h16.8'}],"
                + "    ['path',{d:'M12 3a14 14 0 0 0 0 18M12 3a14 14 0 0 1 0 18'}]"
                + "  ],function(){ window.MuseShell.openSiteSwitcher(); });"
                + "  var menuBtn=mkIconBtn('muse-native-menu-btn','App 菜单',["
                + "    ['circle',{cx:'12',cy:'5',r:'1.5',fill:'currentColor',stroke:'none'}],"
                + "    ['circle',{cx:'12',cy:'12',r:'1.5',fill:'currentColor',stroke:'none'}],"
                + "    ['circle',{cx:'12',cy:'19',r:'1.5',fill:'currentColor',stroke:'none'}]"
                + "  ],function(){ window.MuseShell.openMenu(); });"
                + "  var targetSiteParent=topRight || gcActions;"
                + "  var targetMenuParent=topRight || gcActions;"
                + "  if(targetSiteParent && siteBtn.parentElement!==targetSiteParent){ targetSiteParent.appendChild(siteBtn); }"
                + "  if(targetMenuParent && menuBtn.parentElement!==targetMenuParent){ targetMenuParent.appendChild(menuBtn); }"
                + "  if(targetSiteParent && targetSiteParent===targetMenuParent){ if(siteBtn.nextElementSibling!==menuBtn){ targetMenuParent.appendChild(siteBtn); targetMenuParent.appendChild(menuBtn); } }"
                + "  if(topRight){"
                + "    var tbBtns=topRight.querySelectorAll('button');"
                + "    for(var ti=0;ti<tbBtns.length;ti++){"
                + "      var btn=tbBtns[ti];"
                + "      if(btn.id==='muse-native-menu-btn' || btn.id==='muse-native-site-btn') continue;"
                + "      var lbl=((btn.getAttribute('aria-label')||'')+' '+(btn.getAttribute('title')||'')).toLowerCase();"
                + "      if(/深色|浅色|亮色|暗色|夜间|日间|dark|light/.test(lbl)){ btn.style.setProperty('display','none','important'); continue; }"
                + "      var isPalette=/palette|配色|画板/.test(lbl) || (btn.querySelectorAll('svg circle').length>=3);"
                + "      if(isPalette){"
                + "        window.__musePaletteBtn=btn;"
                + "        btn.style.setProperty('display','none','important');"
                + "        var prev=btn.previousElementSibling;"
                + "        if(prev && prev.tagName==='BUTTON' && prev.id!=='muse-native-menu-btn' && prev.id!=='muse-native-site-btn' && prev.querySelector('svg')){"
                + "          prev.style.setProperty('display','none','important');"
                + "        }"
                + "      }"
                + "    }"
                + "  }"
                + "  var vw=window.innerWidth||0, vh=window.innerHeight||0;"
                + "  if(vw>0 && vh>0){"
                + "    var divs=document.querySelectorAll('div,button,span');"
                + "    for(var di=0;di<divs.length;di++){"
                + "      var dv=divs[di];"
                + "      if(dv.children.length>0 || (dv.textContent && dv.textContent.trim().length>0)) continue;"
                + "      var cs=window.getComputedStyle(dv);"
                + "      if(cs.position!=='fixed' && cs.position!=='absolute') continue;"
                + "      if(cs.display==='none' || cs.visibility==='hidden') continue;"
                + "      var dr=dv.getBoundingClientRect();"
                + "      if(dr.width>=vw*0.8 && dr.height>=vh*0.8){"
                + "        var bg=cs.backgroundColor||'';"
                + "        if(bg && bg!=='rgba(0, 0, 0, 0)' && bg!=='transparent'){"
                + "          dv.style.setProperty('background','transparent','important');"
                + "          dv.style.setProperty('background-color','transparent','important');"
                + "          dv.style.setProperty('backdrop-filter','none','important');"
                + "          dv.style.setProperty('-webkit-backdrop-filter','none','important');"
                + "        }"
                + "      }"
                + "    }"
                + "  }"
                + "  var heading=gcHeader ? gcHeader.querySelector('.gc-heading') : null;"
                + "  var streamEl=document.querySelector('.gc-stream-status');"
                + "  if(heading && streamEl && streamEl.parentElement!==heading){ heading.appendChild(streamEl); }"
                + "  window.MuseShell.setFused(true);"
                + "}"
                + "window.__museSyncButtons=syncButtons;"
                + "function __museProbeStyle(on){"
                + "  var id='__muse_hide_probe'; var el=document.getElementById(id);"
                + "  if(on){ if(!el){ el=document.createElement('style'); el.id=id; el.textContent='.menu-surface,[role=menu],[role=listbox],[role=dialog],[data-radix-popper-content-wrapper],.select-content,.theme-popover,.palette-popover,.theme-menu,[class*=popover],[class*=palette]{opacity:0!important;visibility:hidden!important;pointer-events:none!important;transition:none!important;}'; (document.head||document.documentElement).appendChild(el); } }"
                + "  else { if(el && el.parentNode){ el.parentNode.removeChild(el); } }"
                + "}"
                + "function __museCollectMenuItems(){"
                + "  var nodes=document.querySelectorAll('[role=menuitem],[role=menuitemradio],[role=option],.menu-surface button,[data-radix-popper-content-wrapper] button,.select-content button,.select-item');"
                + "  var out=[], seen={};"
                + "  for(var i=0;i<nodes.length;i++){"
                + "    var n=nodes[i];"
                + "    if(!n || n.id==='muse-native-menu-btn' || n.id==='muse-native-site-btn') continue;"
                + "    var r=n.getBoundingClientRect();"
                + "    if(r.width<=0 || r.height<=0) continue;"
                + "    var txt=(n.textContent||'').replace(/\\s+/g,' ').trim();"
                + "    if(!txt || txt.length>40 || seen[txt]) continue;"
                + "    seen[txt]=1;"
                + "    var ac=(n.getAttribute('aria-checked')==='true')||(n.getAttribute('aria-selected')==='true')||(n.getAttribute('data-state')==='checked')||(n.className&&String(n.className).indexOf('active')>=0);"
                + "    out.push({index:i,label:txt,active:!!ac});"
                + "  }"
                + "  return out;"
                + "}"
                + "function __museCloseMenu(){ try{ document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',code:'Escape',bubbles:true})); document.body.click(); }catch(e){} }"
                + "window.__museReadPaletteOptions=function(){"
                + "  var btn=window.__musePaletteBtn;"
                + "  if(!btn){ if(window.MuseShell) window.MuseShell.onWebPaletteOptions('[]'); return; }"
                + "  __museProbeStyle(true);"
                + "  try{ btn.click(); }catch(e){}"
                + "  setTimeout(function(){"
                + "    var items=[];"
                + "    try{ items=__museCollectMenuItems(); }catch(e){}"
                + "    __museCloseMenu();"
                + "    setTimeout(function(){ __museProbeStyle(false); },80);"
                + "    if(window.MuseShell) window.MuseShell.onWebPaletteOptions(JSON.stringify(items));"
                + "  },90);"
                + "};"
                + "window.__museSelectPaletteOption=function(targetLabel){"
                + "  var btn=window.__musePaletteBtn;"
                + "  if(!btn){ return; }"
                + "  __museProbeStyle(true);"
                + "  try{ btn.click(); }catch(e){}"
                + "  setTimeout(function(){"
                + "    var nodes=document.querySelectorAll('button,[role=button],[role=menuitem],[role=menuitemradio],[role=option],[role=radio],.select-item');"
                + "    for(var i=0;i<nodes.length;i++){"
                + "      var n=nodes[i];"
                + "      if(!n || n===btn || n.id==='muse-native-menu-btn' || n.id==='muse-native-site-btn') continue;"
                + "      var txt=(n.textContent||'').replace(/\\s+/g,' ').trim();"
                + "      if(txt===targetLabel){ try{ n.click(); }catch(e){} break; }"
                + "    }"
                + "    try{ document.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape',code:'Escape',bubbles:true})); }catch(e){}"
                + "    try{ if(btn && btn.getAttribute('aria-expanded')==='true') btn.click(); }catch(e){}"
                + "    setTimeout(function(){"
                + "      try{ if(btn && btn.getAttribute('aria-expanded')==='true') btn.click(); }catch(e){}"
                + "      try{ document.body.dispatchEvent(new MouseEvent('mousedown',{bubbles:true})); document.body.click(); }catch(e){}"
                + "      __museProbeStyle(false);"
                + "      var isDark=document.documentElement.classList.contains('dark') || (document.body && document.body.classList.contains('dark')) || document.documentElement.getAttribute('data-theme')==='dark';"
                + "      if(window.MuseShell) window.MuseShell.onWebThemeApplied(targetLabel, !!isDark);"
                + "    },100);"
                + "  },70);"
                + "};"
                + "syncButtons();"
                + "if(!window.__museFuseObserver){"
                + "  window.__museFuseObserver=true;"
                + "  var fp=false;"
                + "  var mo=new MutationObserver(function(){"
                + "    if(fp) return; fp=true;"
                + "    setTimeout(function(){ fp=false; if(window.__museSyncButtons) window.__museSyncButtons(); }, 180);"
                + "  });"
                + "  mo.observe(document.body||document.documentElement,{childList:true,subtree:true});"
                + "}"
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
                + "function isLoginScreen(){"
                + "  if(document.querySelector('.gc-header,[data-muse-topbar=\"1\"]')) return false;"
                + "  var txt=(document.body && document.body.innerText) ? document.body.innerText : '';"
                + "  if(txt.indexOf('管理员 Token')===-1 && txt.indexOf('管理员Token')===-1) return false;"
                + "  return !!findSubmitBtn();"
                + "}"
                + "function findInput(){"
                + "  var labels=document.querySelectorAll('label,div,span,p');"
                + "  for(var i=0;i<labels.length;i++){"
                + "    var t=(labels[i].innerText||'').trim();"
                + "    if(t==='管理员 Token'||t==='管理员Token'){"
                + "      var p=labels[i].parentElement;"
                + "      for(var k=0;k<3 && p;k++){"
                + "        var inp=p.querySelector('input[type=\"password\"],input[type=\"text\"],input:not([type])');"
                + "        if(inp) return inp;"
                + "        p=p.parentElement;"
                + "      }"
                + "    }"
                + "  }"
                + "  return document.querySelector('input[type=\"password\"]');"
                + "}"
                + "function findSubmitBtn(){"
                + "  var btns=document.querySelectorAll('button');"
                + "  for(var i=0;i<btns.length;i++){"
                + "    var bt=(btns[i].innerText||'').trim();"
                + "    if(bt.indexOf('进入控制台')!==-1 || bt==='登录' || bt==='登入' || /^sign\\s*in$|^log\\s*in$/i.test(bt)){"
                + "      return btns[i];"
                + "    }"
                + "  }"
                + "  return null;"
                + "}"
                + "function attempt(){"
                + "  if(window.__museAutoLoginDone) return true;"
                + "  if(!isLoginScreen()) return false;"
                + "  var input=findInput();"
                + "  var btn=findSubmitBtn();"
                + "  if(!input || !btn) return false;"
                + "  var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;"
                + "  if(!input.value){"
                + "    input.focus();"
                + "    setter.call(input, token);"
                + "    input.dispatchEvent(new Event('input',{bubbles:true}));"
                + "    input.dispatchEvent(new Event('change',{bubbles:true}));"
                + "  }"
                + "  window.__museAutoLoginDone=true;"
                + "  setTimeout(function(){"
                + "    var b=findSubmitBtn();"
                + "    if(b && !b.disabled){ b.click(); }"
                + "  }, 150);"
                + "  return true;"
                + "}"
                + "if(attempt()) return;"
                + "var tries=0;"
                + "var timer=setInterval(function(){"
                + "  tries++;"
                + "  if(attempt() || tries>=18){ clearInterval(timer); }"
                + "}, 350);"
                + "})();";
        view.evaluateJavascript(js, null);
    }

    private void injectImageClickInterceptor(WebView view) {
        String js = "(function(){"
                + "if(window.__museImgHooked) return;"
                + "window.__museImgHooked = true;"
                + "var imgRe = /\\.(webp|png|jpe?g|gif|bmp|avif|heic)(\\?|#|$)/i;"
                + "var __museSeenMap = window.__museSeenImages || (window.__museSeenImages = {});"
                + "function __musePageKey(){ return (location.pathname||'') + (location.search||'') + (location.hash||''); }"
                + "function collectImgs(){"
                + "  var key=__musePageKey();"
                + "  var saved=__museSeenMap[key] || [];"
                + "  var list=[]; var seen={};"
                + "  var imgs=document.querySelectorAll('img');"
                + "  var domList=[];"
                + "  for(var i=0;i<imgs.length;i++){"
                + "    var im=imgs[i];"
                + "    var s=im.currentSrc||im.src||'';"
                + "    if(!s || !/^https?:\\/\\//i.test(s)) continue;"
                + "    if(/\\.svg(\\?|#|$)/i.test(s)) continue;"
                + "    if(im.complete && (im.naturalWidth<=80 || im.naturalHeight<=80)) continue;"
                + "    if(seen[s]) continue; seen[s]=1; domList.push(s);"
                + "  }"
                + "  for(var j=0;j<saved.length;j++){"
                + "    var u=saved[j];"
                + "    if(!u || seen[u]) continue;"
                + "    seen[u]=1; list.push(u);"
                + "  }"
                + "  for(var k=0;k<domList.length;k++){ list.push(domList[k]); }"
                + "  if(list.length>400){ list=list.slice(list.length-400); }"
                + "  __museSeenMap[key]=list;"
                + "  try{ localStorage.setItem('__muse_seen_imgs_'+key, JSON.stringify(list)); }catch(e){}"
                + "  return list;"
                + "}"
                + "if(!window.__museAutoHistoryInstalled){"
                + "  window.__museAutoHistoryInstalled=true;"
                + "  var __histBusy=false; var __histCount=0; var __lastKey=__musePageKey();"
                + "  try{ var _raw=localStorage.getItem('__muse_seen_imgs_'+__lastKey); if(_raw){ __museSeenMap[__lastKey]=JSON.parse(_raw)||[]; } }catch(e){}"
                + "  function findLoadMoreBtn(){"
                + "    var btns=document.querySelectorAll('button,a,[role=button]');"
                + "    for(var i=0;i<btns.length;i++){"
                + "      var b=btns[i];"
                + "      if(!b || b.disabled) continue;"
                + "      var t=(b.textContent||'').replace(/\\s+/g,' ').trim();"
                + "      if(/加载更早|更早消息|查看更多|历史消息|Load earlier|Load more/i.test(t)){"
                + "        var r=b.getBoundingClientRect();"
                + "        if(r.width>0 && r.height>0) return b;"
                + "      }"
                + "    }"
                + "    return null;"
                + "  }"
                + "  function findScrollBox(btn){"
                + "    var el=btn ? btn.parentElement : null;"
                + "    while(el && el!==document.body){"
                + "      var st=getComputedStyle(el);"
                + "      if((st.overflowY==='auto'||st.overflowY==='scroll') && el.scrollHeight>el.clientHeight+10) return el;"
                + "      el=el.parentElement;"
                + "    }"
                + "    return document.scrollingElement || document.documentElement;"
                + "  }"
                + "  function tryAutoExpand(force){"
                + "    var curKey=__musePageKey();"
                + "    if(curKey!==__lastKey){"
                + "      __lastKey=curKey; __histCount=0;"
                + "      try{ var _r=localStorage.getItem('__muse_seen_imgs_'+curKey); if(_r){ __museSeenMap[curKey]=JSON.parse(_r)||[]; } }catch(e){}"
                + "    }"
                + "    if(__histBusy || __histCount>=25) return;"
                + "    var btn=findLoadMoreBtn();"
                + "    if(!btn) return;"
                + "    var sc=findScrollBox(btn);"
                + "    if(!force && sc && sc.scrollTop>420) return;"
                + "    __histBusy=true; __histCount++;"
                + "    var prevH=sc ? sc.scrollHeight : 0;"
                + "    var prevT=sc ? sc.scrollTop : 0;"
                + "    try{ btn.click(); }catch(e){}"
                + "    setTimeout(function(){"
                + "      try{"
                + "        if(sc && sc.scrollHeight>prevH && prevT>0){ sc.scrollTop=prevT+(sc.scrollHeight-prevH); }"
                + "        collectImgs();"
                + "      }catch(e){}"
                + "      __histBusy=false;"
                + "    }, 650);"
                + "  }"
                + "  setTimeout(function(){ tryAutoExpand(true); }, 900);"
                + "  setTimeout(function(){ tryAutoExpand(true); }, 2000);"
                + "  setInterval(function(){ tryAutoExpand(false); }, 1200);"
                + "  window.addEventListener('scroll', function(){ tryAutoExpand(false); }, true);"
                + "}"
                + "function openWithGallery(targetUrl){"
                + "  var list=collectImgs();"
                + "  var idx=list.indexOf(targetUrl);"
                + "  if(idx<0){ list.push(targetUrl); idx=list.length-1; }"
                + "  if(window.MuseImageBridge.openGallery){"
                + "    window.MuseImageBridge.openGallery(JSON.stringify(list), idx);"
                + "  } else {"
                + "    window.MuseImageBridge.openImage(targetUrl);"
                + "  }"
                + "}"
                + "document.addEventListener('click', function(e){"
                + "  var t = e.target;"
                + "  var a = t && t.closest ? t.closest('a[href]') : null;"
                + "  if(a && a.href && imgRe.test(a.href)){"
                + "    e.preventDefault(); e.stopPropagation();"
                + "    openWithGallery(a.href);"
                + "    return;"
                + "  }"
                + "  if(t && t.tagName === 'IMG'){"
                + "    var src = t.currentSrc || t.src || '';"
                + "    if(src && /^https?:\\/\\//i.test(src) && t.naturalWidth > 80 && t.naturalHeight > 80){"
                + "      e.preventDefault(); e.stopPropagation();"
                + "      openWithGallery(src);"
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

    // ==================== Telegram 风格原生弹窗与表单 ====================

    private void showMenuDialog() {
        boolean dark = isDarkTheme();
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, "菜单", true);

        TgUi.addSectionLabel(sheet.content, dark, "站点与导航");
        LinearLayout navCard = TgUi.createCard(this, dark);
        TgUi.addActionRow(navCard, dark, "🌐", TgUi.ICON_BLUE, "切换 / 添加站点",
                currentSite != null ? currentSite.getDisplayName() : "",
                false, true, false, () -> {
                    sheet.dismiss();
                    showSiteSwitcherDialog();
                });
        if (currentSite != null && currentSite.hasDualUrls()) {
            TgUi.addActionRow(navCard, dark, "⇄", TgUi.ICON_TEAL,
                    currentSite.useLan ? "切换到公网地址" : "切换到内网地址",
                    currentSite.useLan ? "当前内网" : "当前公网",
                    false, false, false, () -> {
                        sheet.dismiss();
                        currentSite.useLan = !currentSite.useLan;
                        currentSite.lastUrl = "";
                        store.upsertSite(currentSite);
                        applySiteConfig(currentSite);
                        loadUrl(currentSite.getActiveBaseUrl());
                    });
        }
        TgUi.addActionRow(navCard, dark, "↻", TgUi.ICON_GREEN, "刷新当前页", "",
                false, false, false, () -> {
                    sheet.dismiss();
                    if (webView != null) webView.reload();
                });
        TgUi.addActionRow(navCard, dark, "⌂", TgUi.ICON_INDIGO, "回到首页", "",
                false, false, false, () -> {
                    sheet.dismiss();
                    if (currentSite != null) {
                        currentSite.lastUrl = currentSite.getActiveBaseUrl();
                        store.upsertSite(currentSite);
                        loadUrl(currentSite.getActiveBaseUrl());
                    }
                });
        boolean hasForward = (webView != null && webView.canGoForward());
        TgUi.addActionRow(navCard, dark, "★", TgUi.ICON_ORANGE, "书签",
                currentSite != null && !currentSite.bookmarks.isEmpty()
                        ? currentSite.bookmarks.size() + " 个" : "",
                false, true, !hasForward, () -> {
                    sheet.dismiss();
                    showBookmarksDialog();
                });
        if (hasForward) {
            TgUi.addActionRow(navCard, dark, "→", TgUi.ICON_SLATE, "前进", "",
                    false, false, true, () -> {
                        sheet.dismiss();
                        if (webView != null) webView.goForward();
                    });
        }
        sheet.content.addView(navCard);

        TgUi.addSectionLabel(sheet.content, dark, "常用工具");
        LinearLayout toolCard = TgUi.createCard(this, dark);
        TgUi.addActionRow(toolCard, dark, "⧉", TgUi.ICON_PURPLE, "复制当前链接", "",
                false, false, false, () -> {
                    sheet.dismiss();
                    String cur = webView != null ? webView.getUrl() : "";
                    if (!TextUtils.isEmpty(cur)) {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("url", cur));
                            Toast.makeText(this, "已复制当前链接", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
        TgUi.addActionRow(toolCard, dark, "↗", TgUi.ICON_BLUE, "在系统浏览器打开", "",
                false, false, false, () -> {
                    sheet.dismiss();
                    String cur = webView != null ? webView.getUrl() : "";
                    if (!TextUtils.isEmpty(cur)) {
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(cur)));
                        } catch (ActivityNotFoundException ignored) {
                        }
                    }
                });
        TgUi.addActionRow(toolCard, dark, "◷", TgUi.ICON_TEAL, "浏览历史", "",
                false, true, true, () -> {
                    sheet.dismiss();
                    showHistoryDialog();
                });
        sheet.content.addView(toolCard);

        TgUi.addSectionLabel(sheet.content, dark, "系统");
        LinearLayout sysCard = TgUi.createCard(this, dark);
        TgUi.addActionRow(sysCard, dark, "⚙", TgUi.ICON_SLATE, "设置",
                "", false, true, true, () -> {
                    sheet.dismiss();
                    showSettingsHomeDialog();
                });
        sheet.content.addView(sysCard);

        sheet.show();
    }

    // ==================== Telegram 分组设置页 ====================

    private void showSettingsHomeDialog() {
        boolean dark = isDarkTheme();
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, "设置", true);
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            sheet.content.removeAllViews();

            TgUi.addSectionLabel(sheet.content, dark, "外观与显示");
            LinearLayout lookCard = TgUi.createCard(this, dark);
            String themeSub = store.getThemeLabel() + " · " + store.getWebThemeColor();
            TgUi.addActionRow(lookCard, dark, "◑", TgUi.ICON_PURPLE, "主题",
                    themeSub, false, true, false, () -> {
                        showThemePickerDialog();
                    });
            TgUi.addToggleRow(lookCard, dark, "⛶", TgUi.ICON_BLUE, "隐藏通知栏",
                    "", store.isImmersive(), false, () -> {
                        store.setImmersive(!store.isImmersive());
                        applyImmersiveMode();
                        rebuild[0].run();
                    });
            TgUi.addToggleRow(lookCard, dark, "☀", TgUi.ICON_ORANGE, "屏幕常亮",
                    "", store.isKeepScreenOn(), true, () -> {
                        store.setKeepScreenOn(!store.isKeepScreenOn());
                        applyGlobalFlags();
                        rebuild[0].run();
                    });
            sheet.content.addView(lookCard);

            TgUi.addSectionLabel(sheet.content, dark, "当前站点");
            LinearLayout siteCard = TgUi.createCard(this, dark);
            TgUi.addActionRow(siteCard, dark, "✎", TgUi.ICON_BLUE, "编辑站点信息",
                    "", false, true, false, () -> {
                        sheet.dismiss();
                        showSiteEditorDialog(currentSite, false);
                    });
            TgUi.addActionRow(siteCard, dark, "Aa", TgUi.ICON_INDIGO, "网页缩放比例",
                    (currentSite != null ? currentSite.zoomPercent : 100) + "%",
                    false, true, false, () -> {
                        sheet.dismiss();
                        showZoomDialog();
                    });
            TgUi.addToggleRow(siteCard, dark, "🖥", TgUi.ICON_SLATE, "电脑版 UA",
                    "", currentSite != null && currentSite.desktopUa, false, () -> {
                        if (currentSite == null) return;
                        currentSite.desktopUa = !currentSite.desktopUa;
                        store.upsertSite(currentSite);
                        applySiteConfig(currentSite);
                        if (webView != null) webView.reload();
                        rebuild[0].run();
                    });
            TgUi.addToggleRow(siteCard, dark, "I", TgUi.ICON_TEAL, "解除文字选择限制",
                    "", currentSite != null && currentSite.forceSelectText, false, () -> {
                        if (currentSite == null) return;
                        currentSite.forceSelectText = !currentSite.forceSelectText;
                        store.upsertSite(currentSite);
                        if (webView != null) injectSiteEnhancements(webView);
                        rebuild[0].run();
                    });
            TgUi.addToggleRow(siteCard, dark, "✈", TgUi.ICON_BLUE, "Telegram 全局主题与融合顶栏",
                    "", currentSite != null && currentSite.compactChatHeader, false, () -> {
                        if (currentSite == null) return;
                        currentSite.compactChatHeader = !currentSite.compactChatHeader;
                        store.upsertSite(currentSite);
                        if (!currentSite.compactChatHeader) {
                            setTopBarFusedHidden(false);
                        }
                        if (webView != null) webView.reload();
                        rebuild[0].run();
                    });
            TgUi.addActionRow(siteCard, dark, "↪", TgUi.ICON_RED, "退出当前站点 / 重新登录",
                    "", true, true, true, () -> {
                        sheet.dismiss();
                        showLogoutConfirmDialog();
                    });
            sheet.content.addView(siteCard);

            TgUi.addSectionLabel(sheet.content, dark, "后台保活");
            LinearLayout keepCard = TgUi.createCard(this, dark);
            TgUi.addToggleRow(keepCard, dark, "⚡", TgUi.ICON_GREEN, "后台常驻保活",
                    "", store.isKeepAliveEnabled(), false, () -> {
                        store.setKeepAliveEnabled(!store.isKeepAliveEnabled());
                        syncKeepAliveService();
                        Toast.makeText(this, store.isKeepAliveEnabled()
                                ? "已开启后台保活" : "已关闭后台保活", Toast.LENGTH_SHORT).show();
                        rebuild[0].run();
                    });
            TgUi.addActionRow(keepCard, dark, "🔋", TgUi.ICON_GREEN, "忽略电池优化",
                    isIgnoringBatteryOptimizations() ? "已放行" : "去放行",
                    false, true, false, () -> {
                        sheet.dismiss();
                        requestIgnoreBatteryOptimizations();
                    });
            TgUi.addActionRow(keepCard, dark, "⚙", TgUi.ICON_SLATE, "系统后台权限设置",
                    "", false, true, true, () -> {
                        sheet.dismiss();
                        openAppDetailsSettings();
                    });
            sheet.content.addView(keepCard);

            TgUi.addSectionLabel(sheet.content, dark, "安全与存储");
            LinearLayout secCard = TgUi.createCard(this, dark);
            TgUi.addToggleRow(secCard, dark, "🔒", TgUi.ICON_ORANGE, "应用锁",
                    "", store.isAppLockEnabled(), false, () -> {
                        store.setAppLockEnabled(!store.isAppLockEnabled());
                        Toast.makeText(this, store.isAppLockEnabled()
                                ? "已开启应用锁" : "已关闭应用锁", Toast.LENGTH_SHORT).show();
                        rebuild[0].run();
                    });
            String cacheSummary = formatBytesShort(ImageViewerDialog.getDiskCacheSizeBytes(this))
                    + " / " + formatCacheMb(store.getMaxCacheMb());
            TgUi.addActionRow(secCard, dark, "💾", TgUi.ICON_BLUE, "最大图片缓存",
                    cacheSummary, false, true, false, () -> {
                        sheet.dismiss();
                        showCacheLimitDialog();
                    });
            TgUi.addActionRow(secCard, dark, "≡", TgUi.ICON_SLATE, "调试日志",
                    debugLogs.size() + " 条", false, true, true, () -> {
                        sheet.dismiss();
                        showDebugLogDialog();
                    });
            sheet.content.addView(secCard);

            TgUi.addSectionLabel(sheet.content, dark, "关于");
            LinearLayout aboutCard = TgUi.createCard(this, dark);
            TgUi.addActionRow(aboutCard, dark, "i", TgUi.ICON_BLUE, "关于与检查更新",
                    "v" + getVersionName(), false, true, true, () -> {
                        sheet.dismiss();
                        showAboutDialog();
                    });
            sheet.content.addView(aboutCard);
        };
        rebuild[0].run();
        sheet.show();
    }

    private void showCacheLimitDialog() {
        boolean dark = isDarkTheme();
        final int step = 32;
        final int minMb = SiteStore.MIN_MAX_CACHE_MB;
        final int maxMb = SiteStore.MAX_MAX_CACHE_MB;
        final int maxProgress = (maxMb - minMb) / step;
        final int currentMb = store.getMaxCacheMb();
        final int[] selectedMb = new int[]{currentMb};
        final long usedBytes = ImageViewerDialog.getDiskCacheSizeBytes(this);

        TgUi.Sheet dlg = TgUi.createCenterDialog(this, dark, "最大图片缓存", true);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView valueLabel = new TextView(this);
        valueLabel.setTextSize(14);
        valueLabel.setTextColor(TgUi.textPrimary(dark));
        valueLabel.setText("当前已用 " + formatBytesShort(usedBytes));
        topRow.addView(valueLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pill = TgUi.createBadgePill(this, dark, formatCacheMb(currentMb));
        topRow.addView(pill);
        dlg.content.addView(topRow);

        View topSpacer = new View(this);
        dlg.content.addView(topSpacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(14)));

        SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(maxProgress);
        seekBar.setProgress(Math.max(0, Math.min(maxProgress, (currentMb - minMb) / step)));
        TgUi.styleSeekBar(seekBar, dark);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                selectedMb[0] = minMb + progress * step;
                pill.setText(formatCacheMb(selectedMb[0]));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        dlg.content.addView(seekBar);

        LinearLayout rangeRow = new LinearLayout(this);
        rangeRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView minTv = new TextView(this);
        minTv.setText(formatCacheMb(minMb));
        minTv.setTextSize(11);
        minTv.setTextColor(TgUi.textSecondary(dark));
        rangeRow.addView(minTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView maxTv = new TextView(this);
        maxTv.setText(formatCacheMb(maxMb));
        maxTv.setTextSize(11);
        maxTv.setTextColor(TgUi.textSecondary(dark));
        rangeRow.addView(maxTv);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = dp(4);
        dlg.content.addView(rangeRow, rLp);

        Button clearBtn = TgUi.createPillButton(this, dark, "清空缓存", TgUi.BTN_DANGER);
        clearBtn.setOnClickListener(v -> {
            ImageViewerDialog.clearAllCache(this);
            Toast.makeText(this, "已清空图片缓存", Toast.LENGTH_SHORT).show();
            dlg.dismiss();
            showSettingsHomeDialog();
        });
        Button cancelBtn = TgUi.createPillButton(this, dark, "取消", TgUi.BTN_NEUTRAL);
        cancelBtn.setOnClickListener(v -> {
            dlg.dismiss();
            showSettingsHomeDialog();
        });
        Button okBtn = TgUi.createPillButton(this, dark, "确定", TgUi.BTN_PRIMARY);
        okBtn.setOnClickListener(v -> {
            store.setMaxCacheMb(selectedMb[0]);
            ImageViewerDialog.trimDiskCacheNow(this, selectedMb[0] * 1024L * 1024L);
            Toast.makeText(this, "已设为最大 " + formatCacheMb(selectedMb[0]), Toast.LENGTH_SHORT).show();
            dlg.dismiss();
            showSettingsHomeDialog();
        });
        TgUi.addFooterButton(dlg, clearBtn, 0f, 0);
        TgUi.addFooterButton(dlg, cancelBtn, 0f, 8);
        TgUi.addFooterButton(dlg, okBtn, 0f, 8);
        dlg.show();
    }

    private static String formatCacheMb(int mb) {
        if (mb >= 1024) {
            if (mb % 1024 == 0) return (mb / 1024) + " GB";
            return String.format(java.util.Locale.US, "%.2f GB", mb / 1024.0)
                    .replaceAll("0+$", "").replaceAll("\\.$", "");
        }
        return mb + " MB";
    }

    private static String formatBytesShort(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(java.util.Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    private void showThemePickerDialog() {
        final TgUi.Sheet[] sheetRef = new TgUi.Sheet[1];
        final Runnable[] rebuild = new Runnable[1];
        boolean initDark = isDarkTheme();
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, initDark, "主题与配色", true);
        sheetRef[0] = sheet;

        rebuild[0] = () -> {
            boolean dark = isDarkTheme();
            sheet.content.removeAllViews();

            TgUi.addSectionLabel(sheet.content, dark, "外观模式");
            LinearLayout modeCard = TgUi.createCard(this, dark);
            String[] modeLabels = new String[]{"跟随系统", "亮色", "深色"};
            String[] webModeLabels = new String[]{"跟随系统", "亮色", "深色"};
            int[] modeVals = new int[]{SiteStore.THEME_SYSTEM, SiteStore.THEME_LIGHT, SiteStore.THEME_DARK};
            int curMode = store.getThemeMode();
            for (int i = 0; i < modeLabels.length; i++) {
                final int mode = modeVals[i];
                final String webLbl = webModeLabels[i];
                TgUi.addRadioRow(modeCard, dark, modeLabels[i], "", curMode == mode, i == modeLabels.length - 1, () -> {
                    store.setThemeMode(mode);
                    applyTheme();
                    applyImmersiveMode();
                    if (webView != null) {
                        String esc = webLbl.replace("\\", "\\\\").replace("'", "\\'");
                        webView.evaluateJavascript("window.__museSelectPaletteOption&&window.__museSelectPaletteOption('" + esc + "');", null);
                    }
                    sheet.dismiss();
                    showThemePickerDialog();
                });
            }
            sheet.content.addView(modeCard);

            TgUi.addSectionLabel(sheet.content, dark, "配色主题");
            LinearLayout colorCard = TgUi.createCard(this, dark);
            String curColor = store.getWebThemeColor();
            for (int i = 0; i < WEB_THEME_NAMES.length; i++) {
                final String name = WEB_THEME_NAMES[i];
                final int swatch = Color.parseColor(dark ? WEB_THEME_DARK_HEX[i] : WEB_THEME_LIGHT_HEX[i]);
                boolean active = name.equals(curColor);
                TgUi.addColorRadioRow(colorCard, dark, name, swatch, active, i == WEB_THEME_NAMES.length - 1, () -> {
                    store.setWebThemeColor(name);
                    lastWebThemeLabel = name;
                    applyTheme();
                    applyImmersiveMode();
                    if (webView != null) {
                        String esc = name.replace("\\", "\\\\").replace("'", "\\'");
                        webView.evaluateJavascript("window.__museSelectPaletteOption&&window.__museSelectPaletteOption('" + esc + "');", null);
                    }
                    rebuild[0].run();
                });
            }
            sheet.content.addView(colorCard);
        };
        rebuild[0].run();
        sheet.show();
    }

    private void showWebThemePickerSheet(List<String> webLabels, List<Boolean> webActives) {
        // 已内置原生列表，直接打开，不再弹出网页端悬浮选择框
        showThemePickerDialog();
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
            return "1.3.1";
        }
    }

    private void showAboutDialog() {
        boolean dark = isDarkTheme();
        TgUi.Sheet dlg = TgUi.createCenterDialog(this, dark, "关于 MuseConnect", true);

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(0, dp(2), 0, dp(10));
        TextView badge = TgUi.createBadgePill(this, dark, "v" + getVersionName());
        hero.addView(badge);
        TextView repo = new TextView(this);
        repo.setText("jabenjay/museconnectApk");
        repo.setTextSize(12);
        repo.setTextColor(TgUi.textSecondary(dark));
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.leftMargin = dp(8);
        hero.addView(repo, rLp);
        dlg.content.addView(hero);

        TgUi.addDialogMessage(dlg.content, dark,
                "零第三方依赖轻量全屏 WebView 外壳，支持多站点切换、内/公网双地址、Telegram 全应用主题、两级滚动图片缓存与自动检查更新。");

        Button repoBtn = TgUi.createPillButton(this, dark, "仓库", TgUi.BTN_NEUTRAL);
        repoBtn.setOnClickListener(v -> {
            dlg.dismiss();
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/jabenjay/museconnectApk")));
            } catch (ActivityNotFoundException ignored) {
            }
        });
        Button closeBtn = TgUi.createPillButton(this, dark, "关闭", TgUi.BTN_NEUTRAL);
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        Button updateBtn = TgUi.createPillButton(this, dark, "检查更新", TgUi.BTN_PRIMARY);
        updateBtn.setOnClickListener(v -> {
            dlg.dismiss();
            UpdateChecker.check(this, true);
        });
        TgUi.addFooterButton(dlg, repoBtn, 0f, 0);
        TgUi.addFooterButton(dlg, closeBtn, 0f, 8);
        TgUi.addFooterButton(dlg, updateBtn, 0f, 8);
        dlg.show();
    }

    // ==================== 站点切换与编辑 ====================

    private void showSiteSwitcherDialog() {
        boolean dark = isDarkTheme();
        List<SiteConfig> sites = store.loadSites();
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, "切换站点", true);

        if (!sites.isEmpty()) {
            TgUi.addSectionLabel(sheet.content, dark, "已保存站点");
            LinearLayout listCard = TgUi.createCard(this, dark);
            for (int i = 0; i < sites.size(); i++) {
                SiteConfig site = sites.get(i);
                boolean active = currentSite != null && site.id.equals(currentSite.id);
                String sub = site.getActiveBaseUrl() + (site.hasDualUrls()
                        ? (site.useLan ? " · 内网" : " · 公网") : "");
                TgUi.addRadioRow(listCard, dark, site.getDisplayName(), sub, active,
                        i == sites.size() - 1, () -> {
                            sheet.dismiss();
                            switchToSite(site);
                        });
            }
            sheet.content.addView(listCard);
        }

        TgUi.addSectionLabel(sheet.content, dark, "管理");
        LinearLayout actionCard = TgUi.createCard(this, dark);
        TgUi.addActionRow(actionCard, dark, "+", TgUi.ICON_BLUE, "添加新站点", "",
                false, true, currentSite == null, () -> {
                    sheet.dismiss();
                    showSiteEditorDialog(null, false);
                });
        if (currentSite != null) {
            TgUi.addActionRow(actionCard, dark, "✎", TgUi.ICON_SLATE, "管理当前站点",
                    currentSite.getDisplayName(), false, true, true, () -> {
                        sheet.dismiss();
                        showSiteEditorDialog(currentSite, false);
                    });
        }
        sheet.content.addView(actionCard);
        sheet.show();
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
        boolean dark = isDarkTheme();
        final boolean isNew = (existing == null);
        final SiteConfig target = isNew ? new SiteConfig() : existing;

        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, isNew ? "添加站点" : "编辑站点", !required);

        TgUi.addSectionLabel(sheet.content, dark, "连接信息");
        LinearLayout formCard = TgUi.createCard(this, dark);
        formCard.setPadding(dp(14), dp(8), dp(14), dp(14));
        EditText nameInput = addLabeledInput(formCard, dark, "站点名称", "MuseConnect", target.name,
                InputType.TYPE_CLASS_TEXT, false);
        EditText urlInput = addLabeledInput(formCard, dark, "主地址（公网或默认地址）",
                "https://example.com 或 http://192.168.1.10:8080",
                target.url, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        EditText lanInput = addLabeledInput(formCard, dark, "备用内网地址（可选）",
                "http://192.168.1.10:8080", target.lanUrl,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI, false);
        EditText tokenInput = addLabeledInput(formCard, dark, "管理员 Token（仅登录页自动填入）",
                "留空则手动登录", target.token,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD, false);
        EditText bgInput = addLabeledInput(formCard, dark, "自定义网页底色（可选 HEX）",
                "留空跟随主题", target.bgColor, InputType.TYPE_CLASS_TEXT, false);
        EditText cssInput = addLabeledInput(formCard, dark, "自定义注入 CSS（可选）",
                "footer, .banner { display: none !important; }", target.customCss,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE, true);
        sheet.content.addView(formCard);

        final boolean[] ignoreSsl = new boolean[]{target.ignoreSsl};
        final boolean[] desktopUa = new boolean[]{target.desktopUa};
        final boolean[] forceSelect = new boolean[]{target.forceSelectText};

        TgUi.addSectionLabel(sheet.content, dark, "选项");
        LinearLayout optCard = TgUi.createCard(this, dark);
        Runnable[] rebuildOpts = new Runnable[1];
        rebuildOpts[0] = () -> {
            optCard.removeAllViews();
            TgUi.addToggleRow(optCard, dark, "🛡", TgUi.ICON_ORANGE, "信任自签名 HTTPS 证书",
                    "", ignoreSsl[0], false, () -> {
                        ignoreSsl[0] = !ignoreSsl[0];
                        rebuildOpts[0].run();
                    });
            TgUi.addToggleRow(optCard, dark, "🖥", TgUi.ICON_SLATE, "默认使用电脑版 UA",
                    "", desktopUa[0], false, () -> {
                        desktopUa[0] = !desktopUa[0];
                        rebuildOpts[0].run();
                    });
            TgUi.addToggleRow(optCard, dark, "I", TgUi.ICON_TEAL, "强制允许选择/复制文字",
                    "", forceSelect[0], true, () -> {
                        forceSelect[0] = !forceSelect[0];
                        rebuildOpts[0].run();
                    });
        };
        rebuildOpts[0].run();
        sheet.content.addView(optCard);

        if (!isNew && !required) {
            TgUi.addSectionLabel(sheet.content, dark, "危险操作");
            LinearLayout dangerCard = TgUi.createCard(this, dark);
            TgUi.addActionRow(dangerCard, dark, "↪", TgUi.ICON_RED, "退出此站点 / 重新登录",
                    "", true, true, false, () -> {
                        sheet.dismiss();
                        showLogoutConfirmDialog();
                    });
            TgUi.addActionRow(dangerCard, dark, "✕", TgUi.ICON_RED, "删除此站点",
                    "", true, false, true, () -> {
                        sheet.dismiss();
                        store.deleteSite(target.id);
                        currentSite = store.getActiveSite();
                        if (currentSite == null) {
                            showSiteEditorDialog(null, true);
                        } else {
                            applySiteConfig(currentSite);
                            loadUrl(getStartUrlForSite(currentSite));
                        }
                    });
            sheet.content.addView(dangerCard);
        }

        if (!required) {
            Button cancelBtn = TgUi.createPillButton(this, dark, "取消", TgUi.BTN_NEUTRAL);
            cancelBtn.setOnClickListener(v -> sheet.dismiss());
            TgUi.addFooterButton(sheet, cancelBtn, 1f, 0);
        }
        Button saveBtn = TgUi.createPillButton(this, dark, "保存并打开", TgUi.BTN_PRIMARY);
        saveBtn.setOnClickListener(v -> {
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
            target.ignoreSsl = ignoreSsl[0];
            target.desktopUa = desktopUa[0];
            target.forceSelectText = forceSelect[0];
            if (!target.getActiveBaseUrl().equals(oldBase)) {
                target.lastUrl = "";
            }
            store.upsertSite(target);
            store.setActiveSiteId(target.id);
            currentSite = target;
            applySiteConfig(target);
            loadUrl(target.getActiveBaseUrl());
            sheet.dismiss();
        });
        TgUi.addFooterButton(sheet, saveBtn, 1f, required ? 0 : 10);
        sheet.show();
    }

    private EditText addLabeledInput(LinearLayout parent, boolean dark, String label, String hint,
                                     String value, int inputType, boolean multiLine) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTextColor(TgUi.textSecondary(dark));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(4);
        parent.addView(tv, lp);

        EditText et = TgUi.createInput(this, dark, hint, value, inputType, multiLine);
        parent.addView(et);
        return et;
    }

    // ==================== 书签 / 历史 / 缩放 / 日志 / 退出 ====================

    private void showBookmarksDialog() {
        if (currentSite == null) return;
        boolean dark = isDarkTheme();
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, "书签", true);

        LinearLayout addCard = TgUi.createCard(this, dark);
        TgUi.addActionRow(addCard, dark, "+", TgUi.ICON_BLUE, "收藏当前页面", "",
                false, true, true, () -> {
                    sheet.dismiss();
                    addCurrentPageBookmark();
                });
        sheet.content.addView(addCard);

        if (!currentSite.bookmarks.isEmpty()) {
            TgUi.addSectionLabel(sheet.content, dark, "已收藏 (" + currentSite.bookmarks.size() + ")");
            LinearLayout listCard = TgUi.createCard(this, dark);
            for (int i = 0; i < currentSite.bookmarks.size(); i++) {
                final int idx = i;
                SiteConfig.Bookmark b = currentSite.bookmarks.get(i);
                TgUi.addActionRow(listCard, dark, "★", TgUi.ICON_ORANGE, b.title, "",
                        false, true, i == currentSite.bookmarks.size() - 1, () -> {
                            sheet.dismiss();
                            TgUi.Sheet detail = TgUi.createCenterDialog(this, dark, b.title, true);
                            TgUi.addDialogMessage(detail.content, dark, b.url);
                            Button delBtn = TgUi.createPillButton(this, dark, "删除", TgUi.BTN_DANGER);
                            delBtn.setOnClickListener(v -> {
                                detail.dismiss();
                                currentSite.bookmarks.remove(idx);
                                store.upsertSite(currentSite);
                                Toast.makeText(this, "已删除书签", Toast.LENGTH_SHORT).show();
                            });
                            Button cancelBtn = TgUi.createPillButton(this, dark, "取消", TgUi.BTN_NEUTRAL);
                            cancelBtn.setOnClickListener(v -> detail.dismiss());
                            Button openBtn = TgUi.createPillButton(this, dark, "打开", TgUi.BTN_PRIMARY);
                            openBtn.setOnClickListener(v -> {
                                detail.dismiss();
                                loadUrl(b.url);
                            });
                            TgUi.addFooterButton(detail, delBtn, 0f, 0);
                            TgUi.addFooterButton(detail, cancelBtn, 0f, 8);
                            TgUi.addFooterButton(detail, openBtn, 0f, 8);
                            detail.show();
                        });
            }
            sheet.content.addView(listCard);
        }
        sheet.show();
    }

    private void addCurrentPageBookmark() {
        if (currentSite == null || webView == null) return;
        String curUrl = webView.getUrl();
        if (TextUtils.isEmpty(curUrl)) return;
        boolean dark = isDarkTheme();
        TgUi.Sheet dlg = TgUi.createCenterDialog(this, dark, "收藏当前页面", true);
        String defaultTitle = webView.getTitle();
        EditText titleInput = TgUi.createInput(this, dark, "输入书签标题",
                !TextUtils.isEmpty(defaultTitle) ? defaultTitle : curUrl,
                InputType.TYPE_CLASS_TEXT, false);
        dlg.content.addView(titleInput);

        Button cancelBtn = TgUi.createPillButton(this, dark, "取消", TgUi.BTN_NEUTRAL);
        cancelBtn.setOnClickListener(v -> dlg.dismiss());
        Button saveBtn = TgUi.createPillButton(this, dark, "保存", TgUi.BTN_PRIMARY);
        saveBtn.setOnClickListener(v -> {
            String t = titleInput.getText().toString().trim();
            currentSite.bookmarks.add(new SiteConfig.Bookmark(TextUtils.isEmpty(t) ? curUrl : t, curUrl));
            store.upsertSite(currentSite);
            Toast.makeText(this, "已加入书签", Toast.LENGTH_SHORT).show();
            dlg.dismiss();
        });
        TgUi.addFooterButton(dlg, cancelBtn, 0f, 0);
        TgUi.addFooterButton(dlg, saveBtn, 0f, 8);
        dlg.show();
    }

    private void showHistoryDialog() {
        if (webView == null) return;
        WebBackForwardList list = webView.copyBackForwardList();
        if (list == null || list.getSize() == 0) {
            Toast.makeText(this, "暂无浏览历史", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean dark = isDarkTheme();
        int curIdx = list.getCurrentIndex();
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, "浏览历史", true);
        LinearLayout card = TgUi.createCard(this, dark);
        int size = list.getSize();
        for (int i = size - 1; i >= 0; i--) {
            WebHistoryItem item = list.getItemAtIndex(i);
            int step = i - curIdx;
            boolean active = (i == curIdx);
            String t = !TextUtils.isEmpty(item.getTitle()) ? item.getTitle() : item.getUrl();
            TgUi.addRadioRow(card, dark, t, active ? "当前页面" : item.getUrl(),
                    active, i == 0, () -> {
                        sheet.dismiss();
                        if (step != 0 && webView.canGoBackOrForward(step)) {
                            webView.goBackOrForward(step);
                        }
                    });
        }
        sheet.content.addView(card);
        sheet.show();
    }

    private void showZoomDialog() {
        if (currentSite == null) return;
        boolean dark = isDarkTheme();
        final int[] levels = new int[]{75, 85, 100, 115, 130, 150};
        String[] labels = new String[]{"75%", "85%", "100%（默认）", "115%", "130%", "150%"};
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, "网页缩放比例", true);
        LinearLayout card = TgUi.createCard(this, dark);
        for (int i = 0; i < levels.length; i++) {
            final int level = levels[i];
            TgUi.addRadioRow(card, dark, labels[i], "", currentSite.zoomPercent == level,
                    i == levels.length - 1, () -> {
                        currentSite.zoomPercent = level;
                        store.upsertSite(currentSite);
                        applySiteConfig(currentSite);
                        sheet.dismiss();
                        Toast.makeText(this, "已设为 " + level + "%", Toast.LENGTH_SHORT).show();
                    });
        }
        sheet.content.addView(card);
        sheet.show();
    }

    private void showDebugLogDialog() {
        boolean dark = isDarkTheme();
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
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, "调试日志", true);
        LinearLayout card = TgUi.createCard(this, dark);
        TextView tv = new TextView(this);
        tv.setText(content);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextColor(TgUi.textPrimary(dark));
        tv.setTextIsSelectable(true);
        int pad = dp(14);
        tv.setPadding(pad, pad, pad, pad);
        card.addView(tv);
        sheet.content.addView(card);

        Button clearBtn = TgUi.createPillButton(this, dark, "清空", TgUi.BTN_DANGER);
        clearBtn.setOnClickListener(v -> {
            debugLogs.clear();
            sheet.dismiss();
            Toast.makeText(this, "已清空日志", Toast.LENGTH_SHORT).show();
        });
        Button copyBtn = TgUi.createPillButton(this, dark, "复制全部", TgUi.BTN_PRIMARY);
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("logs", content));
                Toast.makeText(this, "已复制日志", Toast.LENGTH_SHORT).show();
            }
        });
        TgUi.addFooterButton(sheet, clearBtn, 1f, 0);
        TgUi.addFooterButton(sheet, copyBtn, 1f, 10);
        sheet.show();
    }

    private void appendLog(String tag, String msg) {
        String line = "[" + logTimeFmt.format(new Date()) + "] " + tag + ": " + msg;
        if (debugLogs.size() >= MAX_LOG_ENTRIES) {
            debugLogs.remove(0);
        }
        debugLogs.add(line);
    }

    private void showLogoutConfirmDialog() {
        boolean dark = isDarkTheme();
        TgUi.Sheet sheet = TgUi.createBottomSheet(this, dark, "退出当前站点", true);
        LinearLayout card = TgUi.createCard(this, dark);
        TgUi.addActionRow(card, dark, "↪", TgUi.ICON_ORANGE, "仅退出登录",
                "", false, false, false, () -> {
                    sheet.dismiss();
                    clearWebSession(false);
                });
        TgUi.addActionRow(card, dark, "✕", TgUi.ICON_RED, "清空网址与登录状态",
                "", true, false, true, () -> {
                    sheet.dismiss();
                    clearWebSession(true);
                });
        sheet.content.addView(card);
        sheet.show();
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
            webView.postDelayed(() -> {
                if (webView == null || isFinishing() || isDestroyed()) return;
                webView.evaluateJavascript(
                        "(function(){try{"
                                + "var s=document.querySelector('.gc-stream-status');"
                                + "var t=s?(s.textContent||''):'';"
                                + "if(/重连|断开|离线|reconnect|disconnect|offline/i.test(t)){"
                                + "window.dispatchEvent(new Event('online'));"
                                + "document.dispatchEvent(new Event('visibilitychange'));"
                                + "}"
                                + "}catch(e){}})();",
                        null
                );
            }, 250);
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

        @JavascriptInterface
        public void openGallery(String urlsJson, int index) {
            if (TextUtils.isEmpty(urlsJson)) return;
            ArrayList<String> list = new ArrayList<>();
            try {
                JSONArray arr = new JSONArray(urlsJson);
                for (int i = 0; i < arr.length(); i++) {
                    String u = arr.optString(i, "");
                    if (!TextUtils.isEmpty(u)) list.add(u);
                }
            } catch (Exception ignored) {
            }
            if (list.isEmpty()) return;
            runOnUiThread(() -> openGalleryViewer(list, index));
        }
    }

    private class ShellBridge {
        @JavascriptInterface
        public void openSiteSwitcher() {
            runOnUiThread(() -> showSiteSwitcherDialog());
        }

        @JavascriptInterface
        public void openMenu() {
            runOnUiThread(() -> showMenuDialog());
        }

        @JavascriptInterface
        public void setFused(boolean fused) {
            runOnUiThread(() -> setTopBarFusedHidden(fused));
        }

        @JavascriptInterface
        public void onWebPaletteOptions(String json) {
            runOnUiThread(() -> {
                List<String> labels = new ArrayList<>();
                List<Boolean> actives = new ArrayList<>();
                try {
                    org.json.JSONArray arr = new org.json.JSONArray(json);
                    for (int i = 0; i < arr.length(); i++) {
                        org.json.JSONObject obj = arr.getJSONObject(i);
                        String lbl = obj.optString("label", "").trim();
                        if (!TextUtils.isEmpty(lbl)) {
                            labels.add(lbl);
                            actives.add(obj.optBoolean("active", false));
                        }
                    }
                } catch (Exception ignored) {
                }
                showWebThemePickerSheet(labels, actives);
            });
        }

        @JavascriptInterface
        public void onWebThemeApplied(String label, boolean isDark) {
            runOnUiThread(() -> {
                lastWebThemeLabel = label != null ? label : "";
                if (!TextUtils.isEmpty(lastWebThemeLabel)) {
                    String lower = lastWebThemeLabel.toLowerCase();
                    if (lower.contains("跟随") || lower.contains("system") || lower.contains("auto")) {
                        store.setThemeMode(SiteStore.THEME_SYSTEM);
                    } else if (isDark || lower.contains("深色") || lower.contains("暗色") || lower.contains("night") || lower.contains("dark")) {
                        store.setThemeMode(SiteStore.THEME_DARK);
                    } else if (lower.contains("浅色") || lower.contains("亮色") || lower.contains("day") || lower.contains("light")) {
                        store.setThemeMode(SiteStore.THEME_LIGHT);
                    }
                }
                applyTheme();
                applyImmersiveMode();
            });
        }
    }

    private void openImageViewer(String url) {
        if (TextUtils.isEmpty(url)) return;
        ArrayList<String> list = new ArrayList<>();
        list.add(url);
        openGalleryViewer(list, 0);
    }

    private void openGalleryViewer(ArrayList<String> urls, int startIndex) {
        if (isFinishing() || isDestroyed() || urls == null || urls.isEmpty()) return;
        try {
            String ua = webView != null ? webView.getSettings().getUserAgentString() : "";
            String referer = webView != null ? webView.getUrl() : (currentSite != null ? currentSite.getActiveBaseUrl() : "");
            boolean ignoreSsl = currentSite != null && currentSite.ignoreSsl;
            new ImageViewerDialog(this, urls, startIndex, ua, referer, ignoreSsl).show();
        } catch (Throwable e) {
            Toast.makeText(this, "打开图片失败：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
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

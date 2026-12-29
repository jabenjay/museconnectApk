package com.museconnect.shell;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import java.util.Set;
import java.util.Iterator;
import java.util.HashSet;
import java.util.HashMap;
import android.view.animation.DecelerateInterpolator;
import android.webkit.CookieManager;
import android.webkit.URLUtil;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Comparator;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public class ImageViewerDialog extends Dialog {

    private final Activity activity;
    private final List<String> imageUrls;
    private int currentIndex;
    private final String userAgent;
    private final String referer;
    private final boolean ignoreSsl;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private FrameLayout rootLayout;
    private ZoomableImageView imageView;
    private ImageView neighborView;
    private final Map<String, Bitmap> decodedBitmaps = new HashMap<>();
    private final Set<String> prefetchingUrls = new HashSet<>();
    private int activeNeighborDir = 0;
    private boolean isAnimatingSwitch = false;
    private boolean isExiting = false;
    private float pageGapPx = 0f;
    private final DecelerateInterpolator smoothInterpolator = new DecelerateInterpolator(1.8f);
    private ProgressBar loadingBar;
    private TextView errorView;
    private TextView counterView;

    private static final String DISK_CACHE_DIR = "img_viewer_cache";
    private static final int MAX_MEMORY_ITEMS = 20;
    private static final int MAX_MEMORY_ITEM_BYTES = 6 * 1024 * 1024;

    private static final Map<String, byte[]> MEMORY_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, byte[]>(MAX_MEMORY_ITEMS, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                    return size() > MAX_MEMORY_ITEMS;
                }
            }
    );
    private static final Map<String, String> MIME_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > 128;
                }
            }
    );

    private volatile byte[] rawBytes;
    private volatile String contentType = "image/webp";
    private volatile Bitmap decodedBitmap;
    private volatile boolean dismissed = false;
    private volatile int requestToken = 0;

    public ImageViewerDialog(Activity activity, String imageUrl, String userAgent,
                             String referer, boolean ignoreSsl) {
        this(activity, Collections.singletonList(imageUrl), 0, userAgent, referer, ignoreSsl);
    }

    public ImageViewerDialog(Activity activity, List<String> urls, int startIndex,
                             String userAgent, String referer, boolean ignoreSsl) {
        super(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        this.activity = activity;
        this.imageUrls = new ArrayList<>();
        if (urls != null) {
            for (String u : urls) {
                if (!TextUtils.isEmpty(u)) {
                    this.imageUrls.add(u);
                }
            }
        }
        if (this.imageUrls.isEmpty()) {
            this.currentIndex = 0;
        } else {
            this.currentIndex = Math.max(0, Math.min(startIndex, this.imageUrls.size() - 1));
        }
        this.userAgent = userAgent;
        this.referer = referer;
        this.ignoreSsl = ignoreSsl;
        initUi();
    }

    private String getCurrentUrl() {
        if (imageUrls.isEmpty()) return "";
        return imageUrls.get(currentIndex);
    }

    private void initUi() {
        try {
            requestWindowFeature(Window.FEATURE_NO_TITLE);
        } catch (Exception ignored) {
        }

        rootLayout = new FrameLayout(activity);
        rootLayout.setBackgroundColor(Color.BLACK);

        float initDensity = activity.getResources().getDisplayMetrics().density;
        pageGapPx = 16f * initDensity;

        neighborView = new ImageView(activity);
        neighborView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        neighborView.setVisibility(View.GONE);
        neighborView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        rootLayout.addView(neighborView);

        imageView = new ZoomableImageView(activity);
        imageView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
        ));
        imageView.setCallbacks(
                this::safeDismiss,
                this::showActionsMenu,
                this::onHorizontalDrag,
                this::onHorizontalRelease,
                this::updateDragFade
        );
        rootLayout.addView(imageView);

        loadingBar = new ProgressBar(activity);
        FrameLayout.LayoutParams centerLp1 = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        );
        rootLayout.addView(loadingBar, centerLp1);

        errorView = new TextView(activity);
        errorView.setTextColor(Color.WHITE);
        errorView.setTextSize(14);
        errorView.setGravity(Gravity.CENTER);
        errorView.setVisibility(View.GONE);
        errorView.setPadding(48, 48, 48, 48);
        errorView.setOnClickListener(v -> showActionsMenu());
        FrameLayout.LayoutParams centerLp2 = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
        );
        rootLayout.addView(errorView, centerLp2);

        float density = activity.getResources().getDisplayMetrics().density;

        counterView = new TextView(activity);
        counterView.setTextColor(Color.WHITE);
        counterView.setTextSize(13);
        counterView.setPadding(Math.round(12 * density), Math.round(5 * density),
                Math.round(12 * density), Math.round(5 * density));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(Color.argb(120, 0, 0, 0));
        pillBg.setCornerRadius(999f);
        counterView.setBackground(pillBg);
        FrameLayout.LayoutParams counterLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL
        );
        counterLp.topMargin = Math.round(44 * density);
        rootLayout.addView(counterView, counterLp);
        updateCounter();

        // 先设置内容视图，避免 Android 11+ 在 decor 未安装前调用 getInsetsController() 闪退
        setContentView(rootLayout);

        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams lp = window.getAttributes();
                lp.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                window.setAttributes(lp);
            }
        }

        setOnDismissListener(d -> {
            dismissed = true;
            requestToken++;
            if (imageView != null) {
                imageView.animate().cancel();
                imageView.setImageBitmap(null);
            }
            if (neighborView != null) {
                neighborView.animate().cancel();
                neighborView.setImageBitmap(null);
            }
            decodedBitmap = null;
            for (Bitmap b : decodedBitmaps.values()) {
                if (b != null && !b.isRecycled()) {
                    b.recycle();
                }
            }
            decodedBitmaps.clear();
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        applyFullscreenBars();
        if (rootLayout != null) {
            rootLayout.setAlpha(0f);
            rootLayout.animate().alpha(1f).setDuration(200)
                    .setInterpolator(smoothInterpolator).start();
        }
        if (imageView != null) {
            imageView.setScaleX(0.93f);
            imageView.setScaleY(0.93f);
            imageView.animate().scaleX(1f).scaleY(1f).setDuration(220)
                    .setInterpolator(smoothInterpolator).start();
        }
        if (!imageUrls.isEmpty() && decodedBitmap == null) {
            fetchCurrentImage();
        }
    }

    private void applyFullscreenBars() {
        Window window = getWindow();
        if (window == null) return;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false);
                WindowInsetsController c = window.getInsetsController();
                if (c != null) {
                    c.hide(WindowInsets.Type.systemBars());
                    c.setSystemBarsBehavior(
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    );
                }
            } else {
                window.getDecorView().setSystemUiVisibility(
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_FULLSCREEN
                                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                );
            }
        } catch (Throwable ignored) {
        }
    }

    private void safeDismiss() {
        if (dismissed || isExiting || !isShowing()) return;
        isExiting = true;
        try {
            if (imageView != null && Math.abs(imageView.getTranslationY()) > 100f) {
                // 上下滑退出：直接淡出背景并关闭
                rootLayout.animate().alpha(0f).setDuration(140)
                        .setInterpolator(smoothInterpolator)
                        .withEndAction(() -> {
                            try { if (!dismissed && isShowing()) dismiss(); } catch (Throwable ignored) {}
                        }).start();
            } else if (rootLayout != null) {
                // 轻触关闭：轻微缩小 + 淡出
                if (imageView != null) {
                    imageView.animate().scaleX(0.93f).scaleY(0.93f).setDuration(170)
                            .setInterpolator(smoothInterpolator).start();
                }
                rootLayout.animate().alpha(0f).setDuration(170)
                        .setInterpolator(smoothInterpolator)
                        .withEndAction(() -> {
                            try { if (!dismissed && isShowing()) dismiss(); } catch (Throwable ignored) {}
                        }).start();
            } else {
                dismiss();
            }
        } catch (Throwable ignored) {
        }
    }

    private void updateDragFade(float fraction) {
        if (rootLayout == null) return;
        float clamped = Math.max(0f, Math.min(1f, fraction));
        int alpha = Math.round(255f * (1f - clamped * 0.72f));
        rootLayout.setBackgroundColor(Color.argb(alpha, 0, 0, 0));
    }

    private void updateCounter() {
        if (counterView == null) return;
        if (imageUrls.size() <= 1) {
            counterView.setVisibility(View.GONE);
        } else {
            counterView.setVisibility(View.VISIBLE);
            counterView.setText((currentIndex + 1) + " / " + imageUrls.size());
        }
    }

    private float getPageStride() {
        int w = rootLayout != null ? rootLayout.getWidth() : 0;
        if (w <= 0) {
            w = activity.getResources().getDisplayMetrics().widthPixels;
        }
        return Math.max(1, w) + pageGapPx;
    }

    private void onHorizontalDrag(float rawTotalX) {
        if (isAnimatingSwitch) return;
        if (imageUrls.size() <= 1) {
            imageView.setTranslationX(rawTotalX * 0.25f);
            return;
        }
        if (rawTotalX == 0f) {
            imageView.setTranslationX(0f);
            if (neighborView.getVisibility() == View.VISIBLE && activeNeighborDir != 0) {
                neighborView.setTranslationX(activeNeighborDir * getPageStride());
            }
            return;
        }
        int dir = rawTotalX < 0 ? 1 : -1;
        int nextIdx = currentIndex + dir;
        if (nextIdx < 0 || nextIdx >= imageUrls.size()) {
            // 第一张向右或最后一张向左：阻尼橡皮筋回弹
            activeNeighborDir = 0;
            neighborView.setVisibility(View.GONE);
            imageView.setTranslationX(rawTotalX * 0.28f);
            return;
        }
        float stride = getPageStride();
        imageView.setTranslationX(rawTotalX);
        if (activeNeighborDir != dir) {
            activeNeighborDir = dir;
            String nextUrl = imageUrls.get(nextIdx);
            Bitmap nextBmp = decodedBitmaps.get(nextUrl);
            if (nextBmp != null && !nextBmp.isRecycled()) {
                neighborView.setImageBitmap(nextBmp);
                neighborView.setVisibility(View.VISIBLE);
            } else {
                neighborView.setImageBitmap(null);
                neighborView.setVisibility(View.GONE);
                preloadSingleUrl(nextUrl, nextIdx);
            }
        }
        if (neighborView.getVisibility() == View.VISIBLE) {
            neighborView.setTranslationX(rawTotalX + dir * stride);
        }
    }

    private void onHorizontalRelease(float rawTotalX, float vx) {
        if (isAnimatingSwitch) return;
        float density = activity.getResources().getDisplayMetrics().density;
        float stride = getPageStride();
        float thresh = Math.max(70f * density, stride * 0.22f);
        int dir = 0;
        if (Math.abs(rawTotalX) > thresh) {
            dir = rawTotalX < 0 ? 1 : -1;
        } else if (Math.abs(vx) > 850f) {
            dir = vx < 0 ? 1 : -1;
        }
        int nextIdx = currentIndex + dir;
        if (dir == 0 || imageUrls.size() <= 1 || nextIdx < 0 || nextIdx >= imageUrls.size()) {
            snapBackHorizontal(stride);
            return;
        }
        // 确保目标方向的相邻图已经就位
        String nextUrl = imageUrls.get(nextIdx);
        Bitmap nextBmp = decodedBitmaps.get(nextUrl);
        if (nextBmp != null && !nextBmp.isRecycled() && activeNeighborDir != dir) {
            activeNeighborDir = dir;
            neighborView.setImageBitmap(nextBmp);
            neighborView.setTranslationX(rawTotalX + dir * stride);
            neighborView.setVisibility(View.VISIBLE);
        }

        isAnimatingSwitch = true;
        final int finalDir = dir;
        final int finalNext = nextIdx;
        final boolean hasNeighbor = (neighborView.getVisibility() == View.VISIBLE
                && nextBmp != null && !nextBmp.isRecycled());

        imageView.animate()
                .translationX(-finalDir * stride)
                .setDuration(220)
                .setInterpolator(smoothInterpolator)
                .withEndAction(() -> {
                    currentIndex = finalNext;
                    updateCounter();
                    rootLayout.setBackgroundColor(Color.BLACK);
                    errorView.setVisibility(View.GONE);
                    activeNeighborDir = 0;
                    isAnimatingSwitch = false;

                    String curUrl = getCurrentUrl();
                    Bitmap ready = decodedBitmaps.get(curUrl);
                    if (hasNeighbor && ready != null && !ready.isRecycled()) {
                        requestToken++;
                        decodedBitmap = ready;
                        rawBytes = MEMORY_CACHE.get(curUrl);
                        String cachedMime = MIME_CACHE.get(curUrl);
                        if (!TextUtils.isEmpty(cachedMime)) {
                            contentType = cachedMime;
                        }
                        loadingBar.setVisibility(View.GONE);
                        neighborView.animate().cancel();
                        neighborView.setTranslationX(0f);
                        imageView.animate().cancel();
                        imageView.setBitmap(ready);
                        final int switchSeq = requestToken;
                        imageView.postOnAnimation(() -> {
                            if (dismissed || requestToken != switchSeq || activeNeighborDir != 0) return;
                            neighborView.setVisibility(View.GONE);
                            neighborView.setImageBitmap(null);
                            neighborView.setTranslationX(0f);
                            pruneDecodedCache();
                            preloadAdjacent();
                        });
                    } else {
                        neighborView.animate().cancel();
                        neighborView.setVisibility(View.GONE);
                        neighborView.setImageBitmap(null);
                        neighborView.setTranslationX(0f);
                        imageView.setTranslationX(finalDir * stride);
                        imageView.setTranslationY(0f);
                        fetchCurrentImage(finalDir);
                    }
                })
                .start();

        if (hasNeighbor) {
            neighborView.animate()
                    .translationX(0f)
                    .setDuration(220)
                    .setInterpolator(smoothInterpolator)
                    .start();
        }
    }

    private void snapBackHorizontal(float stride) {
        final int prevDir = activeNeighborDir;
        activeNeighborDir = 0;
        isAnimatingSwitch = true;
        imageView.animate()
                .translationX(0f)
                .translationY(0f)
                .setDuration(190)
                .setInterpolator(smoothInterpolator)
                .withEndAction(() -> {
                    isAnimatingSwitch = false;
                    neighborView.setVisibility(View.GONE);
                    neighborView.setImageBitmap(null);
                    neighborView.setTranslationX(0f);
                })
                .start();
        if (neighborView.getVisibility() == View.VISIBLE && prevDir != 0) {
            neighborView.animate()
                    .translationX(prevDir * stride)
                    .setDuration(190)
                    .setInterpolator(smoothInterpolator)
                    .start();
        }
        updateDragFade(0f);
    }

    private void pruneDecodedCache() {
        Set<String> keep = new HashSet<>();
        for (int i = Math.max(0, currentIndex - 2); i <= Math.min(imageUrls.size() - 1, currentIndex + 2); i++) {
            keep.add(imageUrls.get(i));
        }
        Iterator<Map.Entry<String, Bitmap>> it = decodedBitmaps.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Bitmap> e = it.next();
            if (!keep.contains(e.getKey())) {
                Bitmap b = e.getValue();
                if (b != null && b != decodedBitmap && !b.isRecycled()) {
                    b.recycle();
                }
                it.remove();
            }
        }
    }

    private void preloadAdjacent() {
        if (imageUrls.size() <= 1 || dismissed) return;
        int[] candidates = new int[]{currentIndex + 1, currentIndex - 1};
        for (int idx : candidates) {
            if (idx >= 0 && idx < imageUrls.size()) {
                preloadSingleUrl(imageUrls.get(idx), idx);
            }
        }
    }

    private void preloadSingleUrl(String url, int idx) {
        if (TextUtils.isEmpty(url) || dismissed) return;
        Bitmap existing = decodedBitmaps.get(url);
        if (existing != null && !existing.isRecycled()) return;
        synchronized (prefetchingUrls) {
            if (prefetchingUrls.contains(url)) return;
            prefetchingUrls.add(url);
        }
        new Thread(() -> {
            try {
                byte[] data = MEMORY_CACHE.get(url);
                if (data == null) {
                    data = readDiskCache(url);
                    if (data != null) {
                        putMemoryCache(url, data);
                    }
                }
                if (data == null) {
                    data = downloadImageBytes(url, -1);
                }
                if (data == null || dismissed) return;
                Bitmap bmp = decodeSampledBitmap(data);
                if (bmp == null) return;
                if (dismissed) {
                    bmp.recycle();
                    return;
                }
                mainHandler.post(() -> {
                    if (dismissed) {
                        bmp.recycle();
                        return;
                    }
                    Bitmap old = decodedBitmaps.put(url, bmp);
                    if (old != null && old != bmp && old != decodedBitmap && !old.isRecycled()) {
                        old.recycle();
                    }
                    // 若用户此刻正拖向该方向，立即显示相邻图避免闪烁
                    if (activeNeighborDir != 0 && currentIndex + activeNeighborDir == idx && !isAnimatingSwitch) {
                        neighborView.setImageBitmap(bmp);
                        neighborView.setTranslationX(imageView.getTranslationX() + activeNeighborDir * getPageStride());
                        neighborView.setVisibility(View.VISIBLE);
                    }
                });
            } catch (Throwable ignored) {
            } finally {
                synchronized (prefetchingUrls) {
                    prefetchingUrls.remove(url);
                }
            }
        }).start();
    }

    private byte[] downloadImageBytes(String targetUrl, int token) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(targetUrl);
            conn = (HttpURLConnection) url.openConnection();
            if (ignoreSsl && conn instanceof HttpsURLConnection) {
                applyTrustAllSsl((HttpsURLConnection) conn);
            }
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            String cookies = CookieManager.getInstance().getCookie(targetUrl);
            if (!TextUtils.isEmpty(cookies)) {
                conn.setRequestProperty("Cookie", cookies);
            }
            if (!TextUtils.isEmpty(userAgent)) {
                conn.setRequestProperty("User-Agent", userAgent);
            }
            if (!TextUtils.isEmpty(referer)) {
                conn.setRequestProperty("Referer", referer);
            }
            conn.connect();
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new RuntimeException("HTTP " + code);
            }
            String ct = conn.getContentType();
            String mime = "image/webp";
            if (!TextUtils.isEmpty(ct)) {
                mime = ct.split(";")[0].trim().toLowerCase();
            }
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            try (InputStream is = conn.getInputStream()) {
                int n;
                while ((n = is.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                    if (dismissed || (token >= 0 && token != requestToken)) {
                        return null;
                    }
                }
            }
            byte[] data = bos.toByteArray();
            if (data.length == 0 || !isValidImageData(data)) {
                throw new RuntimeException("响应不是有效图片(" + mime + ")");
            }
            putMemoryCache(targetUrl, data);
            MIME_CACHE.put(targetUrl, mime);
            writeDiskCache(targetUrl, data);
            if (token >= 0 && token == requestToken) {
                contentType = mime;
            }
            return data;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static boolean isValidImageData(byte[] data) {
        if (data == null || data.length < 16) return false;
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        return bounds.outWidth > 0 && bounds.outHeight > 0;
    }

    private void evictCacheEntry(String url) {
        if (TextUtils.isEmpty(url)) return;
        MEMORY_CACHE.remove(url);
        MIME_CACHE.remove(url);
        try {
            File f = getDiskCacheFile(url);
            if (f != null && f.exists()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        } catch (Throwable ignored) {
        }
    }

    private static Bitmap decodeSampledBitmap(byte[] data) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);

        int maxDim = 4096;
        int sample = 1;
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    private void fetchCurrentImage() {
        fetchCurrentImage(0);
    }

    private void fetchCurrentImage(int slideInDir) {
        final String targetUrl = getCurrentUrl();
        if (TextUtils.isEmpty(targetUrl)) return;
        final int token = ++requestToken;

        errorView.setVisibility(View.GONE);
        Bitmap memBmp = decodedBitmaps.get(targetUrl);
        if (memBmp != null && !memBmp.isRecycled()) {
            decodedBitmap = memBmp;
            rawBytes = MEMORY_CACHE.get(targetUrl);
            String cachedMime = MIME_CACHE.get(targetUrl);
            if (!TextUtils.isEmpty(cachedMime)) {
                contentType = cachedMime;
            }
            loadingBar.setVisibility(View.GONE);
            imageView.setBitmap(memBmp);
            if (slideInDir != 0) {
                imageView.setTranslationX(slideInDir * getPageStride());
                imageView.animate().translationX(0f).setDuration(220)
                        .setInterpolator(smoothInterpolator).start();
            } else {
                imageView.setTranslationX(0f);
            }
            preloadAdjacent();
            return;
        }

        imageView.setBitmap(null);
        decodedBitmap = null;
        rawBytes = null;

        byte[] memCached = MEMORY_CACHE.get(targetUrl);
        if (memCached != null) {
            String cachedMime = MIME_CACHE.get(targetUrl);
            if (!TextUtils.isEmpty(cachedMime)) {
                contentType = cachedMime;
            }
            loadingBar.setVisibility(View.GONE);
            new Thread(() -> decodeAndShow(targetUrl, memCached, token, slideInDir)).start();
            return;
        }

        new Thread(() -> {
            try {
                byte[] diskCached = readDiskCache(targetUrl);
                if (diskCached != null) {
                    putMemoryCache(targetUrl, diskCached);
                    String cachedMime = MIME_CACHE.get(targetUrl);
                    if (!TextUtils.isEmpty(cachedMime) && token == requestToken) {
                        contentType = cachedMime;
                    }
                    decodeAndShow(targetUrl, diskCached, token, slideInDir);
                    return;
                }
                // 仅在真正未命中本地磁盘缓存、需要联网下载时才显示转圈
                mainHandler.post(() -> {
                    if (!dismissed && token == requestToken) {
                        loadingBar.setVisibility(View.VISIBLE);
                    }
                });
                byte[] data = downloadImageBytes(targetUrl, token);
                if (data == null) return;
                decodeAndShow(targetUrl, data, token, slideInDir);
            } catch (Throwable e) {
                mainHandler.post(() -> {
                    if (dismissed || token != requestToken) return;
                    loadingBar.setVisibility(View.GONE);
                    imageView.setTranslationX(0f);
                    errorView.setText("图片加载失败：" + e.getMessage() + "\n点击此处可尝试直接下载");
                    errorView.setVisibility(View.VISIBLE);
                });
            }
        }).start();
    }

    private void decodeAndShow(String targetUrl, byte[] data, int token, int slideInDir) {
        decodeAndShow(targetUrl, data, token, slideInDir, true);
    }

    private void decodeAndShow(String targetUrl, byte[] data, int token, int slideInDir, boolean allowRetry) {
        try {
            Bitmap bmp = decodeSampledBitmap(data);
            if (bmp == null) {
                if (allowRetry) {
                    evictCacheEntry(targetUrl);
                    byte[] fresh = downloadImageBytes(targetUrl, token);
                    if (fresh != null) {
                        decodeAndShow(targetUrl, fresh, token, slideInDir, false);
                        return;
                    }
                }
                throw new RuntimeException("无法解码图片");
            }
            if (dismissed || token != requestToken) {
                bmp.recycle();
                return;
            }
            mainHandler.post(() -> {
                if (dismissed || token != requestToken) {
                    bmp.recycle();
                    return;
                }
                rawBytes = data;
                Bitmap old = decodedBitmaps.put(targetUrl, bmp);
                if (old != null && old != bmp && !old.isRecycled()) {
                    old.recycle();
                }
                decodedBitmap = bmp;
                loadingBar.setVisibility(View.GONE);
                errorView.setVisibility(View.GONE);
                imageView.setBitmap(bmp);
                if (slideInDir != 0) {
                    imageView.setTranslationX(slideInDir * getPageStride());
                    imageView.animate().translationX(0f).setDuration(220)
                            .setInterpolator(smoothInterpolator).start();
                } else {
                    imageView.setTranslationX(0f);
                }
                pruneDecodedCache();
                preloadAdjacent();
            });
        } catch (Throwable e) {
            mainHandler.post(() -> {
                if (dismissed || token != requestToken) return;
                loadingBar.setVisibility(View.GONE);
                imageView.setTranslationX(0f);
                errorView.setText("图片解码失败：" + e.getMessage() + "\n点击此处可尝试直接下载");
                errorView.setVisibility(View.VISIBLE);
            });
        }
    }

    private void showActionsMenu() {
        String currentUrl = getCurrentUrl();
        if (TextUtils.isEmpty(currentUrl)) return;
        TgUi.Sheet sheet = TgUi.createBottomSheet(activity, true, "图片操作", true);
        LinearLayout card = TgUi.createCard(activity, true);
        TgUi.addActionRow(card, true, "⧉", TgUi.ICON_BLUE, "复制图片", "", false, false, false, () -> {
            sheet.dismiss();
            copyImageToClipboard();
        });
        TgUi.addActionRow(card, true, "↓", TgUi.ICON_GREEN, "保存到相册", "", false, false, false, () -> {
            sheet.dismiss();
            saveImageToGallery();
        });
        TgUi.addActionRow(card, true, "↗", TgUi.ICON_PURPLE, "在浏览器打开", "", false, false, false, () -> {
            sheet.dismiss();
            try {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)));
            } catch (ActivityNotFoundException ignored) {
            }
        });
        TgUi.addActionRow(card, true, "⛓", TgUi.ICON_ORANGE, "复制图片链接", "", false, false, true, () -> {
            sheet.dismiss();
            ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("image_url", currentUrl));
                Toast.makeText(activity, "已复制图片链接", Toast.LENGTH_SHORT).show();
            }
        });
        sheet.content.addView(card);
        sheet.show();
    }

    private void copyImageToClipboard() {
        final Bitmap bmpSnapshot = decodedBitmap;
        final byte[] bytesSnapshot = rawBytes;
        if (bmpSnapshot == null && bytesSnapshot == null) {
            Toast.makeText(activity, "图片尚未加载完成", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            try {
                File dir = new File(activity.getCacheDir(), ImageContentProvider.CACHE_SUBDIR);
                if (!dir.exists() && !dir.mkdirs()) {
                    throw new RuntimeException("无法创建缓存目录");
                }
                File[] oldFiles = dir.listFiles();
                if (oldFiles != null) {
                    for (File f : oldFiles) {
                        //noinspection ResultOfMethodCallIgnored
                        f.delete();
                    }
                }
                File outFile = new File(dir, "copied_" + System.currentTimeMillis() + ".png");
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    if (bmpSnapshot != null && !bmpSnapshot.isRecycled()) {
                        bmpSnapshot.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    } else if (bytesSnapshot != null) {
                        fos.write(bytesSnapshot);
                    } else {
                        throw new RuntimeException("图片已释放");
                    }
                }
                Uri contentUri = ImageContentProvider.getUriForFile(activity, outFile);
                mainHandler.post(() -> {
                    ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        ClipData clip = ClipData.newUri(activity.getContentResolver(), "image", contentUri);
                        cm.setPrimaryClip(clip);
                        Toast.makeText(activity, "已复制图片", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Throwable e) {
                mainHandler.post(() ->
                        Toast.makeText(activity, "复制失败：" + e.getMessage(), Toast.LENGTH_SHORT).show()
                );
            }
        }).start();
    }

    private void saveImageToGallery() {
        final byte[] data = rawBytes;
        final String currentUrl = getCurrentUrl();
        if (data == null) {
            fallbackDownloadManager(currentUrl);
            return;
        }
        new Thread(() -> {
            try {
                String filename = resolveFilename(currentUrl);
                String mime = guessMime(filename);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Images.Media.DISPLAY_NAME, filename);
                    values.put(MediaStore.Images.Media.MIME_TYPE, mime);
                    values.put(MediaStore.Images.Media.RELATIVE_PATH,
                            Environment.DIRECTORY_PICTURES + "/MuseConnect");
                    ContentResolver resolver = activity.getContentResolver();
                    Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) {
                        throw new RuntimeException("创建相册文件失败");
                    }
                    try (OutputStream os = resolver.openOutputStream(uri)) {
                        if (os == null) throw new RuntimeException("无法写入文件");
                        os.write(data);
                    }
                } else {
                    File pubDir = new File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                            "MuseConnect"
                    );
                    if (!pubDir.exists() && !pubDir.mkdirs()) {
                        throw new RuntimeException("无法创建相册目录");
                    }
                    File outFile = new File(pubDir, filename);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        fos.write(data);
                    }
                    activity.sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(outFile)));
                }
                mainHandler.post(() ->
                        Toast.makeText(activity, "已保存到相册/MuseConnect：" + filename, Toast.LENGTH_SHORT).show()
                );
            } catch (Throwable e) {
                mainHandler.post(() -> fallbackDownloadManager(currentUrl));
            }
        }).start();
    }

    private void fallbackDownloadManager(String url) {
        try {
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            String cookies = CookieManager.getInstance().getCookie(url);
            if (cookies != null) {
                req.addRequestHeader("Cookie", cookies);
            }
            if (!TextUtils.isEmpty(userAgent)) {
                req.addRequestHeader("User-Agent", userAgent);
            }
            String filename = resolveFilename(url);
            req.setTitle(filename);
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, filename);
            DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm != null) {
                dm.enqueue(req);
                Toast.makeText(activity, "开始下载：" + filename, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable e) {
            Toast.makeText(activity, "下载失败", Toast.LENGTH_SHORT).show();
        }
    }

    private String resolveFilename(String url) {
        String name = URLUtil.guessFileName(url, null, contentType);
        if (TextUtils.isEmpty(name)) {
            name = "muse_" + System.currentTimeMillis() + ".webp";
        }
        return name;
    }

    private String guessMime(String filename) {
        String lower = filename.toLowerCase();
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".bmp")) return "image/bmp";
        if (lower.endsWith(".avif")) return "image/avif";
        return "image/webp";
    }

    private static void putMemoryCache(String url, byte[] data) {
        if (url != null && data != null && data.length <= MAX_MEMORY_ITEM_BYTES) {
            MEMORY_CACHE.put(url, data);
        }
    }

    private static File getPersistentCacheDir(Context context) {
        File dir = new File(context.getFilesDir(), DISK_CACHE_DIR);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private File getDiskCacheFile(String url) {
        File dir = getPersistentCacheDir(activity);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return new File(dir, sb.toString() + ".bin");
        } catch (Exception e) {
            return new File(dir, Math.abs(url.hashCode()) + ".bin");
        }
    }

    private byte[] readDiskCache(String url) {
        try {
            File f = getDiskCacheFile(url);
            if (!f.exists() || f.length() <= 0) {
                // 兼容读取旧版 getCacheDir() 中的缓存文件并迁移至持久化目录
                File legacy = new File(new File(activity.getCacheDir(), DISK_CACHE_DIR), f.getName());
                if (legacy.exists() && legacy.length() > 0) {
                    f = legacy;
                } else {
                    return null;
                }
            }
            //noinspection ResultOfMethodCallIgnored
            f.setLastModified(System.currentTimeMillis());
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(f.length(), 2 * 1024 * 1024));
            try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) != -1) {
                    bos.write(buf, 0, n);
                }
            }
            return bos.toByteArray();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void writeDiskCache(String url, byte[] data) {
        try {
            File f = getDiskCacheFile(url);
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(data);
            }
            trimDiskCacheIfNeeded(f.getParentFile());
        } catch (Throwable ignored) {
        }
    }

    private long getMaxDiskCacheBytes() {
        int mb = new SiteStore(activity).getMaxCacheMb();
        return mb * 1024L * 1024L;
    }

    private void trimDiskCacheIfNeeded(File dir) {
        trimDiskCacheDir(dir, getMaxDiskCacheBytes());
    }

    private static void trimDiskCacheDir(File dir, long maxBytes) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) return;
        long total = 0;
        for (File f : files) total += f.length();
        if (total <= maxBytes) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            if (total <= maxBytes) break;
            long len = f.length();
            if (f.delete()) total -= len;
        }
    }

    public static long getDiskCacheSizeBytes(Context context) {
        File dir = getPersistentCacheDir(context);
        if (!dir.exists()) return 0L;
        File[] files = dir.listFiles();
        if (files == null) return 0L;
        long total = 0L;
        for (File f : files) total += f.length();
        return total;
    }

    public static void trimDiskCacheNow(Context context, long maxBytes) {
        File dir = getPersistentCacheDir(context);
        trimDiskCacheDir(dir, maxBytes);
    }

    public static void clearAllCache(Context context) {
        MEMORY_CACHE.clear();
        MIME_CACHE.clear();
        File[] dirs = new File[]{
                getPersistentCacheDir(context),
                new File(context.getCacheDir(), DISK_CACHE_DIR)
        };
        for (File dir : dirs) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    //noinspection ResultOfMethodCallIgnored
                    f.delete();
                }
            }
        }
    }

    private static void applyTrustAllSsl(HttpsURLConnection conn) {
        try {
            TrustManager[] tm = new TrustManager[]{
                    new X509TrustManager() {
                        @Override public void checkClientTrusted(X509Certificate[] c, String a) {}
                        @Override public void checkServerTrusted(X509Certificate[] c, String a) {}
                        @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    }
            };
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, tm, new SecureRandom());
            conn.setSSLSocketFactory(sc.getSocketFactory());
            conn.setHostnameVerifier((h, s) -> true);
        } catch (Exception ignored) {
        }
    }

    /**
     * 零依赖图片查看控件：
     * - 未放大时：左右滑动切上一张/下一张、上下滑动退出关闭
     * - 放大后：双指缩放、拖拽平移、双击还原
     * - 轻触关闭、长按弹出操作菜单
     */
    private static class ZoomableImageView extends ImageView {

        interface FadeCallback {
            void onFade(float fraction);
        }

        private final Matrix matrix = new Matrix();
        private final float[] values = new float[9];
        private final ScaleGestureDetector scaleDetector;
        private final GestureDetector gestureDetector;
        private final int touchSlop;
        private final float density;

        private VelocityTracker velocityTracker;
        private Bitmap bitmap;
        private float minScale = 1f;
        private float maxScale = 5f;
        private float currentScale = 1f;
        private float downX, downY, lastX, lastY;
        private int swipeMode = 0; // 0=none, 1=horizontal(switch), 2=vertical(dismiss)
        private boolean isDragging = false;
        private boolean multiTouchOccurred = false;

        interface HorizontalDragCallback {
            void onDrag(float totalX);
        }

        interface HorizontalReleaseCallback {
            void onRelease(float totalX, float vx);
        }

        private Runnable onSingleTap;
        private Runnable onLongPress;
        private HorizontalDragCallback onHorizontalDrag;
        private HorizontalReleaseCallback onHorizontalRelease;
        private FadeCallback onFade;

        ZoomableImageView(Context context) {
            super(context);
            setScaleType(ScaleType.MATRIX);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            density = context.getResources().getDisplayMetrics().density;

            scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector detector) {
                    if (bitmap == null || bitmap.isRecycled()) return false;
                    float factor = detector.getScaleFactor();
                    float target = currentScale * factor;
                    if (target < minScale) {
                        factor = minScale / currentScale;
                    } else if (target > maxScale) {
                        factor = maxScale / currentScale;
                    }
                    matrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
                    currentScale *= factor;
                    fixTranslation();
                    setImageMatrix(matrix);
                    return true;
                }
            });

            gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onSingleTapConfirmed(MotionEvent e) {
                    if (onSingleTap != null) onSingleTap.run();
                    return true;
                }

                @Override
                public void onLongPress(MotionEvent e) {
                    if (swipeMode == 0 && !scaleDetector.isInProgress() && onLongPress != null) {
                        onLongPress.run();
                    }
                }

                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    if (bitmap == null || bitmap.isRecycled()) return false;
                    final float startScale = currentScale;
                    final float targetScale = (currentScale > minScale * 1.15f)
                            ? minScale : Math.min(minScale * 2.5f, maxScale);
                    final float pivotX = e.getX();
                    final float pivotY = e.getY();
                    ValueAnimator va = ValueAnimator.ofFloat(0f, 1f);
                    va.setDuration(220);
                    va.setInterpolator(new DecelerateInterpolator(1.8f));
                    va.addUpdateListener(anim -> {
                        if (bitmap == null || bitmap.isRecycled()) {
                            anim.cancel();
                            return;
                        }
                        float frac = (Float) anim.getAnimatedValue();
                        float desired = startScale + (targetScale - startScale) * frac;
                        float step = desired / currentScale;
                        matrix.postScale(step, step, pivotX, pivotY);
                        currentScale = desired;
                        fixTranslation();
                        setImageMatrix(matrix);
                    });
                    va.start();
                    return true;
                }
            });
        }

        void setCallbacks(Runnable onSingleTap, Runnable onLongPress,
                          HorizontalDragCallback onHorizontalDrag,
                          HorizontalReleaseCallback onHorizontalRelease,
                          FadeCallback onFade) {
            this.onSingleTap = onSingleTap;
            this.onLongPress = onLongPress;
            this.onHorizontalDrag = onHorizontalDrag;
            this.onHorizontalRelease = onHorizontalRelease;
            this.onFade = onFade;
        }

        void setBitmap(Bitmap bmp) {
            this.bitmap = bmp;
            setTranslationX(0f);
            setTranslationY(0f);
            setScaleX(1f);
            setScaleY(1f);
            if (bmp != null && !bmp.isRecycled()) {
                setImageBitmap(bmp);
                if (getWidth() > 0 && getHeight() > 0) {
                    fitToCenter();
                } else {
                    post(this::fitToCenter);
                }
            } else {
                matrix.reset();
                setImageMatrix(matrix);
                setImageBitmap(null);
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (bitmap != null && !bitmap.isRecycled()) {
                fitToCenter();
            }
        }

        private void fitToCenter() {
            if (bitmap == null || bitmap.isRecycled() || getWidth() == 0 || getHeight() == 0) return;
            float vw = getWidth();
            float vh = getHeight();
            float bw = bitmap.getWidth();
            float bh = bitmap.getHeight();
            if (bw <= 0 || bh <= 0) return;
            minScale = Math.min(vw / bw, vh / bh);
            currentScale = minScale;
            maxScale = Math.max(minScale * 5f, 3f);
            float dx = (vw - bw * minScale) * 0.5f;
            float dy = (vh - bh * minScale) * 0.5f;
            matrix.reset();
            matrix.postScale(minScale, minScale);
            matrix.postTranslate(dx, dy);
            setImageMatrix(matrix);
        }

        private void fixTranslation() {
            if (bitmap == null || bitmap.isRecycled()) return;
            matrix.getValues(values);
            float tx = values[Matrix.MTRANS_X];
            float ty = values[Matrix.MTRANS_Y];
            float scaledW = bitmap.getWidth() * currentScale;
            float scaledH = bitmap.getHeight() * currentScale;
            float vw = getWidth();
            float vh = getHeight();

            float dx = 0f, dy = 0f;
            if (scaledW <= vw) {
                dx = (vw - scaledW) * 0.5f - tx;
            } else if (tx > 0) {
                dx = -tx;
            } else if (tx + scaledW < vw) {
                dx = vw - (tx + scaledW);
            }
            if (scaledH <= vh) {
                dy = (vh - scaledH) * 0.5f - ty;
            } else if (ty > 0) {
                dy = -ty;
            } else if (ty + scaledH < vh) {
                dy = vh - (ty + scaledH);
            }
            matrix.postTranslate(dx, dy);
        }

        private void resetPositionSmooth() {
            animate().translationX(0f).translationY(0f).setDuration(190)
                    .setInterpolator(new DecelerateInterpolator(1.8f)).start();
            if (onFade != null) onFade.onFade(0f);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }
            // 使用屏幕绝对坐标，避免 View 本身 translationX/Y 变化导致下一帧 getX()/getY() 反向回弹振荡
            float rawX = event.getRawX();
            float rawY = event.getRawY();
            MotionEvent vtEvent = MotionEvent.obtain(event);
            vtEvent.offsetLocation(rawX - event.getX(), rawY - event.getY());
            velocityTracker.addMovement(vtEvent);
            vtEvent.recycle();

            scaleDetector.onTouchEvent(event);
            gestureDetector.onTouchEvent(event);

            boolean isZoomed = currentScale > minScale * 1.05f;

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = rawX;
                    downY = rawY;
                    lastX = rawX;
                    lastY = rawY;
                    swipeMode = 0;
                    isDragging = true;
                    multiTouchOccurred = false;
                    break;

                case MotionEvent.ACTION_POINTER_DOWN:
                    multiTouchOccurred = true;
                    swipeMode = 0;
                    resetPositionSmooth();
                    break;

                case MotionEvent.ACTION_MOVE:
                    if (isDragging && !scaleDetector.isInProgress() && !multiTouchOccurred
                            && event.getPointerCount() == 1) {
                        float dx = rawX - lastX;
                        float dy = rawY - lastY;
                        if (isZoomed) {
                            matrix.postTranslate(dx, dy);
                            fixTranslation();
                            setImageMatrix(matrix);
                        } else {
                            float totalX = rawX - downX;
                            float totalY = rawY - downY;
                            if (swipeMode == 0 && (Math.abs(totalX) > touchSlop || Math.abs(totalY) > touchSlop)) {
                                swipeMode = Math.abs(totalX) >= Math.abs(totalY) ? 1 : 2;
                            }
                            if (swipeMode == 1) {
                                if (onHorizontalDrag != null) {
                                    onHorizontalDrag.onDrag(totalX);
                                } else {
                                    setTranslationX(totalX);
                                }
                            } else if (swipeMode == 2) {
                                setTranslationY(totalY);
                                if (onFade != null) {
                                    onFade.onFade(Math.min(1f, Math.abs(totalY) / (260f * density)));
                                }
                            }
                        }
                    }
                    lastX = rawX;
                    lastY = rawY;
                    break;

                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    float totalX = rawX - downX;
                    float totalY = rawY - downY;
                    velocityTracker.computeCurrentVelocity(1000);
                    float vx = velocityTracker.getXVelocity();
                    float vy = velocityTracker.getYVelocity();

                    if (!isZoomed && !multiTouchOccurred) {
                        float vThresh = 85f * density;
                        if (swipeMode == 1) {
                            if (onHorizontalRelease != null) {
                                onHorizontalRelease.onRelease(totalX, vx);
                            } else {
                                resetPositionSmooth();
                            }
                        } else if (swipeMode == 2 && (Math.abs(totalY) > vThresh || Math.abs(vy) > 900f)) {
                            float targetY = totalY >= 0 ? getHeight() : -getHeight();
                            animate().translationY(targetY).setDuration(180)
                                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.8f))
                                    .withEndAction(() -> {
                                        if (onSingleTap != null) onSingleTap.run();
                                    }).start();
                        } else if (swipeMode == 2) {
                            resetPositionSmooth();
                        }
                    }

                    swipeMode = 0;
                    isDragging = false;
                    multiTouchOccurred = false;
                    velocityTracker.recycle();
                    velocityTracker = null;
                    break;
            }
            return true;
        }
    }
}

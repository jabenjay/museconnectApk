package com.museconnect.shell;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * Telegram Web A / Telegram mobile design system helper (zero external dependencies).
 * Shared by MainActivity, ImageViewerDialog, and UpdateChecker so every native screen,
 * dialog, sheet, switch, input, and button matches Telegram consistently.
 */
final class TgUi {

    static final int BTN_PRIMARY = 0;
    static final int BTN_SOFT = 1;
    static final int BTN_DANGER = 2;
    static final int BTN_NEUTRAL = 3;

    // Telegram icon badge colors (classic clean palette)
    static final int ICON_BLUE = Color.parseColor("#3390EC");
    static final int ICON_INDIGO = Color.parseColor("#5865F2");
    static final int ICON_PURPLE = Color.parseColor("#8774E1");
    static final int ICON_GREEN = Color.parseColor("#34C759");
    static final int ICON_TEAL = Color.parseColor("#2AB1B1");
    static final int ICON_ORANGE = Color.parseColor("#FF9500");
    static final int ICON_RED = Color.parseColor("#E53935");
    static final int ICON_SLATE = Color.parseColor("#6B7280");
    static final int ICON_PINK = Color.parseColor("#EC4899");

    private static int customAccentDark = 0;
    private static int customAccentLight = 0;

    static void setCustomAccent(int darkColor, int lightColor) {
        customAccentDark = darkColor;
        customAccentLight = lightColor;
    }

    private TgUi() {}

    static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }

    static int bg(boolean dark) {
        return dark ? Color.parseColor("#0F0F0F") : Color.parseColor("#F4F4F5");
    }

    static int card(boolean dark) {
        return dark ? Color.parseColor("#212121") : Color.parseColor("#FFFFFF");
    }

    static int divider(boolean dark) {
        return dark ? Color.parseColor("#303030") : Color.parseColor("#E6E6E8");
    }

    static int border(boolean dark) {
        return dark ? Color.parseColor("#2E2E2E") : Color.parseColor("#E5E7EB");
    }

    static int textPrimary(boolean dark) {
        return dark ? Color.parseColor("#FFFFFF") : Color.parseColor("#000000");
    }

    static int textSecondary(boolean dark) {
        return dark ? Color.parseColor("#AAAAAA") : Color.parseColor("#707579");
    }

    static int accent(boolean dark) {
        if (dark && customAccentDark != 0) return customAccentDark;
        if (!dark && customAccentLight != 0) return customAccentLight;
        return dark ? Color.parseColor("#8774E1") : Color.parseColor("#3390EC");
    }

    static int accentSoft(boolean dark) {
        int base = accent(dark);
        return Color.argb(dark ? 0x26 : 0x1A, Color.red(base), Color.green(base), Color.blue(base));
    }

    static int danger(boolean dark) {
        return dark ? Color.parseColor("#FF595A") : Color.parseColor("#E53935");
    }

    static int dangerSoft(boolean dark) {
        return dark ? Color.parseColor("#26FF595A") : Color.parseColor("#1AE53935");
    }

    static int inputBg(boolean dark) {
        return dark ? Color.parseColor("#181818") : Color.parseColor("#FFFFFF");
    }

    static int inputBorder(boolean dark) {
        return dark ? Color.parseColor("#3E3E42") : Color.parseColor("#DADCE0");
    }

    static int rippleColor(boolean dark) {
        return dark ? Color.parseColor("#22FFFFFF") : Color.parseColor("#12000000");
    }

    static GradientDrawable roundRect(int fillColor, float radiusPx, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        if (strokePx > 0) {
            d.setStroke(strokePx, strokeColor);
        }
        return d;
    }

    static GradientDrawable topRoundRect(int fillColor, float topRadiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(fillColor);
        d.setCornerRadii(new float[]{
                topRadiusPx, topRadiusPx,
                topRadiusPx, topRadiusPx,
                0f, 0f,
                0f, 0f
        });
        return d;
    }

    static RippleDrawable rippleBg(int normalColor, int rippleColor, float radiusPx) {
        GradientDrawable content = roundRect(normalColor, radiusPx, Color.TRANSPARENT, 0);
        GradientDrawable mask = roundRect(Color.WHITE, radiusPx, Color.TRANSPARENT, 0);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask);
    }

    static final class Sheet {
        final Dialog dialog;
        final LinearLayout content;
        final LinearLayout footer;
        final TextView titleView;

        Sheet(Dialog dialog, LinearLayout content, LinearLayout footer, TextView titleView) {
            this.dialog = dialog;
            this.content = content;
            this.footer = footer;
            this.titleView = titleView;
        }

        void show() {
            dialog.show();
        }

        void dismiss() {
            dialog.dismiss();
        }
    }

    static Sheet createBottomSheet(Context ctx, boolean dark, String title, boolean cancelable) {
        Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(cancelable);
        dialog.setCanceledOnTouchOutside(cancelable);

        LinearLayout shell = new LinearLayout(ctx);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(topRoundRect(bg(dark), dp(ctx, 20)));

        // Top drag handle bar
        LinearLayout handleWrap = new LinearLayout(ctx);
        handleWrap.setGravity(Gravity.CENTER);
        handleWrap.setPadding(0, dp(ctx, 10), 0, dp(ctx, 4));
        View handle = new View(ctx);
        handle.setBackground(roundRect(
                dark ? Color.parseColor("#4A4A4F") : Color.parseColor("#D1D5DB"),
                dp(ctx, 2), Color.TRANSPARENT, 0));
        handleWrap.addView(handle, new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 4)));
        shell.addView(handleWrap);

        // Header bar (title + circular close button)
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(ctx, 18), dp(ctx, 4), dp(ctx, 14), dp(ctx, 10));

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextSize(17);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(textPrimary(dark));
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (cancelable) {
            TextView closeBtn = new TextView(ctx);
            closeBtn.setText("✕");
            closeBtn.setTextSize(13);
            closeBtn.setGravity(Gravity.CENTER);
            closeBtn.setTextColor(textSecondary(dark));
            int closeBg = dark ? Color.parseColor("#2E2E32") : Color.parseColor("#E5E7EB");
            closeBtn.setBackground(rippleBg(closeBg, rippleColor(dark), dp(ctx, 15)));
            closeBtn.setOnClickListener(v -> dialog.dismiss());
            header.addView(closeBtn, new LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28)));
        }
        shell.addView(header);

        // Scrollable content area
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(ctx, 12), 0, dp(ctx, 12), dp(ctx, 14));
        scroll.addView(content);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        shell.addView(scroll, scrollLp);

        // Optional fixed footer (visible when caller adds buttons)
        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 16));
        footer.setBackgroundColor(card(dark));
        footer.setVisibility(View.GONE);
        shell.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(shell);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setWindowAnimations(R.style.TgBottomSheetAnim);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.dimAmount = dark ? 0.62f : 0.42f;
            int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
            int screenH = ctx.getResources().getDisplayMetrics().heightPixels;
            lp.width = Math.min(screenW, dp(ctx, 560));
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
            // Cap max sheet height to ~84% of screen so long forms/settings scroll cleanly
            shell.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                int maxH = (int) (screenH * 0.84f);
                if (v.getHeight() > maxH) {
                    ViewGroup.LayoutParams glp = v.getLayoutParams();
                    glp.height = maxH;
                    v.setLayoutParams(glp);
                }
            });
        }
        return new Sheet(dialog, content, footer, tvTitle);
    }

    static Sheet createCenterDialog(Context ctx, boolean dark, String title, boolean cancelable) {
        Dialog dialog = new Dialog(ctx);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(cancelable);
        dialog.setCanceledOnTouchOutside(cancelable);

        LinearLayout shell = new LinearLayout(ctx);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(roundRect(card(dark), dp(ctx, 18), border(dark), Math.max(1, dp(ctx, 1) / 2)));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(ctx, 20), dp(ctx, 18), dp(ctx, 16), dp(ctx, 6));

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextSize(17);
        tvTitle.setTypeface(null, Typeface.BOLD);
        tvTitle.setTextColor(textPrimary(dark));
        header.addView(tvTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        shell.addView(header);

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = new LinearLayout(ctx);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(ctx, 20), dp(ctx, 4), dp(ctx, 20), dp(ctx, 12));
        scroll.addView(content);
        shell.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END);
        footer.setPadding(dp(ctx, 16), dp(ctx, 6), dp(ctx, 16), dp(ctx, 14));
        footer.setVisibility(View.GONE);
        shell.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        dialog.setContentView(shell);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.CENTER);
            w.setWindowAnimations(R.style.TgCenterDialogAnim);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.dimAmount = dark ? 0.62f : 0.42f;
            int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
            lp.width = Math.min((int) (screenW * 0.90f), dp(ctx, 420));
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            w.setAttributes(lp);
        }
        return new Sheet(dialog, content, footer, tvTitle);
    }

    static void addSectionLabel(LinearLayout parent, boolean dark, String label) {
        TextView tv = new TextView(parent.getContext());
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(accent(dark));
        tv.setPadding(dp(parent.getContext(), 14), dp(parent.getContext(), 12),
                dp(parent.getContext(), 14), dp(parent.getContext(), 5));
        parent.addView(tv);
    }

    static LinearLayout createCard(Context ctx, boolean dark) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(roundRect(card(dark), dp(ctx, 14), border(dark), Math.max(1, dp(ctx, 1) / 2)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 4);
        card.setLayoutParams(lp);
        return card;
    }

    static TextView createIconBadge(Context ctx, String symbol, int bgColor) {
        TextView badge = new TextView(ctx);
        badge.setText(symbol);
        badge.setTextSize(14);
        badge.setTextColor(Color.WHITE);
        badge.setGravity(Gravity.CENTER);
        badge.setBackground(roundRect(bgColor, dp(ctx, 8), Color.TRANSPARENT, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(ctx, 28), dp(ctx, 28));
        lp.rightMargin = dp(ctx, 12);
        badge.setLayoutParams(lp);
        return badge;
    }

    private static void addInsetDivider(LinearLayout card, boolean dark, boolean hasIcon) {
        Context ctx = card.getContext();
        View div = new View(ctx);
        div.setBackgroundColor(divider(dark));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1) / 2));
        lp.leftMargin = hasIcon ? dp(ctx, 54) : dp(ctx, 16);
        lp.rightMargin = dp(ctx, 0);
        card.addView(div, lp);
    }

    static void addActionRow(LinearLayout card, boolean dark,
                             String iconSymbol, int iconBg,
                             String title, String subtitle,
                             boolean danger, boolean showChevron,
                             boolean isLast, Runnable onClick) {
        Context ctx = card.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 48));
        row.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        row.setBackground(rippleBg(Color.TRANSPARENT, rippleColor(dark), dp(ctx, 12)));
        row.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
        });

        boolean hasIcon = !TextUtils.isEmpty(iconSymbol);
        if (hasIcon) {
            row.addView(createIconBadge(ctx, iconSymbol, danger ? danger(dark) : iconBg));
        }

        TextView main = new TextView(ctx);
        main.setText(title);
        main.setTextSize(15);
        main.setTextColor(danger ? danger(dark) : textPrimary(dark));
        main.setSingleLine(true);
        main.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(main, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(13);
            sub.setTextColor(textSecondary(dark));
            sub.setSingleLine(true);
            sub.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            subLp.leftMargin = dp(ctx, 8);
            row.addView(sub, subLp);
        }

        if (showChevron) {
            TextView chevron = new TextView(ctx);
            chevron.setText("›");
            chevron.setTextSize(19);
            chevron.setTextColor(dark ? Color.parseColor("#6E6E73") : Color.parseColor("#B5B9BE"));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.leftMargin = dp(ctx, 6);
            row.addView(chevron, cLp);
        }

        card.addView(row);
        if (!isLast) {
            addInsetDivider(card, dark, hasIcon);
        }
    }

    static View createTgSwitch(Context ctx, boolean dark, boolean checked) {
        FrameLayout track = new FrameLayout(ctx);
        int trackW = dp(ctx, 42);
        int trackH = dp(ctx, 24);
        int thumbSize = dp(ctx, 18);
        int trackColor = checked
                ? accent(dark)
                : (dark ? Color.parseColor("#47474D") : Color.parseColor("#CFD4DC"));
        track.setBackground(roundRect(trackColor, trackH / 2f, Color.TRANSPARENT, 0));
        track.setLayoutParams(new LinearLayout.LayoutParams(trackW, trackH));

        View thumb = new View(ctx);
        thumb.setBackground(roundRect(Color.WHITE, thumbSize / 2f, Color.TRANSPARENT, 0));
        FrameLayout.LayoutParams tLp = new FrameLayout.LayoutParams(thumbSize, thumbSize);
        tLp.gravity = Gravity.CENTER_VERTICAL | (checked ? Gravity.END : Gravity.START);
        int m = dp(ctx, 3);
        tLp.setMargins(m, 0, m, 0);
        track.addView(thumb, tLp);
        return track;
    }

    static void addToggleRow(LinearLayout card, boolean dark,
                             String iconSymbol, int iconBg,
                             String title, String subtitle,
                             boolean checked, boolean isLast,
                             Runnable onToggle) {
        Context ctx = card.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 50));
        row.setPadding(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9));
        row.setBackground(rippleBg(Color.TRANSPARENT, rippleColor(dark), dp(ctx, 12)));
        row.setOnClickListener(v -> {
            if (onToggle != null) onToggle.run();
        });

        boolean hasIcon = !TextUtils.isEmpty(iconSymbol);
        if (hasIcon) {
            row.addView(createIconBadge(ctx, iconSymbol, iconBg));
        }

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView main = new TextView(ctx);
        main.setText(title);
        main.setTextSize(15);
        main.setTextColor(textPrimary(dark));
        textCol.addView(main);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(textSecondary(dark));
            textCol.addView(sub);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View sw = createTgSwitch(ctx, dark, checked);
        LinearLayout.LayoutParams swLp = (LinearLayout.LayoutParams) sw.getLayoutParams();
        swLp.leftMargin = dp(ctx, 10);
        row.addView(sw, swLp);

        card.addView(row);
        if (!isLast) {
            addInsetDivider(card, dark, hasIcon);
        }
    }

    static void addRadioRow(LinearLayout card, boolean dark,
                            String title, String subtitle,
                            boolean selected, boolean isLast,
                            Runnable onClick) {
        Context ctx = card.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 50));
        row.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        row.setBackground(rippleBg(Color.TRANSPARENT, rippleColor(dark), dp(ctx, 12)));
        row.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
        });

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView main = new TextView(ctx);
        main.setText(title);
        main.setTextSize(15);
        main.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        main.setTextColor(selected ? accent(dark) : textPrimary(dark));
        textCol.addView(main);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView sub = new TextView(ctx);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(textSecondary(dark));
            textCol.addView(sub);
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView check = new TextView(ctx);
        check.setText(selected ? "✓" : "");
        check.setTextSize(13);
        check.setTypeface(null, Typeface.BOLD);
        check.setGravity(Gravity.CENTER);
        check.setTextColor(Color.WHITE);
        int size = dp(ctx, 22);
        Drawable circle = selected
                ? roundRect(accent(dark), size / 2f, Color.TRANSPARENT, 0)
                : roundRect(Color.TRANSPARENT, size / 2f,
                        dark ? Color.parseColor("#55555A") : Color.parseColor("#C7CBD1"), dp(ctx, 2));
        check.setBackground(circle);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(size, size);
        cLp.leftMargin = dp(ctx, 10);
        row.addView(check, cLp);

        card.addView(row);
        if (!isLast) {
            addInsetDivider(card, dark, false);
        }
    }


    static void addColorRadioRow(LinearLayout card, boolean dark,
                                 String title, final int swatchColor,
                                 boolean selected, boolean isLast,
                                 Runnable onClick) {
        Context ctx = card.getContext();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 50));
        row.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        row.setBackground(rippleBg(Color.TRANSPARENT, rippleColor(dark), dp(ctx, 12)));
        row.setOnClickListener(v -> {
            if (onClick != null) onClick.run();
        });

        // 左侧双色斜切圆形预览色块（与网页端调色板一致）
        final int dotSize = dp(ctx, 22);
        final int baseHalf = dark ? Color.parseColor("#2D2E32") : Color.parseColor("#E5E7EB");
        final int ringColor = selected ? swatchColor : (dark ? Color.parseColor("#44464C") : Color.parseColor("#D1D5DB"));
        View swatch = new View(ctx) {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path clipPath = new android.graphics.Path();
            private final android.graphics.Path triPath = new android.graphics.Path();
            @Override
            protected void onDraw(android.graphics.Canvas c) {
                float w = getWidth();
                float h = getHeight();
                float r = Math.min(w, h) / 2f;
                c.save();
                clipPath.reset();
                clipPath.addCircle(w / 2f, h / 2f, r - 1f, android.graphics.Path.Direction.CW);
                c.clipPath(clipPath);
                p.setStyle(android.graphics.Paint.Style.FILL);
                p.setColor(baseHalf);
                c.drawRect(0, 0, w, h, p);
                triPath.reset();
                triPath.moveTo(0, 0);
                triPath.lineTo(w, 0);
                triPath.lineTo(0, h);
                triPath.close();
                p.setColor(swatchColor);
                c.drawPath(triPath, p);
                c.restore();
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(selected ? dp(ctx, 2) : Math.max(1f, dp(ctx, 1) * 0.75f));
                p.setColor(ringColor);
                c.drawCircle(w / 2f, h / 2f, r - p.getStrokeWidth() / 2f, p);
            }
        };
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(dotSize, dotSize);
        sLp.rightMargin = dp(ctx, 12);
        row.addView(swatch, sLp);

        TextView main = new TextView(ctx);
        main.setText(title);
        main.setTextSize(15);
        main.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        main.setTextColor(selected ? swatchColor : textPrimary(dark));
        row.addView(main, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView check = new TextView(ctx);
        check.setText(selected ? "✓" : "");
        check.setTextSize(13);
        check.setTypeface(null, Typeface.BOLD);
        check.setGravity(Gravity.CENTER);
        check.setTextColor(Color.WHITE);
        int size = dp(ctx, 22);
        Drawable circle = selected
                ? roundRect(swatchColor, size / 2f, Color.TRANSPARENT, 0)
                : roundRect(Color.TRANSPARENT, size / 2f,
                        dark ? Color.parseColor("#55555A") : Color.parseColor("#C7CBD1"), dp(ctx, 2));
        check.setBackground(circle);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(size, size);
        cLp.leftMargin = dp(ctx, 10);
        row.addView(check, cLp);

        card.addView(row);
        if (!isLast) {
            addInsetDivider(card, dark, false);
        }
    }

    static Button createPillButton(Context ctx, boolean dark, String label, int style) {
        Button btn = new Button(ctx);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextSize(14);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setStateListAnimator(null);
        btn.setPadding(dp(ctx, 16), dp(ctx, 0), dp(ctx, 16), dp(ctx, 0));
        btn.setMinHeight(dp(ctx, 40));
        btn.setMinimumHeight(dp(ctx, 40));

        int bgColor;
        int fgColor;
        if (style == BTN_PRIMARY) {
            bgColor = accent(dark);
            fgColor = Color.WHITE;
        } else if (style == BTN_DANGER) {
            bgColor = dangerSoft(dark);
            fgColor = danger(dark);
        } else if (style == BTN_SOFT) {
            bgColor = accentSoft(dark);
            fgColor = accent(dark);
        } else {
            bgColor = dark ? Color.parseColor("#2E2E32") : Color.parseColor("#EAECEF");
            fgColor = textPrimary(dark);
        }
        btn.setTextColor(fgColor);
        btn.setBackground(rippleBg(bgColor, rippleColor(dark), dp(ctx, 11)));
        return btn;
    }

    static EditText createInput(Context ctx, boolean dark, String hint, String value,
                                int inputType, boolean multiLine) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setText(value != null ? value : "");
        et.setInputType(inputType);
        et.setSingleLine(!multiLine);
        et.setTextSize(14);
        et.setTextColor(textPrimary(dark));
        et.setHintTextColor(dark ? Color.parseColor("#737378") : Color.parseColor("#9AA0A6"));
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setBackground(roundRect(inputBg(dark), dp(ctx, 11), inputBorder(dark), Math.max(1, dp(ctx, 1))));
        if (multiLine) {
            et.setMinLines(2);
            et.setMaxLines(5);
            et.setGravity(Gravity.TOP | Gravity.START);
        }
        return et;
    }

    static TextView createBadgePill(Context ctx, boolean dark, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(accent(dark));
        tv.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        tv.setBackground(roundRect(accentSoft(dark), dp(ctx, 999), Color.TRANSPARENT, 0));
        return tv;
    }

    static void styleSeekBar(SeekBar sb, boolean dark) {
        int a = accent(dark);
        int track = dark ? Color.parseColor("#3E3E42") : Color.parseColor("#D8DCE2");
        sb.setProgressTintList(ColorStateList.valueOf(a));
        sb.setThumbTintList(ColorStateList.valueOf(a));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(track));
    }

    static void addFooterButton(Sheet sheet, Button btn, float weight, int leftMarginDp) {
        sheet.footer.setVisibility(View.VISIBLE);
        Context ctx = sheet.footer.getContext();
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                weight > 0 ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(ctx, 40), weight);
        lp.leftMargin = dp(ctx, leftMarginDp);
        sheet.footer.addView(btn, lp);
    }

    static void addDialogMessage(LinearLayout parent, boolean dark, String msg) {
        TextView tv = new TextView(parent.getContext());
        tv.setText(msg);
        tv.setTextSize(14);
        tv.setLineSpacing(dp(parent.getContext(), 2), 1.0f);
        tv.setTextColor(textSecondary(dark));
        parent.addView(tv);
    }

    @SuppressWarnings("unused")
    static StateListDrawable makeNoop() {
        return new StateListDrawable();
    }
}

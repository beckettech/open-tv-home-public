package io.github.beckettech.opentvhome;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The launcher's one menu (Theme picker, Home Settings): a titled vertical list, optionally with a large preview of the
 * focused row's picture, drawn in the current theme's style. D-pad moves, OK activates, Back or Menu closes.
 */
final class HomeMenu {
    interface Value { String get(); }
    interface Thumb { Bitmap get(); }

    private static final class Row {
        final String label; final Value value; final Thumb thumb; final boolean closes; final Runnable action;
        TextView valueView;
        Row(String l, Value v, Thumb t, boolean c, Runnable a) { label = l; value = v; thumb = t; closes = c; action = a; }
    }

    private final Activity a;
    private final String theme, title;
    private final Bitmap backdrop;
    private final List<Row> rows = new ArrayList<>();
    private int focus;

    HomeMenu(Activity a, String theme, String title, Bitmap backdrop) {
        this.a = a; this.theme = theme.equals("scenes") ? "shelf" : theme; this.title = title; this.backdrop = backdrop; // Scenes borrows Shelf's menus
    }

    HomeMenu add(String label, Value value, Thumb thumb, boolean closes, Runnable action) {
        rows.add(new Row(label, value, thumb, closes, action));
        return this;
    }

    HomeMenu focus(int i) { focus = i; return this; }

    private boolean is(String t) { return theme.equals(t); }

    Dialog show() {
        Dialog d = new Dialog(a, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        boolean preview = false;
        for (Row r : rows) preview |= r.thumb != null;

        FrameLayout root = new FrameLayout(a);
        root.setBackgroundColor(is("wave") ? 0x59000000 : is("shelf") ? 0x4D000000 : is("classic") || is("dock") ? 0x00000000 : 0x40000000);
        root.setClipChildren(false);

        FrameLayout panel = new FrameLayout(a);
        panel.setClipChildren(false);
        panel.setBackground(panelBg());
        if (is("shelf") || is("pocket") || is("channels")) panel.setClipToOutline(true);
        if (is("shelf") && backdrop != null) { // frosted material: the wallpaper, heavily blurred, under a dark tint
            ImageView blur = new ImageView(a);
            blur.setImageDrawable(blurred(backdrop));
            blur.setScaleType(ImageView.ScaleType.CENTER_CROP);
            int w = a.getResources().getDisplayMetrics().widthPixels, h = a.getResources().getDisplayMetrics().heightPixels;
            panel.addView(blur, new FrameLayout.LayoutParams(w, h));
            panel.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { blur.setTranslationX(-l); blur.setTranslationY(-t); });
            View tint = new View(a);
            tint.setBackgroundColor(0x8C1C1C1E);
            panel.addView(tint, new FrameLayout.LayoutParams(-1, -1));
        }
        if (is("classic") || is("pocket") || is("dock")) panel.setElevation(dp(16));
        if (is("dock")) panel.setClipToOutline(true);

        LinearLayout col = new LinearLayout(a);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setClipChildren(false);
        panel.addView(col, new FrameLayout.LayoutParams(-2, -2));
        col.addView(titleBar(d));

        LinearLayout body = new LinearLayout(a);
        body.setClipChildren(false);
        body.setClipToPadding(false);
        int pad = dp(is("wave") ? 0 : is("classic") || is("dock") ? 12 : 20);
        body.setPadding(pad, dp(is("wave") ? 6 : is("classic") || is("dock") ? 12 : 4), pad, pad);
        col.addView(body, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setClipChildren(false);
        list.setClipToPadding(false);
        if (is("wave")) { // the sub-menu: a thin rule at the left edge of the list
            list.setPadding(dp(28), dp(8), dp(28), dp(8));
            GradientDrawable rule = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00FFFFFF, 0x66FFFFFF, 0x00FFFFFF});
            list.setBackground(new android.graphics.drawable.LayerDrawable(new Drawable[]{rule}) {
                @Override public void draw(Canvas c) { rule.setBounds(0, 0, dp(1), getBounds().height()); rule.draw(c); }
            });
        }
        body.addView(list, new LinearLayout.LayoutParams(dp(preview ? 300 : 440), -2));

        ImageView big = new ImageView(a);
        if (preview) {
            big.setScaleType(ImageView.ScaleType.CENTER_CROP);
            big.setClipToOutline(true);
            big.setBackground(previewFrame());
            int fp = is("classic") ? dp(3) : is("dock") ? dp(1) : 0;
            big.setPadding(fp, fp, fp, fp);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(384), dp(216));
            bp.leftMargin = dp(is("wave") ? 8 : 24);
            bp.gravity = Gravity.CENTER_VERTICAL;
            big.setElevation(dp(is("wave") ? 0 : 6));
            body.addView(big, bp);
        }

        List<View> views = new ArrayList<>();
        for (Row r : rows) {
            View v = rowView(d, r, big);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(is("wave") ? 38 : is("classic") ? 30 : is("dock") ? 28 : 42));
            p.topMargin = dp(is("classic") || is("dock") ? 1 : is("wave") ? 2 : 6);
            list.addView(v, p);
            views.add(v);
        }

        FrameLayout.LayoutParams pp = new FrameLayout.LayoutParams(-2, -2, is("wave") ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.CENTER);
        if (is("wave")) pp.leftMargin = dp(preview ? 250 : 330);
        root.addView(panel, pp);

        d.setContentView(root);
        d.setOnKeyListener((x, k, e) -> {
            if (k == KeyEvent.KEYCODE_MENU) { if (e.getAction() == KeyEvent.ACTION_UP) x.dismiss(); return true; }
            return false;
        });
        if (d.getWindow() != null) {
            d.getWindow().setLayout(-1, -1);
            d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            d.getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
        // Opening: Wave slides in from the right like a sub-menu, the others fade and settle.
        panel.setAlpha(0f);
        if (is("wave")) panel.setTranslationX(dp(48)); else { panel.setScaleX(0.96f); panel.setScaleY(0.96f); }
        panel.animate().alpha(1f).translationX(0).scaleX(1f).scaleY(1f).setDuration(220).start();
        d.show();
        views.get(Math.max(0, Math.min(focus, views.size() - 1))).requestFocus();
        return d;
    }

    // ---------------------------------------------------------------- per-theme pieces

    private View titleBar(Dialog d) {
        TextView t = text(is("classic") ? 13 : is("wave") ? 15 : is("channels") ? 24 : 20, titleColor());
        t.setText(title);
        if (is("wave")) t.setTypeface(Fonts.medium(a));
        else t.setTypeface(Typeface.create(is("channels") ? "sans-serif-light" : "sans-serif-medium", is("classic") ? Typeface.BOLD : Typeface.NORMAL));
        if (is("classic")) { // title bar: blue gradient, bold white title, red close box
            t.setShadowLayer(dp(1), dp(1), dp(1), 0xFF0A1E6A);
            FrameLayout bar = new FrameLayout(a);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xFF3A8CFF, 0xFF0A5FE6, 0xFF0055E5, 0xFF0753D8, 0xFF0848C8});
            g.setCornerRadii(new float[]{dp(8), dp(8), dp(8), dp(8), 0, 0, 0, 0});
            bar.setBackground(g);
            bar.addView(t, lp(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL, dp(10), 0, 0, 0));
            TextView x = text(12, Color.WHITE);
            x.setText("✕");
            x.setGravity(Gravity.CENTER);
            x.setTypeface(Typeface.DEFAULT_BOLD);
            GradientDrawable xb = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFFE8957A, 0xFFD2401E, 0xFFB72D0E});
            xb.setCornerRadius(dp(3));
            xb.setStroke(dp(1), Color.WHITE);
            x.setBackground(xb);
            bar.addView(x, lp(dp(21), dp(21), Gravity.END | Gravity.CENTER_VERTICAL, 0, 0, dp(5), 0));
            bar.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(30)));
            return bar;
        }
        if (is("dock")) { // glass window: brushed grey title bar, red/yellow/green buttons, centred title
            t.setTextColor(0xFF262626);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            FrameLayout bar = new FrameLayout(a);
            bar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFE8E8E8, 0xFFC9C9C9, 0xFFA8A8A8}));
            bar.addView(t, lp(-2, -2, Gravity.CENTER, 0, 0, 0, 0));
            int[][] lights = {{0xFFFF8A80, 0xFFE0443A}, {0xFFFFE08A, 0xFFE6A92A}, {0xFF9BE58F, 0xFF4BAE3E}};
            for (int i = 0; i < 3; i++) {
                View b = new View(a);
                GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, lights[i]);
                g.setShape(GradientDrawable.OVAL); g.setStroke(dp(1), 0x59000000);
                b.setBackground(g);
                bar.addView(b, lp(dp(12), dp(12), Gravity.START | Gravity.CENTER_VERTICAL, dp(9 + 20 * i), 0, 0, 0));
            }
            bar.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(24)));
            return bar;
        }
        if (is("pocket")) { // the dark header strip
            t.setTextColor(Color.WHITE);
            t.setGravity(Gravity.CENTER);
            t.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF5A6067, 0xFF30353A}));
            t.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(44)));
            return t;
        }
        if (is("wave")) { t.setAlpha(0.75f); t.setPadding(dp(28), 0, 0, dp(4)); }
        else t.setPadding(dp(24), dp(18), dp(24), dp(8));
        if (is("channels")) t.setGravity(Gravity.CENTER);
        t.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return t;
    }

    private int titleColor() {
        return is("classic") ? Color.WHITE : is("channels") ? 0xFF8A8F94 : is("pocket") ? Color.WHITE : Color.WHITE;
    }

    private Drawable panelBg() {
        switch (theme) {
            case "shelf": { GradientDrawable g = new GradientDrawable(); g.setColor(0xD91C1C1E); g.setCornerRadius(dp(28)); g.setStroke(dp(1), 0x26FFFFFF); return backdrop != null ? withRadius(dp(28)) : g; }
            case "classic": { GradientDrawable g = new GradientDrawable(); g.setColor(0xFFECE9D8); g.setStroke(dp(3), 0xFF0848C8);
                g.setCornerRadii(new float[]{dp(8), dp(8), dp(8), dp(8), 0, 0, 0, 0}); return g; }
            case "channels": { GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFFFFFFF, 0xFFE6E9EC});
                g.setCornerRadius(dp(32)); g.setStroke(dp(3), 0xFFC4C8CC); return g; }
            case "pocket": return new Grid(dp(16));
            case "dock": { GradientDrawable g = new GradientDrawable(); g.setColor(0xFFE8E8E8); g.setStroke(dp(1), 0xFF8C8C8C);
                g.setCornerRadii(new float[]{dp(6), dp(6), dp(6), dp(6), 0, 0, 0, 0}); return g; }
            default: return null; // wave: straight over the waves
        }
    }

    private Drawable withRadius(float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.TRANSPARENT);
        g.setCornerRadius(r);
        g.setStroke(dp(1), 0x33FFFFFF);
        return g;
    }

    private Drawable previewFrame() {
        GradientDrawable g = new GradientDrawable();
        switch (theme) {
            case "classic": g.setColor(Color.BLACK); g.setStroke(dp(3), 0xFF9C9A8E); break;
            case "channels": g.setColor(0xFFDDE1E5); g.setCornerRadius(dp(16)); g.setStroke(dp(3), 0xFF34BEED); break;
            case "pocket": g.setColor(0xFFDDE1E5); g.setCornerRadius(dp(10)); g.setStroke(dp(3), 0xFFB9C2CB); break;
            case "dock": g.setColor(Color.BLACK); g.setStroke(dp(1), 0xFF8C8C8C); break;
            case "wave": g.setColor(Color.BLACK); g.setCornerRadius(dp(4)); g.setStroke(dp(1), 0x66FFFFFF); break;
            default: g.setColor(Color.BLACK); g.setCornerRadius(dp(16));
        }
        return g;
    }

    private View rowView(Dialog d, Row r, ImageView big) {
        LinearLayout v = new LinearLayout(a);
        v.setGravity(Gravity.CENTER_VERTICAL);
        int hp = dp(is("wave") ? 0 : is("classic") || is("dock") ? 8 : 18);
        v.setPadding(hp, 0, hp, 0);
        v.setFocusable(true);
        v.setClickable(true);
        TextView label = text(is("classic") || is("dock") ? 13 : is("wave") ? 17 : 16, 0);
        label.setText(r.label);
        label.setSingleLine(true);
        TextView value = text(is("classic") || is("dock") ? 13 : 15, 0);
        r.valueView = value;
        value.setText(r.value.get());
        if (is("wave")) { label.setTypeface(Fonts.regular(a)); value.setTypeface(Fonts.regular(a)); }
        else if (is("classic") || is("dock")) { label.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL)); }
        else { label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); }
        v.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        v.addView(value, new LinearLayout.LayoutParams(-2, -2));
        if (is("wave")) v.addOnLayoutChangeListener((x, l, t, rr, b, ol, ot, or, ob) -> { x.setPivotX(0); x.setPivotY((b - t) / 2f); });
        style(v, label, value, false);
        v.setOnFocusChangeListener((x, has) -> {
            style(v, label, value, has);
            float s = has ? (is("wave") ? 1.12f : is("classic") || is("dock") ? 1f : 1.04f) : 1f;
            x.animate().scaleX(s).scaleY(s).setDuration(160).start();
            if (has && r.thumb != null) {
                big.setImageBitmap(r.thumb.get());
                big.setAlpha(0.4f);
                big.animate().alpha(1f).setDuration(180).start();
            }
        });
        v.setOnClickListener(x -> {
            if (r.closes) d.dismiss();
            r.action.run();
            for (Row o : rows) o.valueView.setText(o.value.get());
        });
        return v;
    }

    /** Normal and focused looks for a row. */
    private void style(LinearLayout v, TextView label, TextView value, boolean f) {
        int text, sub;
        Drawable bg = null;
        float elev = 0;
        switch (theme) {
            case "shelf": { // Shelf: frosted rows; the focused one turns white, lifts and grows
                GradientDrawable g = new GradientDrawable(); g.setCornerRadius(dp(12)); g.setColor(f ? 0xFFF5F5F7 : 0x1FFFFFFF);
                bg = g; text = f ? 0xFF1C1C1E : Color.WHITE; sub = f ? 0xFF6E6E73 : 0x99FFFFFF; elev = f ? dp(10) : 0; break; }
            case "classic": { // list selection: solid blue highlight, white text
                if (f) { GradientDrawable g = new GradientDrawable(); g.setColor(0xFF316AC5); g.setStroke(dp(1), 0xFF1C4C9C); bg = g; }
                text = f ? Color.WHITE : Color.BLACK; sub = f ? Color.WHITE : 0xFF4D4D4D; break; }
            case "dock": { // Aqua selection: blue gradient bar, white text
                if (f) bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF6FA6EE, 0xFF3E7FE0, 0xFF1F63D2});
                text = f ? Color.WHITE : 0xFF1A1A1A; sub = f ? Color.WHITE : 0xFF6E6E6E; break; }
            case "channels": { // channel-menu button: white pill, grey rim; focus is the light-blue rim
                GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFFFFFFF, 0xFFE3E7EA});
                g.setCornerRadius(dp(21)); g.setStroke(dp(f ? 4 : 2), f ? 0xFF34BEED : 0xFFC4C8CC);
                bg = g; text = f ? 0xFF34BEED : 0xFF6B7178; sub = f ? 0xFF34BEED : 0xFF9AA0A6; elev = f ? dp(4) : 0; break; }
            case "pocket": { // Pocket button: white rounded bar, blue outline when selected
                GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFFFFFFF, 0xFFEFF2F5});
                g.setCornerRadius(dp(12)); g.setStroke(dp(f ? 4 : 2), f ? 0xFF35A7E8 : 0xFFB9C2CB);
                bg = g; text = 0xFF3F454C; sub = f ? 0xFF2D9BE0 : 0xFF7A828B; elev = f ? dp(4) : dp(1); break; }
            default: { // Wave: no box, the selected row glows white and zooms
                text = f ? Color.WHITE : 0xB3FFFFFF; sub = f ? 0xE6FFFFFF : 0x80FFFFFF;
                label.setShadowLayer(f ? dp(9) : 0.01f, 0, 0, f ? 0xE6FFFFFF : 0);
                value.setShadowLayer(f ? dp(7) : 0.01f, 0, 0, f ? 0x99FFFFFF : 0);
            }
        }
        v.setBackground(bg);
        v.setElevation(elev);
        label.setTextColor(text);
        value.setTextColor(sub);
    }

    // ---------------------------------------------------------------- helpers

    /** A cheap, smooth blur: shrink to a few dozen pixels and let bilinear filtering scale it back up. */
    private Drawable blurred(Bitmap b) {
        Bitmap s = Bitmap.createScaledBitmap(b, Math.max(1, b.getWidth() / 48), Math.max(1, b.getHeight() / 48), true);
        s = Bitmap.createScaledBitmap(s, s.getWidth() * 4, s.getHeight() * 4, true);
        BitmapDrawable d = new BitmapDrawable(a.getResources(), s);
        d.setFilterBitmap(true);
        return d;
    }

    /** Light grey-white with a faint square grid (the Pocket menu). */
    static final class Grid extends ColorDrawable {
        private final Paint p = new Paint();
        private final float g;
        Grid(float g) { super(0xFFF2F4F6); this.g = g; p.setColor(0xFFE2E6EA); p.setStrokeWidth(Math.max(1, g / 16)); }
        @Override public void draw(Canvas c) {
            super.draw(c);
            float w = getBounds().width(), h = getBounds().height();
            for (float x = 0; x < w; x += g) c.drawLine(x, 0, x, h, p);
            for (float y = 0; y < h; y += g) c.drawLine(0, y, w, y, p);
        }
        @Override public void getOutline(android.graphics.Outline o) { o.setRoundRect(getBounds(), g); }
    }

    private TextView text(float sp, int color) {
        TextView t = new TextView(a);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private int dp(float v) { return Math.round(v * a.getResources().getDisplayMetrics().density); }

    private static FrameLayout.LayoutParams lp(int w, int h, int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(l, t, r, b);
        return p;
    }
}

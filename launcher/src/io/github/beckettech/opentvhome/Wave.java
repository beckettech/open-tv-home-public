/*
 * Adapted from XMB Home by amachador, https://github.com/amachador/xmb-home (app/src/main/java/com/oso/xmbhome/MainActivity.java
 * and Flat.java), MIT License, Copyright (c) 2026 amachador. Full licence text: THIRD_PARTY/xmb-home-LICENSE.txt.
 * Changed: the cross bar, rows, glow, transitions and screensaver are moved out of an Activity into this view controller, and the
 * catalog is the launcher's own items (Settings: Theme, Home Settings; Inputs: the devices; Apps: the apps row). No Now Playing ticker. Class renamed Xmb -> Wave. Icons load through Pack (user art pack, else our vectors).
 */
package io.github.beckettech.opentvhome;

import android.app.Activity;
import android.graphics.Outline;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * The Wave theme: a cross bar (after xmb-home), a horizontal row of categories with the selected one's items
 * in a vertical column, over the waves. Keys move the selection only between items; category icons are decoration.
 */
final class Wave {
    /** An item: a vector icon (icon != 0) or a banner view, a title, an optional subtitle shown when focused. */
    static final class Item {
        final String title, sub; final int icon; final View banner; final boolean overlay; final Runnable action;
        Item(String title, String sub, int icon, View banner, boolean overlay, Runnable action) {
            this.title = title; this.sub = sub; this.icon = icon; this.banner = banner; this.overlay = overlay; this.action = action;
        }
    }

    static final class Category {
        final String name; final int icon; final List<Item> items = new ArrayList<>();
        Category(String name, int icon) { this.name = name; this.icon = icon; }
    }

    // Cross-bar geometry (dp), on the TV's 960x540 dp screen.
    private static final float CX = 282, CY = 150, SPACING = 118, FOCUS_Y = 262, BELOW_Y = 346, STEP = 42;
    private static final float ZOOM = 1.06f;
    private static final long WAKE_ITEM_DELAY = 400, WAKE_WINDOW_MS = 8000;
    private static final long IDLE_AFTER_MS = 120_000, IDLE_ANIM_MS = 1000, IDLE_WAKE_MS = 350, PANEL_DIM_MS = 500;
    private static final float IDLE_ALPHA = .3f, PANEL_ALPHA = .06f, IDLE_SCALE = .95f, CLOCK_ALPHA = .9f;
    private static final PathInterpolator MOVE = new PathInterpolator(.2f, .8f, .2f, 1f);
    private static final PathInterpolator FADE = new PathInterpolator(.22f, .61f, .36f, 1f);
    static final java.text.SimpleDateFormat CLOCK = new java.text.SimpleDateFormat("d/M HH:mm", java.util.Locale.getDefault());

    // Survive the launcher rebuilding its views on every resume: the column, each column's selection, and why Home is showing.
    private static int cat = -1;
    private static int[] selected;
    private static boolean firstStart = true, launchedApp;
    static long screenOnAt;

    private final Activity a;
    private final float dp;
    private final List<Category> cats;
    final FrameLayout root;
    final WaveView wave;
    final TextView clock;
    /** Home Settings "Moving waves" off: the waves stay still (a fallback if they stutter). */
    boolean still;
    private final FrameLayout fg, menu, catLayer, itemLayer;
    private final List<View> catViews = new ArrayList<>();
    private final List<List<Row>> rows = new ArrayList<>();
    private int shownCat = -1;
    private boolean animating, opening, idle;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable goIdle = () -> dimMenu(IDLE_ANIM_MS);
    private TextView glowing;

    private static final class Row {
        FrameLayout view; View icon; TextView title, sub; Item item; boolean focused;
    }

    /** A FrameLayout whose children don't overlap, so fading it needs no offscreen buffer (xmb-home's Flat). */
    private static final class Flat extends FrameLayout {
        Flat(Activity c) { super(c); setClipChildren(false); }
        @Override public boolean hasOverlappingRendering() { return false; }
    }

    Wave(Activity a, List<Category> cats, int startCat) {
        this.a = a;
        this.cats = cats;
        dp = a.getResources().getDisplayMetrics().density;
        if (selected == null || selected.length != cats.size()) { selected = new int[cats.size()]; cat = startCat; }

        root = new FrameLayout(a);
        root.setClipChildren(false);
        wave = new WaveView(a);
        root.addView(wave, new FrameLayout.LayoutParams(-1, -1));
        fg = new Flat(a);
        root.addView(fg, new FrameLayout.LayoutParams(-1, -1));
        // The categories and items: the part the screensaver dims and zooms. The clock stays outside it and only dims.
        menu = new Flat(a);
        fg.addView(menu, new FrameLayout.LayoutParams(-1, -1));
        for (View v : new View[] {fg, menu}) v.addOnLayoutChangeListener((v2, l, t, r, b, ol, ot, or, ob) -> {
            v2.setPivotX((r - l) / 2f);
            v2.setPivotY((b - t) / 2f);
        });
        catLayer = new Flat(a);
        menu.addView(catLayer, new FrameLayout.LayoutParams(-1, -1));
        itemLayer = new Flat(a);
        menu.addView(itemLayer, new FrameLayout.LayoutParams(-1, -1));

        clock = text(15, false);
        clock.setLetterSpacing(.03f);
        clock.setAlpha(CLOCK_ALPHA);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END);
        tlp.topMargin = px(30);
        tlp.rightMargin = px(48);
        fg.addView(clock, tlp);
        wave.setOnTick(this::breathe);

        for (Category c : cats) {
            catViews.add(categoryView(c));
            List<Row> list = new ArrayList<>();
            for (Item it : c.items) list.add(rowView(it));
            rows.add(list);
        }
        layout(false);
    }

    /** Call once the view is on screen: waves on, and the wake, return or no animation. */
    void start() {
        a.getWindow().setBackgroundDrawable(null);   // the waves cover every pixel: skip a full-screen fill
        wave.refreshSky();
        if (!still) wave.start();
        if (launchedApp) playReturn();
        else if (firstStart || SystemClock.uptimeMillis() - screenOnAt < WAKE_WINDOW_MS) playWake();
        launchedApp = false;
        firstStart = false;
        screenOnAt = 0;
        armIdle();
    }

    /** Window focus is back. If Home never left (open() ran a dialog such as All apps), undo open()'s fade-out:
     *  nothing else would, and the faded-out waves draw no frames. */
    void focusBack() {
        if (!still) wave.start();
        if (launchedApp && !opening) { launchedApp = false; playReturn(); }
    }

    void stop() {
        handler.removeCallbacksAndMessages(null);
        wave.stop();
    }

    void updateClock() {
        clock.setText(CLOCK.format(Sky.now().getTime()));
        wave.refreshSky();
    }

    // ---------------------------------------------------------------- views

    private int px(float v) { return Math.round(v * dp); }

    private TextView text(float sp, boolean medium) {
        TextView t = new TextView(a);
        t.setTypeface(medium ? Fonts.medium(a) : Fonts.regular(a));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(0xFFFFFFFF);
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        return t;
    }

    /** Android's own marquee: holds, scrolls, repeats, with faded edges; only runs when selected. */
    private void marquee(TextView t) {
        t.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        t.setMarqueeRepeatLimit(-1);
        t.setHorizontalFadingEdgeEnabled(true);
        t.setFadingEdgeLength(px(14));
        t.setSelected(true);
    }

    private View categoryView(Category c) {
        FrameLayout v = new Flat(a);
        ImageView icon = new ImageView(a);
        icon.setImageDrawable(Pack.drawable(a, c.icon));
        icon.setTag("icon");
        v.addView(icon, new FrameLayout.LayoutParams(px(96), px(96), Gravity.CENTER_HORIZONTAL));
        TextView label = text(17, false);
        label.setText(c.name);
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setTag("label");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
        lp.topMargin = px(86);
        v.addView(label, lp);
        catLayer.addView(v, new FrameLayout.LayoutParams(px(120), px(130)));
        return v;
    }

    private Row rowView(Item it) {
        Row r = new Row();
        r.item = it;
        r.view = new Flat(a);
        r.view.setFocusable(true);   // the only focusable views: Android focus follows the cross-bar selection
        FrameLayout.LayoutParams ilp;
        if (it.icon != 0) {
            ImageView iv = new ImageView(a);
            iv.setImageDrawable(Pack.drawable(a, it.icon));
            r.icon = iv;
            ilp = new FrameLayout.LayoutParams(px(100), px(100), Gravity.CENTER_VERTICAL);
            ilp.leftMargin = px(-2);
        } else {
            r.icon = it.banner;   // input art, shown like an app banner
            ilp = new FrameLayout.LayoutParams(px(96), px(54), Gravity.CENTER_VERTICAL);
            float radius = 8 * dp;
            r.icon.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius); }
            });
            r.icon.setClipToOutline(true);
        }
        r.view.addView(r.icon, ilp);

        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        r.title = text(16, false);
        r.title.setText(it.title);
        r.title.setPadding(px(6), px(6), px(6), px(6));   // room for the breathing glow without clipping
        texts.addView(r.title);
        r.sub = text(13, false);
        r.sub.setAlpha(.7f);
        r.sub.setMaxWidth(px(300));
        r.sub.setPadding(px(6), 0, px(6), 0);
        r.sub.setText(it.sub);
        marquee(r.sub);
        r.sub.setVisibility(View.GONE);
        texts.addView(r.sub);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(px(560), -2, Gravity.CENTER_VERTICAL);
        tlp.leftMargin = px(96 + 16 - 6);
        r.view.addView(texts, tlp);

        itemLayer.addView(r.view, new FrameLayout.LayoutParams(px(700), px(72)));
        return r;
    }

    // ---------------------------------------------------------------- layout and focus

    /** Places categories and items; animate = slide, otherwise jump. */
    private void layout(boolean animate) {
        boolean newColumn = cat != shownCat;
        for (int ci = 0; ci < cats.size(); ci++) {
            int d = ci - cat;
            boolean on = d == 0;
            View v = catViews.get(ci);
            float x = px(CX + d * SPACING - 60), y = px(CY - 48);
            View icon = v.findViewWithTag("icon"), label = v.findViewWithTag("label");
            if (animate) {
                v.animate().translationX(x).translationY(y).alpha(on ? 1f : .55f).setDuration(220).setInterpolator(MOVE).start();
                icon.animate().scaleX(on ? 1f : .72f).scaleY(on ? 1f : .72f).setDuration(220).setInterpolator(MOVE).start();
                label.animate().alpha(on ? 1f : 0f).setDuration(220).start();
            } else {
                v.setTranslationX(x); v.setTranslationY(y); v.setAlpha(on ? 1f : .55f);
                icon.setScaleX(on ? 1f : .72f); icon.setScaleY(on ? 1f : .72f);
                label.setAlpha(on ? 1f : 0f);
            }

            List<Row> list = rows.get(ci);
            for (int j = 0; j < list.size(); j++) {
                Row r = list.get(j);
                int k = j - selected[ci];
                boolean focused = on && k == 0;
                float cy, al;
                if (k == 0) { cy = FOCUS_Y; al = 1f; }
                else if (k > 0) { cy = BELOW_Y + (k - 1) * STEP; al = .55f; }
                else { cy = CY - 78 + (k + 1) * STEP; al = .45f; }
                if (!on || cy < -40 || cy > 580) al = 0f;
                float tx = px(CX - 48 + (on ? 0 : d * SPACING)), ty = px(cy - 36), a2 = al;
                float scale = r.item.icon != 0 ? (focused ? 1f : .54f) : (focused ? 1f : .58f);
                setFocused(r, focused);
                if (animate && on && !newColumn) {
                    r.view.animate().translationX(tx).translationY(ty).alpha(a2).setDuration(220).setInterpolator(MOVE).start();
                    r.icon.animate().scaleX(scale).scaleY(scale).setDuration(220).setInterpolator(MOVE).start();
                } else if (animate && !on && r.view.getAlpha() > 0f) {
                    // The column being left travels with its category icon while it fades out.
                    r.view.animate().cancel();
                    r.icon.animate().cancel();
                    r.view.animate().translationX(tx).alpha(0f).setDuration(220).setInterpolator(MOVE).withEndAction(() -> {
                        r.view.setTranslationY(ty);
                        r.icon.setScaleX(scale);
                        r.icon.setScaleY(scale);
                    }).start();
                } else if (animate && on) {
                    // The column arriving comes in with its category icon from where it rested.
                    r.view.animate().cancel();
                    r.icon.animate().cancel();
                    r.view.setTranslationY(ty);
                    r.icon.setScaleX(scale);
                    r.icon.setScaleY(scale);
                    r.view.animate().translationX(tx).alpha(a2).setDuration(220).setInterpolator(MOVE).start();
                } else {
                    r.view.animate().cancel();
                    r.icon.animate().cancel();
                    r.view.setTranslationX(tx);
                    r.view.setTranslationY(ty);
                    r.icon.setScaleX(scale);
                    r.icon.setScaleY(scale);
                    r.view.setAlpha(a2);
                }
                if (focused) r.view.requestFocus();
            }
        }
        shownCat = cat;
        startGlow();
    }

    /** Only touches what changed: a text size or visibility change re-measures the row. The subtitle shows when focused. */
    private void setFocused(Row r, boolean focused) {
        if (focused == r.focused) return;
        r.focused = focused;
        r.title.setTextSize(TypedValue.COMPLEX_UNIT_SP, focused ? 18 : 16);
        if (!focused) r.title.setShadowLayer(0, 0, 0, 0);
        r.sub.setVisibility(focused && r.item.sub != null ? View.VISIBLE : View.GONE);
    }

    /** The focused title breathes: a soft white glow, 2.6 s in and out, ticked by the waves at 12 fps. */
    private void startGlow() {
        TextView target = null;
        for (Row r : rows.get(cat)) if (r.focused) target = r.title;
        if (target != glowing && glowing != null) glowing.setShadowLayer(0, 0, 0, 0);
        glowing = target;
    }

    private void breathe(double seconds) {
        if (glowing == null) return;
        double p = (seconds % 2.6) / 1.3, f = p <= 1 ? p : 2 - p;
        f = f * f * (3 - 2 * f);   // ease in and out
        int alpha = (int) Math.round((.15 + .8 * f) * 255);   // only the brightness breathes: re-blurring costs a frame
        glowing.setShadowLayer(9 * dp, 0, 0, (alpha << 24) | 0xFFFFFF);
    }

    // ---------------------------------------------------------------- transitions

    /** Wake: background fades in, then the icons fade in while zooming out, then the items. */
    void playWake() {
        animating = true;
        wave.animate().cancel();
        fg.animate().cancel();
        itemLayer.animate().cancel();
        wave.setAlpha(0f);
        fg.setAlpha(0f);
        fg.setScaleX(ZOOM);
        fg.setScaleY(ZOOM);
        itemLayer.setAlpha(0f);
        wave.animate().alpha(1f).setDuration(900).setStartDelay(0).setInterpolator(FADE).start();
        fg.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(700).setStartDelay(700).setInterpolator(FADE).start();
        itemLayer.animate().alpha(1f).setDuration(300).setStartDelay(700 + WAKE_ITEM_DELAY).setInterpolator(FADE)
                .withEndAction(() -> animating = false).start();
    }

    /** Back from an input or Settings: the menu settles from slightly larger, the reverse of opening. */
    private void playReturn() {
        animating = true;
        wave.setAlpha(0f);
        fg.setAlpha(0f);
        fg.setScaleX(ZOOM);
        fg.setScaleY(ZOOM);
        itemLayer.setAlpha(1f);
        wave.animate().alpha(1f).setDuration(450).setStartDelay(50).setInterpolator(FADE).start();
        fg.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(450).setStartDelay(150).setInterpolator(FADE)
                .withEndAction(() -> animating = false).start();
    }

    private void skipAnimations() {
        for (View v : new View[] {wave, fg, itemLayer}) {
            v.animate().cancel();
            v.setAlpha(1f);
        }
        fg.setScaleX(1f);
        fg.setScaleY(1f);
        animating = false;
    }

    // ---------------------------------------------------------------- screensaver

    private void armIdle() {
        handler.removeCallbacks(goIdle);
        handler.postDelayed(goIdle, IDLE_AFTER_MS);
    }

    /** The screensaver look: the menu dims and drifts back, the clock only dims. Also behind the theme panel. */
    void dimMenu(long ms) {
        if (opening) return;
        idle = true;
        menu.animate().alpha(IDLE_ALPHA).scaleX(IDLE_SCALE).scaleY(IDLE_SCALE).setDuration(ms).setInterpolator(FADE).start();
        clock.animate().alpha(CLOCK_ALPHA * IDLE_ALPHA).setDuration(ms).setInterpolator(FADE).start();
    }

    /** Behind a menu panel the cross bar fades almost away, so its rows never show through the panel's rows. */
    void dimForPanel() {
        if (opening) return;
        idle = true;
        menu.animate().alpha(PANEL_ALPHA).scaleX(IDLE_SCALE).scaleY(IDLE_SCALE).setDuration(PANEL_DIM_MS).setInterpolator(FADE).start();
        clock.animate().alpha(CLOCK_ALPHA * IDLE_ALPHA).setDuration(PANEL_DIM_MS).setInterpolator(FADE).start();
    }

    void wakeFromIdle() {
        idle = false;
        menu.animate().cancel();
        clock.animate().cancel();
        menu.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(IDLE_WAKE_MS).setInterpolator(FADE).start();
        clock.animate().alpha(CLOCK_ALPHA).setDuration(IDLE_WAKE_MS).setInterpolator(FADE).start();
        armIdle();
    }

    // ---------------------------------------------------------------- input

    /** Handles a key as xmb-home does; false lets the launcher handle it (Menu, Input, Settings keys). */
    boolean key(KeyEvent ev) {
        int k = ev.getKeyCode();
        boolean nav = k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
                || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT
                || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER
                || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_BUTTON_A
                || k == KeyEvent.KEYCODE_BACK;
        if (ev.getAction() == KeyEvent.ACTION_DOWN) {
            boolean wasIdle = idle;
            armIdle();
            if (wasIdle) {
                wakeFromIdle();
                if (nav) return true;   // the first press only wakes the menu: it never moves or opens anything unseen
            }
        }
        if (!nav) return false;
        if (ev.getAction() != KeyEvent.ACTION_DOWN) return true;
        if (opening) return true;
        if (animating) { skipAnimations(); return true; }
        int n = cats.get(cat).items.size();
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_LEFT: if (cat > 0) { cat--; layout(true); } break;   // ends don't wrap
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (cat < cats.size() - 1) { cat++; layout(true); } break;
            case KeyEvent.KEYCODE_DPAD_UP: if (selected[cat] > 0) { selected[cat]--; layout(true); } break;
            case KeyEvent.KEYCODE_DPAD_DOWN: if (selected[cat] < n - 1) { selected[cat]++; layout(true); } break;
            case KeyEvent.KEYCODE_BACK: break;   // a home screen never closes
            default: if (ev.getRepeatCount() == 0) open(cats.get(cat).items.get(selected[cat])); break;
        }
        return true;
    }

    /** Opening is the wake in reverse: the items go first, the icons zoom toward the viewer while fading, the waves last. */
    private void open(Item it) {
        if (it.overlay) {   // a panel over Home (the theme list): Home dims behind it like the screensaver
            dimForPanel();
            it.action.run();
            return;
        }
        opening = true;
        animating = true;
        itemLayer.animate().alpha(0f).setDuration(200).setStartDelay(0).setInterpolator(FADE).start();
        fg.animate().alpha(0f).scaleX(ZOOM).scaleY(ZOOM).setDuration(380).setStartDelay(100).setInterpolator(FADE).start();
        wave.animate().alpha(0f).setDuration(400).setStartDelay(250).setInterpolator(FADE).withEndAction(() -> {
            it.action.run();
            a.overridePendingTransition(R.anim.app_enter, 0);
            opening = false;
            launchedApp = true;
            // Nothing opened (the launcher already showed its fallback, or a toast): don't stay faded out.
            handler.postDelayed(() -> { if (a.hasWindowFocus()) { launchedApp = false; skipAnimations(); } }, 1500);
        }).start();
    }
}

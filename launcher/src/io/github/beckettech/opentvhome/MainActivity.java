package io.github.beckettech.opentvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * HDMI-first home screen for Android TV, Google TV and Android 7.1+ projectors: one tile per HDMI input (named from
 * HDMI-CEC where the TV reports it), an apps row (only what is installed), a Settings tile and a clock.
 * Seven themes, all drawn in code (optional art pack: Pack). Plain framework views, no network.
 * Theme ids are neutral; comments name the classic look each one is modelled on (no affiliation).
 */
public class MainActivity extends Activity {

    private SharedPreferences prefs;
    private Profile profile;
    private final List<View> tiles = new ArrayList<>();
    private int focused;
    private boolean menuLong, menuDown;
    private TextView clock, date;
    private String dateFormat = "EEEE, MMMM d";

    private final SharedPreferences.OnSharedPreferenceChangeListener prefsChanged = (p, key) -> {
        if (("theme".equals(key) || "bg".equals(key) || "wave_bg".equals(key)) && hasWindowFocus()) requestBuild();
    };

    /** Rebuilds run after the current key or click handler returns, and several requests in a row make one rebuild. */
    private boolean resumed;
    private final Runnable rebuild = () -> { if (resumed) build(); };

    private void requestBuild() {
        View d = getWindow().getDecorView();
        d.removeCallbacks(rebuild);
        d.post(rebuild);
    }

    private final BroadcastReceiver tick = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateClock(); }
    };

    // ---------------------------------------------------------------- lifecycle

    /** The layouts are drawn for a 960 dp wide screen, so pick the density that makes the screen 960 dp wide
     *  (1920 px: 320 dpi, as TVs already are; 1280 px: 213 dpi). In the app only, so the rest of the system keeps its size. */
    @Override
    protected void attachBaseContext(Context base) {
        android.util.DisplayMetrics m = base.getResources().getDisplayMetrics();
        Configuration c = new Configuration(base.getResources().getConfiguration());
        c.densityDpi = densityFor(Math.max(m.widthPixels, m.heightPixels));
        super.attachBaseContext(base.createConfigurationContext(c));
    }

    static int densityFor(int widthPx) { return Math.max(120, Math.round(widthPx * 160f / 960f)); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        HomeConfig cfg = HomeConfig.load(this);
        if (cfg.theme != null && !prefs.contains("theme")) prefs.edit().putString("theme", cfg.theme).apply();
        if (cfg.openHdmiAtPowerOn != null && !prefs.contains("boot_hdmi")) prefs.edit().putBoolean("boot_hdmi", cfg.openHdmiAtPowerOn).apply();
        profile = Profile.detect(this);
        SelfHeal.check(getApplicationContext(), false, null); // remapper: re-arm if listed but not bound
        prefs.registerOnSharedPreferenceChangeListener(prefsChanged);
        prewarm();
        registerReceiver(screenOn, new IntentFilter(Intent.ACTION_SCREEN_ON));
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        // BOOT_COUNT changes once per boot, so this fires on the first home launch after power-on only,
        // not when Android restarts the launcher process later.
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        boolean firstAfterBoot = shouldOpenAtBoot(true, boot, prefs.getInt("last_boot", boot)); // first launch after install counts as handled
        prefs.edit().putInt("last_boot", boot).apply();
        if (firstAfterBoot && on("boot_hdmi")) { List<Input> in = inputs(); if (!in.isEmpty()) in.get(0).open.run(); } // off by default
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        build(); // rebuild so the apps row matches what is installed
        IntentFilter tf = new IntentFilter(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(tick, tf);
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        getWindow().getDecorView().removeCallbacks(rebuild);
        unregisterReceiver(tick);
        if (menu != null) menu.dismiss();
        if (waveMenu != null) waveMenu.stop();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(screenOn);
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!tiles.isEmpty()) tiles.get(0).requestFocus();
    }

    @Override
    public void onBackPressed() { } // Home has nowhere to go back to.

    /** Wave: the waves rest while another window has focus, except our own menus (the waves show behind them). */
    @Override
    public void onWindowFocusChanged(boolean has) {
        super.onWindowFocusChanged(has);
        if (waveMenu == null) return;
        if (has) waveMenu.focusBack();
        else if (menu == null) waveMenu.wave.stop();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (waveMenu != null && waveMenu.key(e)) return true; // Wave: the cross bar moves its own selection
        // The remote's Input button while home is showing: the TV's input list, else ours.
        if (e.getKeyCode() == KeyEvent.KEYCODE_TV_INPUT && profile != Profile.AOSP_PROJECTOR) {
            if (e.getAction() == KeyEvent.ACTION_UP) openSources();
            return true;
        }
        // Menu: short press opens Home Settings, long press switches theme once; the long press's release is used up.
        if (e.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                if (e.getRepeatCount() == 0) { menuDown = true; menuLong = false; }
                else if (menuDown && !menuLong) { menuLong = true; toggle("theme"); }
            } else if (e.getAction() == KeyEvent.ACTION_UP) {
                if (menuDown && !menuLong && !e.isCanceled()) showSettings();
                menuDown = false;
                menuLong = false;
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    // ---------------------------------------------------------------- inputs

    /** A home screen input tile: its name and what OK does. */
    static final class Input {
        final String name; final Runnable open;
        Input(String name, Runnable open) { this.name = name; this.open = open; }
    }

    /** The inputs for this device: the projector's one HDMI, or the TV's HDMI ports (none on a TV without inputs). */
    private List<Input> inputs() {
        List<Input> l = new ArrayList<>();
        if (profile == Profile.AOSP_PROJECTOR) { l.add(new Input("HDMI", MainActivity::openHdmi)); return l; }
        List<TvInputInfo> ports = hdmiPorts(this);
        for (int n = 0; n < ports.size(); n++) { int k = n; l.add(new Input(inputLabel(this, ports, n), () -> openInput(this, k))); }
        return l;
    }

    /** HDMI ports in the TV's order (the CEC devices behind them have a parent and are left out). Empty without a TV input service. */
    static List<TvInputInfo> hdmiPorts(Context c) {
        List<TvInputInfo> l = new ArrayList<>();
        TvInputManager tim = tvInputs(c);
        if (tim != null) for (TvInputInfo t : tim.getTvInputList())
            if (t.getType() == TvInputInfo.TYPE_HDMI && t.getParentId() == null) l.add(t);
        return l;
    }

    private static TvInputManager tvInputs(Context c) {
        if (!c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LIVE_TV)) return null;
        try { return (TvInputManager) c.getSystemService(TV_INPUT_SERVICE); } catch (RuntimeException e) { return null; }
    }

    /** Switch the TV to HDMI port n (0-based); falls back to the TV's input list, then the maker's own picker. */
    static void openInput(Context c, int n) {
        if (openInputDirect(c, n)) return;
        if (launch(c, new Intent("com.android.tv.action.VIEW_INPUTS"))) return;
        String pkg = HomeConfig.pickerPackage(c);
        Intent picker = pkg == null ? null : c.getPackageManager().getLaunchIntentForPackage(pkg);
        if (picker != null) launch(c, picker);
    }

    /** Update last-input prefs and start the passthrough. Returns false if the port is missing or startActivity fails. */
    static boolean openInputDirect(Context c, int n) {
        List<TvInputInfo> ports = hdmiPorts(c);
        if (n < 0 || n >= ports.size()) return false;
        SharedPreferences p = c.getSharedPreferences("home", MODE_PRIVATE);
        int cur = p.getInt("input", n);
        p.edit().putInt("prev_input", cur != n ? cur : p.getInt("prev_input", n)).putInt("input", n).apply();
        return launch(c, new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(ports.get(n).getId())));
    }

    /** Name of what is plugged in: the HDMI-CEC device name, else the TV's custom or default label, else "HDMI n". */
    static String inputLabel(Context c, List<TvInputInfo> ports, int n) {
        if (n < 0 || n >= ports.size()) return "HDMI " + (n + 1);
        String override = HomeConfig.load(c).inputName(n);
        if (override != null) return override;
        String id = ports.get(n).getId(), cec = null;
        TvInputManager tim = tvInputs(c);
        if (tim != null) for (TvInputInfo t : tim.getTvInputList()) if (id.equals(t.getParentId())) cec = str(t.loadLabel(c));
        return pick(cec, str(ports.get(n).loadCustomLabel(c)), str(ports.get(n).loadLabel(c)), "HDMI " + (n + 1));
    }

    /** The first non-blank name. */
    static String pick(String... s) {
        for (String x : s) if (x != null && !x.trim().isEmpty()) return x.trim();
        return "";
    }

    private static String str(CharSequence c) { return c == null ? null : c.toString(); }

    /** The TV's own input list, else ours. */
    private void openSources() {
        if (launch(new Intent("com.android.tv.action.VIEW_INPUTS"))) return;
        List<Input> in = inputs();
        String[] rows = new String[in.size()];
        for (int n = 0; n < rows.length; n++) rows[n] = in.get(n).name;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Inputs").setItems(rows, (d, w) -> in.get(w).open.run()).show();
    }

    static final String NODE = "/sys/devices/20072000.i2c/i2c-0/0-0020/panel_hdmi_in";
    private static final java.util.concurrent.atomic.AtomicBoolean switching = new java.util.concurrent.atomic.AtomicBoolean();

    /** Projector profile: switch to HDMI off the UI thread; a press while a switch is running does nothing. */
    static void openHdmi() {
        if (!switching.compareAndSet(false, true)) return;
        new Thread(() -> {
            try { hdmiOn(); } finally { switching.set(false); }
        }, "hdmi").start();
    }

    /** The vendor's own call, PrjScreen.set_hdmi_mode(1), else write its panel node. */
    static void hdmiOn() {
        try {
            Class.forName("android.os.PrjScreen").getMethod("set_hdmi_mode", int.class).invoke(null, 1);
            return;
        } catch (Throwable t) {
            android.util.Log.w("OpenTvHome", "PrjScreen failed, writing node directly: " + t);
        }
        try (java.io.FileOutputStream f = new java.io.FileOutputStream(NODE)) {
            f.write('1');
        } catch (Exception e) {
            android.util.Log.e("OpenTvHome", "node write failed: " + e);
        }
    }

    static boolean shouldOpenAtBoot(boolean enabled, int bootCount, int lastBootCount) {
        return enabled && bootCount >= 0 && bootCount != lastBootCount;
    }

    // ---------------------------------------------------------------- options

    static final String[] THEMES = {"shelf", "dock", "classic", "channels", "pocket", "wave", "scenes"};
    static final String[] THEME_NAMES = {"Shelf", "Dock", "Classic", "Channels", "Pocket", "Wave", "Scenes"};
    static final String DEFAULT_THEME = "wave";
    static final String[] BGS = {"wall", "mine", "black"};
    static final String[] BG_NAMES = {"Default", "Custom picture", "Black"};
    /** Wave "Background colour": fixed colours, or "auto" = xmb-home's colour by month and brightness by hour. */
    static final String[] WAVE_BGS = {"blue", "darkblue", "teal", "purple", "green", "red", "pink", "silver", "gold", "auto"};
    static final String[] WAVE_BG_NAMES = {"Blue", "Dark blue", "Teal", "Purple", "Green", "Red", "Pink", "Silver", "Gold",
            "Automatic (changes with month and time)"};
    static final int[] WAVE_BG_RGB = {0x1F5FD2, 0x00008B, 0x208080, 0x800080, 0x1F7F1F, 0xC81E28, 0xFF69B4, 0xC0C0C0, 0xF0E68C, -1};

    static String nextTheme(String t) { return THEMES[(index(THEMES, t) + 1) % THEMES.length]; }

    static int index(String[] a, String v) {
        for (int i = 0; i < a.length; i++) if (a[i].equals(v)) return i;
        return 0;
    }

    private String theme() { return THEMES[index(THEMES, prefs.getString("theme", DEFAULT_THEME))]; }
    private String bg() { return BGS[index(BGS, prefs.getString("bg", "wall"))]; }
    private String waveBg() { return WAVE_BGS[index(WAVE_BGS, prefs.getString("wave_bg", "blue"))]; }

    private Dialog menu;

    /** Theme picker (each theme's Themes tile, button or row): the themes, each with a live
     *  preview of its home screen, then Home Settings. */
    private Dialog showThemes() {
        HomeMenu m = new HomeMenu(this, theme(), "Theme", backdrop());
        for (int i = 0; i < THEMES.length; i++) {
            String t = THEMES[i];
            m.add(THEME_NAMES[i], () -> t.equals(theme()) ? "✓" : "", () -> preview(t), true,
                    () -> { prefs.edit().putString("theme", t).apply(); focused = 0; build(); });
        }
        m.add("Home Settings", () -> "›", null, true, this::showSettings);
        return showMenu(m.focus(index(THEMES, theme())));
    }

    /** Home Settings (Menu key, Wave Home Settings, or the picker's last row). Toggles apply at once. */
    private Dialog showSettings() {
        HomeMenu m = new HomeMenu(this, theme(), "Home Settings", backdrop());
        m.add("Theme", () -> THEME_NAMES[index(THEMES, theme())], null, true, this::showThemes);
        String t = theme();
        if (t.equals("wave")) m.add("Background colour", () -> WAVE_BG_NAMES[index(WAVE_BGS, waveBg())], null, false, () -> toggle("wave_bg"));
        else if (!t.equals("pocket") && !t.equals("shelf") && !t.equals("scenes")) m.add("Background", () -> BG_NAMES[index(BGS, bg())], null, false, () -> toggle("bg"));
        if (t.equals("wave")) m.add("Moving waves", () -> onOff("waves"), null, false, () -> toggle("waves"));
        m.add("Show clock", () -> onOff("clock"), null, false, () -> toggle("clock"));
        boolean hasInputs = !inputs().isEmpty();
        if (hasInputs) m.add("Open HDMI at power-on", () -> onOff("boot_hdmi"), null, false, () -> toggle("boot_hdmi"));
        if (hasInputs && profile != Profile.AOSP_PROJECTOR) m.add("Inputs", () -> "›", null, true, this::openSources);
        m.add("All Settings", () -> "›", null, true, this::androidSettings);
        return showMenu(m);
    }

    /** Switches default on, except HDMI at power-on and weather. */
    private boolean on(String key) {
        if (key.equals("weather")) return Weather.enabled(prefs);
        return prefs.getBoolean(key, !key.equals("boot_hdmi"));
    }

    private String onOff(String key) { return on(key) ? "On" : "Off"; }

    /** One menu at a time; on Wave the cross bar dims behind it and wakes when the last menu closes. */
    private Dialog showMenu(HomeMenu m) {
        if (menu != null) menu.dismiss();
        Dialog d = m.show();
        menu = d;
        if (waveMenu != null) waveMenu.dimForPanel();
        d.setOnDismissListener(x -> { if (menu == x) { menu = null; if (waveMenu != null) waveMenu.wakeFromIdle(); } });
        return d;
    }

    /** The wallpaper on screen (Dock), for the menu's frosted glass. */
    private Bitmap backdrop() {
        return wall != null && wall.getDrawable() instanceof android.graphics.drawable.BitmapDrawable
                ? ((android.graphics.drawable.BitmapDrawable) wall.getDrawable()).getBitmap() : null;
    }

    private static final java.util.Map<String, Bitmap> previews = new java.util.HashMap<>();

    /** A theme's real home screen, built off screen and drawn at quarter size for the picker; cached per background. */
    private Bitmap preview(String t) {
        String key = t + "/" + bg() + "/" + waveBg();
        Bitmap b = previews.get(key);
        if (b != null) return b;
        List<View> savedTiles = new ArrayList<>(tiles);
        TextView c = clock, d = date, dt = pocketTitle; ImageView w = wall; Wave x = waveMenu; View cal = pocketCal; GradientDrawable gl = glow;
        int f = focused; String df = dateFormat;
        try {
            dateFormat = dateFormatFor(t);
            View v = buildFor(t);
            updateClock();
            int W = getResources().getDisplayMetrics().widthPixels, H = getResources().getDisplayMetrics().heightPixels;
            v.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
            v.layout(0, 0, W, H);
            b = Bitmap.createBitmap(W / 4, H / 4, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            cv.scale(0.25f, 0.25f);
            v.draw(cv);
            previews.put(key, b);
        } catch (RuntimeException e) {
            b = null;
        } finally {
            if (waveMenu != null && waveMenu != x) waveMenu.stop();
            tiles.clear(); tiles.addAll(savedTiles);
            clock = c; date = d; pocketTitle = dt; wall = w; waveMenu = x; pocketCal = cal; glow = gl; focused = f; dateFormat = df;
            Sky.fixedRgb = WAVE_BG_RGB[index(WAVE_BGS, waveBg())];
        }
        return b;
    }

    private void androidSettings() { launch(new Intent(Settings.ACTION_SETTINGS)); }

    private void toggle(String key) {
        SharedPreferences.Editor e = prefs.edit();
        if (key.equals("theme")) { e.putString("theme", nextTheme(theme())); focused = 0; }
        else if (key.equals("bg")) e.putString("bg", BGS[(index(BGS, bg()) + 1) % BGS.length]);
        else if (key.equals("wave_bg")) e.putString("wave_bg", WAVE_BGS[(index(WAVE_BGS, waveBg()) + 1) % WAVE_BGS.length]);
        else e.putBoolean(key, !on(key));
        e.apply();
        requestBuild();
    }

    // ---------------------------------------------------------------- apps

    /** An apps-row entry: the app's icon, or its name on a plain tile. */
    private static final class App {
        final String name; final Drawable icon; final Runnable open;
        App(String name, Drawable icon, Runnable open) { this.name = name; this.icon = icon; this.open = open; }
    }

    /** The apps row, in this order, leaving out anything not installed. */
    private List<App> apps() {
        List<App> l = new ArrayList<>();
        HomeConfig.AppTile[] tiles = HomeConfig.load(this).appTiles;
        if (tiles != null) {
            for (HomeConfig.AppTile t : tiles) pkgApp(l, t.label, t.packages);
        } else {
            pkgApp(l, "YouTube", "com.google.android.youtube.tv", "com.google.android.youtube");
            pkgApp(l, "Chrome", "com.android.chrome");
            pkgApp(l, "Play Store", "com.android.vending");
        }
        if (profile == Profile.AOSP_PROJECTOR) { // the projector's own file manager and keystone/settings app, if installed
            pkgApp(l, "Files", "com.android.rockchip");
            pkgApp(l, "Projector settings", "com.hotack.hotackcommsettings");
        }
        intentApp(l, "Wi-Fi", new Intent(Settings.ACTION_WIFI_SETTINGS),
                new Intent().setClassName("com.hotack.hotackcommsettings", "com.hotack.activity.WIFIActivity"));
        intentApp(l, "Bluetooth", new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        l.add(new App("All apps", null, this::showAllApps));
        return l;
    }

    private void pkgApp(List<App> l, String name, String... pkgs) {
        PackageManager pm = getPackageManager();
        for (String p : pkgs) {
            Intent i = pm.getLeanbackLaunchIntentForPackage(p);
            if (i == null) i = pm.getLaunchIntentForPackage(p);
            if (i == null) continue;
            Drawable icon;
            try { icon = pm.getApplicationIcon(p); } catch (PackageManager.NameNotFoundException e) { icon = null; }
            Intent go = i;
            l.add(new App(name, icon, () -> launch(go)));
            return;
        }
    }

    private void intentApp(List<App> l, String name, Intent... intents) {
        for (Intent i : intents) {
            if (i.resolveActivity(getPackageManager()) == null) continue;
            l.add(new App(name, null, () -> launch(i)));
            return;
        }
    }

    /** Every launchable app (phone and TV launcher entries), by name. */
    private void showAllApps() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> found = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (String cat : new String[]{Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER})
            for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(cat), 0))
                if (seen.add(r.activityInfo.packageName + "/" + r.activityInfo.name)) found.add(r);
        String[] names = new String[found.size()];
        java.util.Map<ResolveInfo, String> label = new java.util.HashMap<>();
        for (ResolveInfo r : found) label.put(r, String.valueOf(r.loadLabel(pm)));
        java.util.Collections.sort(found, (x, y) -> label.get(x).compareToIgnoreCase(label.get(y)));
        for (int n = 0; n < names.length; n++) names[n] = label.get(found.get(n));
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("All apps")
                .setItems(names, (d, w) -> launch(new Intent(Intent.ACTION_MAIN)
                        .setClassName(found.get(w).activityInfo.packageName, found.get(w).activityInfo.name)))
                .show();
    }

    /** An app tile: its icon on a dark rounded tile, or its name when it has no icon; named also prints the name under the icon. */
    private FrameLayout appArt(App app, int w, int h, float corner, boolean named) {
        FrameLayout t = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF48484A, 0xFF1C1C1E});
        bg.setCornerRadius(corner);
        t.setBackground(bg);
        t.setClipToOutline(true);
        if (app.icon != null) {
            ImageView i = new ImageView(this);
            i.setImageDrawable(app.icon);
            i.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int p = Math.round(Math.min(w, h) * 0.18f);
            i.setPadding(p, p, p, named ? p + Math.round(h * 0.16f) : p);
            t.addView(i, new FrameLayout.LayoutParams(-1, -1));
        }
        if (app.icon == null || named) {
            TextView n = text(1, "sans-serif-medium", Color.WHITE);
            n.setTextSize(TypedValue.COMPLEX_UNIT_PX, Math.min(h * (app.icon == null ? 0.2f : 0.13f), w * 0.14f));
            n.setText(app.name);
            n.setGravity(Gravity.CENTER);
            n.setMaxLines(2);
            n.setPadding(dp(2), 0, dp(2), app.icon == null ? 0 : Math.round(h * 0.06f));
            t.addView(n, new FrameLayout.LayoutParams(-1, app.icon == null ? -1 : -2, app.icon == null ? Gravity.CENTER : Gravity.BOTTOM));
        }
        return t;
    }

    // ---------------------------------------------------------------- layout

    private void build() {
        tiles.clear();
        wall = null;
        pocketCal = null;
        if (glowAnim != null) glowAnim.cancel();
        glow = null;
        if (waveMenu != null) { waveMenu.stop(); waveMenu = null; }
        String t = theme();
        dateFormat = dateFormatFor(t);
        setContentView(buildFor(t));
        boolean showClock = prefs.getBoolean("clock", true);
        clock.setVisibility(showClock ? View.VISIBLE : View.INVISIBLE);
        date.setVisibility(showClock ? View.VISIBLE : View.INVISIBLE);
        if (pocketCal != null) pocketCal.setVisibility(showClock ? View.VISIBLE : View.INVISIBLE);
        updateClock();
        if (waveMenu != null) { waveMenu.start(); if (menu != null) waveMenu.dimMenu(0); }
        else tiles.get(Math.max(0, Math.min(focused, tiles.size() - 1))).requestFocus();
    }

    private View buildFor(String t) {
        Sky.fixedRgb = WAVE_BG_RGB[index(WAVE_BGS, waveBg())];
        return t.equals("channels") ? buildChannels() : t.equals("classic") ? buildClassic() : t.equals("pocket") ? buildPocket()
                : t.equals("wave") ? buildWave() : t.equals("dock") ? buildDock() : t.equals("scenes") ? buildScenes() : buildShelf();
    }

    private static String dateFormatFor(String t) {
        return t.equals("shelf") || t.equals("wave") || t.equals("classic") ? "''" : t.equals("dock") ? "EEE"
                : t.equals("channels") ? "EEE M/d" : "EEE, MMM d";
    }

    /** Input tile colours, by input number (original palette). */
    private static final int[][] INPUT_BG = {{0xFF3A6FD8, 0xFF1E3F8F}, {0xFFE0563B, 0xFF9C2A17}, {0xFF2FA36B, 0xFF16613D},
            {0xFF8E5CE6, 0xFF4B2A91}, {0xFF4A4F58, 0xFF1E2126}};

    private static int inputColor(int n) { return INPUT_BG[n % INPUT_BG.length][0]; }

    /** Full-bleed input tile: the pack's input-<n>.png if the owner added one, else a drawn gradient with an HDMI port and
     *  the input's name, soft top gloss, rounded corners. */
    private FrameLayout inputArt(int n, String name, float w, float h, float corner, boolean light) {
        FrameLayout t = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                light ? new int[]{0xFFFFFFFF, 0xFFE9E9EC} : INPUT_BG[n % INPUT_BG.length]);
        bg.setCornerRadius(corner);
        t.setBackground(bg);
        t.setClipToOutline(true);
        Bitmap art = Pack.bitmap(this, "input-" + (n + 1) + ".png");
        if (art != null) {
            ImageView i = new ImageView(this);
            i.setImageBitmap(art);
            i.setScaleType(ImageView.ScaleType.CENTER_CROP);
            t.addView(i, new FrameLayout.LayoutParams(-1, -1));
        } else {
            View port = new View(this);
            port.setBackground(new PortGlyph(light ? 0xFF3A3A3C : Color.WHITE));
            t.addView(port, lp(Math.round(h * 0.42f), Math.round(h * 0.2f), Gravity.CENTER, 0, 0, 0, Math.round(h * 0.18f)));
            TextView label = text(Math.max(9, h / getResources().getDisplayMetrics().scaledDensity * 0.16f), "sans-serif-medium",
                    light ? 0xFF3A3A3C : Color.WHITE);
            label.setText(name);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER);
            t.addView(label, lp(-1, -2, Gravity.CENTER, dp(4), Math.round(h * 0.26f), dp(4), 0));
        }
        View gloss = new View(this);
        gloss.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x2EFFFFFF, 0x00FFFFFF}));
        t.addView(gloss, new FrameLayout.LayoutParams(-1, Math.round(h * 0.5f)));
        return t;
    }

    /** An HDMI port outline: a wide trapezoid (original drawing). */
    private final class PortGlyph extends android.graphics.drawable.ColorDrawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        PortGlyph(int color) { super(Color.TRANSPARENT); p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeJoin(Paint.Join.ROUND); }
        @Override public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height(), s = Math.max(2, h * 0.14f);
            p.setStrokeWidth(s);
            android.graphics.Path path = new android.graphics.Path();
            path.moveTo(s, s); path.lineTo(w - s, s); path.lineTo(w - s, h * 0.55f); path.lineTo(w - h * 0.35f, h - s);
            path.lineTo(h * 0.35f, h - s); path.lineTo(s, h * 0.55f); path.close();
            c.drawPath(path, p);
        }
    }

    private ImageView wall;
    

    // ---------------------------------------------------------------- Shelf (modelled on a streaming-box home)

    /** Glow colours for the Themes and Settings tiles and the apps; inputs glow in their own colour. */
    private static final int GLOW_THEMES = 0xFF636366, GLOW_OTHER = 0xFF8E8E93;
    private GradientDrawable glow;
    private int glowColor;
    private android.animation.ValueAnimator glowAnim;

    /** Shelf-dark: the tile colour, desaturated and dimmed, so the glow stays soft and the white labels readable. */
    private static int glowTint(int c) {
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c), y = (r * 3 + g * 6 + b) / 10;
        return Color.rgb(Math.round((r + (y - r) * .3f) * .5f), Math.round((g + (y - g) * .3f) * .5f), Math.round((b + (y - b) * .3f) * .5f));
    }

    private void setGlow(int c) {
        glowColor = c;
        int mid = Color.rgb(Color.red(c) * 2 / 5, Color.green(c) * 2 / 5, Color.blue(c) * 2 / 5);
        glow.setColors(new int[]{c, mid, 0xFF050505});
    }

    /** Cross-fades the background glow to the focused tile's colour (Home tints toward the focused tile). */
    private void glowTo(int color) {
        if (glow == null) return;
        if (glowAnim != null) glowAnim.cancel();
        glowAnim = android.animation.ValueAnimator.ofArgb(glowColor, glowTint(color));
        glowAnim.setDuration(350);
        glowAnim.addUpdateListener(an -> setGlow((int) an.getAnimatedValue()));
        glowAnim.start();
    }

    /** Shelf home: a deep near-black background with a large soft glow of the focused tile's colour from the top, time
     *  top-right, one row of rounded 5:3 app icons near the bottom (the devices, the apps, Themes, Settings). The focused
     *  icon lifts, grows, gets a sweeping shine and shows its name. Ignores the Background setting (row hidden, as on Pocket). */
    private View buildShelf() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF050505);
        root.setClipChildren(false);
        wall = null;
        glow = new GradientDrawable();
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientCenter(0.5f, -0.15f);
        glow.setGradientRadius(getResources().getDisplayMetrics().widthPixels * 0.8f);
        List<Input> in = inputs();
        setGlow(glowTint(focused < in.size() ? inputColor(focused) : GLOW_OTHER));
        View glowView = new View(this);
        glowView.setBackground(glow);
        root.addView(glowView, new FrameLayout.LayoutParams(-1, -1));
        View scrim = new View(this); // the shelf fades to dark behind the app row
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x33000000, 0x00000000, 0x00000000, 0x8C000000, 0xD9000000}));
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        clock = text(15, "sans-serif-medium", Color.WHITE);
        clock.setShadowLayer(dp(4), 0, dp(1), 0x80000000);
        date = text(1, "sans-serif", Color.TRANSPARENT); // time only
        root.addView(clock, lp(-2, -2, Gravity.TOP | Gravity.END, 0, dp(22), dp(48), 0));

        int w = dp(150), h = dp(90);
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        for (int n = 0; n < in.size(); n++) row.addView(tvApp(inputArt(n, in.get(n).name, w, h, dp(16), false), in.get(n).name, in.get(n).open, inputColor(n)));
        for (App a : apps()) row.addView(tvApp(appArt(a, w, h, dp(16), false), a.name, a.open, GLOW_OTHER));
        FrameLayout themes = iconTile(R.drawable.ic_theme, 0xFF48484A, 0xFF2C2C2E, Color.WHITE, dp(16), dp(36));
        row.addView(tvApp(themes, "Themes", this::showThemes, GLOW_THEMES));
        FrameLayout settings = iconTile(R.drawable.ic_settings, 0xFFE5E5EA, 0xFF8E8E93, 0xFF3A3A3C, dp(16), dp(36));
        row.addView(tvApp(settings, "Settings", this::showSettings, GLOW_OTHER));
        android.widget.HorizontalScrollView shelf = new android.widget.HorizontalScrollView(this);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setClipChildren(false);
        shelf.setClipToPadding(false);
        shelf.setPadding(dp(48), dp(20), dp(48), 0);
        shelf.addView(row);
        root.addView(shelf, lp(-1, -2, Gravity.BOTTOM | Gravity.START, 0, 0, 0, dp(44)));
        return root;
    }

    /** A Shelf tile with its name below (shown only while focused). */
    private View tvApp(FrameLayout tile, String name, Runnable action, int glowColor) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setClipChildren(false);
        TextView label = text(13, "sans-serif-medium", Color.WHITE);
        label.setText(name);
        label.setAlpha(0f);
        shelfTile(tile, action, label, glowColor);
        c.addView(tile, llp(dp(150), dp(90), 0));
        LinearLayout.LayoutParams lpl = new LinearLayout.LayoutParams(-2, -2);
        lpl.topMargin = dp(12);
        c.addView(label, lpl);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.rightMargin = dp(32);
        c.setLayoutParams(cp);
        return c;
    }

    private View shelfTile(FrameLayout t, Runnable action, View label, int glowColor) {
        focusable(t, action);
        View sheen = new View(this); // parallax shine: a soft diagonal highlight that sweeps across on focus
        sheen.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0x00FFFFFF, 0x40FFFFFF, 0x00FFFFFF}));
        sheen.setAlpha(0f);
        t.addView(sheen, new FrameLayout.LayoutParams(-1, -1));
        t.setElevation(dp(2));
        t.setOnFocusChangeListener((v, has) -> {
            v.setElevation(dp(has ? 24 : 2));
            v.animate().translationY(has ? -dp(6) : 0).setDuration(200).start();
            label.animate().alpha(has ? 1f : 0f).translationY(has ? dp(4) : 0).setDuration(200).start();
            sheen.setTranslationX(-v.getWidth());
            sheen.setAlpha(has ? 1f : 0f);
            if (has) sheen.animate().translationX(v.getWidth() * 0.6f).setDuration(900).start();
            grow(v, has, 1.12f);
            if (has) glowTo(glowColor);
        });
        return t;
    }

    /** Rounded tile with one tinted line icon centred in a fixed-size box (Themes, Settings). */
    private FrameLayout iconTile(int icon, int top, int bottom, int tint, float corner, int size) {
        FrameLayout t = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        bg.setCornerRadius(corner);
        t.setBackground(bg);
        t.setClipToOutline(true);
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setColorFilter(tint);
        t.addView(i, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        return t;
    }

    // ---------------------------------------------------------------- Dock (modelled on a 2007-era glass-dock desktop)

    private TextView dockLabel;

    /** Desktop: wallpaper, translucent menu bar (a plain mark, Home, menus, clock), and the reflective glass dock:
     *  Themes, the inputs, the apps, Settings. */
    private View buildDock() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setClipChildren(false);
        wall = new ImageView(this);
        wall.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(wall, new FrameLayout.LayoutParams(-1, -1));

        FrameLayout bar = new FrameLayout(this);
        GradientDrawable mb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xE6FAFAFA, 0xD9E2E2E2});
        bar.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{mb}));
        LinearLayout menus = new LinearLayout(this);
        menus.setGravity(Gravity.CENTER_VERTICAL);
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_dock_mark);
        mark.setColorFilter(0xFF1E1E1E);
        menus.addView(mark, new LinearLayout.LayoutParams(dp(14), dp(14)));
        for (String m : new String[]{"Home", "File", "Edit", "View", "Go", "Window", "Help"}) {
            TextView t = text(13, "sans-serif", 0xFF1A1A1A);
            if (m.equals("Home")) t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            t.setText(m);
            menus.addView(t, lp2(dp(m.equals("Home") ? 20 : 18)));
        }
        bar.addView(menus, lp(-2, -1, Gravity.START, dp(18), 0, 0, 0));
        LinearLayout right = new LinearLayout(this);
        right.setGravity(Gravity.CENTER_VERTICAL);
        date = text(13, "sans-serif", 0xFF1A1A1A);
        clock = text(13, "sans-serif", 0xFF1A1A1A);
        right.addView(date);
        right.addView(clock, lp2(dp(6)));
        bar.addView(right, lp(-2, -1, Gravity.END, 0, 0, dp(18), 0));
        View line = new View(this);
        line.setBackgroundColor(0x66000000);
        bar.addView(line, lp(-1, dp(1), Gravity.BOTTOM, 0, 0, 0, 0));
        root.addView(bar, lp(-1, dp(24), Gravity.TOP, 0, 0, 0, 0));

        // The Dock: icons stand on a 3D glass shelf; the focused one magnifies with its name in a dark pill above it.
        dockLabel = text(13, "sans-serif-medium", Color.WHITE);
        dockLabel.setPadding(dp(10), dp(3), dp(10), dp(3));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(0xB3141414);
        pill.setCornerRadius(dp(11));
        dockLabel.setBackground(pill);
        dockLabel.setVisibility(View.INVISIBLE);
        List<Input> in = inputs();
        View[] hd = new View[in.size()]; // created first so focus starts on the first input
        for (int n = 0; n < hd.length; n++) hd[n] = dockIcon(inputArt(n, in.get(n).name, dp(52), dp(52), dp(12), false), in.get(n).name, in.get(n).open, true);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.BOTTOM);
        row.setClipChildren(false);
        row.addView(dockIcon(iconTile(R.drawable.ic_theme, 0xFF5AC8FA, 0xFF1E6FD9, Color.WHITE, dp(12), dp(28)), "Themes", this::showThemes, true));
        for (View v : hd) row.addView(v);
        for (App a : apps()) row.addView(dockIcon(appArt(a, dp(52), dp(52), dp(12), false), a.name, a.open, false));
        row.addView(dockIcon(iconTile(R.drawable.ic_settings, 0xFFD1D1D6, 0xFF7C7C80, 0xFF2C2C2E, dp(12), dp(28)), "Settings", this::showSettings, false));
        FrameLayout dock = new FrameLayout(this);
        dock.setClipChildren(false);
        View shelf = new View(this);
        shelf.setBackground(new DockShelf());
        dock.addView(shelf, lp(-1, dp(34), Gravity.BOTTOM, 0, 0, 0, 0));
        dock.addView(row, lp(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM, dp(34), 0, dp(34), dp(4)));
        root.addView(dock, lp(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM, 0, 0, 0, dp(4)));
        root.addView(dockLabel, lp(-2, -2, Gravity.TOP | Gravity.START, 0, 0, 0, 0));
        showWallpaper();
        return root;
    }

    /** A Dock item: 52dp icon over a little "running" light. Null action: decoration, never focusable. */
    private View dockIcon(FrameLayout art, String name, Runnable action, boolean running) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.setClipChildren(false);
        c.addView(art, new LinearLayout.LayoutParams(dp(52), dp(52)));
        View dot = new View(this);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColors(new int[]{0xFFFFFFFF, 0x0089C8FF});
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientRadius(dp(4));
        dot.setBackground(g);
        dot.setVisibility(running ? View.VISIBLE : View.INVISIBLE);
        LinearLayout.LayoutParams dp_ = new LinearLayout.LayoutParams(dp(8), dp(8));
        dp_.topMargin = dp(2);
        c.addView(dot, dp_);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
        cp.setMargins(dp(5), 0, dp(5), 0);
        c.setLayoutParams(cp);
        if (action == null) return c;
        focusable(art, action);
        art.setOnFocusChangeListener((v, has) -> {
            v.setPivotX(v.getWidth() / 2f);
            v.setPivotY(v.getHeight());
            grow(v, has, 1.45f);
            if (!has) { if (dockLabel.getText().equals(name)) dockLabel.setVisibility(View.INVISIBLE); return; }
            dockLabel.setText(name);
            dockLabel.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            int[] at = new int[2];
            v.getLocationInWindow(at);
            dockLabel.setX(at[0] + v.getWidth() / 2f - dockLabel.getMeasuredWidth() / 2f);
            dockLabel.setY(at[1] - v.getHeight() * 0.45f - dockLabel.getMeasuredHeight() - dp(8));
            dockLabel.setVisibility(View.VISIBLE);
        });
        return c;
    }

    /** The 3D glass dock shelf: a translucent trapezoid seen from above, bright front edge, soft shadow. */
    private final class DockShelf extends android.graphics.drawable.ColorDrawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        DockShelf() { super(Color.TRANSPARENT); }
        @Override public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height(), inset = dp(16), front = dp(6);
            android.graphics.Path top = new android.graphics.Path();
            top.moveTo(inset, 0); top.lineTo(w - inset, 0); top.lineTo(w, h - front); top.lineTo(0, h - front); top.close();
            p.setStyle(Paint.Style.FILL);
            p.setShader(new android.graphics.LinearGradient(0, 0, 0, h - front, 0x8CFFFFFF, 0x40C8D4E0, android.graphics.Shader.TileMode.CLAMP));
            c.drawPath(top, p);
            p.setShader(new android.graphics.LinearGradient(0, h - front, 0, h, 0xB3E8EEF4, 0x8C7A8796, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(0, h - front, w, h, p);
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1));
            p.setColor(0xE6FFFFFF);
            c.drawLine(0, h - front, w, h - front, p);
            p.setColor(0x99FFFFFF);
            c.drawLine(inset, dp(0.5f), w - inset, dp(0.5f), p);
        }
    }

    /** The user's own picture, black, the pack's dock.jpg, or the drawn default. */
    private void showWallpaper() {
        if (wall == null) return;
        Bitmap custom = "mine".equals(bg()) ? customBitmap() : null;
        if (custom != null) wall.setImageBitmap(custom);
        else if ("black".equals(bg())) wall.setImageDrawable(null);
        else {
            Bitmap b = Pack.bitmap(this, "dock.jpg");
            wall.setImageBitmap(b != null ? b : drawn(new Aurora()));
        }
    }


    // ---------------------------------------------------------------- Channels (modelled on a 2006-era channel-grid console menu)
    private View buildChannels() {
        FrameLayout root = new FrameLayout(this);
        Bitmap custom = "mine".equals(bg()) ? customBitmap() : null;
        root.setBackground(custom != null ? new android.graphics.drawable.BitmapDrawable(getResources(), custom) : new Stripes());

        // 4 x 3 channel grid: a disc slot (decoration), the inputs, the apps, then empty channels.
        List<App> apps = apps();
        List<Input> in = inputs();
        int tw = dp(214), th = dp(122), gap = dp(8);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        int slot = 0;
        for (int r = 0; r < 3; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setClipChildren(false);
            for (int c = 0; c < 4; c++, slot++) {
                View v;
                if (slot == 0) { v = new View(this); v.setBackground(new DiscChannel()); }
                else if (slot <= in.size()) { int d = slot - 1; v = channelTile(inputArt(d, in.get(d).name, tw, th, dp(14), false), in.get(d).open); }
                else if (slot - 1 - in.size() < apps.size()) { App a = apps.get(slot - 1 - in.size()); v = channelTile(appArt(a, tw, th, dp(14), true), a.open); }
                else { v = new View(this); v.setBackground(new EmptyChannel()); }
                if (c == 0 || slot == 1) { v.setId(View.generateViewId()); v.setNextFocusLeftId(v.getId()); }   // LEFT stops at a row's first channel
                row.addView(v, llp(tw, th, gap));
            }
            grid.addView(row, new LinearLayout.LayoutParams(-2, -2));
        }
        root.addView(grid, lp(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, dp(26), 0, 0));
        TextView arrow = text(34, "sans-serif", 0xFF34BEED);
        arrow.setText("▶");
        arrow.setShadowLayer(dp(3), 0, 0, Color.WHITE);
        arrow.setVisibility(1 + in.size() + apps.size() > 12 ? View.VISIBLE : View.INVISIBLE);   // only when a channel is off this page
        root.addView(arrow, lp(-2, -2, Gravity.END | Gravity.TOP, 0, dp(26 + 130 + 30), dp(16), 0));

        int barH = dp(118), w = getResources().getDisplayMetrics().widthPixels;
        FrameLayout bar = new FrameLayout(this);
        bar.setBackground(new ChannelBar());
        LinearLayout mid = new LinearLayout(this);
        mid.setOrientation(LinearLayout.VERTICAL);
        mid.setGravity(Gravity.CENTER_HORIZONTAL);
        clock = text(46, "sans-serif-thin", 0xFF8A8F94);
        clock.setIncludeFontPadding(false);
        clock.setLetterSpacing(0.12f);
        date = text(22, "sans-serif-medium", 0xFF7D838A);
        mid.addView(clock);
        mid.addView(date);
        bar.addView(mid, lp(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM, 0, 0, 0, dp(8)));
        // Round Themes and Home Settings buttons sit in the bar's two pods (see ChannelBar).
        int d = Math.round(barH * 0.52f), cy = Math.round(barH * 0.58f);
        bar.addView(channelButton(R.drawable.ic_theme, this::showThemes), lp(d, d, Gravity.TOP | Gravity.START, Math.round(w * 0.1f) - d / 2, cy - d / 2, 0, 0));
        bar.addView(channelButton(R.drawable.ic_settings, this::showSettings), lp(d, d, Gravity.TOP | Gravity.END, 0, cy - d / 2, Math.round(w * 0.1f) - d / 2, 0));
        root.addView(bar, lp(-1, barH, Gravity.BOTTOM, 0, 0, 0, 0));
        root.setClipChildren(false);
        return root;
    }

    /** A channel: full-bleed art with a thin grey rim that turns light blue and thicker on focus. App channels carry their name. */
    private View channelTile(FrameLayout art, Runnable action) {
        focusable(art, action);
        GradientDrawable rim = new GradientDrawable();
        rim.setCornerRadius(dp(14));
        rim.setStroke(dp(2), 0xFFC4C8CC);
        art.setForeground(rim);
        art.setOnFocusChangeListener((v, has) -> {
            rim.setStroke(dp(has ? 4 : 2), has ? 0xFF34BEED : 0xFFC4C8CC);
            grow(v, has, 1.06f);
        });
        return art;
    }

    /** An empty disc slot: white, a grey disc outline and the slot's light. Decoration, never focusable. */
    private final class DiscChannel extends android.graphics.drawable.ColorDrawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        DiscChannel() { super(Color.TRANSPARENT); }
        @Override public void draw(Canvas c) {
            android.graphics.RectF r = new android.graphics.RectF(getBounds());
            float k = dp(14), cx = r.centerX(), cy = r.centerY(), rad = r.height() * 0.32f;
            p.setStyle(Paint.Style.FILL);
            p.setShader(new android.graphics.LinearGradient(0, r.top, 0, r.bottom, 0xFFFFFFFF, 0xFFEDEFF1, android.graphics.Shader.TileMode.CLAMP));
            c.drawRoundRect(r, k, k, p);
            p.setShader(new android.graphics.RadialGradient(cx - rad * 0.3f, cy - rad * 0.3f, rad * 1.4f, 0xFFFFFFFF, 0xFFC9CED3, android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, rad, p);
            p.setShader(null);
            p.setColor(0xFFEDEFF1);
            c.drawCircle(cx, cy, rad * 0.22f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setColor(0xFFB7BDC3);
            c.drawCircle(cx, cy, rad, p);
            c.drawCircle(cx, cy, rad * 0.22f, p);
            p.setColor(0xFFC4C8CC);
            r.inset(dp(1), dp(1));
            c.drawRoundRect(r, k, k, p);
        }
    }

    private FrameLayout channelButton(int icon, Runnable action) {
        FrameLayout b = new FrameLayout(this);
        ImageView glyph = new ImageView(this);
        glyph.setImageResource(icon);
        glyph.setColorFilter(0xFF9AA0A6);
        b.addView(glyph, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        b.setFocusable(true);
        b.setOnClickListener(v -> action.run());
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFFFFFFF, 0xFFE3E7EA});
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(dp(3), 0xFF34BEED);
        b.setBackground(bg);
        b.setOnFocusChangeListener((v, has) -> {   // focused: filled blue with white glyph, so it reads from across the room
            bg.setColors(has ? new int[]{0xFF6FD3F7, 0xFF1FA5DC} : new int[]{0xFFFFFFFF, 0xFFE3E7EA});
            bg.setStroke(dp(has ? 4 : 3), has ? 0xFF0E86BD : 0xFF34BEED);
            glyph.setColorFilter(has ? Color.WHITE : 0xFF9AA0A6);
            v.animate().scaleX(has ? 1.2f : 1f).scaleY(has ? 1.2f : 1f).setDuration(180).start();
        });
        return b;
    }

    /** Light grey background with thin horizontal lines. */
    private final class Stripes extends android.graphics.drawable.ColorDrawable {
        private final Paint line = new Paint();
        Stripes() { super(0xFFF1F2F3); line.setColor(0xFFE3E5E7); line.setStrokeWidth(dp(1)); }
        @Override public void draw(Canvas c) {
            super.draw(c);
            for (int y = 0; y < getBounds().height(); y += dp(3)) c.drawLine(0, y, getBounds().width(), y, line);
        }
    }

    /** Empty channel: grey rounded slot with scan lines. */
    private final class EmptyChannel extends android.graphics.drawable.ColorDrawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        EmptyChannel() { super(Color.TRANSPARENT); }
        @Override public void draw(Canvas c) {
            android.graphics.RectF r = new android.graphics.RectF(getBounds());
            float k = dp(14);
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(r, k, k, android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            p.setStyle(Paint.Style.FILL);
            p.setShader(new android.graphics.LinearGradient(0, r.top, 0, r.bottom, 0xFFE2E4E6, 0xFFD3D6D9, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(r, p);
            p.setShader(null);
            p.setColor(0x12000000);
            for (float y = r.top; y < r.bottom; y += dp(3)) c.drawRect(r.left, y, r.right, y + dp(1), p);
            c.restore();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(2));
            p.setColor(0xFFC4C8CC);
            r.inset(dp(1), dp(1));
            c.drawRoundRect(r, k, k, p);
        }
    }

    /** Bottom bar: grey band whose top edge dips in the middle, a blue rim, and two round pods for the buttons. */
    private final class ChannelBar extends android.graphics.drawable.ColorDrawable {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG), pod = new Paint(Paint.ANTI_ALIAS_FLAG);
        ChannelBar() {
            super(Color.TRANSPARENT);
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(dp(3));
            rim.setColor(0xFF34BEED);
        }
        @Override public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height(), top = h * 0.12f, dip = h * 0.36f, side = w * 0.2f;
            android.graphics.Path p = new android.graphics.Path();
            p.moveTo(0, top);
            p.lineTo(side, top);
            p.cubicTo(side + w * 0.06f, top, side + w * 0.04f, dip, side + w * 0.12f, dip);
            p.lineTo(w - side - w * 0.12f, dip);
            p.cubicTo(w - side - w * 0.04f, dip, w - side - w * 0.06f, top, w - side, top);
            p.lineTo(w, top);
            android.graphics.Path band = new android.graphics.Path(p);
            band.lineTo(w, h);
            band.lineTo(0, h);
            band.close();
            fill.setShader(new android.graphics.LinearGradient(0, top, 0, h, 0xFFE9ECEF, 0xFFCDD2D7, android.graphics.Shader.TileMode.CLAMP));
            c.drawPath(band, fill);
            c.drawPath(p, rim);
            float r = h * 0.34f;
            for (float cx : new float[]{w * 0.1f, w * 0.9f}) {
                pod.setColor(0xFFDDE1E5);
                c.drawCircle(cx, h * 0.58f, r, pod);
            }
        }
    }

    // ---------------------------------------------------------------- Classic (modelled on a 2001-era blue-taskbar desktop)
    /** Desktop: a hill-and-sky wallpaper, icons (the inputs, the apps, Settings), and the blue taskbar with the green
     *  Start button (theme picker) and the tray clock. */
    private View buildClassic() {
        FrameLayout root = new FrameLayout(this);
        Bitmap custom = "mine".equals(bg()) ? customBitmap() : null;
        root.setBackground(new android.graphics.drawable.BitmapDrawable(getResources(),
                custom != null ? custom : "black".equals(bg()) ? Bitmap.createBitmap(new int[]{0xFF000000}, 1, 1, Bitmap.Config.RGB_565)
                        : classicWall()));
        List<Input> in = inputs();
        View[] hd = new View[in.size()]; // created first so focus starts on the first input
        for (int n = 0; n < hd.length; n++) hd[n] = classicIcon(inputArt(n, in.get(n).name, dp(48), dp(48), dp(6), false), in.get(n).name, in.get(n).open);
        // Icons fill columns top to bottom, five per column. Settings is created last so it is never the first focus.
        List<View> order = new ArrayList<>();
        for (View v : hd) order.add(v);
        for (App a : apps()) order.add(classicIcon(appArt(a, dp(48), dp(48), dp(6), false), a.name, a.open));
        order.add(classicIcon(iconTile(R.drawable.ic_settings, 0xFFE8E4D4, 0xFF9C9A8E, 0xFF20457F, dp(6), dp(28)), "Settings", this::showSettings));
        LinearLayout icons = new LinearLayout(this);
        for (int i = 0; i < order.size(); i += 5) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            for (View v : order.subList(i, Math.min(order.size(), i + 5))) {
                if (i == 0) { v.setId(View.generateViewId()); v.setNextFocusLeftId(v.getId()); }   // LEFT from the first column stays put, not jump to Start
                col.addView(v, llp(dp(88), -2, dp(2)));
            }
            icons.addView(col, new LinearLayout.LayoutParams(-2, -2));
        }
        root.addView(icons, lp(-2, -2, Gravity.TOP | Gravity.START, dp(6), dp(6), 0, 0));
        // Taskbar: blue band with a bright top edge, green start button, light-blue notification area with the clock.
        FrameLayout bar = new FrameLayout(this);
        bar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF3F8CF3, 0xFF2A6EE8, 0xFF245DDA, 0xFF2459D6, 0xFF2154CF, 0xFF1941A5}));
        View edge = new View(this);
        edge.setBackgroundColor(0xFF5A9CF8);
        bar.addView(edge, lp(-1, dp(1), Gravity.TOP, 0, 0, 0, 0));
        LinearLayout tray = new LinearLayout(this);
        tray.setGravity(Gravity.CENTER_VERTICAL);
        tray.setPadding(dp(18), 0, dp(14), 0);
        GradientDrawable trayBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF19B9F3, 0xFF0F94EA, 0xFF0D8DE3, 0xFF0A6FCB});
        tray.setBackground(trayBg);
        date = text(1, "sans-serif", Color.TRANSPARENT);
        clock = text(12, "sans-serif", Color.WHITE);
        clock.setShadowLayer(dp(1), dp(1), dp(1), 0x66000000);
        tray.addView(clock);
        bar.addView(tray, lp(-2, -1, Gravity.END, 0, 0, 0, 0));
        View trayEdge = new View(this);
        trayEdge.setBackgroundColor(0xFF1042AF);
        tray.post(() -> { trayEdge.setTranslationX(-tray.getWidth()); });
        bar.addView(trayEdge, lp(dp(1), -1, Gravity.END, 0, 0, 0, 0));

        LinearLayout start = new LinearLayout(this);
        start.setGravity(Gravity.CENTER_VERTICAL);
        start.setPadding(dp(8), 0, dp(18), 0);
        GradientDrawable green = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF7FC97F, 0xFF3C9B3C, 0xFF368F36, 0xFF2F842F, 0xFF2A7A2A});
        float k = dp(12);
        green.setCornerRadii(new float[]{0, 0, k, k, k, k, 0, 0});
        start.setBackground(green);
        TextView label = text(19, "sans-serif", Color.WHITE);
        label.setTypeface(Typeface.create("sans-serif", Typeface.BOLD_ITALIC));
        label.setText("Start");
        label.setShadowLayer(dp(1.5f), dp(1), dp(1), 0x99000000);
        start.addView(label, lp2(dp(5)));
        focusable(start, this::showThemes);
        GradientDrawable hot = new GradientDrawable();
        hot.setColor(0x59FFFFFF);   // focused Start: clearly lit, with a solid white edge
        hot.setCornerRadii(new float[]{0, 0, k, k, k, k, 0, 0});
        hot.setStroke(dp(3), Color.WHITE);
        start.setOnFocusChangeListener((v, has) -> { v.setForeground(has ? hot : null); if (has) focused = tiles.indexOf(v); });
        bar.addView(start, lp(-2, -1, Gravity.START, 0, 0, 0, 0));
        root.addView(bar, lp(-1, dp(34), Gravity.BOTTOM, 0, 0, 0, 0));
        return root;
    }

    private Bitmap classicWall() {
        Bitmap b = Pack.bitmap(this, "classic.jpg");
        return b != null ? b : drawn(classicHills());
    }

    /** Desktop icon: picture with a shadowed white label; selected = blue-tinted icon and a blue label box. No action: decoration. */
    private View classicIcon(FrameLayout art, String label, Runnable action) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setPadding(dp(4), dp(4), dp(4), dp(4));
        if (action != null) focusable(t, action);
        t.addView(art, new LinearLayout.LayoutParams(dp(48), dp(48)));
        TextView name = text(11, "sans-serif", Color.WHITE);
        name.setText(label);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setPadding(dp(2), 0, dp(2), dp(1));
        name.setShadowLayer(dp(1.5f), dp(1), dp(1), 0xFF000000);
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-2, -2);
        np.topMargin = dp(4);
        t.addView(name, np);
        android.graphics.drawable.ColorDrawable tint = new android.graphics.drawable.ColorDrawable(0x66316AC5);
        GradientDrawable box = new GradientDrawable();
        box.setColor(0xFF316AC5);
        box.setStroke(dp(1), 0xFFD7E3F5);
        t.setOnFocusChangeListener((v, has) -> {
            art.setForeground(has ? tint : null);
            name.setBackground(has ? box : null);
            name.setShadowLayer(has ? 0 : dp(1.5f), dp(1), dp(1), 0xFF000000);
            if (has && tiles.contains(v)) focused = tiles.indexOf(v);
        });
        return t;
    }

    // ---------------------------------------------------------------- Pocket (modelled on a 2008-era handheld menu; original art)

    private TextView pocketTitle;
    private View pocketCal;

    /** Two-screen handheld menu in its dark frame: the top screen shows the clock, date and a month calendar; the bottom screen has
     *  the focused icon's title banner, the pointer, a horizontal icon row (Themes, devices, apps, Settings) whose focused icon
     *  grows in the centre, and the scrollbar. No decorative icons. */
    private View buildPocket() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF1C1E21);
        root.setPadding(dp(120), dp(18), dp(120), dp(18));

        FrameLayout top = new FrameLayout(this);
        top.setBackground(screen(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFFDFDFE, 0xFFE4E8EC})));
        top.setClipToOutline(true);
        LinearLayout time = new LinearLayout(this);
        time.setOrientation(LinearLayout.VERTICAL);
        clock = text(64, "sans-serif-light", 0xFF4A5057);
        clock.setIncludeFontPadding(false);
        date = text(18, "sans-serif-medium", 0xFF7A828B);
        time.addView(clock);
        time.addView(date);
        top.addView(time, lp(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL, dp(56), 0, 0, 0));
        pocketCal = new PocketCalendar();
        top.addView(pocketCal, lp(dp(300), dp(200), Gravity.END | Gravity.CENTER_VERTICAL, 0, 0, dp(56), 0));
        root.addView(top, new LinearLayout.LayoutParams(-1, 0, 1));

        View hinge = new View(this);
        hinge.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF1C1E21, 0xFF34383D, 0xFF1C1E21}));
        root.addView(hinge, new LinearLayout.LayoutParams(-1, dp(22)));

        FrameLayout bottom = new FrameLayout(this);
        PocketGrid grid = new PocketGrid();
        bottom.setBackground(screen(grid));
        bottom.setClipToOutline(true);
        pocketTitle = text(18, "sans-serif-medium", 0xFF3F454C);
        pocketTitle.setGravity(Gravity.CENTER);
        pocketTitle.setPadding(dp(28), dp(8), dp(28), dp(8));
        GradientDrawable banner = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFFFFFFF, 0xFFEFF2F5});
        banner.setCornerRadius(dp(12));
        banner.setStroke(dp(2), 0xFFB9C2CB);
        pocketTitle.setBackground(banner);
        bottom.addView(pocketTitle, lp(dp(360), -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP, 0, dp(14), 0, 0));
        TextView pointer = text(18, "sans-serif", 0xFF35A7E8);
        pointer.setText("▼");
        bottom.addView(pointer, lp(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP, 0, dp(64), 0, 0));

        // Icon row: Themes, the inputs, the apps, Settings. Inputs first in tiles so focus starts on the first input.
        int sz = dp(84), half = getResources().getDisplayMetrics().widthPixels / 2 - dp(120) - sz / 2 - dp(10);
        List<Input> in = inputs();
        View[] hd = new View[in.size()];
        android.widget.HorizontalScrollView scroll = new android.widget.HorizontalScrollView(this);
        View thumb = new View(this);
        for (int n = 0; n < hd.length; n++) hd[n] = pocketIcon(inputArt(n, in.get(n).name, sz, sz, dp(18), false), in.get(n).name, in.get(n).open, scroll, thumb);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);   // the focused icon grows past its margin: don't cut its ring at the padding edge
        row.setPadding(half, 0, half, 0);
        row.addView(pocketIcon(pocketArt(R.drawable.ic_theme, 0xFF7FD0FF, 0xFF2D9BE0, Color.WHITE), "Themes", this::showThemes, scroll, thumb), llp(sz, sz, dp(10)));
        for (View v : hd) row.addView(v, llp(sz, sz, dp(10)));
        for (App a : apps()) row.addView(pocketIcon(appArt(a, sz, sz, dp(18), false), a.name, a.open, scroll, thumb), llp(sz, sz, dp(10)));
        row.addView(pocketIcon(pocketArt(R.drawable.ic_settings, 0xFFE4E8EC, 0xFFB4BCC4, 0xFF4A5057), "Settings", this::showSettings, scroll, thumb), llp(sz, sz, dp(10)));
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        scroll.addView(row, new FrameLayout.LayoutParams(-2, -1));
        bottom.addView(scroll, lp(-1, dp(140), Gravity.TOP, 0, dp(84), 0, 0));

        FrameLayout bar = new FrameLayout(this); // scrollbar strip
        GradientDrawable track = new GradientDrawable();
        track.setCornerRadius(dp(5));
        track.setColor(0xFFD3D9DF);
        bar.setBackground(track);
        GradientDrawable tb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF7FD0FF, 0xFF2D9BE0});
        tb.setCornerRadius(dp(5));
        thumb.setBackground(tb);
        bar.addView(thumb, new FrameLayout.LayoutParams(dp(90), -1));
        bottom.addView(bar, lp(dp(480), dp(10), Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM, 0, 0, 0, dp(22)));
        root.addView(bottom, new LinearLayout.LayoutParams(-1, 0, 1));
        return root;
    }

    /** A handheld screen: content inside a thin dark-grey bezel line with slightly rounded corners. */
    private android.graphics.drawable.Drawable screen(android.graphics.drawable.Drawable content) {
        GradientDrawable rim = new GradientDrawable();
        rim.setCornerRadius(dp(10));
        rim.setStroke(dp(3), 0xFF45494E);
        android.graphics.drawable.LayerDrawable l = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{content, rim});
        return l;
    }

    /** The top-screen calendar: month and year, weekday initials, the days, today circled in blue, Sundays red. */
    private final class PocketCalendar extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        PocketCalendar() { super(MainActivity.this); }
        @Override protected void onDraw(Canvas c) {
            Calendar now = Calendar.getInstance(), d = (Calendar) now.clone();
            d.set(Calendar.DAY_OF_MONTH, 1);
            float w = getWidth(), h = getHeight(), head = dp(30), cw = w / 7, ch = (h - head - dp(20)) / 6;
            GradientDrawable card = new GradientDrawable();
            card.setColor(0xFFFFFFFF);
            card.setCornerRadius(dp(10));
            card.setStroke(dp(2), 0xFFC9D0D7);
            card.setBounds(0, 0, (int) w, (int) h);
            card.draw(c);
            p.setTextAlign(Paint.Align.CENTER);
            p.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            p.setTextSize(dp(15));
            p.setColor(0xFF4A5057);
            c.drawText(new SimpleDateFormat("MMMM yyyy", Locale.getDefault()).format(now.getTime()), w / 2, dp(21), p);
            p.setTextSize(dp(10));
            String[] wd = {"S", "M", "T", "W", "T", "F", "S"};
            for (int i = 0; i < 7; i++) { p.setColor(i == 0 ? 0xFFE0524F : 0xFF8A929A); c.drawText(wd[i], cw * i + cw / 2, head + dp(10), p); }
            p.setTextSize(dp(12));
            int first = d.get(Calendar.DAY_OF_WEEK) - 1, days = d.getActualMaximum(Calendar.DAY_OF_MONTH), today = now.get(Calendar.DAY_OF_MONTH);
            for (int day = 1; day <= days; day++) {
                int cell = first + day - 1, col = cell % 7, r = cell / 7;
                float x = cw * col + cw / 2, y = head + dp(20) + ch * r + ch / 2;
                if (day == today) { p.setColor(0xFF35A7E8); c.drawCircle(x, y, Math.min(cw, ch) * 0.45f, p); }
                p.setColor(day == today ? Color.WHITE : col == 0 ? 0xFFE0524F : 0xFF4A5057);
                c.drawText(String.valueOf(day), x, y + dp(4), p);
            }
        }
    }

    /** A real carousel icon: enlarges when focused, is scrolled to the centre, updates the banner and scrollbar. */
    private View pocketIcon(FrameLayout art, String name, Runnable action, android.widget.HorizontalScrollView scroll, View thumb) {
        focusable(art, action);
        GradientDrawable rim = new GradientDrawable();
        rim.setCornerRadius(dp(18));
        rim.setStroke(dp(2), 0x66FFFFFF);
        art.setForeground(rim);
        art.setElevation(dp(3));
        art.setOnFocusChangeListener((v, has) -> {
            rim.setStroke(dp(has ? 4 : 2), has ? 0xFF35A7E8 : 0x66FFFFFF);
            v.setElevation(dp(has ? 14 : 3));
            if (has) {
                pocketTitle.setText(name);
                scroll.post(() -> {
                    int target = v.getLeft() + ((View) v.getParent()).getLeft() + v.getWidth() / 2 - scroll.getWidth() / 2;
                    scroll.smoothScrollTo(target, 0);
                    View row = scroll.getChildAt(0);
                    int max = row.getWidth() - scroll.getWidth();   // the row's padding centres the first and last icons, so scroll 0..max is the whole row
                    float frac = max <= 0 ? 0 : Math.max(0, Math.min(1, (float) target / max));
                    View bar = (View) thumb.getParent();
                    thumb.animate().translationX(frac * (bar.getWidth() - thumb.getWidth())).setDuration(200).start();
                });
            }
            grow(v, has, 1.3f);
        });
        return art;
    }

    /** A glossy Pocket icon: one-hue tone shift, a tinted line icon, a soft top gloss. */
    private FrameLayout pocketArt(int icon, int light, int dark, int tint) {
        FrameLayout t = iconTile(icon, light, dark, tint, dp(18), dp(40));
        View gloss = new View(this);
        gloss.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x4DFFFFFF, 0x00FFFFFF}));
        t.addView(gloss, new FrameLayout.LayoutParams(-1, dp(40)));
        return t;
    }

    /** Light grey-white menu background with a faint square grid. */
    private final class PocketGrid extends android.graphics.drawable.ColorDrawable {
        private final Paint p = new Paint();
        PocketGrid() { super(0xFFF2F4F6); p.setColor(0xFFE2E6EA); p.setStrokeWidth(dp(1)); }
        @Override public void draw(Canvas c) {
            super.draw(c);
            float w = getBounds().width(), h = getBounds().height(), g = dp(16);
            for (float x = 0; x < w; x += g) c.drawLine(x, 0, x, h, p);
            for (float y = 0; y < h; y += g) c.drawLine(0, y, w, y, p);
        }
    }

    // ---------------------------------------------------------------- Wave: cross-bar menu (Wave, WaveView, Sky, Fonts from xmb-home, MIT)

    private Wave waveMenu;

    /** Wave: a screen-on is a wake (xmb-home's wake transition), whether Home is in front already or resumes now. */
    private final BroadcastReceiver screenOn = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            Wave.screenOnAt = android.os.SystemClock.uptimeMillis();
            if (waveMenu != null && hasWindowFocus()) waveMenu.playWake();
        }
    };

    /** Cross bar over the waves: Settings (Theme, Home Settings; All Settings is inside Home Settings), Inputs and Apps,
     *  opening on Inputs. Only the items take focus; Wave moves the selection between them. Icons: our own vectors (a pack
     *  may replace them, see Pack.drawable). */
    private View buildWave() {
        Wave.Category settings = new Wave.Category("Settings", R.drawable.wave_settings), inputs = new Wave.Category("Inputs", R.drawable.wave_inputs),
                apps = new Wave.Category("Apps", R.drawable.wave_apps);
        settings.items.add(new Wave.Item("Theme", THEME_NAMES[index(THEMES, theme())], R.drawable.wave_theme, null, true, this::showThemes));
        settings.items.add(new Wave.Item("Home Settings", null, R.drawable.wave_settings, null, true, this::showSettings));
        List<Input> in = inputs();
        for (int n = 0; n < in.size(); n++)
            inputs.items.add(new Wave.Item(in.get(n).name, "HDMI", 0, inputArt(n, in.get(n).name, dp(96), dp(54), dp(8), false), false, in.get(n).open));
        if (in.isEmpty()) // no TV inputs (an emulator, a box without HDMI in): say so rather than show an empty column
            inputs.items.add(new Wave.Item("No inputs", "Nothing connected", R.drawable.wave_inputs, null, false,
                    () -> android.widget.Toast.makeText(this, "No inputs found", android.widget.Toast.LENGTH_SHORT).show()));
        for (App a : apps()) apps.items.add(new Wave.Item(a.name, null, 0, appArt(a, dp(96), dp(54), dp(8), false), false, a.open));
        waveMenu = new Wave(this, java.util.Arrays.asList(settings, inputs, apps), 1);
        waveMenu.still = !on("waves");
        clock = waveMenu.clock;
        date = new TextView(this); // the cross-bar clock carries the date
        return waveMenu.root;
    }

    // ---------------------------------------------------------------- Scenes (placeholder; Phase 3 adds real scenes)

    /** Sky colours for night, morning, day and evening, picked by the hour. */
    private static final int[][] SCENE_SKY = {{0xFF0B1030, 0xFF1E2A5A, 0xFF3A3F7A}, {0xFFF6A86B, 0xFFF9D29D, 0xFFFDEBD0},
            {0xFF2F6FD6, 0xFF7FB2F0, 0xFFCFE3F7}, {0xFF3B2A6E, 0xFFC0587E, 0xFFF59E6B}};
    private static final int[][] SCENE_HILLS = {{0xFF1B2440, 0xFF0E1428}, {0xFF7E9B55, 0xFF5B7A3A}, {0xFF5E9E2E, 0xFF3F7F1E}, {0xFF4A3558, 0xFF2C1E38}};

    /** A drawn landscape with the time set into it: the big clock sits between the far and the near hill, so the near
     *  hill covers its foot. One row of tiles (inputs, apps, Themes, Settings) along the bottom. */
    private View buildScenes() {
        int k = Calendar.getInstance().get(Calendar.HOUR_OF_DAY) / 6;
        FrameLayout root = new FrameLayout(this);
        root.setClipChildren(false);
        root.setBackground(new Hills(SCENE_SKY[k], SCENE_HILLS[k][0], SCENE_HILLS[k][1], false));
        LinearLayout time = new LinearLayout(this);
        time.setOrientation(LinearLayout.VERTICAL);
        time.setGravity(Gravity.CENTER_HORIZONTAL);
        date = text(20, "sans-serif-medium", Color.WHITE);
        date.setShadowLayer(dp(3), 0, dp(1), 0x66000000);
        clock = text(140, "sans-serif-thin", Color.WHITE);
        clock.setIncludeFontPadding(false);
        clock.setShadowLayer(dp(6), 0, dp(2), 0x40000000);
        time.addView(date);
        time.addView(clock);
        root.addView(time, lp(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP, 0, dp(70), 0, 0));
        View near = new View(this);
        near.setBackground(new Hills(SCENE_SKY[k], 0, SCENE_HILLS[k][1], true));
        root.addView(near, new FrameLayout.LayoutParams(-1, -1));

        int w = dp(150), h = dp(90);
        List<Input> in = inputs();
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        for (int n = 0; n < in.size(); n++) row.addView(tvApp(inputArt(n, in.get(n).name, w, h, dp(16), false), in.get(n).name, in.get(n).open, 0));
        for (App a : apps()) row.addView(tvApp(appArt(a, w, h, dp(16), false), a.name, a.open, 0));
        row.addView(tvApp(iconTile(R.drawable.ic_theme, 0xFF48484A, 0xFF2C2C2E, Color.WHITE, dp(16), dp(36)), "Themes", this::showThemes, 0));
        row.addView(tvApp(iconTile(R.drawable.ic_settings, 0xFFE5E5EA, 0xFF8E8E93, 0xFF3A3A3C, dp(16), dp(36)), "Settings", this::showSettings, 0));
        android.widget.HorizontalScrollView shelf = new android.widget.HorizontalScrollView(this);
        shelf.setHorizontalScrollBarEnabled(false);
        shelf.setClipChildren(false);
        shelf.setClipToPadding(false);
        shelf.setPadding(dp(48), dp(20), dp(48), 0);
        shelf.addView(row);
        root.addView(shelf, lp(-1, -2, Gravity.BOTTOM | Gravity.START, 0, 0, 0, dp(36)));
        return root;
    }

    // ---------------------------------------------------------------- helpers

    private void focusable(View t, Runnable action) {
        t.setFocusable(true);
        t.setClickable(true);
        int index = tiles.size();
        t.setOnClickListener(v -> { focused = index; action.run(); });
        tiles.add(t);
    }

    /** One ease-out for focus zoom in every theme (Wave uses the same curve); no overshoot. Not static: the JVM SelfCheck loads this class. */
    private final PathInterpolator ease = new PathInterpolator(.2f, .8f, .2f, 1f);

    private void grow(View v, boolean has, float scale) {
        if (has && tiles.contains(v)) focused = tiles.indexOf(v);
        v.animate().scaleX(has ? scale : 1f).scaleY(has ? scale : 1f)
                .setInterpolator(ease).setDuration(220).start();
    }

    /** App-private external dir: adb can push here and the app reads it without any storage permission. */
    private java.io.File customWallpaper() {
        return new java.io.File(getExternalFilesDir(null), "wallpaper.jpg");
    }

    private Bitmap customBitmap() {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inPreferredConfig = Bitmap.Config.RGB_565;
        o.inJustDecodeBounds = true;
        String path = customWallpaper().getPath();
        BitmapFactory.decodeFile(path, o);
        if (o.outWidth <= 0) return null; // missing or not an image: fall back to the theme
        o.inJustDecodeBounds = false;
        o.inSampleSize = Math.max(1, Math.min(o.outWidth / 1920, o.outHeight / 1080)); // keep memory near one 1080p frame
        return BitmapFactory.decodeFile(path, o);
    }

    private static final java.util.Map<String, Bitmap> drawnCache = new java.util.HashMap<>();   // guarded by itself: prewarm() fills it off the main thread

    /** A drawn wallpaper rendered once at screen size (so the menus can frost it like a photo), then cached per kind and size. */
    private Bitmap drawn(Drawable d) {
        int W = getResources().getDisplayMetrics().widthPixels, H = getResources().getDisplayMetrics().heightPixels;
        String key = d.getClass().getName() + "/" + W + "x" + H;
        synchronized (drawnCache) {   // waits for prewarm() rather than drawing the same wallpaper twice
            Bitmap b = drawnCache.get(key);
            if (b != null) return b;
            b = Bitmap.createBitmap(Math.max(1, W / 2), Math.max(1, H / 2), Bitmap.Config.ARGB_8888);
            d.setBounds(0, 0, b.getWidth(), b.getHeight());
            d.draw(new Canvas(b));
            drawnCache.put(key, b);
            return b;
        }
    }

    /** Draws Dock's and Classic's default wallpapers on a background thread at start, so a theme switch finds them cached. */
    private void prewarm() {
        Thread t = new Thread(() -> { drawn(new Aurora()); drawn(classicHills()); }, "wallpapers");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private static Hills classicHills() { return new Hills(new int[]{0xFF2F6FD6, 0xFF7FB2F0, 0xFFCFE3F7}, 0xFF5E9E2E, 0xFF3F7F1E, false); }

    /** Default Dock wallpaper: deep blue to violet with two soft light bands (original drawing). */
    private static final class Aurora extends android.graphics.drawable.ColorDrawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Aurora() { super(0xFF0B1030); }
        @Override public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            p.setShader(new android.graphics.LinearGradient(0, 0, w, h, new int[]{0xFF0B1A4A, 0xFF2A1B5E, 0xFF5A2A7E}, null, android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            for (int i = 0; i < 2; i++) {
                float cy = h * (0.45f + 0.2f * i);
                p.setShader(new android.graphics.RadialGradient(w * (0.35f + 0.3f * i), cy, w * 0.45f,
                        i == 0 ? 0x8058B4FF : 0x60D070FF, 0x00000000, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
            }
        }
    }

    /** Sky gradient, a sun, and two rolling hills; front = only the near hill on a transparent background (original drawing). */
    private static final class Hills extends android.graphics.drawable.ColorDrawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] sky; private final int far, near; private final boolean front;
        Hills(int[] sky, int far, int near, boolean front) { super(Color.TRANSPARENT); this.sky = sky; this.far = far; this.near = near; this.front = front; }
        @Override public void draw(Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            android.graphics.Path hill = new android.graphics.Path();
            if (!front) {
                p.setShader(new android.graphics.LinearGradient(0, 0, 0, h * 0.7f, sky, null, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
                p.setShader(null);
                p.setColor(0x66FFFFFF);   // sun in the top-right corner, clear of Scenes' centred clock even at "12:59 PM"
                c.drawCircle(w * 0.9f, h * 0.16f, h * 0.09f, p);
                p.setColor(0xCCFFFFFF);
                c.drawCircle(w * 0.9f, h * 0.16f, h * 0.06f, p);
                hill.moveTo(0, h * 0.62f);
                hill.cubicTo(w * 0.3f, h * 0.48f, w * 0.6f, h * 0.70f, w, h * 0.55f);
                hill.lineTo(w, h); hill.lineTo(0, h); hill.close();
                p.setColor(far);
                c.drawPath(hill, p);
                hill.reset();
            }
            hill.moveTo(0, h * 0.80f);
            hill.cubicTo(w * 0.35f, h * 0.62f, w * 0.65f, h * 0.92f, w, h * 0.74f);
            hill.lineTo(w, h); hill.lineTo(0, h); hill.close();
            p.setColor(near);
            c.drawPath(hill, p);
        }
    }

    private void updateClock() {
        if (clock == null) return;
        Calendar now = Calendar.getInstance();
        boolean is24 = android.text.format.DateFormat.is24HourFormat(this);
        clock.setText(new SimpleDateFormat(is24 ? "H:mm" : "h:mm a", Locale.getDefault()).format(now.getTime()));
        date.setText(new SimpleDateFormat(dateFormat, Locale.getDefault()).format(now.getTime()));
        if (waveMenu != null) waveMenu.updateClock();
        if (pocketCal != null) pocketCal.invalidate();
    }

    private boolean launch(Intent i) { return launch(this, i); }

    private static boolean launch(Context c, Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private TextView text(float sp, String family, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setTextColor(color);
        return t;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static FrameLayout.LayoutParams lp(int w, int h, int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static LinearLayout.LayoutParams lp2(int left) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.setMargins(left, 0, 0, 0);
        return p;
    }

    private static LinearLayout.LayoutParams llp(int w, int h, int margin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(margin, margin, margin, margin);
        return p;
    }
}

package io.github.beckettech.opentvhome;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Field;

import java.util.HashMap;
import java.util.Map;

/** Remote buttons -> actions, from the device profile's remap keys ("KEYCODE_NAME=action" or "178=action"). Keys not listed pass through untouched.
 *  Does nothing until the user turns it on under Accessibility. */
public class KeyRemapService extends AccessibilityService {

    static final String TAG = "KeyRemapService";

    static final String[] ACTIONS = {"hdmi1", "hdmi2", "hdmi3", "previous_input", "cycle_inputs", "picture_off",
            "picture_mode", "switch_theme", "next_wallpaper", "input_info", "input_picker", "disabled"};

    private final Map<Integer, String> map = new HashMap<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private View overlay;
    private View chooser;
    private LinearLayout[] chooserRows;
    private int chooserIndex;
    private int lastCode = -1;
    private boolean lastConsumed;
    /** True while the system has this service connected; SelfHeal re-arms it when listed but not live. */
    static volatile boolean live;

    @Override
    protected void onServiceConnected() {
        live = true;
        map.clear();
        HomeConfig cfg = HomeConfig.load(this);
        String[] keys = cfg.remapKeys != null ? cfg.remapKeys : Profile.detect(this).remapKeys;
        for (String entry : keys) {
            String[] kv = parse(entry);
            if (kv == null) {
                Log.w(TAG, "miss malformed or unknown action: " + entry);
                continue;
            }
            int code = resolveKeyCode(kv[0]);
            if (code > 0) {
                map.put(code, kv[1]);
                Log.i(TAG, "resolved " + kv[0] + " -> " + code + " (" + kv[1] + ")");
            } else {
                Log.w(TAG, "miss " + kv[0] + " (" + kv[1] + ")");
            }
        }
    }

    /** "KEYCODE_X=hdmi1" or "178=input_picker" -> {"KEYCODE_X", "hdmi1"}; null for malformed lines or unknown actions. */
    static String[] parse(String entry) {
        int eq = entry == null ? -1 : entry.indexOf('=');
        if (eq <= 0) return null;
        String key = entry.substring(0, eq).trim(), action = entry.substring(eq + 1).trim();
        for (String a : ACTIONS) if (a.equals(action)) return new String[]{key, action};
        return null;
    }

    /**
     * Resolve a remap key: a positive Android keycode number, then {@link KeyEvent#keyCodeFromString},
     * then reflection on {@code KeyEvent.KEYCODE_*} (for vendor names the firmware added as fields only).
     */
    static int resolveKeyCode(String name) {
        if (name == null || name.isEmpty()) return 0;
        Integer numbered = positiveInt(name);
        if (numbered != null) return numbered;
        int code = keyCodeFromStringSafe(name);
        if (code > 0) return code;
        if (name.startsWith("KEYCODE_")) {
            code = keyCodeFromStringSafe(name.substring("KEYCODE_".length()));
            if (code > 0) return code;
        } else {
            code = keyCodeFromStringSafe("KEYCODE_" + name);
            if (code > 0) return code;
        }
        return keyCodeFromField(name);
    }

    /** Positive decimal keycode, or null if this is not a number. 0 and negatives are misses. */
    static Integer positiveInt(String name) {
        if (name.isEmpty()) return null;
        int i = 0;
        if (name.charAt(0) == '-' || name.charAt(0) == '+') i = 1;
        if (i == name.length()) return null;
        for (; i < name.length(); i++) if (name.charAt(i) < '0' || name.charAt(i) > '9') return null;
        try {
            int n = Integer.parseInt(name);
            return n > 0 ? n : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    static int keyCodeFromStringSafe(String name) {
        try {
            int code = KeyEvent.keyCodeFromString(name);
            return code > 0 ? code : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    /** Look up KeyEvent.KEYCODE_* including vendor fields missing from the SDK jar. */
    static int keyCodeFromField(String name) {
        int code = readKeyEventField(name);
        if (code > 0) return code;
        if (name.startsWith("KEYCODE_")) return readKeyEventField(name);
        return readKeyEventField("KEYCODE_" + name);
    }

    static int readKeyEventField(String field) {
        try {
            Field f = KeyEvent.class.getField(field);
            if (f.getType() != int.class) return 0;
            int v = f.getInt(null);
            return v > 0 ? v : 0;
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (chooser != null) return onChooserKey(e);
        if (overlay != null) { // any key dismisses picture-off / info
            if (e.getAction() == KeyEvent.ACTION_UP) hideOverlay();
            return true;
        }
        String action = map.get(e.getKeyCode());
        if (action == null) return false;
        int code = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
            lastCode = code;
            lastConsumed = run(action, code);
            return lastConsumed;
        }
        return code == lastCode && lastConsumed;
    }

    private boolean run(String action, int code) {
        boolean ok;
        try {
            ok = dispatch(action);
        } catch (RuntimeException e) {
            Log.w(TAG, "failed " + action + " for key " + code, e);
            return false;
        }
        if (ok) Log.i(TAG, "handled " + action + " for key " + code);
        else Log.w(TAG, "failed " + action + " for key " + code);
        return ok;
    }

    private boolean dispatch(String action) {
        SharedPreferences p = getSharedPreferences("home", MODE_PRIVATE);
        int cur = p.getInt("input", 0), n = Math.max(1, MainActivity.hdmiPorts(this).size());
        switch (action) {
            case "hdmi1": return switchHdmi(0);
            case "hdmi2": return switchHdmi(1);
            case "hdmi3": return switchHdmi(2);
            case "previous_input": return switchHdmi(p.getInt("prev_input", cur));
            case "cycle_inputs": return switchHdmi((cur + 1) % n);
            // shortcut: draws black over the picture; the TV's backlight stays on (no public backlight API).
            case "picture_off": return showOverlay(null);
            // shortcut: picture/game mode has no public API, so open the TV's picture settings.
            case "picture_mode": return launch(new Intent(Settings.ACTION_DISPLAY_SETTINGS), "picture settings");
            case "switch_theme": p.edit().putString("theme", MainActivity.nextTheme(p.getString("theme", "wave"))).apply(); return true;
            case "next_wallpaper": // cycle the background: wallpaper, own picture, black
                p.edit().putString("bg", MainActivity.BGS[(MainActivity.index(MainActivity.BGS, p.getString("bg", "wall")) + 1) % MainActivity.BGS.length]).apply(); return true;
            case "input_info": return showOverlay(info(cur));
            // VIEW_INPUTS, then the maker's picker, then our discovered HDMI list. Never swallow a total miss.
            case "input_picker": return openInputPicker();
            case "disabled": return true; // swallow the key
            default: return false;
        }
    }

    /** Direct HDMI switch only; if it fails the key is passed through instead of opening a picker. */
    private boolean switchHdmi(int n) {
        try {
            return MainActivity.openInputDirect(this, n);
        } catch (RuntimeException e) {
            Log.w(TAG, "hdmi" + (n + 1) + " threw", e);
            return false;
        }
    }

    private boolean openInputPicker() {
        if (launch(new Intent("com.android.tv.action.VIEW_INPUTS"), "VIEW_INPUTS")) return true;
        String pkg = HomeConfig.pickerPackage(this);
        if (pkg != null) {
            Intent picker = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch(picker, pkg)) return true;
        }
        return showInputChooser();
    }

    /** shortcut: Android exposes the panel's output mode/HDR support, not the HDMI source signal. */
    private String info(int input) {
        Display d = getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Display.Mode m = d.getMode();
        Display.HdrCapabilities hdr = d.getHdrCapabilities();
        int types = hdr == null ? 0 : hdr.getSupportedHdrTypes().length;
        return MainActivity.inputLabel(this, MainActivity.hdmiPorts(this), input)
                + "\nPanel " + m.getPhysicalWidth() + "\u00d7" + m.getPhysicalHeight() + " @ " + Math.round(m.getRefreshRate()) + " Hz"
                + " \u00b7 HDR formats: " + types;
    }

    private boolean showOverlay(String text) {
        hideChooser();
        try {
            TextView v = new TextView(this);
            if (text == null) v.setBackgroundColor(0xFF000000);
            else {
                v.setBackground(panel());
                v.setTextColor(0xFFFFFFFF);
                v.setTextSize(16);
                v.setLineSpacing(dp(4), 1f);
                v.setPadding(dp(24), dp(16), dp(24), dp(16));
                v.setText(text);
            }
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    text == null ? -1 : -2, text == null ? -1 : -2, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
            lp.gravity = text == null ? Gravity.CENTER : Gravity.TOP | Gravity.END;
            if (text != null) { lp.x = dp(32); lp.y = dp(32); }
            getSystemService(WindowManager.class).addView(v, lp);
            overlay = v;
            if (text != null) handler.postDelayed(this::hideOverlay, 5000);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "failed to show overlay", e);
            overlay = null;
            return false;
        }
    }

    private void hideOverlay() {
        handler.removeCallbacksAndMessages(null);
        if (overlay != null) {
            try { getSystemService(WindowManager.class).removeView(overlay); }
            catch (RuntimeException e) { Log.w(TAG, "failed to hide overlay", e); }
        }
        overlay = null;
    }

    /** Port label and display name for one row of the in-app HDMI chooser. */
    static String[] chooserRow(int index, String name) {
        String port = "HDMI " + (index + 1);
        String n = name == null ? "" : name.trim();
        return new String[]{port, n.isEmpty() ? port : n};
    }

    /** In-launcher list of discovered HDMI ports, navigated with the remote. */
    private boolean showInputChooser() {
        hideOverlay();
        hideChooser();
        try {
            java.util.List<android.media.tv.TvInputInfo> ports = MainActivity.hdmiPorts(this);
            if (ports.isEmpty()) {
                Log.w(TAG, "no HDMI ports for chooser");
                return false;
            }
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(panel());
            box.setPadding(dp(24), dp(20), dp(24), dp(24));
            box.setMinimumWidth(dp(400));
            TextView title = new TextView(this);
            title.setText("Inputs");
            title.setTextColor(0xFFFFFFFF);
            title.setTextSize(20);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setPadding(dp(16), 0, 0, dp(12));
            box.addView(title);
            chooserRows = new LinearLayout[ports.size()];
            for (int i = 0; i < ports.size(); i++) {
                String[] cols = chooserRow(i, MainActivity.inputLabel(this, ports, i));
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), 0, dp(16), 0);
                TextView port = new TextView(this);
                port.setText(cols[0]);
                port.setTextSize(15);
                row.addView(port, new LinearLayout.LayoutParams(dp(80), -2));
                TextView name = new TextView(this);
                name.setText(cols[1]);
                name.setTextSize(17);
                name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
                row.addView(name, new LinearLayout.LayoutParams(-2, -2));
                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, dp(48));
                rp.topMargin = i == 0 ? 0 : dp(4);
                chooserRows[i] = row;
                box.addView(row, rp);
            }
            chooserIndex = 0;
            paintChooser();
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            getSystemService(WindowManager.class).addView(box, lp);
            chooser = box;
            Log.i(TAG, "showing HDMI chooser");
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "failed to show HDMI chooser", e);
            chooser = null;
            chooserRows = null;
            return false;
        }
    }

    private void paintChooser() {
        if (chooserRows == null) return;
        for (int i = 0; i < chooserRows.length; i++) {
            boolean on = i == chooserIndex;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(12));
            g.setColor(on ? 0xFFF5F5F7 : 0x00000000);
            chooserRows[i].setBackground(g);
            ((TextView) chooserRows[i].getChildAt(0)).setTextColor(on ? 0xFF6E6E73 : 0x99FFFFFF);
            ((TextView) chooserRows[i].getChildAt(1)).setTextColor(on ? 0xFF1C1C1E : 0xFFFFFFFF);
        }
    }

    /** The overlays' panel: near-black graphite, 20dp corners, a hairline edge. */
    private GradientDrawable panel() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xF21C1C1E);
        g.setCornerRadius(dp(20));
        g.setStroke(Math.max(1, dp(1)), 0x1AFFFFFF);
        return g;
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private boolean onChooserKey(KeyEvent e) {
        int code = e.getKeyCode(), action = e.getAction();
        int count = chooserRows == null ? 0 : chooserRows.length;
        if (code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (action == KeyEvent.ACTION_DOWN && count > 0) {
                chooserIndex = (chooserIndex + (code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : count - 1)) % count;
                paintChooser();
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_BUTTON_A) {
            if (action == KeyEvent.ACTION_UP) {
                int n = chooserIndex;
                hideChooser();
                boolean ok = switchHdmi(n);
                if (ok) Log.i(TAG, "handled chooser hdmi" + (n + 1));
                else Log.w(TAG, "failed chooser hdmi" + (n + 1));
                lastCode = code;
                lastConsumed = ok;
                return ok;
            }
            return true;
        }
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_TV_INPUT) {
            if (action == KeyEvent.ACTION_UP) hideChooser();
            return true;
        }
        if (action == KeyEvent.ACTION_UP) hideChooser();
        return false;
    }

    private void hideChooser() {
        if (chooser != null) {
            try { getSystemService(WindowManager.class).removeView(chooser); }
            catch (RuntimeException e) { Log.w(TAG, "failed to hide chooser", e); }
        }
        chooser = null;
        chooserRows = null;
    }

    private boolean launch(Intent i, String why) {
        if (i == null) {
            Log.w(TAG, why + " intent is null");
            return false;
        }
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (getPackageManager().resolveActivity(i, 0) == null) {
                Log.w(TAG, why + " does not resolve: " + i);
                return false;
            }
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "failed to start " + why, e);
            return false;
        }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
    @Override public void onDestroy() {
        live = false;
        hideOverlay();
        hideChooser();
        super.onDestroy();
    }
}

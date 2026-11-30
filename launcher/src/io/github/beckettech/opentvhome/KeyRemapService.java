package io.github.beckettech.opentvhome;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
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

    @Override
    protected void onServiceConnected() {
        map.clear();
        for (String entry : Profile.detect(this).remapKeys) {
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
        if (overlay != null) { // any key dismisses picture-off / info
            if (e.getAction() == KeyEvent.ACTION_UP) hideOverlay();
            return true;
        }
        String action = map.get(e.getKeyCode());
        if (action == null) return false;
        if (e.getAction() == KeyEvent.ACTION_UP) run(action);
        return true; // swallow down and up so the original app never opens
    }

    private void run(String action) {
        SharedPreferences p = getSharedPreferences("home", MODE_PRIVATE);
        int cur = p.getInt("input", 0), n = Math.max(1, MainActivity.hdmiPorts(this).size());
        switch (action) {
            case "hdmi1": MainActivity.openInput(this, 0); break;
            case "hdmi2": MainActivity.openInput(this, 1); break;
            case "hdmi3": MainActivity.openInput(this, 2); break;
            case "previous_input": MainActivity.openInput(this, p.getInt("prev_input", cur)); break;
            case "cycle_inputs": MainActivity.openInput(this, (cur + 1) % n); break;
            // shortcut: draws black over the picture; the TV's backlight stays on (no public backlight API).
            case "picture_off": showOverlay(null); break;
            // shortcut: picture/game mode has no public API, so open the TV's picture settings.
            case "picture_mode": launch(new Intent(Settings.ACTION_DISPLAY_SETTINGS)); break;
            case "switch_theme": p.edit().putString("theme", MainActivity.nextTheme(p.getString("theme", "wave"))).apply(); break;
            case "next_wallpaper": // cycle the background: wallpaper, own picture, black
                p.edit().putString("bg", MainActivity.BGS[(MainActivity.index(MainActivity.BGS, p.getString("bg", "wall")) + 1) % MainActivity.BGS.length]).apply(); break;
            case "input_info": showOverlay(info(cur)); break;
            // the system input list, else the maker's own picker (on Google TV the Input key otherwise goes to the stock launcher)
            case "input_picker": if (!launch(new Intent("com.android.tv.action.VIEW_INPUTS"))) {
                    String pkg = Profile.detect(this).inputPickerPackage;
                    Intent i = pkg == null ? null : getPackageManager().getLaunchIntentForPackage(pkg);
                    if (i != null) launch(i);
                } break;
            default: break; // "disabled": swallow the key
        }
    }

    /** shortcut: Android exposes the panel's output mode/HDR support, not the HDMI source signal. */
    private String info(int input) {
        Display d = getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        Display.Mode m = d.getMode();
        Display.HdrCapabilities hdr = d.getHdrCapabilities();
        int types = hdr == null ? 0 : hdr.getSupportedHdrTypes().length;
        return MainActivity.inputLabel(this, MainActivity.hdmiPorts(this), input)
                + "\nPanel " + m.getPhysicalWidth() + "×" + m.getPhysicalHeight() + " @ " + Math.round(m.getRefreshRate()) + " Hz"
                + " · HDR formats: " + types;
    }

    private void showOverlay(String text) {
        TextView v = new TextView(this);
        if (text == null) v.setBackgroundColor(0xFF000000);
        else { // graphite panel, 20dp corners, hairline edge, 32dp in from the corner
            GradientDrawable g = new GradientDrawable();
            g.setColor(0xF21C1C1E);
            g.setCornerRadius(dp(20));
            g.setStroke(Math.max(1, dp(1)), 0x1AFFFFFF);
            v.setBackground(g);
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
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void hideOverlay() {
        handler.removeCallbacksAndMessages(null);
        if (overlay != null) getSystemService(WindowManager.class).removeView(overlay);
        overlay = null;
    }

    private boolean launch(Intent i) {
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return true; } catch (RuntimeException e) { return false; }
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }
}

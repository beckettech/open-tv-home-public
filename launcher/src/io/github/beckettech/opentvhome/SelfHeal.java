package io.github.beckettech.opentvhome;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.accessibility.AccessibilityManager;

/**
 * Keeps KeyRemapService working. After a launcher update Android can leave the service listed as enabled but unbound,
 * so the remote buttons silently stop. Re-arm = rewrite the secure setting without our entry, then with it.
 * Needs a one-time `pm grant io.github.beckettech.opentvhome android.permission.WRITE_SECURE_SETTINGS`; without it this only logs.
 * Only our own entry is ever touched; no UI.
 */
public class SelfHeal extends BroadcastReceiver {

    static final String TAG = "opentvhome-selfheal";
    static final String PKG = "io.github.beckettech.opentvhome", CLS = PKG + ".KeyRemapService";
    static final String SHORT = PKG + "/.KeyRemapService", FULL = PKG + "/" + CLS;
    private static Handler h; // lazy, so the pure helpers load on a plain JVM (SelfCheck)
    private static long lastRearm = -1;

    /** Update or boot: after an update always re-arm (that is the known failure); at boot only if it is not bound. */
    @Override
    public void onReceive(Context c, Intent i) {
        boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction());
        if (!updated && !Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
        PendingResult r = goAsync();
        check(c.getApplicationContext(), updated, r::finish);
    }

    /** Checks after a few seconds (binding is async), re-arms if needed, then runs done. */
    static void check(Context c, boolean force, Runnable done) {
        if (h == null) h = new Handler(Looper.getMainLooper()); // callers are on the main thread
        h.postDelayed(() -> {
            ContentResolver cr = c.getContentResolver();
            String before = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            boolean listed = contains(before, SHORT) || contains(before, FULL);
            if (!listed || (!force && bound(c)) || (lastRearm >= 0 && SystemClock.elapsedRealtime() - lastRearm < 60_000)) {
                if (done != null) done.run();
                return;
            }
            lastRearm = SystemClock.elapsedRealtime();
            String off = without(before, SHORT, FULL);
            try {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, off);
            } catch (SecurityException e) { // permission not granted: log only
                Log.w(TAG, "KeyRemapService needs re-arm but WRITE_SECURE_SETTINGS is not granted");
                if (done != null) done.run();
                return;
            }
            // Separate writes so the accessibility manager sees the removal before the re-add.
            h.postDelayed(() -> {
                try {
                    String now = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                    // Nothing else changed in between: restore the exact original (same order); else just add ours back.
                    String on = java.util.Objects.equals(now, off) ? before : with(now, SHORT, FULL);
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, on);
                    Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
                    Log.i(TAG, "KeyRemapService re-armed" + (force ? " after update" : ""));
                } catch (SecurityException e) {
                    Log.w(TAG, "re-add failed", e);
                }
                if (done != null) done.run();
            }, 1500);
        }, 4000);
    }

    /** Running in this process (flag from onServiceConnected) and bound by the system. */
    private static boolean bound(Context c) {
        if (!KeyRemapService.live) return false;
        AccessibilityManager am = c.getSystemService(AccessibilityManager.class);
        for (AccessibilityServiceInfo s : am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (s.getResolveInfo() != null && s.getResolveInfo().serviceInfo != null
                    && PKG.equals(s.getResolveInfo().serviceInfo.packageName) && CLS.equals(s.getResolveInfo().serviceInfo.name)) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- pure string edits (see test/SelfCheck.java)

    static boolean contains(String list, String entry) {
        if (list == null) return false;
        for (String s : list.split(":")) if (s.trim().equals(entry)) return true;
        return false;
    }

    /** list minus every entry equal to one of ours; other entries keep their order. */
    static String without(String list, String... ours) {
        if (list == null || list.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        outer:
        for (String s : list.split(":")) {
            if (s.trim().isEmpty()) continue;
            for (String o : ours) if (s.trim().equals(o)) continue outer;
            if (b.length() > 0) b.append(':');
            b.append(s);
        }
        return b.toString();
    }

    /** list with ours[0] appended unless one of ours is already there. */
    static String with(String list, String... ours) {
        for (String o : ours) if (contains(list, o)) return list;
        String rest = without(list); // drops empty entries only
        return rest.isEmpty() ? ours[0] : rest + ":" + ours[0];
    }
}

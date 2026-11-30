package io.github.beckettech.opentvhome;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

/**
 * What differs per device family, picked at runtime. Everything else is shared.
 * home.json can override remap keys and the input picker; see HomeConfig.
 */
enum Profile {
    /** TCL Google TV (Android 11+): HDMI ports from TvInputManager, TCL's own source panel as the fallback, TCL remote keys. */
    TCL_GOOGLE_TV("com.tcl.suspension",
            new String[]{"KEYCODE_TCL_APPLETV=hdmi1", "KEYCODE_TCL_TVPLUS=hdmi2", "KEYCODE_TCL_PRIMEVIDEO=hdmi3", "KEYCODE_TV_INPUT=input_picker"}),
    /** Android 7.1 AOSP projector (Rockchip, not Android TV): one HDMI input switched through the vendor's PrjScreen class. */
    AOSP_PROJECTOR(null, new String[0]),
    /** Any other Android TV / Google TV: HDMI ports from TvInputManager if it has any, otherwise apps only. */
    GENERIC_TV(null, new String[0]);

    /** The maker's own input picker, opened when switching straight to an input fails (null: none). */
    final String inputPickerPackage;
    /** KeyRemapService defaults, "KEYCODE_NAME=action". Inert until the user turns the service on. */
    final String[] remapKeys;

    Profile(String inputPickerPackage, String[] remapKeys) {
        this.inputPickerPackage = inputPickerPackage;
        this.remapKeys = remapKeys;
    }

    static Profile detect(Context c) {
        return pick(Build.MANUFACTURER, c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK), hasPrjScreen());
    }

    static Profile pick(String maker, boolean leanback, boolean prjScreen) {
        if (prjScreen && !leanback) return AOSP_PROJECTOR;
        if (leanback && maker != null && maker.trim().equalsIgnoreCase("TCL")) return TCL_GOOGLE_TV;
        return GENERIC_TV;
    }

    private static boolean hasPrjScreen() {
        try { Class.forName("android.os.PrjScreen"); return true; } catch (Throwable t) { return false; }
    }
}

package io.github.beckettech.opentvhome;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Optional overrides from home.json in the app's own files dir (see config/home.example.json).
 * Missing or unreadable file: every field is unset and the built-in profile or defaults apply.
 */
final class HomeConfig {

    static final String TAG = "HomeConfig";
    static final String FILENAME = "home.json";

    static final class AppTile {
        final String label;
        final String[] packages;
        AppTile(String label, String[] packages) { this.label = label; this.packages = packages; }
    }

    /** null means use Profile.detect remap keys. */
    final String[] remapKeys;
    /** Used only when {@link #inputPickerPackageSet} is true; then null means no maker picker. */
    final String inputPickerPackage;
    final boolean inputPickerPackageSet;
    /** Display-name override for HDMI port n (0-based); null slot means no override. */
    final String[] inputNames;
    /** null means the built-in YouTube / Chrome / Play Store row. */
    final AppTile[] appTiles;
    final String theme;
    final Boolean openHdmiAtPowerOn;

    static final HomeConfig EMPTY = new HomeConfig(null, null, false, new String[0], null, null, null);

    HomeConfig(String[] remapKeys, String inputPickerPackage, boolean inputPickerPackageSet,
               String[] inputNames, AppTile[] appTiles, String theme, Boolean openHdmiAtPowerOn) {
        this.remapKeys = remapKeys;
        this.inputPickerPackage = inputPickerPackage;
        this.inputPickerPackageSet = inputPickerPackageSet;
        this.inputNames = inputNames == null ? new String[0] : inputNames;
        this.appTiles = appTiles;
        this.theme = theme;
        this.openHdmiAtPowerOn = openHdmiAtPowerOn;
    }

    String inputName(int index) {
        if (index < 0 || index >= inputNames.length) return null;
        return inputNames[index];
    }

    private static HomeConfig cached;

    static HomeConfig load(Context c) {
        if (cached != null) return cached;
        File dir = c.getExternalFilesDir(null);
        File f = dir == null ? null : new File(dir, FILENAME);
        if (f == null || !f.isFile()) { cached = EMPTY; return cached; }
        try {
            cached = parse(readUtf8(f));
        } catch (Exception e) {
            Log.w(TAG, "failed to read " + f.getPath(), e);
            cached = EMPTY;
        }
        return cached;
    }

    /** The maker's input picker package, or null if none. Honours home.json when that key is set. */
    static String pickerPackage(Context c) {
        HomeConfig cfg = load(c);
        if (cfg.inputPickerPackageSet) return cfg.inputPickerPackage;
        return Profile.detect(c).inputPickerPackage;
    }

    static HomeConfig parse(String json) throws Exception {
        if (json == null || json.trim().isEmpty()) return EMPTY;
        Map<String, Object> o = Json.object(json);
        String[] keys = null;
        if (o.containsKey("remapKeys")) keys = stringList(o.get("remapKeys"));
        boolean pickerSet = o.containsKey("inputPickerPackage");
        String picker = null;
        if (pickerSet && o.get("inputPickerPackage") != null) {
            String s = String.valueOf(o.get("inputPickerPackage")).trim();
            picker = s.isEmpty() ? null : s;
        }
        String[] names = new String[0];
        if (o.get("inputNames") instanceof Map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> n = (Map<String, Object>) o.get("inputNames");
            int max = 0;
            for (String k : n.keySet()) {
                Integer idx = portIndex(k);
                if (idx != null && idx + 1 > max) max = idx + 1;
            }
            names = new String[max];
            for (Map.Entry<String, Object> e : n.entrySet()) {
                Integer idx = portIndex(e.getKey());
                if (idx == null) continue;
                String v = e.getValue() == null ? null : String.valueOf(e.getValue()).trim();
                names[idx] = (v == null || v.isEmpty()) ? null : v;
            }
        }
        AppTile[] tiles = null;
        if (o.containsKey("appTiles")) {
            List<Object> a = list(o.get("appTiles"));
            ArrayList<AppTile> list = new ArrayList<>();
            for (Object item : a) {
                if (!(item instanceof Map)) continue;
                @SuppressWarnings("unchecked")
                Map<String, Object> t = (Map<String, Object>) item;
                String label = t.get("label") == null ? "" : String.valueOf(t.get("label")).trim();
                List<Object> pkgs = t.get("packages") instanceof List ? list(t.get("packages")) : null;
                if (label.isEmpty() || pkgs == null || pkgs.isEmpty()) continue;
                String[] p = new String[pkgs.size()];
                int n = 0;
                for (Object pkg : pkgs) {
                    if (pkg == null) continue;
                    String s = String.valueOf(pkg).trim();
                    if (!s.isEmpty()) p[n++] = s;
                }
                if (n == 0) continue;
                if (n < p.length) p = java.util.Arrays.copyOf(p, n);
                list.add(new AppTile(label, p));
            }
            tiles = list.toArray(new AppTile[0]);
        }
        String theme = null;
        if (o.get("theme") != null) {
            String s = String.valueOf(o.get("theme")).trim();
            if (!s.isEmpty()) theme = s;
        }
        Boolean boot = null;
        if (o.get("openHdmiAtPowerOn") instanceof Boolean) boot = (Boolean) o.get("openHdmiAtPowerOn");
        return new HomeConfig(keys, picker, pickerSet, names, tiles, theme, boot);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object v) {
        if (!(v instanceof List)) throw new IllegalArgumentException("expected an array");
        return (List<Object>) v;
    }

    private static String[] stringList(Object v) {
        List<Object> a = list(v);
        String[] out = new String[a.size()];
        for (int i = 0; i < a.size(); i++) out[i] = a.get(i) == null ? "" : String.valueOf(a.get(i));
        return out;
    }

    /** 1-based port number in the JSON key, or null if it is not a positive integer. */
    static Integer portIndex(String key) {
        if (key == null) return null;
        String s = key.trim();
        if (s.isEmpty()) return null;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) < '0' || s.charAt(i) > '9') return null;
        try {
            int n = Integer.parseInt(s);
            return n > 0 ? n - 1 : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String readUtf8(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }
}

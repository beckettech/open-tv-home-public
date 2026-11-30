import io.github.beckettech.opentvhome.MainActivity;

import java.lang.reflect.Method;

/** Plain-JVM check of the launcher's pure logic. Run: launcher/test/run.sh */
public class SelfCheck {
    public static void main(String[] a) throws Exception {
        Method boot = m(MainActivity.class, "shouldOpenAtBoot", boolean.class, int.class, int.class);
        check((boolean) boot.invoke(null, true, 7, 6), "first launch after boot opens HDMI");
        check(!(boolean) boot.invoke(null, true, 7, 7), "process restart same boot does not");
        check(!(boolean) boot.invoke(null, false, 7, 6), "disabled");
        check(!(boolean) boot.invoke(null, true, -1, 6), "unknown boot count");
        Method next = m(MainActivity.class, "nextTheme", String.class);
        check("dock".equals(next.invoke(null, "shelf")) && "scenes".equals(next.invoke(null, "wave"))
                && "shelf".equals(next.invoke(null, "scenes")), "theme cycle wraps through Scenes");
        Method pick = m(MainActivity.class, "pick", String[].class);
        check("TV".equals(pick.invoke(null, (Object) new String[]{null, " ", " TV ", "HDMI 1"})), "first non-blank label");
        Method dens = m(MainActivity.class, "densityFor", int.class);
        check((int) dens.invoke(null, 1280) == 213 && (int) dens.invoke(null, 1920) == 320, "960dp-wide layout");
        Class<?> remap = Class.forName("io.github.beckettech.opentvhome.KeyRemapService");
        Method parse = m(remap, "parse", String.class);
        check(java.util.Arrays.equals((String[]) parse.invoke(null, "KEYCODE_F1 = hdmi2"), new String[]{"KEYCODE_F1", "hdmi2"}), "parse");
        check(parse.invoke(null, "KEYCODE_F1=launch_rocket") == null && parse.invoke(null, "junk") == null, "parse rejects");
        String[] num = (String[]) parse.invoke(null, "178=input_picker");
        check(num != null && num[0].equals("178") && num[1].equals("input_picker"), "parse numeric keycode");
        Method resolve = m(remap, "resolveKeyCode", String.class);
        check(((int) resolve.invoke(null, "178")) == 178, "numeric 178 is TV_INPUT");
        check(((int) resolve.invoke(null, "KEYCODE_TV_INPUT")) == 178, "KEYCODE_TV_INPUT via name");
        check(((int) resolve.invoke(null, "TV_INPUT")) == 178, "TV_INPUT without prefix");
        check(((int) resolve.invoke(null, "KEYCODE_HOME")) == 3, "KEYCODE_HOME");
        check(((int) resolve.invoke(null, "0")) == 0 && ((int) resolve.invoke(null, "-1")) == 0, "non-positive numbers miss");
        check(((int) resolve.invoke(null, "KEYCODE_UNKNOWN")) == 0, "UNKNOWN is a miss");
        check(((int) resolve.invoke(null, "not_a_key")) == 0 && ((int) resolve.invoke(null, "")) == 0, "junk name is a miss");
        check(((int) resolve.invoke(null, (Object) null)) == 0, "null name is a miss");
        Method row = m(remap, "chooserRow", int.class, String.class);
        check(java.util.Arrays.equals((String[]) row.invoke(null, 0, "Game console"), new String[]{"HDMI 1", "Game console"}), "chooser row uses the given name");
        check(java.util.Arrays.equals((String[]) row.invoke(null, 1, "  "), new String[]{"HDMI 2", "HDMI 2"}), "chooser row falls back when the name is blank");
        Class<?> prof = Class.forName("io.github.beckettech.opentvhome.Profile");
        Method pp = m(prof, "pick", String.class, boolean.class, boolean.class);
        check("AOSP_PROJECTOR".equals(pp.invoke(null, "rockchip", false, true).toString()), "projector profile");
        check("TCL_GOOGLE_TV".equals(pp.invoke(null, "TCL", true, false).toString()), "TCL profile");
        check("GENERIC_TV".equals(pp.invoke(null, "Google", true, false).toString())
                && "GENERIC_TV".equals(pp.invoke(null, "TCL", false, false).toString()), "generic profile");
        Class<?> w = Class.forName("io.github.beckettech.opentvhome.Weather");
        java.lang.reflect.Field on = w.getDeclaredField("DEFAULT_ON");
        on.setAccessible(true);
        check(!(boolean) on.get(null), "weather off by default");
        java.lang.reflect.Field def = MainActivity.class.getDeclaredField("DEFAULT_THEME");
        def.setAccessible(true);
        check("wave".equals(def.get(null)), "Wave is the default theme");
        String us = "io.github.beckettech.opentvhome/.KeyRemapService";
        String full = "io.github.beckettech.opentvhome/io.github.beckettech.opentvhome.KeyRemapService";
        String other = "com.a/.A:" + us + ":com.b/com.b.B";
        check(has(other, us) && !has("com.a/.A", us) && !has(null, us), "selfheal contains");
        check("com.a/.A:com.b/com.b.B".equals(cut(other, us, full)), "selfheal remove keeps others in order");
        check("com.a/.A".equals(cut("com.a/.A:" + full, us, full)), "selfheal remove full form");
        check("".equals(cut(us, us, full)) && "".equals(cut(null, us)), "selfheal remove only/null");
        check("com.a/.A:com.b/com.b.B:".concat(us).equals(add("com.a/.A:com.b/com.b.B", us, full)), "selfheal add appends");
        check(us.equals(add("", us, full)) && us.equals(add(null, us, full)), "selfheal add to empty");
        check(other.equals(add(other, us, full)), "selfheal add is idempotent");
        Class<?> cfg = Class.forName("io.github.beckettech.opentvhome.HomeConfig");
        Method parseCfg = m(cfg, "parse", String.class);
        Object empty = parseCfg.invoke(null, " ");
        check(field(empty, "remapKeys") == null, "empty json uses profile remaps");
        Object sample = parseCfg.invoke(null, new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("../config/home.example.json")), "UTF-8"));
        String[] keys = (String[]) field(sample, "remapKeys");
        check(keys != null && keys.length == 5 && keys[1].equals("178=input_picker"), "example remap keys");
        check(((Boolean) field(sample, "inputPickerPackageSet"))
                && field(sample, "inputPickerPackage") == null, "example picker is unset");
        Method iname = m(cfg, "inputName", int.class);
        check("HDMI 1".equals(iname.invoke(sample, 0)) && "Game console".equals(iname.invoke(sample, 1))
                && iname.invoke(sample, 2) == null, "example input names");
        Object[] tiles = (Object[]) field(sample, "appTiles");
        check(tiles != null && tiles.length == 6 && "Cameras".equals(field(tiles[5], "label")), "example app tiles");
        check("wave".equals(field(sample, "theme"))
                && Boolean.FALSE.equals(field(sample, "openHdmiAtPowerOn")), "example theme and boot");
        Object skip = parseCfg.invoke(null, "{\"appTiles\":[{\"label\":\"\",\"packages\":[\"x.y\"]},{\"label\":\"Ok\",\"packages\":[\"a.b\"]}]}");
        Object[] kept = (Object[]) field(skip, "appTiles");
        check(kept != null && kept.length == 1 && "Ok".equals(field(kept[0], "label")), "blank app tiles dropped");
        Method port = m(cfg, "portIndex", String.class);
        check(((Integer) port.invoke(null, "2")) == 1 && port.invoke(null, "0") == null && port.invoke(null, "a") == null, "port index is 1-based");
        boolean bad = false;
        try { parseCfg.invoke(null, "{"); } catch (java.lang.reflect.InvocationTargetException e) { bad = e.getCause() != null; }
        check(bad, "malformed json is rejected");
        System.out.println("SelfCheck OK");
    }
    static Object callHeal(String name, Class<?>[] types, Object... args) throws Exception {
        Method m = Class.forName("io.github.beckettech.opentvhome.SelfHeal").getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(null, args);
    }
    static boolean has(String list, String e) throws Exception { return (boolean) callHeal("contains", new Class<?>[]{String.class, String.class}, list, e); }
    static String cut(String list, String... ours) throws Exception { return (String) callHeal("without", new Class<?>[]{String.class, String[].class}, list, ours); }
    static String add(String list, String... ours) throws Exception { return (String) callHeal("with", new Class<?>[]{String.class, String[].class}, list, ours); }
    static Object field(Object o, String n) throws Exception {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(n);
        f.setAccessible(true);
        return f.get(o);
    }
    static Method m(Class<?> c, String n, Class<?>... p) throws Exception { Method x = c.getDeclaredMethod(n, p); x.setAccessible(true); return x; }
    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}

package io.github.beckettech.opentvhome;

import android.content.SharedPreferences;

/** Weather (Open-Meteo, no key) arrives in Phase 3. Off by default; nothing here touches the network yet. */
final class Weather {
    static final boolean DEFAULT_ON = false;

    static boolean enabled(SharedPreferences p) { return p.getBoolean("weather", DEFAULT_ON); }

    private Weather() {}
}

package io.github.montecrist0.toolbox;

import android.content.Context;
import android.provider.Settings;

/**
 * Animation speed: Android's three animation scales from developer options, set together.
 * Smaller is faster: 0.5 means transitions take half the usual time. Writing them needs
 * WRITE_SECURE_SETTINGS; without it the user is walked through developer options.
 */
final class SpeedUp {
    private SpeedUp() {}

    static final String[] KEYS = {Settings.Global.WINDOW_ANIMATION_SCALE,
            Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE};
    static final float[] SCALES = {0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f};

    private static float scale(Context c, String key) {
        return Settings.Global.getFloat(c.getContentResolver(), key, 1f);
    }

    /** The common scale, or -1 if the three differ (set by hand in developer options). */
    static float current(Context c) {
        float s = scale(c, KEYS[0]);
        for (String k : KEYS) if (Math.abs(scale(c, k) - s) > 0.01f) return -1;
        return s;
    }

    static void set(Context c, float s) {
        for (String k : KEYS) Settings.Global.putFloat(c.getContentResolver(), k, s);
        History.add(c, "скорость анимации: " + label(s));
    }

    /** "0,5x", "1x"; Russian decimal comma. */
    static String label(float s) {
        if (s < 0) return "Своя";
        String t = s == (int) s ? String.valueOf((int) s) : String.valueOf(s).replace('.', ',');
        return t + "x";
    }

    static String describe(float s) {
        if (s < 0) return "Разная для окон и переходов";
        if (Math.abs(s - 1f) < 0.01f) return "Стандартная";
        return s < 1f ? "Быстрее обычного" : "Медленнее обычного";
    }

    static boolean developerMode(Context c) {
        return Settings.Global.getInt(c.getContentResolver(),
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
    }
}

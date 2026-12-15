package io.github.montecrist0.toolbox;

import android.content.Context;
import android.provider.Settings;

/**
 * Animation speed: the three animation scales from developer options, set together.
 * Shown the way video players show speed: 2x is twice as fast, which is a scale of 0.5;
 * 0.25x is four times slower, a scale of 4. Writing them needs WRITE_SECURE_SETTINGS;
 * without it the user is walked through developer options.
 */
final class SpeedUp {
    private SpeedUp() {}

    static final String[] KEYS = {Settings.Global.WINDOW_ANIMATION_SCALE,
            Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE};
    /** Speeds as shown to people; the system scale is 1 / speed. */
    static final float[] SPEEDS = {0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f};

    private static float scale(Context c, String key) {
        return Settings.Global.getFloat(c.getContentResolver(), key, 1f);
    }

    /** The speed now (2 = twice as fast), 0 if animations are off, -1 if the three scales differ. */
    static float current(Context c) {
        float s = scale(c, KEYS[0]);
        for (String k : KEYS) if (Math.abs(scale(c, k) - s) > 0.01f) return -1;
        if (s <= 0.001f) return 0;
        float speed = 1f / s;
        for (float known : SPEEDS) if (Math.abs(known - speed) < 0.02f) return known;
        return Math.round(speed * 100) / 100f;
    }

    static void set(Context c, float speed) {
        float s = 1f / speed;
        for (String k : KEYS) Settings.Global.putFloat(c.getContentResolver(), k, s);
        History.add(c, "скорость анимации: " + label(speed));
    }

    /** "0,5x", "2x"; Russian decimal comma. */
    static String label(float s) {
        if (s < 0) return "Своя";
        if (s == 0) return "Выкл";
        String t = s == (int) s ? String.valueOf((int) s) : String.valueOf(s).replace('.', ',');
        return t + "x";
    }

    static String describe(float s) {
        if (s < 0) return "Разная для окон и переходов";
        if (s == 0) return "Анимации выключены";
        if (Math.abs(s - 1f) < 0.01f) return "Стандартная";
        return s > 1f ? "Быстрее обычного" : "Медленнее обычного";
    }

    /** How it feels, for the big label on the speed screen. */
    static String word(float s) {
        String[] w = {"Очень медленно", "Медленно", "Чуть медленнее", "Стандартная", "Быстрее", "Очень быстро"};
        for (int i = 0; i < SPEEDS.length; i++) if (Math.abs(SPEEDS[i] - s) < 0.01f) return w[i];
        return describe(s);
    }

    static int indexOf(float s) {
        for (int i = 0; i < SPEEDS.length; i++) if (Math.abs(SPEEDS[i] - s) < 0.01f) return i;
        return -1;
    }

    static boolean developerMode(Context c) {
        return Settings.Global.getInt(c.getContentResolver(),
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
    }
}

package io.github.montecrist0.toolbox;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

/**
 * "Телефон быстрее": Android's animation scales at 0.5x, the same three settings as in developer
 * options. Opening and closing apps takes half the time. Off puts back what was there before.
 * Writing them needs WRITE_SECURE_SETTINGS; without it the user is walked through developer options.
 */
final class SpeedUp {
    private SpeedUp() {}

    static final String[] KEYS = {Settings.Global.WINDOW_ANIMATION_SCALE,
            Settings.Global.TRANSITION_ANIMATION_SCALE, Settings.Global.ANIMATOR_DURATION_SCALE};
    private static final float FAST = 0.5f;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("speedup", Context.MODE_PRIVATE);
    }

    private static float scale(Context c, String key) {
        return Settings.Global.getFloat(c.getContentResolver(), key, 1f);
    }

    static boolean isOn(Context c) {
        for (String k : KEYS) if (Math.abs(scale(c, k) - FAST) > 0.01f) return false;
        return true;
    }

    static void set(Context c, boolean on) {
        android.content.ContentResolver r = c.getContentResolver();
        SharedPreferences.Editor e = prefs(c).edit();
        for (String k : KEYS) {
            if (on) {
                float now = scale(c, k);
                if (Math.abs(now - FAST) > 0.01f) e.putFloat(k, now);
                Settings.Global.putFloat(r, k, FAST);
            } else {
                float before = prefs(c).getFloat(k, 1f);
                Settings.Global.putFloat(r, k, Math.abs(before - FAST) < 0.01f ? 1f : before);
            }
        }
        e.apply();
        History.add(c, on ? "анимации ускорены в 2 раза" : "анимации снова обычные");
    }

    static boolean developerMode(Context c) {
        return Settings.Global.getInt(c.getContentResolver(),
                Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
    }
}

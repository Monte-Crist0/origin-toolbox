package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/**
 * Seconds in the status bar clock. It is Android's own option from the System UI Tuner, which
 * vivo keeps in SystemUI but hides. With the settings permission Toolbox writes the same key
 * the tuner writes; without it, it opens the tuner and the person picks the option there.
 */
final class ClockSeconds {
    private ClockSeconds() {}

    private static final String KEY = "clock_seconds";
    private static final ComponentName TUNER =
            new ComponentName("com.android.systemui", "com.android.systemui.DemoMode");

    static boolean isOn(Context c) {
        return Settings.Secure.getInt(c.getContentResolver(), KEY, 0) == 1;
    }

    static void set(Context c, boolean on) {
        Settings.Secure.putInt(c.getContentResolver(), KEY, on ? 1 : 0);
        History.add(c, on ? "секунды в часах включены" : "секунды в часах выключены");
    }

    /** The row is shown when Toolbox can switch it itself or the phone has the tuner. */
    static boolean available(Context c) {
        return Perms.canWriteSettings(c) || hasTuner(c);
    }

    static boolean hasTuner(Context c) {
        try {
            return c.getPackageManager().getActivityInfo(TUNER, 0).exported;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean openTuner(Activity a) {
        try {
            a.startActivity(new Intent().setComponent(TUNER)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}

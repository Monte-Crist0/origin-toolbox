package io.github.montecrist0.toolbox;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.Settings;

/**
 * "Не гасить экран": the screen timeout is set to the maximum and the person's own timeout is
 * kept, to be put back when it is switched off or after a reboot. Nothing runs in the
 * background: it is only the system setting.
 */
final class KeepAwake {
    private KeepAwake() {}

    private static final String KEY = Settings.System.SCREEN_OFF_TIMEOUT;
    private static final int FOREVER = Integer.MAX_VALUE;
    private static final int FALLBACK = 60_000;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("keep_awake", Context.MODE_PRIVATE);
    }

    static boolean isOn(Context c) {
        return prefs(c).contains("prev")
                && Settings.System.getInt(c.getContentResolver(), KEY, 0) == FOREVER;
    }

    /** With the adb permission, or with "Изменение системных настроек" allowed in Settings. */
    static boolean canSwitch(Context c) {
        return Perms.canWriteSettings(c) || Settings.System.canWrite(c);
    }

    static void set(Context c, boolean on) {
        set(c, on, on ? "экран не гаснет" : "экран снова гаснет");
    }

    static void set(Context c, boolean on, String why) {
        SharedPreferences p = prefs(c);
        try {
            if (on) {
                int now = Settings.System.getInt(c.getContentResolver(), KEY, FALLBACK);
                if (now != FOREVER) p.edit().putInt("prev", now).apply();
                else if (!p.contains("prev")) p.edit().putInt("prev", FALLBACK).apply();
                Settings.System.putInt(c.getContentResolver(), KEY, FOREVER);
            } else {
                int prev = p.getInt("prev", FALLBACK);
                if (Settings.System.getInt(c.getContentResolver(), KEY, 0) == FOREVER) {
                    Settings.System.putInt(c.getContentResolver(), KEY, prev);
                }
                p.edit().remove("prev").apply();
            }
            History.add(c, why);
        } catch (Exception e) {
            History.add(c, "не удалось изменить тайм-аут экрана");
        }
    }

    /** After a reboot the screen goes back to its usual timeout. */
    static void onBoot(Context c) {
        if (prefs(c).contains("prev")) set(c, false, "экран снова гаснет: телефон перезагружен");
    }

    static Intent permissionIntent(Context c) {
        return new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                Uri.parse("package:" + c.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
}

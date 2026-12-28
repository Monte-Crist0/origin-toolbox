package io.github.montecrist0.toolbox;

import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

/** What holding the power button and holding the bottom bar open (see HoldService). */
final class Hold {
    static final String POWER = "power";
    static final String BAR = "bar";

    static final String GEMINI = "gemini";
    static final String CTS = "cts";
    static final String VIVO = "vivo";
    static final String[] ACTIONS = {GEMINI, CTS, VIVO};

    /** vivo's own "Power Button Wake-up" switch; without it the button gives the power menu. */
    private static final String VIVO_POWER_HOLD = "vivo_jovi_power_wakeup_switch";
    /** vivo's "System navigation wakeup". */
    private static final String VIVO_BAR_HOLD = "system_navigation_wake_up_switch";
    /** The assistant's main switch: "open" or "close". */
    private static final String VIVO_SERVICE = "copilot_float_service_setting";

    private Hold() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("hold", Context.MODE_PRIVATE);
    }

    static String action(Context c, String source) {
        return prefs(c).getString(source, BAR.equals(source) ? CTS : GEMINI);
    }

    static void setAction(Context c, String source, String action) {
        prefs(c).edit().putString(source, action).apply();
    }

    static String label(String action) {
        switch (action) {
            case GEMINI: return "Gemini";
            case CTS: return "Circle to Search";
            default: return "Ассистент vivo";
        }
    }

    // ---- vivo's side: without its assistant there is nothing to replace -----------------------

    enum Vivo { MISSING, DISABLED, SERVICE_OFF, OK }

    static Vivo vivo(Context c) {
        try {
            if (!c.getPackageManager().getApplicationInfo(HoldService.VIVO, 0).enabled) return Vivo.DISABLED;
        } catch (Exception e) {
            return Vivo.MISSING;
        }
        try {
            // Same reading as in vivo's own code: anything but "close" means on
            if ("close".equals(Settings.System.getString(c.getContentResolver(), VIVO_SERVICE))) {
                return Vivo.SERVICE_OFF;
            }
        } catch (Exception ignored) {
            // can't tell, so don't nag
        }
        return Vivo.OK;
    }

    /** Opens the system installer with the assistant's APK from the firmware. */
    static android.content.Intent vivoInstaller() {
        return new android.content.Intent("com.vivo.ai.base.copilot.settings.SettingsActivity")
                .setClassName("com.vivo.ai.base.copilot",
                        "com.vivo.ai.base.copilot.activity.SettingsSearchActivity");
    }

    /** vivo's own switch for this hold. Off by default for the button, on for the bar. */
    static boolean vivoSwitchOn(Context c, String source) {
        try {
            return BAR.equals(source)
                    ? Settings.Global.getInt(c.getContentResolver(), VIVO_BAR_HOLD, 1) == 1
                    : Settings.System.getInt(c.getContentResolver(), VIVO_POWER_HOLD, 0) == 1;
        } catch (Exception e) {
            return true; // can't tell, so don't nag
        }
    }

    /** The hold is on, but on this phone some of it can't work yet. */
    static boolean needsAttention(Context c) {
        return isOn(c) && (vivo(c) != Vivo.OK || !vivoSwitchOn(c, POWER) || !vivoSwitchOn(c, BAR));
    }

    // ---- the accessibility service's own switch ----------------------------------------------

    private static String enabledServices(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s == null ? "" : s;
    }

    private static boolean isOurs(Context c, String flat) {
        return new ComponentName(c, HoldService.class).equals(ComponentName.unflattenFromString(flat));
    }

    static boolean isOn(Context c) {
        for (String s : enabledServices(c).split(":")) if (isOurs(c, s)) return true;
        return false;
    }

    /**
     * vivo's security app takes little-known accessibility services off the list while Settings
     * is open and puts them back 8 seconds after the last screen change. Until then a service
     * that was on (or that the person has just gone to switch on) isn't really off.
     */
    static final long VIVO_PAUSE_MS = 9500;

    static void expect(Context c, boolean on) {
        prefs(c).edit().putBoolean("expected", on).apply();
    }

    /** Off right now, but vivo is likely to bring it back in a moment. */
    static boolean isPaused(Context c, long sinceResume) {
        return sinceResume < VIVO_PAUSE_MS && !isOn(c) && prefs(c).getBoolean("expected", false);
    }

    /** Needs WRITE_SECURE_SETTINGS. Other apps' services in the list stay as they are. */
    static void setOn(Context c, boolean on) {
        expect(c, on);
        StringBuilder list = new StringBuilder();
        for (String s : enabledServices(c).split(":")) {
            if (s.isEmpty() || isOurs(c, s)) continue;
            if (list.length() > 0) list.append(':');
            list.append(s);
        }
        if (on) {
            if (list.length() > 0) list.append(':');
            list.append(new ComponentName(c, HoldService.class).flattenToString());
        }
        Settings.Secure.putString(c.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.toString());
        if (on) Settings.Secure.putInt(c.getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1);
    }
}

package io.github.montecrist0.toolbox;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;

/**
 * The home screen icon, as in Telegram: one activity-alias per look in the manifest, and only
 * the chosen one is enabled. Launchers may move the icon when it changes.
 */
final class AppIcons {
    private AppIcons() {}

    static final String[] IDS = {"g", "d", "h", "j", "k", "l"};
    /** The one enabled in the manifest. */
    static final String DEFAULT = "g";
    static final String[] NAMES = {"Луч", "Свечение", "Белая улыбка", "Светлый", "Красный", "Кольца"};

    private static ComponentName alias(Context c, String id) {
        return new ComponentName(c.getPackageName(),
                "io.github.montecrist0.toolbox.Icon" + id.toUpperCase(java.util.Locale.ROOT));
    }

    static String current(Context c) {
        PackageManager pm = c.getPackageManager();
        for (String id : IDS) {
            int s = pm.getComponentEnabledSetting(alias(c, id));
            if (s == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    || (s == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && id.equals(DEFAULT))) {
                return id;
            }
        }
        return DEFAULT;
    }

    static String name(String id) {
        for (int i = 0; i < IDS.length; i++) if (IDS[i].equals(id)) return NAMES[i];
        return NAMES[0];
    }

    static void set(Context c, String id) {
        PackageManager pm = c.getPackageManager();
        // The new one first, so there is never a moment without an icon.
        pm.setComponentEnabledSetting(alias(c, id), PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP);
        for (String other : IDS) {
            if (other.equals(id)) continue;
            pm.setComponentEnabledSetting(alias(c, other), PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
        }
        History.add(c, "значок приложения: " + name(id));
    }

    static Drawable icon(Context c, String id) {
        int res = c.getResources().getIdentifier("ic_launcher_" + id, "mipmap", c.getPackageName());
        return c.getDrawable(res);
    }
}

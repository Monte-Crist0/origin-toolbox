package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/**
 * Android's own notification history: everything that came in over the last 24 hours, swiped
 * away or not. vivo hides the screen but it works. Toolbox only switches it on and opens it;
 * the history itself is kept by Android, Toolbox reads nothing.
 */
final class NotifHistory {
    private NotifHistory() {}

    private static final String KEY = "notification_history_enabled";
    static final String ACTION = "android.settings.NOTIFICATION_HISTORY";

    static boolean isOn(Context c) {
        return Settings.Secure.getInt(c.getContentResolver(), KEY, 0) == 1;
    }

    static void set(Context c, boolean on) {
        Settings.Secure.putInt(c.getContentResolver(), KEY, on ? 1 : 0);
        History.add(c, on ? "история уведомлений включена" : "история уведомлений выключена");
    }

    static boolean open(Activity a) {
        try {
            a.startActivity(new Intent(ACTION));
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}

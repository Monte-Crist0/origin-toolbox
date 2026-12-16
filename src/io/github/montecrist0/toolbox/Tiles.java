package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.drawable.Icon;
import android.os.Build;

/**
 * The app's tiles for the shade: whether each one is there (the tiles report it themselves when
 * added, removed or shown) and Android's own "Add tile" dialog (Android 13+).
 */
final class Tiles {
    private Tiles() {}

    static final String CTS = "tile_added";
    static final String ADS = "tile_added_adblock";
    static final String AWAKE = "tile_added_awake";

    static void mark(Context c, String key, boolean added) {
        Setup.prefs(c).edit().putBoolean(key, added).apply();
    }

    static boolean added(Context c, String key) {
        return Setup.prefs(c).getBoolean(key, false);
    }

    static boolean canRequest() {
        return Build.VERSION.SDK_INT >= 33;
    }

    /** Shows Android's "Add tile" dialog; done runs on the main thread when it is answered. */
    static void request(Activity a, Class<?> service, String key, String label, int iconRes, Runnable done) {
        if (Build.VERSION.SDK_INT < 33) return;
        try {
            StatusBarManager sbm = a.getSystemService(StatusBarManager.class);
            sbm.requestAddTileService(new ComponentName(a, service), label,
                    Icon.createWithResource(a, iconRes), a.getMainExecutor(), result -> {
                        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            mark(a, key, true);
                        }
                        done.run();
                    });
        } catch (Exception e) {
            done.run();
        }
    }
}

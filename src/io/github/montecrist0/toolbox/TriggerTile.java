package io.github.montecrist0.toolbox;

import android.app.PendingIntent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** "Circle to Search" tile: closes the shade, then opens Circle to Search over the screen. */
public class TriggerTile extends TileService {
    /** Time for the shade to slide away, so it isn't in the screenshot. */
    private static final int SHADE_CLOSE_DELAY_MS = 350;

    @Override
    public void onTileAdded() {
        Setup.prefs(this).edit().putBoolean("tile_added", true).apply();
    }

    @Override
    public void onTileRemoved() {
        Setup.prefs(this).edit().putBoolean("tile_added", false).apply();
    }

    @Override
    public void onStartListening() {
        Setup.prefs(this).edit().putBoolean("tile_added", true).apply();
        Tile t = getQsTile();
        if (t != null) {
            t.setState(Tile.STATE_INACTIVE);
            t.updateTile();
        }
    }

    @Override
    public void onClick() {
        super.onClick();
        // Preferred: no screen at all. Opening even an invisible activity makes vivo's home
        // screen play its "app opens" zoom, with black bars at the top and bottom.
        if (!"activity".equals(Setup.prefs(this).getString("tile_mode", "")) && Shade.collapse()) {
            final android.content.Context app = getApplicationContext();
            new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                String err = Cts.trigger(app);
                if (err != null) {
                    android.widget.Toast.makeText(app, err + " Откройте Origin Toolbox – там будет подсказка.",
                            android.widget.Toast.LENGTH_LONG).show();
                    History.add(app, "Circle to Search не запустился: " + err);
                }
            }, SHADE_CLOSE_DELAY_MS);
            return;
        }
        launchViaActivity();
    }

    /** Fallback: an invisible activity collapses the shade and fires once it has appeared. */
    @SuppressWarnings("deprecation")
    private void launchViaActivity() {
        android.content.Intent i = TriggerActivity.intent(this, SHADE_CLOSE_DELAY_MS);
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(
                    this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        } else {
            startActivityAndCollapse(i);
        }
    }
}

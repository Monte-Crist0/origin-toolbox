package io.github.montecrist0.toolbox;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** "Не гасить экран" tile for the shade. */
public class KeepAwakeTile extends TileService {
    @Override
    public void onTileAdded() {
        Tiles.mark(this, Tiles.AWAKE, true);
    }

    @Override
    public void onTileRemoved() {
        Tiles.mark(this, Tiles.AWAKE, false);
    }

    @Override
    public void onStartListening() {
        Tiles.mark(this, Tiles.AWAKE, true);
        update();
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = KeepAwake.isOn(this);
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) t.setSubtitle(on ? "Включено" : "Выключено");
        t.updateTile();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onClick() {
        super.onClick();
        if (!KeepAwake.canSwitch(this)) {
            // Android's own page where the person allows changing system settings.
            Intent i = KeepAwake.permissionIntent(this);
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                startActivityAndCollapse(i);
            }
            return;
        }
        KeepAwake.set(this, !KeepAwake.isOn(this));
        update();
    }
}

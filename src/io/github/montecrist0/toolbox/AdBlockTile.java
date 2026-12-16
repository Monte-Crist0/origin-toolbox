package io.github.montecrist0.toolbox;

import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

/** "Без рекламы" tile: switches ad blocking from the shade. */
public class AdBlockTile extends TileService {
    @Override
    public void onTileAdded() {
        Tiles.mark(this, Tiles.ADS, true);
    }

    @Override
    public void onTileRemoved() {
        Tiles.mark(this, Tiles.ADS, false);
    }

    @Override
    public void onStartListening() {
        Tiles.mark(this, Tiles.ADS, true);
        update();
    }

    private void update() {
        Tile t = getQsTile();
        if (t == null) return;
        boolean on = AdBlock.wanted(this);
        t.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= 29) {
            t.setSubtitle(AdBlock.paused(this) ? "На паузе" : on ? "Включено" : "Выключено");
        }
        t.updateTile();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onClick() {
        super.onClick();
        if (!AdBlock.canSwitch(this)) {
            // Can't switch from here: open Toolbox, it explains the manual way.
            Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(MainActivity.EXTRA_FIX, "adblock");
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, i,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
            } else {
                startActivityAndCollapse(i);
            }
            return;
        }
        boolean on = !AdBlock.wanted(this);
        AdBlock.set(this, on);
        update();
        if (!on) return;
        android.content.Context app = getApplicationContext();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            if (!AdBlock.works(app, 15_000)) {
                AdBlock.set(app, false);
                main.post(() -> {
                    Toast.makeText(app, "Сервер блокировки не отвечает, настройка возвращена", Toast.LENGTH_LONG).show();
                    update();
                });
            }
        }).start();
    }
}

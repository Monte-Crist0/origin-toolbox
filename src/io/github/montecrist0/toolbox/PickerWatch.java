package io.github.montecrist0.toolbox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

/**
 * Runs while the user is in the system's assistant picker (at most 3 minutes) and notices
 * when they pick None and then Google.
 *
 * It has to be a foreground service: vivo freezes a background app within seconds, and a
 * frozen app never hears about the setting change. The service's notification doubles as a
 * reminder of what to tap.
 */
public class PickerWatch extends Service {
    private static final int NOTIFICATION = 3;
    private static final String CHANNEL = "picker";

    private ContentObserver watcher;
    private boolean sawOff;
    private boolean reconnect;

    private static final String EXTRA_RECONNECT = "reconnect";

    /**
     * @param reconnect true: Google is already chosen, the user picks None and then Google to
     *                  rebind it; false: first setup, the user just picks Google
     */
    static void start(Context c, boolean reconnect) {
        c.startForegroundService(new Intent(c, PickerWatch.class).putExtra(EXTRA_RECONNECT, reconnect));
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, PickerWatch.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        reconnect = intent == null || intent.getBooleanExtra(EXTRA_RECONNECT, true);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Подсказка при переподключении", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(Res.drawable(this, "ic_tile"))
                .setContentTitle(reconnect ? "Выберите None, затем Google" : "Выберите Google")
                .setContentText("И нажмите Change. Toolbox сам заметит, что готово.")
                .build();
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
        } else {
            startForeground(NOTIFICATION, n);
        }

        if (watcher == null) {
            // Not on Google yet (first setup): picking Google is all it takes.
            sawOff = !AssistantGuard.INTERACTOR.equals(AssistantGuard.interactor(this));
            done = false;
            // The picker's final write of the assistant setting doesn't always reach an
            // observer of that one key, so listen to the whole table and also look twice a
            // second; both are cheap and stop after at most 3 minutes.
            watcher = new ContentObserver(handler) {
                @Override
                public void onChange(boolean selfChange) {
                    onAssistantChanged();
                }
            };
            getContentResolver().registerContentObserver(
                    Uri.parse("content://settings/secure"), true, watcher);
            handler.post(poll);
        }
        return START_NOT_STICKY;
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean done;
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            onAssistantChanged();
            if (!done) handler.postDelayed(this, 500);
        }
    };

    private void onAssistantChanged() {
        if (done) return;
        String in = AssistantGuard.interactor(this);
        if (in == null || in.isEmpty()) {
            sawOff = true;
        } else if (sawOff && AssistantGuard.INTERACTOR.equals(in)) {
            done = true;
            AssistantHint.accept(this);
            AssistantHint.justFixed = true;
            History.add(this, reconnect ? "Circle to Search: ассистент переподключён"
                    : "Google выбран ассистентом");
            Toast.makeText(this, "Готово, Circle to Search снова работает", Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        stopSelf(); // the 3 minutes a short service may run are up
    }

    @Override
    public void onDestroy() {
        done = true;
        handler.removeCallbacks(poll);
        if (watcher != null) getContentResolver().unregisterContentObserver(watcher);
        watcher = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

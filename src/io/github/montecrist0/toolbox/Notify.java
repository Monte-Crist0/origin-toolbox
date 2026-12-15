package io.github.montecrist0.toolbox;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

final class Notify {
    private static final String CHANNEL = "events";

    private Notify() {}

    static void show(Context c, int id, String title, String text) {
        post(c, id, builder(c, title, text));
    }

    /** A hint with a button that opens the assistant picker straight away. */
    static void hint(Context c, int id, String title, String text) {
        PendingIntent picker = PendingIntent.getActivity(c, 1,
                new Intent(c, MainActivity.class)
                        .putExtra(MainActivity.EXTRA_OPEN_PICKER, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        post(c, id, builder(c, title, text).addAction(new Notification.Action.Builder(
                null, "Подключить", picker).build()));
    }

    /** A notification with one button that starts the given activity intent. */
    static void action(Context c, int id, String title, String text, String button, Intent target) {
        PendingIntent pi = PendingIntent.getActivity(c, 100 + id, target,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        post(c, id, builder(c, title, text).addAction(
                new Notification.Action.Builder(null, button, pi).build()));
    }

    static void cancel(Context c, int id) {
        c.getSystemService(NotificationManager.class).cancel(id);
    }

    private static Notification.Builder builder(Context c, String title, String text) {
        PendingIntent open = PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(c, CHANNEL)
                .setSmallIcon(Res.drawable(c, "ic_tile"))
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open)
                .setAutoCancel(true);
    }

    private static void post(Context c, int id, Notification.Builder b) {
        if (!Perms.canNotify(c)) return;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, "Что сделал Origin Toolbox", NotificationManager.IMPORTANCE_DEFAULT));
        nm.notify(id, b.build());
    }
}

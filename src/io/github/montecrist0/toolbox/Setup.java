package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

/**
 * The first-run checklist. Each step is one button; the app checks by itself whatever it can
 * read, and remembers the steps it can't check (vivo's own background and autostart switches)
 * once the user says they're done.
 */
final class Setup {
    enum Kind { AUTO, MANUAL }

    static final class Step {
        final String id, title, why, hint, action;
        final Kind kind;
        final boolean optional;

        Step(String id, Kind kind, boolean optional, String title, String why, String hint, String action) {
            this.id = id;
            this.kind = kind;
            this.optional = optional;
            this.title = title;
            this.why = why;
            this.hint = hint;
            this.action = action;
        }
    }

    static final Step[] STEPS = {
        new Step("notify", Kind.AUTO, false, "Уведомления",
                "Чтобы сообщить, если обновление системы собьёт настройки.",
                null, "Разрешить"),
        new Step("google", Kind.AUTO, false, "Приложение Google",
                "Circle to Search работает внутри приложения Google.",
                null, "Открыть Play Маркет"),
        new Step("assistant", Kind.AUTO, false, "Google как ассистент",
                "Без этого Circle to Search не запустится.",
                "Откроется окно выбора ассистента. Выберите Google и нажмите Change (Изменить).",
                "Выбрать Google"),
        new Step("google_bg", Kind.MANUAL, false, "Google без ограничений в фоне",
                "Иначе Circle to Search иногда срабатывает со второго раза. Около минуты.",
                "Откроются настройки приложения Google. Там: Battery usage → Background power "
                        + "control → Allow background power usage.",
                "Открыть"),
        new Step("autostart", Kind.MANUAL, false, "Автозапуск",
                "Чтобы всё работало после перезагрузки. Около минуты.",
                "Откроется список автозапуска. Включите переключатели у Google и у Origin Toolbox.",
                "Открыть"),
        new Step("toolbox_bg", Kind.AUTO, false, "Работа в фоне",
                "Раз в час Toolbox проверяет, не сбило ли обновление настройки. Батарею не тратит.",
                null, "Разрешить"),
        new Step("tile", Kind.AUTO, true, "Плитка в шторке",
                "Самый быстрый запуск Circle to Search.",
                "Если окно не появится: шторка → карандаш → Add → «Circle to Search».",
                "Добавить"),
    };

    private Setup() {}

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("setup", Context.MODE_PRIVATE);
    }

    static boolean googleInstalled(Context c) {
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(AssistantGuard.GOOGLE, 0);
            return ai.enabled;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean isDone(Context c, Step s) {
        switch (s.id) {
            case "notify": return Perms.canNotify(c);
            case "google": return googleInstalled(c);
            case "assistant": return AssistantGuard.INTERACTOR.equals(AssistantGuard.interactor(c));
            case "toolbox_bg": {
                PowerManager pm = c.getSystemService(PowerManager.class);
                return pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName());
            }
            case "tile": return prefs(c).getBoolean("tile_added", false);
            default: return prefs(c).getBoolean("done_" + s.id, false);
        }
    }

    static void markDone(Context c, Step s, boolean done) {
        prefs(c).edit().putBoolean("done_" + s.id, done).apply();
    }

    /** Steps still to do, not counting optional ones. */
    static int remaining(Context c) {
        int n = 0;
        for (Step s : STEPS) if (!s.optional && !isDone(c, s)) n++;
        return n;
    }

    /** Runs a step's button. Returns a message to show if the button can't do it by itself. */
    static String run(Activity a, Step s) {
        switch (s.id) {
            case "notify":
                if (Build.VERSION.SDK_INT >= 33) {
                    // After two refusals Android stops asking; then only app settings help.
                    if (a.shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS")
                            || !prefs(a).getBoolean("asked_notify", false)) {
                        prefs(a).edit().putBoolean("asked_notify", true).apply();
                        a.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
                        return null;
                    }
                }
                open(a, new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName()));
                return null;
            case "google":
                if (!open(a, new Intent(Intent.ACTION_VIEW,
                        Uri.parse("market://details?id=" + AssistantGuard.GOOGLE)))) {
                    open(a, new Intent(Intent.ACTION_VIEW, Uri.parse(
                            "https://play.google.com/store/apps/details?id=" + AssistantGuard.GOOGLE)));
                }
                return null;
            case "assistant":
                AssistantHint.openPicker(a, false);
                return null;
            case "google_bg":
                open(a, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + AssistantGuard.GOOGLE)));
                return null;
            case "autostart":
                if (!open(a, new Intent("com.iqoo.secure.BGSTARTUPMANAGER"))
                        && !open(a, new Intent().setComponent(new ComponentName(
                                "com.vivo.permissionmanager",
                                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")))) {
                    return "Не удалось открыть автозапуск. Найдите «Autostart» в поиске настроек.";
                }
                return null;
            case "toolbox_bg":
                open(a, new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + a.getPackageName())));
                return null;
            case "tile":
                return requestTile(a);
        }
        return null;
    }

    private static String requestTile(Activity a) {
        if (Build.VERSION.SDK_INT < 33) return s_tileHint();
        try {
            StatusBarManager sbm = a.getSystemService(StatusBarManager.class);
            sbm.requestAddTileService(new ComponentName(a, TriggerTile.class), "Circle to Search",
                    Icon.createWithResource(a, Res.drawable(a, "ic_tile")), a.getMainExecutor(),
                    result -> {
                        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                || result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            prefs(a).edit().putBoolean("tile_added", true).apply();
                        }
                        if (a instanceof MainActivity) ((MainActivity) a).refresh();
                    });
            return null;
        } catch (Exception e) {
            return s_tileHint();
        }
    }

    private static String s_tileHint() {
        return "Добавьте вручную: шторка → карандаш → Add → «Circle to Search».";
    }

    static boolean open(Context c, Intent i) {
        try {
            if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}

package io.github.montecrist0.toolbox;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.provider.Settings;

/**
 * Hint mode: what the toolbox does for Circle to Search when it may not write system settings
 * (no WRITE_SECURE_SETTINGS, i.e. installed without adb).
 *
 * Reading the assistant settings needs no permission, but only the system's own picker can
 * rebind the assistant: choosing None and then Google there brings Circle to Search back after a
 * vivo update (checked on OriginOS 17 with the recognizer both replaced by vivo's and deleted).
 * That fix leaves vivo's recognizer in place, so "the recognizer isn't Google" can't mean
 * "broken" here. Instead the hint remembers the state in which things worked and asks the user
 * to reconnect when the system was updated or the assistant settings moved away from it.
 */
final class AssistantHint {
    static final int NOTIFICATION = 1;
    private static final String PREFS = "assist_hint";

    /** Set when the user finished None → Google in the picker opened from the toolbox. */
    static volatile boolean justFixed;
    /** When the picker was last opened, so the toolbox doesn't stop the watch too early. */
    static volatile long pickerOpenedAt;

    private AssistantHint() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** Remembers the current state as working. */
    static synchronized void accept(Context c) {
        prefs(c).edit()
                .putString("rec", nz(AssistantGuard.recognizer(c)))
                .putString("int", nz(AssistantGuard.interactor(c)))
                .putString("fp", Build.FINGERPRINT)
                .putString("notified", "")
                .apply();
        Notify.cancel(c, NOTIFICATION);
    }

    /** @return why the assistant probably needs reconnecting, or null if all looks fine */
    static synchronized String problem(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.contains("fp")) accept(c); // first run: take things as they are
        String rec = nz(AssistantGuard.recognizer(c));
        String in = nz(AssistantGuard.interactor(c));
        if (!AssistantGuard.INTERACTOR.equals(in)) {
            return "Google не выбран ассистентом.";
        }
        if (!Build.FINGERPRINT.equals(p.getString("fp", ""))) {
            return "Телефон обновился, а после обновлений vivo Circle to Search обычно отключается.";
        }
        if (!rec.equals(p.getString("rec", "")) || !in.equals(p.getString("int", ""))) {
            return "Система поменяла настройки ассистента.";
        }
        return null;
    }

    /** Background check: one notification per new problem, never a repeat. */
    static synchronized void check(Context c, String reason) {
        String why = problem(c);
        if (why == null) return;
        String sig = Build.FINGERPRINT + "|" + nz(AssistantGuard.recognizer(c)) + "|"
                + nz(AssistantGuard.interactor(c));
        if (sig.equals(prefs(c).getString("notified", ""))) return;
        prefs(c).edit().putString("notified", sig).apply();
        Notify.hint(c, NOTIFICATION, "Circle to Search отключился",
                "После обновления нужно переподключить. Это 10 секунд.");
        History.add(c, reason + ": " + why + " Отправлено напоминание.");
    }

    /**
     * Opens the system's assistant picker. {@link PickerWatch} notices when the user ends up on
     * Google (after None, when reconnecting), so the toolbox can say "done" by itself.
     */
    static void openPicker(Context c, boolean reconnect) {
        justFixed = false;
        pickerOpenedAt = android.os.SystemClock.elapsedRealtime();
        try {
            PickerWatch.start(c, reconnect);
        } catch (Exception e) {
            History.add(c, "не удалось запустить слежение за выбором: " + e);
        }
        // A task of its own: Back still returns to the toolbox, but a picker left open never
        // ends up in the toolbox's task (where the app icon would reopen it), and old picker
        // screens never pile up.
        int flags = Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK;
        for (String action : new String[]{Settings.ACTION_VOICE_INPUT_SETTINGS,
                Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS}) {
            try {
                c.startActivity(new Intent(action).addFlags(flags));
                return;
            } catch (Exception ignored) {
            }
        }
        PickerWatch.stop(c);
    }

    /** Test hook: behave as if the system had just been updated. */
    static synchronized void simulateUpdate(Context c) {
        problem(c); // makes sure a baseline exists
        prefs(c).edit().putString("fp", "simulated-old-build").putString("notified", "").apply();
    }
}

package io.github.montecrist0.toolbox;

import android.content.ContentResolver;
import android.content.Context;
import android.provider.Settings;

/**
 * Keeps Google as the voice assistant so MiCTS / Circle to Search works.
 *
 * vivo OTAs replace secure/voice_recognition_service with vivo's own recognizer; on the next
 * boot Android drops the Google assistant ("No active implementation"). Fix: point the
 * recognizer back at Google and flip voice_interaction_service off and on, which makes the
 * system rebind the assistant. No role changes are needed.
 */
final class AssistantGuard {
    static final String GOOGLE = "com.google.android.googlequicksearchbox";
    static final String RECOGNIZER =
            GOOGLE + "/com.google.android.voicesearch.serviceapi.GoogleRecognitionService";
    static final String INTERACTOR =
            GOOGLE + "/com.google.android.voiceinteraction.GsaVoiceInteractionService";

    static final String K_RECOGNIZER = "voice_recognition_service";
    static final String K_INTERACTOR = "voice_interaction_service";

    private AssistantGuard() {}

    static String recognizer(Context c) {
        return Settings.Secure.getString(c.getContentResolver(), K_RECOGNIZER);
    }

    static String interactor(Context c) {
        return Settings.Secure.getString(c.getContentResolver(), K_INTERACTOR);
    }

    static boolean needsFix(Context c) {
        return !RECOGNIZER.equals(recognizer(c)) || !INTERACTOR.equals(interactor(c));
    }

    /**
     * @param force rebind the assistant even if the settings already look right
     * @return what was done, or null if nothing was needed
     */
    static synchronized String run(Context c, String reason, boolean force) {
        if (!Perms.canWriteSettings(c)) {
            return History.add(c, reason + ": нет разрешения на системные настройки");
        }
        if (!force && !needsFix(c)) return null;

        String oldRec = recognizer(c);
        ContentResolver r = c.getContentResolver();
        try {
            Settings.Secure.putString(r, K_RECOGNIZER, RECOGNIZER);
            Settings.Secure.putString(r, K_INTERACTOR, "");
            Thread.sleep(1500);
            Settings.Secure.putString(r, K_INTERACTOR, INTERACTOR);
        } catch (Exception e) {
            return History.add(c, reason + ": ошибка " + e);
        }
        if (RECOGNIZER.equals(oldRec)) {
            return History.add(c, reason + ": Circle to Search: ассистент перезапущен");
        }
        Notify.show(c, 1, "Circle to Search снова работает",
                "Система переключила распознавание речи на " + pkg(oldRec) + ". Google возвращён.");
        return History.add(c, reason + ": Circle to Search: распознавание было "
                + pkg(oldRec) + " → вернул Google");
    }

    /** Keys this guard owns; the update watch leaves them alone. */
    static boolean owns(String key) {
        return key.equals("secure/" + K_RECOGNIZER) || key.equals("secure/" + K_INTERACTOR);
    }

    private static String pkg(String component) {
        if (component == null || component.isEmpty()) return "пустым";
        int slash = component.indexOf('/');
        return slash > 0 ? component.substring(0, slash) : component;
    }
}

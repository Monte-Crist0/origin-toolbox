package io.github.montecrist0.toolbox;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.view.autofill.AutofillManager;

/**
 * Keeps Google Password Manager as the preferred passkey service.
 *
 * Out of the box OriginOS CN makes vivo's own manager ("Password safe", com.vivo.cipherchain)
 * the only credential provider. Bank apps then find no passkey and fall back to their own selfie
 * check, because vivo's face unlock is too weak for Android to offer to apps. With Google as the
 * preferred service the bank asks for a passkey and confirms it with the fingerprint.
 *
 * Only vivo's manager or an empty value counts as broken: if the user picks another service
 * themselves (Bitwarden, say), the guard leaves that choice alone.
 */
final class PasskeyGuard {
    static final int NOTIFICATION = 3;

    static final String GMS = "com.google.android.gms";
    static final String GOOGLE = GMS
            + "/com.google.android.gms.auth.api.credentials.credman.service.PasswordAndPasskeyService";
    static final String GOOGLE_AUTOFILL = GMS + "/com.google.android.gms.autofill.service.AutofillService";
    static final String VIVO_PKG = "com.vivo.cipherchain";
    static final String VIVO_PROVIDER =
            VIVO_PKG + "/com.vivo.cipherchain.credentialmanager.CipherchainCredentialProviderService";

    static final String K_LIST = "credential_service";
    static final String K_PRIMARY = "credential_service_primary";
    static final String K_AUTOFILL = "autofill_service";

    private static final String PREFS = "passkey_guard";

    private PasskeyGuard() {}

    /**
     * The preferred service as far as an app can tell. credential_service_primary and
     * credential_service are @hide: since Android 12 normal apps can't read them at all (getString
     * throws, a table query leaves them out). Picking the preferred service in Settings also sets
     * the autofill service to the same provider, and that one has a public API, so it stands in.
     *
     * @return the autofill service, "" when none, null when it can't be read
     */
    static String primary(Context c) {
        try {
            AutofillManager am = c.getSystemService(AutofillManager.class);
            if (am == null) return null;
            ComponentName cn = am.getAutofillServiceComponentName();
            return cn == null ? "" : cn.flattenToString();
        } catch (Exception e) {
            return null;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** Google Play services with its passkey service is on the phone. */
    static boolean googleAvailable(Context c) {
        try {
            c.getPackageManager().getServiceInfo(ComponentName.unflattenFromString(GOOGLE), 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** @return what is wrong in plain words, or null when Google is preferred (or can't be) */
    static String problem(Context c) {
        if (!googleAvailable(c)) return null;
        String p = primary(c);
        // Can't read it: never "repair" blindly, that would rewrite it every hour.
        if (p == null || p.startsWith(GMS + "/")) return null;
        // Anything but vivo's manager (another app, or autofill turned off) is the user's choice.
        if (!p.startsWith(VIVO_PKG + "/")) return null;
        return "Основным сервисом для пасскеев стал менеджер паролей vivo.";
    }

    /**
     * Background check: repairs with the permission, otherwise reminds once per new state.
     * @return what was done, or null if nothing was needed
     */
    static synchronized String check(Context c, String reason) {
        String why = problem(c);
        if (why == null) {
            prefs(c).edit().putString("notified", "").apply();
            Notify.cancel(c, NOTIFICATION);
            return null;
        }
        if (Perms.canWriteSettings(c)) return fix(c, reason);

        String sig = Build.FINGERPRINT + "|" + nz(primary(c));
        if (sig.equals(prefs(c).getString("notified", ""))) return null;
        prefs(c).edit().putString("notified", sig).apply();
        Notify.action(c, NOTIFICATION, "Банк снова попросит лицо вместо отпечатка",
                why + " Открой настройки и выбери Google основным сервисом.",
                "Открыть настройки", settingsIntent());
        return History.add(c, reason + ": пасскеи: " + why + " Отправил подсказку.");
    }

    /** Makes Google the preferred service; vivo's manager stays on as an extra one. */
    static synchronized String fix(Context c, String reason) {
        if (!Perms.canWriteSettings(c)) {
            return History.add(c, reason + ": пасскеи: нет разрешения на системные настройки");
        }
        if (!googleAvailable(c)) return History.add(c, reason + ": пасскеи: сервисы Google не найдены");
        String oldPrimary = primary(c);
        ContentResolver r = c.getContentResolver();
        try {
            // The current list can't be read (see primary()), so it is rebuilt: Google first,
            // vivo's manager kept as an extra service, as set up on 2026-12-05.
            Settings.Secure.putString(r, K_LIST, GOOGLE + ":" + VIVO_PROVIDER);
            Settings.Secure.putString(r, K_PRIMARY, GOOGLE);
            // Same as picking Google in Settings: autofill follows the preferred service.
            Settings.Secure.putString(r, K_AUTOFILL, GOOGLE_AUTOFILL);
        } catch (Exception e) {
            return History.add(c, reason + ": пасскеи: ошибка " + e);
        }
        prefs(c).edit().putString("notified", "").apply();
        Notify.show(c, NOTIFICATION, "Пасскеи снова через Google",
                "Система переключила пасскеи на " + pkg(oldPrimary)
                        + ". Вернул Google — банк снова подтвердит отпечатком.");
        return History.add(c, reason + ": пасскеи: основным был " + pkg(oldPrimary) + " → вернул Google");
    }

    /** Settings → Password autofill and passkey. vivo only resolves it with a package: URI. */
    static Intent settingsIntent() {
        return new Intent("android.settings.CREDENTIAL_PROVIDER")
                .setData(Uri.parse("package:" + GMS))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    /** Keys this guard owns; the update watch leaves them alone. */
    static boolean owns(String key) {
        return key.equals("secure/" + K_LIST) || key.equals("secure/" + K_PRIMARY)
                || key.equals("secure/" + K_AUTOFILL);
    }

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String pkg(String component) {
        if (component == null || component.isEmpty()) return "«ничего»";
        if (component.startsWith(VIVO_PKG + "/")) return "менеджер паролей vivo";
        int slash = component.indexOf('/');
        return slash > 0 ? component.substring(0, slash) : component;
    }
}

package io.github.montecrist0.toolbox;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;

/**
 * Double press of the power button → camera, or any app the user picks.
 *
 * OriginOS CN has no working Android "double press → camera": the framework's gesture service
 * only starts when the phone has a camera-gesture sensor, a lift sensor or the emergency gesture
 * (global ROM only), so it never runs here. vivo's own double press does work: with the system
 * switch below on, it opens the NFC card screen by an implicit intent (action only, no package).
 * Toolbox declares the same actions, and once it is picked with "Always" the double press lands
 * in {@link PowerCameraActivity}, which opens the chosen app.
 *
 * vivo's switch is a vivo key in Settings.System that only apps built for Android 5.1 or older
 * (or adb) may write, so Toolbox never writes it: it opens vivo's own "Wallet & payment" page,
 * where the user flips "Double press the Power button to quickly swipe cards" with one tap.
 */
final class PowerCamera {
    /** vivo's switch for "double press power → NFC cards". 1 = on. */
    static final String K_SWITCH = "com_vivo_wallet_nfc_support_double_click";
    /** Sent when only the NFC base app is installed (this phone). */
    static final String ACTION_BASEAPP = "vivo.intent.action.NFC_BASEAPP_SWIPE_ACTIVITY";
    /** Sent instead when vivo Wallet is installed. */
    static final String ACTION_WALLET = "vivo.intent.action.NFC_BUS_SWINGSPLASH";

    static final String CAMERA_PKG = "com.android.camera";
    static final String EXTRA_SETUP = "io.github.montecrist0.toolbox.power_camera_setup";
    /** How Toolbox is named in the system app picker (res/values/strings.xml power_camera). */
    static final String PICKER_LABEL = "Кнопка питания (Origin Toolbox)";

    /** vivo's "Wallet & payment" page (exported), with the double-press switch at the bottom. */
    static final String VIVO_PAY_PKG = "com.vivo.pay";
    static final String VIVO_PAY_PAGE = "com.vivo.pay.activity.ToWalletPayTransActivity";

    enum State { OFF, VIVO_OFF, NOT_CHOSEN, OK }

    static final int NOTIFICATION = 4;

    private PowerCamera() {}

    // ---- the switch -----------------------------------------------------------------------

    static boolean switchOn(Context c) {
        try {
            return Settings.System.getInt(c.getContentResolver(), K_SWITCH, 0) == 1;
        } catch (Exception e) {
            return false;
        }
    }

    /** The user's choice in Toolbox. Migrates a setup made before this choice existed. */
    static boolean enabled(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.contains("enabled")) {
            boolean was = p.getBoolean("guard", switchOn(c) && isDefault(c));
            p.edit().putBoolean("enabled", was).apply();
            return was;
        }
        return p.getBoolean("enabled", false);
    }

    static void setEnabled(Context c, boolean on) {
        prefs(c).edit().putBoolean("enabled", on).putString("notified", "").apply();
        if (!on) Notify.cancel(c, NOTIFICATION);
        History.add(c, on ? "двойное нажатие питания включено" : "двойное нажатие питания выключено");
    }

    static State state(Context c) {
        if (!enabled(c)) return State.OFF;
        if (!switchOn(c)) return State.VIVO_OFF;
        if (!isDefault(c)) return State.NOT_CHOSEN;
        return State.OK;
    }

    /** vivo's page with the double-press switch; vivo Settings if it is missing. */
    static Intent vivoSwitchIntent(Context c) {
        Intent i = new Intent().setClassName(VIVO_PAY_PKG, VIVO_PAY_PAGE);
        if (c.getPackageManager().resolveActivity(i, 0) == null) {
            i = new Intent(Settings.ACTION_SETTINGS);
        }
        return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    // ---- who gets the double press ---------------------------------------------------------

    /** The action vivo sends on this phone. */
    static String action(Context c) {
        return installed(c, "com.vivo.wallet") ? ACTION_WALLET : ACTION_BASEAPP;
    }

    /** True when the double press already goes straight to Toolbox (picked with "Always"). */
    static boolean isDefault(Context c) {
        ResolveInfo ri = c.getPackageManager().resolveActivity(new Intent(action(c)),
                PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null && ri.activityInfo != null
                && c.getPackageName().equals(ri.activityInfo.packageName);
    }

    /** Opens the system app picker, where the user chooses Origin Toolbox and "Always". */
    static Intent pickerIntent(Context c) {
        return new Intent(action(c)).putExtra(EXTRA_SETUP, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    // ---- what it opens ---------------------------------------------------------------------

    /** The app to open: a package, or "" for the camera (also when the chosen app is gone). */
    static String target(Context c) {
        String pkg = prefs(c).getString("target", "");
        if (pkg.isEmpty() || CAMERA_PKG.equals(pkg)) return "";
        return c.getPackageManager().getLaunchIntentForPackage(pkg) == null ? "" : pkg;
    }

    static void setTarget(Context c, String pkg) {
        prefs(c).edit().putString("target", pkg == null ? "" : pkg).apply();
        History.add(c, "двойное нажатие питания теперь открывает: " + targetLabel(c));
    }

    static String targetLabel(Context c) {
        String pkg = target(c);
        if (pkg.isEmpty()) return "Камера";
        try {
            PackageManager pm = c.getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    // ---- background guard ------------------------------------------------------------------

    /**
     * Watches the double press while the user has it on: reminds (once per problem) when vivo's
     * switch went off or the press goes to another app. Both need one tap from the user.
     * @return what was done, or null if nothing was needed
     */
    static synchronized String check(Context c, String reason) {
        State st = state(c);
        if (st == State.OFF || st == State.OK) {
            prefs(c).edit().putString("notified", "").apply();
            Notify.cancel(c, NOTIFICATION);
            return null;
        }
        String sig = st.name();
        if (!notifyOnce(c, sig)) return null;
        Intent open = new Intent(c, MainActivity.class)
                .putExtra(MainActivity.EXTRA_FIX, st == State.VIVO_OFF ? "power_vivo" : "power_pick")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (st == State.VIVO_OFF) {
            Notify.action(c, NOTIFICATION, "Двойное нажатие выключено",
                    "Система отключила его. Нажмите, чтобы вернуть.", "Включить", open);
            return History.add(c, reason + ": двойное нажатие питания выключено в настройках vivo, отправлено напоминание");
        }
        Notify.action(c, NOTIFICATION, "Кнопка питания открывает не то",
                "Нажмите и снова выберите Origin Toolbox.", "Исправить", open);
        return History.add(c, reason + ": двойное нажатие питания ушло к другому приложению, отправлено напоминание");
    }

    /** True the first time a given problem is seen, so each one is reported once. */
    private static boolean notifyOnce(Context c, String sig) {
        if (sig.equals(prefs(c).getString("notified", ""))) return false;
        prefs(c).edit().putString("notified", sig).apply();
        return true;
    }

    /** Keys this module owns; the update watch leaves them alone. */
    static boolean owns(String key) {
        return key.equals("system/" + K_SWITCH);
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("power_camera", Context.MODE_PRIVATE);
    }

    private static boolean installed(Context c, String pkg) {
        try {
            c.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }
}

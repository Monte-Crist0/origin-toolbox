package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.provider.Settings;

/**
 * Ad blocking for the whole phone through Android's Private DNS: ad networks' addresses resolve
 * to nothing, so games and apps stay online but their ads don't load. No VPN, no root.
 * Switching needs WRITE_SECURE_SETTINGS; without it the user is walked to vivo's Private DNS page.
 */
final class AdBlock {
    private AdBlock() {}

    /** AdGuard DNS, default filter: ads and trackers. */
    static final String HOST = "dns.adguard-dns.com";
    private static final String K_MODE = "private_dns_mode", K_SPEC = "private_dns_specifier";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("adblock", Context.MODE_PRIVATE);
    }

    static boolean isOn(Context c) {
        return "hostname".equals(Settings.Global.getString(c.getContentResolver(), K_MODE))
                && HOST.equalsIgnoreCase(Settings.Global.getString(c.getContentResolver(), K_SPEC));
    }

    /** Switched off by Toolbox because the current network didn't work with it. */
    static boolean paused(Context c) {
        return prefs(c).getBoolean("paused", false);
    }

    /** What the user asked for: on, or on but paused on this network. */
    static boolean wanted(Context c) {
        return isOn(c) || paused(c);
    }

    static boolean canSwitch(Context c) {
        return Perms.canWriteSettings(c);
    }

    /** The user's switch: on or off. Off also forgets a pause. */
    static void set(Context c, boolean on) {
        prefs(c).edit().putBoolean("paused", false).apply();
        apply(c, on);
        History.add(c, on ? "блокировка рекламы включена" : "блокировка рекламы выключена");
    }

    /** Turns it on or off; off puts back whatever Private DNS was set before. */
    private static void apply(Context c, boolean on) {
        android.content.ContentResolver r = c.getContentResolver();
        if (on) {
            if (!isOn(c)) {
                prefs(c).edit()
                        .putString("prev_mode", Settings.Global.getString(r, K_MODE))
                        .putString("prev_spec", Settings.Global.getString(r, K_SPEC))
                        .apply();
            }
            Settings.Global.putString(r, K_SPEC, HOST);
            Settings.Global.putString(r, K_MODE, "hostname");
        } else {
            String mode = prefs(c).getString("prev_mode", null);
            String spec = prefs(c).getString("prev_spec", null);
            if (mode == null || ("hostname".equals(mode) && HOST.equalsIgnoreCase(spec))) mode = "opportunistic";
            Settings.Global.putString(r, K_MODE, mode);
            Settings.Global.putString(r, K_SPEC, spec);
        }
    }

    /**
     * Strict Private DNS with an unreachable server means no internet at all, so after switching
     * on this waits for the network to pass Android's check through the new DNS. False if it
     * didn't within the time limit (the caller then switches back).
     */
    static boolean works(Context c, long timeoutMs) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        try {
            return waitValidated(c, cm, timeoutMs);
        } catch (SecurityException e) {
            return true; // can't observe the network: keep the setting rather than undo it blindly
        }
    }

    private static boolean waitValidated(Context c, ConnectivityManager cm, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            Network n = cm.getActiveNetwork();
            if (n == null) return true; // offline anyway: nothing to judge, keep the setting
            LinkProperties lp = cm.getLinkProperties(n);
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (lp != null && lp.isPrivateDnsActive() && HOST.equalsIgnoreCase(lp.getPrivateDnsServerName())
                    && nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return true;
            }
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                return isOn(c);
            }
        }
        return false;
    }

    // ---- networks where the ad-blocking DNS doesn't get through ---------------------------
    //
    // Some Wi-Fi (hotels, cafés, offices) block private DNS or need a login page first; with
    // strict Private DNS such a network has no internet at all. Each time a network comes up,
    // a job checks it a little later; if the network didn't pass Android's check, blocking is
    // paused (or, without the permission, the user is told) and tried again on the next network.

    static final int NOTIFICATION = 10;
    private static final long QUIET_MS = 6 * 3600_000L;

    /** Asks the system to wake Toolbox whenever a network comes up. Safe to call repeatedly. */
    static void watch(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(c, 7,
                new Intent(c, NetReceiver.class),
                android.app.PendingIntent.FLAG_MUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            cm.registerNetworkCallback(new android.net.NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), pi);
        } catch (RuntimeException e) {
            History.add(c, "не удалось следить за сетью: " + e);
        }
    }

    /** Run by a job about 20 s after a network came up. */
    static void checkNetwork(Context c) {
        if (paused(c)) {
            if (!canSwitch(c)) return;
            apply(c, true);
            if (works(c, 20_000)) {
                prefs(c).edit().putBoolean("paused", false).apply();
                Notify.cancel(c, NOTIFICATION);
                History.add(c, "блокировка рекламы снова включена: новая сеть её пропускает");
            } else {
                apply(c, false);
            }
            return;
        }
        if (!isOn(c) || works(c, 10_000)) return;
        boolean quiet = System.currentTimeMillis() - prefs(c).getLong("pause_notified", 0) < QUIET_MS;
        if (canSwitch(c)) {
            apply(c, false);
            prefs(c).edit().putBoolean("paused", true).apply();
            History.add(c, "блокировка рекламы на время выключена: сеть без интернета с ней");
            if (!quiet) {
                Notify.show(c, NOTIFICATION, "Блокировка рекламы на паузе",
                        "Эта сеть не пропускает блокировку, поэтому она на время выключена, "
                                + "чтобы работал интернет. На другой сети включится сама.");
            }
        } else if (!quiet) {
            Notify.action(c, NOTIFICATION, "Нет интернета?",
                    "Похоже, эта сеть не пропускает блокировку рекламы. Если интернет не работает, "
                            + "выберите в «Частном DNS» пункт «Автоматически».",
                    "Открыть", new Intent("com.vivo.settings.PRIVATE_DNS_SETTINGS")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        if (!quiet) prefs(c).edit().putLong("pause_notified", System.currentTimeMillis()).apply();
    }

    /** Without the permission: copy the address and open vivo's Private DNS page. */
    static void openSettings(Activity a) {
        ClipboardManager cm = a.getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText("DNS", HOST));
        for (String action : new String[]{"com.vivo.settings.PRIVATE_DNS_SETTINGS",
                Settings.ACTION_WIRELESS_SETTINGS}) {
            try {
                a.startActivity(new Intent(action));
                return;
            } catch (Exception ignored) {
            }
        }
    }
}

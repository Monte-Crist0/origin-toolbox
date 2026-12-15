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

    static boolean canSwitch(Context c) {
        return Perms.canWriteSettings(c);
    }

    /** Turns it on or off; off puts back whatever Private DNS was set before. */
    static void set(Context c, boolean on) {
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
            History.add(c, "блокировка рекламы включена");
        } else {
            String mode = prefs(c).getString("prev_mode", null);
            String spec = prefs(c).getString("prev_spec", null);
            if (mode == null || ("hostname".equals(mode) && HOST.equalsIgnoreCase(spec))) mode = "opportunistic";
            Settings.Global.putString(r, K_MODE, mode);
            Settings.Global.putString(r, K_SPEC, spec);
            History.add(c, "блокировка рекламы выключена");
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

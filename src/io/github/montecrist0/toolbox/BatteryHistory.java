package io.github.montecrist0.toolbox;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.PowerManager;
import android.os.SystemClock;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.List;

/**
 * The long battery record a discharge forecast can learn from: weeks of samples, each with what
 * the phone was doing since the one before. Written next to BatteryLog's samples (same moments:
 * the 15-minute job, plug and unplug), into a file of its own so the "since last charge" screen
 * keeps its small, fast log.
 *
 * One CSV line per sample, columns in {@link #HEADER}. -1 (or an empty text) means unknown. The
 * file sits in the app's own folder under Android/data, so it can be pulled for analysis; no other
 * app can read it.
 */
final class BatteryHistory {
    private BatteryHistory() {}

    static final String FILE = "battery_history.csv";
    static final String HEADER = "t,up,level,plugged,status,charge_uah,current_now_ua,current_avg_ua,"
            + "temp_dc,voltage_mv,interactive,power_save,screen_on_ms,top_app,top_app_ms,net,signal,"
            + "vivo_estimate";
    private static final long MIN = 60_000L;
    private static final long KEEP_MS = 60 * 86_400_000L;
    private static final long MAX_BYTES = 3L * 1024 * 1024;
    private static final Object LOCK = new Object();

    static File file(Context c) {
        File dir = c.getExternalFilesDir(null);
        return new File(dir != null ? dir : c.getFilesDir(), FILE);
    }

    static void record(Context c, boolean plugged) {
        try {
            synchronized (LOCK) {
                File f = file(c);
                long[] last = last(f); // {t, plugged}
                long now = System.currentTimeMillis();
                // The job and a plug broadcast at once: one line is enough, unless the plug changed.
                if (last != null && now >= last[0] && now - last[0] < 2 * MIN
                        && (last[1] == 1) == plugged) return;
                String line = line(c, plugged, now, last != null && last[0] < now ? last[0] : -1);
                if (line == null) return;
                boolean fresh = !f.exists() || f.length() == 0;
                try (FileWriter w = new FileWriter(f, true)) {
                    if (fresh) w.write(HEADER + "\n");
                    w.write(line + "\n");
                }
                if (f.length() > MAX_BYTES) trim(f, now);
            }
        } catch (Exception ignored) {
            // The record is a nice-to-have: never let it break the battery screen or a job.
        }
    }

    /** One sample; {@code since} is the previous sample's time, or -1 for the first one. */
    private static String line(Context c, boolean plugged, long now, long since) {
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return null;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (level < 0 || scale <= 0) return null;
        BatteryManager bm = c.getSystemService(BatteryManager.class);
        PowerManager pm = c.getSystemService(PowerManager.class);

        StringBuilder b = new StringBuilder();
        b.append(now).append(',').append(SystemClock.elapsedRealtime());
        b.append(',').append(Math.round(level * 100f / scale));
        b.append(',').append(plugged ? 1 : 0);
        b.append(',').append(i.getIntExtra(BatteryManager.EXTRA_STATUS, -1));
        b.append(',').append(prop(bm, BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER));
        b.append(',').append(prop(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_NOW));
        b.append(',').append(prop(bm, BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE));
        b.append(',').append(i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1));
        b.append(',').append(i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1));
        b.append(',').append(pm != null && pm.isInteractive() ? 1 : 0);
        b.append(',').append(pm != null && pm.isPowerSaveMode() ? 1 : 0);

        // What happened since the last sample: screen time and the app used most.
        long screenMs = -1;
        String topApp = "";
        long topMs = -1;
        if (since > 0 && now - since < 6 * 60 * MIN && BatteryLog.hasUsageAccess(c)) {
            try {
                BatteryLog.Seen s = BatteryLog.collect(c, since, now);
                if (s != null) {
                    List<long[]> window = new ArrayList<>();
                    window.add(new long[]{since, now});
                    List<long[]> on = BatteryLog.within(s.screen, window);
                    screenMs = BatteryLog.total(on);
                    List<BatteryLog.App> apps = BatteryLog.apps(c, s.fg, on);
                    if (!apps.isEmpty()) {
                        topApp = apps.get(0).pkg;
                        topMs = apps.get(0).ms;
                    } else {
                        topMs = 0;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        b.append(',').append(screenMs).append(',').append(topApp).append(',').append(topMs);
        b.append(',').append(network(c)).append(',').append(signal(c));
        // vivo puts its own estimate of the time left into the battery broadcast (unit unknown
        // yet: kept raw, to compare against what actually happened).
        Object est = i.getExtras() != null ? i.getExtras().get("estimated_time") : null;
        b.append(',').append(est instanceof Number ? ((Number) est).longValue() : -1);
        return b.toString();
    }

    private static long prop(BatteryManager bm, int id) {
        if (bm == null) return -1;
        long v = bm.getLongProperty(id);
        return v == Long.MIN_VALUE || v == Integer.MIN_VALUE ? -1 : v;
    }

    /** w (Wi-Fi), m (mobile), o (other), n (none). */
    private static String network(Context c) {
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            Network n = cm.getActiveNetwork();
            NetworkCapabilities nc = n != null ? cm.getNetworkCapabilities(n) : null;
            if (nc == null) return "n";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "w";
            if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "m";
            return "o";
        } catch (Exception e) {
            return "";
        }
    }

    /** Mobile signal bars 0-4, -1 unknown: a weak signal costs the modem a lot of power. */
    private static int signal(Context c) {
        try {
            TelephonyManager tm = c.getSystemService(TelephonyManager.class);
            SignalStrength s = tm != null ? tm.getSignalStrength() : null;
            return s != null ? s.getLevel() : -1;
        } catch (Exception e) {
            return -1;
        }
    }

    /** {t, plugged} of the last line, read from the end of the file; null if there is none. */
    private static long[] last(File f) {
        if (!f.exists() || f.length() == 0) return null;
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long len = r.length();
            int n = (int) Math.min(len, 4096);
            byte[] buf = new byte[n];
            r.seek(len - n);
            r.readFully(buf);
            String tail = new String(buf, "UTF-8").trim();
            String line = tail.substring(tail.lastIndexOf('\n') + 1);
            String[] p = line.split(",", -1);
            if (p.length < 4) return null;
            return new long[]{Long.parseLong(p[0]), Long.parseLong(p[3])};
        } catch (Exception e) {
            return null;
        }
    }

    /** Drops lines older than the keep window; the header stays first. */
    private static void trim(File f, long now) throws Exception {
        long from = now - KEEP_MS;
        List<String> keep = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                int comma = line.indexOf(',');
                if (comma <= 0) continue;
                try {
                    if (Long.parseLong(line.substring(0, comma)) >= from) keep.add(line);
                } catch (NumberFormatException ignored) {
                    // the header or a broken line
                }
            }
        }
        // Still too big (a sample every few minutes for weeks): keep the newest part.
        long size = 0;
        int start = keep.size();
        while (start > 0 && size + keep.get(start - 1).length() + 1 < MAX_BYTES * 3 / 4) {
            size += keep.get(--start).length() + 1;
        }
        try (FileWriter w = new FileWriter(f, false)) {
            w.write(HEADER + "\n");
            for (String l : keep.subList(start, keep.size())) w.write(l + "\n");
        }
    }
}

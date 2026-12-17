package io.github.montecrist0.toolbox;

import android.app.AppOpsManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * "С последней зарядки": the battery level over time, recorded by Toolbox itself (Android gives
 * other apps no history). Samples come from a 15-minute job and from plug/unplug broadcasts; one
 * read of the system's sticky battery broadcast, nothing keeps running.
 *
 * Time on the charger never counts as use: only the intervals on battery add up, so using the
 * phone while it charges doesn't spoil the numbers. A short top-up doesn't restart the count; a
 * charge that ends at 80% or more (or adds 40 points) does.
 */
final class BatteryLog {
    private BatteryLog() {}

    private static final String FILE = "battery_log.csv";
    private static final long KEEP_MS = 14 * 86_400_000L;
    private static final long MIN = 60_000L;
    private static final Object LOCK = new Object();

    static final class Sample {
        long t;        // wall clock
        long up;       // elapsedRealtime, to notice reboots between samples
        int level;
        boolean plugged;

        Sample(long t, long up, int level, boolean plugged) {
            this.t = t;
            this.up = up;
            this.level = level;
            this.plugged = plugged;
        }
    }

    // ---- recording ------------------------------------------------------------------------------

    /** The battery right now; {@code plugged} overrides the broadcast, which can lag a plug event. */
    static Sample now(Context c, Boolean plugged) {
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return null;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (level < 0 || scale <= 0) return null;
        boolean p = plugged != null ? plugged : i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        return new Sample(System.currentTimeMillis(), SystemClock.elapsedRealtime(),
                Math.round(level * 100f / scale), p);
    }

    static void record(Context c) {
        record(c, null);
    }

    static void record(Context c, Boolean plugged) {
        Sample s = now(c, plugged);
        if (s == null) return;
        // The long record the forecast learns from; it has its own rule for repeated samples.
        BatteryHistory.record(c, s.plugged);
        synchronized (LOCK) {
            File f = new File(c.getFilesDir(), FILE);
            Sample last = lastOf(f);
            // Same reading a moment ago (the job and a broadcast at once): nothing new.
            if (last != null && last.level == s.level && last.plugged == s.plugged
                    && s.t >= last.t && s.t - last.t < 5 * MIN) return;
            try (FileWriter w = new FileWriter(f, true)) {
                w.write(s.t + "," + s.up + "," + s.level + "," + (s.plugged ? 1 : 0) + "\n");
            } catch (Exception ignored) {
            }
            if (f.length() > 96 * 1024) trim(f);
        }
    }

    private static Sample lastOf(File f) {
        List<Sample> all = read(f);
        return all.isEmpty() ? null : all.get(all.size() - 1);
    }

    private static List<Sample> read(File f) {
        List<Sample> out = new ArrayList<>();
        if (!f.exists()) return out;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split(",");
                if (p.length < 4) continue;
                try {
                    out.add(new Sample(Long.parseLong(p[0]), Long.parseLong(p[1]),
                            Integer.parseInt(p[2]), "1".equals(p[3])));
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        // The clock can be changed by hand; keep the order the samples were taken in.
        return out;
    }

    private static void trim(File f) {
        long from = System.currentTimeMillis() - KEEP_MS;
        List<Sample> all = read(f);
        try (FileWriter w = new FileWriter(f, false)) {
            for (Sample s : all) {
                if (s.t < from) continue;
                w.write(s.t + "," + s.up + "," + s.level + "," + (s.plugged ? 1 : 0) + "\n");
            }
        } catch (Exception ignored) {
        }
    }

    // ---- the period since the last charge -----------------------------------------------------

    static final class App {
        final String pkg;
        final long ms;

        App(String pkg, long ms) {
            this.pkg = pkg;
            this.ms = ms;
        }
    }

    static final class Report {
        /** Start of the count: the unplug after the last real charge, or the first sample. */
        long start;
        /** No real charge recorded yet: counting since Toolbox started recording. */
        boolean sinceFirst;
        int startLevel;
        int level;
        boolean chargingNow;
        List<Sample> samples = new ArrayList<>();
        /** What the chart shows: the count plus the charge before it (its last 3 hours at most). */
        List<Sample> chart = new ArrayList<>();
        long chartStart;
        /** Merged intervals on battery, {from, to}. */
        List<long[]> onBattery = new ArrayList<>();
        long batteryMs;
        int usedPct;
        int topUps;
        int topUpPct;
        /** -1 without usage access. */
        long screenOnMs = -1;
        List<long[]> screenOn;
        List<App> apps;
        /** Android's estimate of the time to a full charge while charging, or -1. */
        long toFullMs = -1;
        /** While charging: when this charge began and the level then. */
        long plugT;
        int plugLevel;
        /** On the charger but done: full, or held below full to protect the battery. */
        boolean chargeDone;
        /** Screen time and apps since midnight, for when there's no run on battery yet; -1 unknown. */
        long todayScreenMs = -1;
        List<App> todayApps;
        /** Screen time on each of the last 7 days, oldest first, today last; null if unknown. */
        long[] dayScreen;
        long[] dayStart;
        /** Per day: % used on battery (-1 when Toolbox has no record of that day), charges, top apps. */
        int[] dayUsed;
        int[] dayCharges;
        List<List<App>> dayApps;

        /** % per hour on battery, or -1 while there is too little to judge. */
        float rate() {
            if (batteryMs < 45 * MIN || usedPct < 3) return -1;
            return usedPct / (batteryMs / 3_600_000f);
        }
    }

    /** Test hook: made-up data in memory, nothing is written. */
    static volatile boolean demo;

    static void reset(Context c) {
        synchronized (LOCK) {
            new File(c.getFilesDir(), FILE).delete();
        }
    }

    /** 14 hours: full charge at the start, a short top-up in the afternoon, on battery now. */
    private static List<Sample> demoSamples() {
        List<Sample> l = new ArrayList<>();
        long now = System.currentTimeMillis(), t0 = now - 15 * 60 * MIN;
        int lv = 72;
        for (int i = 0; i <= 60; i++) { // every 15 minutes
            long t = t0 + i * 15 * MIN;
            boolean plugged = i < 4 || (i >= 34 && i < 37);
            if (plugged) lv = Math.min(100, lv + (i < 4 ? 8 : 5));
            else lv = Math.max(1, lv - (i % 5 == 0 ? 3 : 1));
            l.add(new Sample(t, i, lv, plugged));
        }
        return l;
    }

    static Report report(Context c) {
        List<Sample> all;
        synchronized (LOCK) {
            all = demo ? demoSamples() : read(new File(c.getFilesDir(), FILE));
        }
        Sample live = demo ? null : now(c, null);
        if (live != null && (all.isEmpty() || live.t >= all.get(all.size() - 1).t)) all.add(live);
        if (all.isEmpty()) return null;

        int n = all.size();
        int anchor = 0, plugAt = 0;
        boolean found = false;
        for (int i = 0; i < n; ) {
            if (!all.get(i).plugged) { i++; continue; }
            int from = all.get(i).level, top = from, j = i;
            while (j < n && all.get(j).plugged) top = Math.max(top, all.get(j++).level);
            if (j < n) { // unplugged again at j
                top = Math.max(top, all.get(j).level);
                if (top >= 80 || top - from >= 40) {
                    anchor = j;
                    plugAt = i;
                    found = true;
                }
            }
            i = j;
        }

        Report r = new Report();
        r.sinceFirst = !found;
        Sample first = all.get(anchor), last = all.get(n - 1);
        r.start = first.t;
        r.startLevel = first.level;
        r.level = last.level;
        r.chargingNow = last.plugged;
        r.samples = new ArrayList<>(all.subList(anchor, n));
        int cf = anchor;
        if (found) {
            long from = Math.max(all.get(plugAt).t, first.t - 3 * 60 * MIN);
            cf = plugAt;
            while (cf < anchor && all.get(cf).t < from) cf++;
        }
        r.chart = new ArrayList<>(all.subList(cf, n));
        r.chartStart = all.get(cf).t;

        boolean inTopUp = false;
        // Recording started mid-charge: that charge isn't a top-up, its start wasn't seen.
        boolean unseenStart = first.plugged;
        int topFrom = 0;
        for (int k = anchor; k < n - 1; k++) {
            Sample a = all.get(k), b = all.get(k + 1);
            long dt = b.t - a.t;
            if (dt <= 0) continue;
            // Rebooted in between: the phone may have been off (empty battery) for long.
            if (b.up < a.up) dt = Math.min(dt, 15 * MIN);
            if (!a.plugged) {
                r.batteryMs += dt;
                r.usedPct += Math.max(0, a.level - b.level);
                addMerged(r.onBattery, a.t, a.t + dt);
            } else {
                if (!inTopUp) {
                    inTopUp = true;
                    topFrom = a.level;
                }
                if (!b.plugged) { // a finished top-up; the charge going on now isn't one yet
                    inTopUp = false;
                    int gained = b.level - topFrom;
                    if (!unseenStart && gained > 0) { // a plug for a moment isn't a top-up
                        r.topUps++;
                        r.topUpPct += gained;
                    }
                    unseenStart = false;
                }
            }
        }

        if (r.chargingNow) {
            int k = n - 1;
            while (k > anchor && all.get(k - 1).plugged) k--;
            r.plugT = all.get(k).t;
            r.plugLevel = all.get(k).level;
        }
        if (r.chargingNow && !demo) {
            try {
                Intent bi = c.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                int st = bi != null ? bi.getIntExtra(BatteryManager.EXTRA_STATUS, 0) : 0;
                r.chargeDone = st == BatteryManager.BATTERY_STATUS_FULL || st == BatteryManager.BATTERY_STATUS_NOT_CHARGING;
            } catch (Exception ignored) {
            }
            if (!r.chargeDone) try {
                r.toFullMs = c.getSystemService(BatteryManager.class).computeChargeTimeRemaining();
            } catch (Exception ignored) {
            }
        }
        if (hasUsageAccess(c)) {
            try {
                usage(c, r, last.t);
            } catch (Exception ignored) {
                r.screenOnMs = -1;
            }
            try {
                week(c, r, all, System.currentTimeMillis());
            } catch (Exception ignored) {
                r.dayScreen = null;
            }
            if (r.batteryMs < 5 * MIN) {
                try {
                    today(c, r, System.currentTimeMillis());
                } catch (Exception ignored) {
                    r.todayScreenMs = -1;
                }
            }
        }
        return r;
    }

    private static void addMerged(List<long[]> list, long from, long to) {
        if (!list.isEmpty()) {
            long[] p = list.get(list.size() - 1);
            if (from <= p[1]) {
                p[1] = Math.max(p[1], to);
                return;
            }
        }
        list.add(new long[]{from, to});
    }

    /** Length of [from, to] that falls inside the sorted, separate intervals. */
    private static long overlap(List<long[]> in, long from, long to) {
        long sum = 0;
        for (long[] p : in) {
            if (p[0] >= to) break;
            long a = Math.max(from, p[0]), b = Math.min(to, p[1]);
            if (b > a) sum += b - a;
        }
        return sum;
    }

    static final class Seen {
        final List<long[]> screen = new ArrayList<>();
        final Map<String, List<long[]>> fg = new HashMap<>();
    }

    /** Screen-on and app-on-screen intervals from Android's usage history, or null if unknown. */
    static Seen collect(Context c, long start, long now) {
        UsageStatsManager usm = c.getSystemService(UsageStatsManager.class);
        UsageEvents ev = usm.queryEvents(start, now);
        UsageEvents.Event e = new UsageEvents.Event();
        Seen s = new Seen();
        Map<String, Long> openSince = new HashMap<>();
        long onSince = -1;
        boolean seen = false;
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e);
            int type = e.getEventType();
            long ts = e.getTimeStamp();
            if (type == UsageEvents.Event.SCREEN_INTERACTIVE) {
                if (onSince < 0) onSince = ts;
                seen = true;
            } else if (type == UsageEvents.Event.SCREEN_NON_INTERACTIVE) {
                long from = onSince >= 0 ? onSince : (seen ? -1 : start);
                if (from >= 0 && ts > from) addMerged(s.screen, from, ts);
                onSince = -1;
                seen = true;
            } else if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                if (!openSince.containsKey(e.getPackageName())) openSince.put(e.getPackageName(), ts);
            } else if (type == UsageEvents.Event.ACTIVITY_PAUSED) {
                Long from = openSince.remove(e.getPackageName());
                if (from != null && ts > from) {
                    List<long[]> l = s.fg.get(e.getPackageName());
                    if (l == null) s.fg.put(e.getPackageName(), l = new ArrayList<>());
                    l.add(new long[]{from, ts});
                }
            }
        }
        // The screen is on right now (the person is looking at this).
        if (onSince >= 0) addMerged(s.screen, onSince, now);
        else if (!seen) {
            // No screen events at all: fine for a short stretch, but over hours the phone
            // probably doesn't log them; better say nothing than claim it was on all along.
            if (now - start > 3 * 60 * MIN) return null;
            addMerged(s.screen, start, now);
        }
        for (Map.Entry<String, Long> o : openSince.entrySet()) {
            List<long[]> l = s.fg.get(o.getKey());
            if (l == null) s.fg.put(o.getKey(), l = new ArrayList<>());
            l.add(new long[]{o.getValue(), now});
        }
        return s;
    }

    /** The parts of the screen-on intervals that fall inside the given windows, sorted. */
    static List<long[]> within(List<long[]> screen, List<long[]> windows) {
        List<long[]> out = new ArrayList<>();
        for (long[] s : screen) {
            for (long[] b : windows) {
                long a = Math.max(s[0], b[0]), z = Math.min(s[1], b[1]);
                if (z > a) out.add(new long[]{a, z});
            }
        }
        Collections.sort(out, (x, y) -> Long.compare(x[0], y[0]));
        return out;
    }

    static long total(List<long[]> l) {
        long sum = 0;
        for (long[] p : l) sum += p[1] - p[0];
        return sum;
    }

    /** Apps by time on screen inside the given intervals; launcher, system UI and dialogs left out. */
    static List<App> apps(Context c, Map<String, List<long[]>> fg, List<long[]> on) {
        String self = c.getPackageName(), home = homePackage(c);
        List<App> apps = new ArrayList<>();
        for (Map.Entry<String, List<long[]>> en : fg.entrySet()) {
            String pkg = en.getKey();
            if (pkg.equals(self) || pkg.equals(home) || pkg.equals("com.android.systemui")) continue;
            // System dialogs (installer, permissions) aren't apps people use.
            if (c.getPackageManager().getLaunchIntentForPackage(pkg) == null) continue;
            long ms = 0;
            for (long[] p : en.getValue()) ms += overlap(on, p[0], p[1]);
            if (ms >= MIN) apps.add(new App(pkg, ms));
        }
        Collections.sort(apps, (x, y) -> Long.compare(y.ms, x.ms));
        return apps;
    }

    /** Screen time and apps while on battery since the start of the count. */
    private static void usage(Context c, Report r, long now) {
        Seen s = collect(c, r.start, now);
        if (s == null) return;
        List<long[]> on = within(s.screen, r.onBattery);
        r.screenOnMs = total(on);
        r.screenOn = s.screen;
        r.apps = apps(c, s.fg, on);
    }

    /** Screen time per day for the last 7 days, today included. */
    private static void week(Context c, Report r, List<Sample> all, long now) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        cal.add(java.util.Calendar.DAY_OF_YEAR, -6);
        long[] start = new long[8];
        for (int i = 0; i < 7; i++) {
            start[i] = cal.getTimeInMillis();
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
        }
        start[7] = now;
        Seen s = collect(c, start[0], now);
        if (s == null) return;
        long[] days = new long[7];
        for (int i = 0; i < 7; i++) {
            List<long[]> win = new ArrayList<>();
            win.add(new long[]{start[i], Math.min(start[i + 1], now)});
            days[i] = total(within(s.screen, win));
        }
        r.dayScreen = days;
        r.dayStart = java.util.Arrays.copyOf(start, 7);

        r.dayUsed = new int[7];
        r.dayCharges = new int[7];
        r.dayApps = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            long from = start[i], to = Math.min(start[i + 1], now);
            List<long[]> win = new ArrayList<>();
            win.add(new long[]{from, to});
            r.dayApps.add(apps(c, s.fg, within(s.screen, win)));
            // Battery used that day, from Toolbox's own record; a charge counts once, where it began.
            int used = 0, charges = 0;
            boolean seen = false;
            for (int k = 0; k < all.size() - 1; k++) {
                Sample a = all.get(k), b = all.get(k + 1);
                if (a.t < from || a.t >= to) continue;
                seen = true;
                if (!a.plugged) used += Math.max(0, a.level - b.level);
                else if (k == 0 || !all.get(k - 1).plugged) {
                    int top = a.level;
                    for (int j = k + 1; j < all.size() && all.get(j - 1).plugged; j++) top = Math.max(top, all.get(j).level);
                    if (top > a.level) charges++;
                }
            }
            r.dayUsed[i] = seen ? used : -1;
            r.dayCharges[i] = charges;
        }
    }

    /** Screen time and apps since midnight, charger or not: for the first hours without a run. */
    private static void today(Context c, Report r, long now) {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0);
        cal.set(java.util.Calendar.MINUTE, 0);
        cal.set(java.util.Calendar.SECOND, 0);
        cal.set(java.util.Calendar.MILLISECOND, 0);
        long mid = cal.getTimeInMillis();
        Seen s = collect(c, mid, now);
        if (s == null) return;
        List<long[]> win = new ArrayList<>();
        win.add(new long[]{mid, now});
        List<long[]> on = within(s.screen, win);
        r.todayScreenMs = total(on);
        r.todayApps = apps(c, s.fg, on);
    }

    private static String homePackage(Context c) {
        try {
            ResolveInfo ri = c.getPackageManager().resolveActivity(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY);
            return ri != null && ri.activityInfo != null ? ri.activityInfo.packageName : "";
        } catch (Exception e) {
            return "";
        }
    }

    // ---- usage access -------------------------------------------------------------------------

    @SuppressWarnings("deprecation")
    static boolean hasUsageAccess(Context c) {
        try {
            AppOpsManager ao = c.getSystemService(AppOpsManager.class);
            int mode = Build.VERSION.SDK_INT >= 29
                    ? ao.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName())
                    : ao.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
            if (mode == AppOpsManager.MODE_DEFAULT) {
                return c.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS)
                        == PackageManager.PERMISSION_GRANTED;
            }
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) {
            return false;
        }
    }

    /** Android's usage access page, at Toolbox's own switch where the phone supports it. */
    static boolean openUsageAccess(Context c) {
        Intent i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                .setData(android.net.Uri.fromParts("package", c.getPackageName(), null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(i);
            return true;
        } catch (Exception e) {
            try {
                c.startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return true;
            } catch (Exception e2) {
                return false;
            }
        }
    }

    // ---- words --------------------------------------------------------------------------------

    /** An estimate: "≈ 7 ч 10 мин", rounded to 10 minutes (5 under an hour); more would be fake precision. */
    static String about(long ms) {
        long step = ms < 3_600_000L ? 5 * MIN : 10 * MIN;
        return "≈ " + dur(Math.max(step, Math.round(ms / (double) step) * step));
    }

    /** "5 ч 20 мин", "45 мин", "2 д 3 ч". */
    static String dur(long ms) {
        long m = Math.max(0, ms) / MIN;
        long d = m / 1440, h = (m % 1440) / 60, mm = m % 60;
        if (d > 0) return d + " д " + h + " ч";
        if (h > 0) return mm > 0 ? h + " ч " + mm + " мин" : h + " ч";
        return Math.max(m, 1) + " мин";
    }
}

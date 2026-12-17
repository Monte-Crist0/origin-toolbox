package io.github.montecrist0.toolbox;

import android.app.ActivityManager;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.display.DisplayManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.view.Display;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * "О телефоне": what Android tells any app without special permissions. The battery values come
 * from the system's battery broadcast (the cycle count is there since Android 14).
 */
final class DeviceInfo {
    private DeviceInfo() {}

    static final class Battery {
        int cycles = -1;      // -1: the phone doesn't report it
        int level = -1;
        int health;
        int status;
        float tempC = Float.NaN;
        float volts = Float.NaN;
    }

    static Battery battery(Context c) {
        Battery b = new Battery();
        Intent i = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) return b;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (level >= 0 && scale > 0) b.level = Math.round(level * 100f / scale);
        if (Build.VERSION.SDK_INT >= 34) b.cycles = i.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT, -1);
        b.health = i.getIntExtra(BatteryManager.EXTRA_HEALTH, 0);
        b.status = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        int t = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE);
        if (t != Integer.MIN_VALUE) b.tempC = t / 10f;
        int mv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        if (mv > 0) b.volts = mv > 100 ? mv / 1000f : mv;
        return b;
    }

    static String health(int h) {
        switch (h) {
            case BatteryManager.BATTERY_HEALTH_GOOD: return "Хорошее";
            case BatteryManager.BATTERY_HEALTH_OVERHEAT: return "Перегрев";
            case BatteryManager.BATTERY_HEALTH_DEAD: return "Изношен";
            case BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: return "Перенапряжение";
            case BatteryManager.BATTERY_HEALTH_COLD: return "Переохлаждён";
            default: return "Неизвестно";
        }
    }

    static String status(int s) {
        switch (s) {
            case BatteryManager.BATTERY_STATUS_CHARGING: return "заряжается";
            case BatteryManager.BATTERY_STATUS_FULL: return "заряжен";
            default: return null;
        }
    }

    /** {total, available} bytes of RAM. */
    static long[] ram(Context c) {
        ActivityManager am = c.getSystemService(ActivityManager.class);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        // Not advertisedMem: on vivo it reports 16 GB on a 12 GB phone.
        return new long[]{mi.totalMem, mi.availMem};
    }

    private static final int[] RAM_SIZES = {2, 3, 4, 6, 8, 10, 12, 16, 18, 20, 24, 32, 48, 64};

    /** RAM as on the box: the kernel keeps part of it, so round up to the nearest usual size. */
    static String ramBox(long bytes) {
        double g = bytes / (double) (1L << 30);
        for (int s : RAM_SIZES) if (g <= s + 0.05) return s + " ГБ";
        return Math.round(g) + " ГБ";
    }

    static String ramFree(long bytes) {
        String s = String.format(Locale.forLanguageTag("ru"), "%.1f", bytes / (double) (1L << 30));
        if (s.endsWith(",0")) s = s.substring(0, s.length() - 2);
        return s + " ГБ";
    }

    /** {total, free} bytes of the internal storage; total is the size on the box. */
    static long[] storage(Context c) {
        try {
            StorageStatsManager s = c.getSystemService(StorageStatsManager.class);
            return new long[]{s.getTotalBytes(StorageManager.UUID_DEFAULT),
                    s.getFreeBytes(StorageManager.UUID_DEFAULT)};
        } catch (Exception e) {
            StatFs f = new StatFs(Environment.getDataDirectory().getPath());
            return new long[]{f.getTotalBytes(), f.getAvailableBytes()};
        }
    }

    /** {width, height, max Hz, current Hz} of the built-in screen. */
    static float[] display(Context c) {
        Display d = c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        float max = d.getRefreshRate();
        int w = 0, h = 0;
        for (Display.Mode m : d.getSupportedModes()) {
            max = Math.max(max, m.getRefreshRate());
            if (m.getPhysicalWidth() * m.getPhysicalHeight() > w * h) {
                w = m.getPhysicalWidth();
                h = m.getPhysicalHeight();
            }
        }
        return new float[]{Math.min(w, h), Math.max(w, h), max, d.getRefreshRate()};
    }

    /** "12 ГБ"; decimal gigabytes, as on the box. */
    static String gb(long bytes) {
        double g = bytes / 1e9;
        if (g >= 100) return Math.round(g) + " ГБ";
        String s = String.format(Locale.forLanguageTag("ru"), "%.1f", g);
        if (s.endsWith(",0")) s = s.substring(0, s.length() - 2);
        return s + " ГБ";
    }

    static String hz(float f) {
        return Math.round(f) + " Гц";
    }

    static String one(float f) {
        return String.format(Locale.forLanguageTag("ru"), "%.1f", f);
    }

    // ---- battery capacity and wear ------------------------------------------------------------

    /** Design capacity in mAh from Android's power profile (what the phone maker put there), or 0. */
    static int designMah(Context c) {
        try {
            Class<?> k = Class.forName("com.android.internal.os.PowerProfile");
            Object pp = k.getConstructor(Context.class).newInstance(c);
            double v = (double) k.getMethod("getBatteryCapacity").invoke(pp);
            return v > 500 ? (int) Math.round(v) : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Today's full capacity in mAh, estimated from the charge counter and the level, or 0. One
     * reading jitters by a few percent, so the last readings are kept and their median is used.
     */
    static int fullMah(Context c, Battery b) {
        SharedPreferences p = c.getSharedPreferences("battery", Context.MODE_PRIVATE);
        try {
            BatteryManager bm = c.getSystemService(BatteryManager.class);
            int uah = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            if (uah > 0 && b.level >= 50) { // below half the integer level makes it jump
                int est = Math.round(uah / 1000f / (b.level / 100f));
                String old = p.getString("full", "");
                String last = p.getString("last", "");
                String key = b.level + ":" + uah;
                if (!key.equals(last) && est > 500) {
                    String all = (old.isEmpty() ? "" : old + ",") + est;
                    String[] parts = all.split(",");
                    if (parts.length > 15) all = all.substring(all.indexOf(',') + 1);
                    p.edit().putString("full", all).putString("last", key).apply();
                }
            }
        } catch (Exception ignored) {
        }
        List<Integer> v = new ArrayList<>();
        for (String s : p.getString("full", "").split(",")) {
            try { v.add(Integer.parseInt(s.trim())); } catch (Exception ignored) {}
        }
        if (v.isEmpty()) return 0;
        Collections.sort(v);
        return v.get(v.size() / 2);
    }

    /**
     * Health from the estimate at or above this is shown without a number: the estimate is
     * off by a few percent, so 98 % would claim wear the battery may not have.
     */
    static final int WEAR_VISIBLE_PCT = 95;

    /** A grade: the word and the colour band (0 green, 1 neutral, 2 amber, 3 red). */
    static final class Grade {
        final String word;
        final int band;

        Grade(String word, int band) {
            this.word = word;
            this.band = band;
        }
    }

    /**
     * By state of health, the percentage shown on screen (already capped at 100). Red starts below
     * 80%, the replacement point Apple, Google, OPPO/OnePlus and the EU all use.
     */
    static Grade gradeByHealth(int pct) {
        if (pct >= 100) return new Grade("Как новое", 0);
        if (pct >= 95) return new Grade("Отличное", 0);
        if (pct >= 90) return new Grade("Хорошее", 0);
        if (pct >= 85) return new Grade("Среднее", 1);
        if (pct >= 80) return new Grade("Слабое", 2);
        if (pct >= 75) return new Grade("Плохое", 3);
        return new Grade("Пора менять", 3);
    }

    /**
     * When the capacity can't be estimated: by cycles, for a cell rated 80% at 1000 cycles (Apple,
     * Pixel, current silicon-carbon cells; the X300 Ultra is certified for 1200). No red before
     * the rated point: cycles alone don't prove wear.
     */
    static Grade gradeByCycles(int cycles) {
        if (cycles < 250) return new Grade("Отличное", 0);
        if (cycles < 500) return new Grade("Хорошее", 0);
        if (cycles < 750) return new Grade("Среднее", 1);
        if (cycles < 1000) return new Grade("Слабое", 2);
        if (cycles < 1250) return new Grade("Плохое", 2);
        return new Grade("Пора менять", 3);
    }

    // ---- device ---------------------------------------------------------------------------------

    /** A system property; empty when the app may not read it. */
    static String prop(String name) {
        try {
            Class<?> k = Class.forName("android.os.SystemProperties");
            String v = (String) k.getMethod("get", String.class).invoke(null, name);
            if (v != null && !v.isEmpty()) return v.trim();
        } catch (Throwable ignored) {
        }
        try {
            Process pr = new ProcessBuilder("getprop", name).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream()))) {
                String v = r.readLine();
                return v == null ? "" : v.trim();
            }
        } catch (Exception e) {
            return "";
        }
    }

    /** "vivo X300 Ultra"; falls back to the maker and the model code. */
    static String model() {
        for (String k : new String[]{"ro.vivo.market.name", "ro.product.marketname",
                "ro.vendor.oplus.market.name", "ro.oppo.market.name", "ro.product.vendor.marketname"}) {
            String v = prop(k);
            if (!v.isEmpty()) return v;
        }
        String m = Build.MODEL, b = Build.MANUFACTURER;
        return m.toLowerCase(Locale.ROOT).startsWith(b.toLowerCase(Locale.ROOT)) ? m : b + " " + m;
    }

    /** "OriginOS 7", "ColorOS 16" and so on, or null. */
    static String osName() {
        for (String k : new String[]{"ro.vivo.os.build.display.id", "ro.build.version.oplusrom.display",
                "ro.build.version.opporom"}) {
            String v = prop(k);
            if (!v.isEmpty()) return v;
        }
        return null;
    }

    static String patch() {
        String s = Build.VERSION.SECURITY_PATCH;
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).parse(s);
            return new SimpleDateFormat("d MMMM yyyy", Locale.forLanguageTag("ru")).format(d);
        } catch (Exception e) {
            return s;
        }
    }

    /** "1 д 20 ч" since the last reboot. */
    static String uptime() {
        long m = SystemClock.elapsedRealtime() / 60_000;
        long d = m / 1440, h = (m % 1440) / 60;
        if (d > 0) return d + " д " + h + " ч";
        if (h > 0) return h + " ч " + (m % 60) + " мин";
        return (m % 60) + " мин";
    }

    // ---- processor ------------------------------------------------------------------------------

    private static final String[][] CHIPS = {
            {"SM8850", "Snapdragon 8 Elite Gen 5"}, {"SM8750", "Snapdragon 8 Elite"},
            {"SM8735", "Snapdragon 8s Gen 4"}, {"SM8650", "Snapdragon 8 Gen 3"},
            {"SM8635", "Snapdragon 8s Gen 3"}, {"SM8550", "Snapdragon 8 Gen 2"},
            {"SM8475", "Snapdragon 8+ Gen 1"}, {"SM8450", "Snapdragon 8 Gen 1"},
            {"MT6993", "Dimensity 9500"}, {"MT6991", "Dimensity 9400"},
            {"MT6989", "Dimensity 9300"}, {"MT6985", "Dimensity 9200"},
    };

    /** The chip's market name, or the maker and the code. */
    static String chip() {
        if (Build.VERSION.SDK_INT < 31) return null;
        String m = Build.SOC_MODEL;
        if (m == null || m.isEmpty() || Build.UNKNOWN.equals(m)) return null;
        for (String[] c : CHIPS) if (m.toUpperCase(Locale.ROOT).startsWith(c[0])) return c[1];
        String v = Build.SOC_MANUFACTURER;
        if ("QTI".equals(v)) v = "Qualcomm";
        return (v == null || v.isEmpty() || Build.UNKNOWN.equals(v)) ? m : v + " " + m;
    }

    /** "8 ядер, до 4,6 ГГц". */
    static String cores() {
        int n = Runtime.getRuntime().availableProcessors();
        long max = 0;
        for (int i = 0; i < 16; i++) {
            File f = new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (!f.exists()) continue;
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                max = Math.max(max, Long.parseLong(r.readLine().trim()));
            } catch (Exception ignored) {
            }
        }
        // Shown in the row "Ядра": "8 · до 4,6 ГГц".
        String s = String.valueOf(n);
        if (max > 0) s += " · до " + String.format(Locale.forLanguageTag("ru"), "%.1f", max / 1e6) + "\u00A0ГГц";
        return s;
    }

    static String plural(long n, String one, String few, String many) {
        long a = n % 100, b = n % 10;
        if (a >= 11 && a <= 14) return many;
        if (b == 1) return one;
        if (b >= 2 && b <= 4) return few;
        return many;
    }
}

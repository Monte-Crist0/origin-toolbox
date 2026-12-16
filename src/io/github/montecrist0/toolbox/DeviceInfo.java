package io.github.montecrist0.toolbox;

import android.app.ActivityManager;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.view.Display;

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
}

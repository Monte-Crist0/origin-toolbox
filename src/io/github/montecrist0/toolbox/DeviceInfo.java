package io.github.montecrist0.toolbox;

import android.app.ActivityManager;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.hardware.display.DisplayManager;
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
import java.util.Set;

/** "О телефоне": what Android tells any app without special permissions. */
final class DeviceInfo {
    private DeviceInfo() {}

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

    /** "6 × 3,6 ГГц + 2 × 4,6 ГГц": the cores grouped by top speed, slowest first; null if unknown. */
    static String clusters() {
        java.util.TreeMap<Long, Integer> by = new java.util.TreeMap<>();
        for (int i = 0; i < 32; i++) {
            File f = new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (!f.exists()) continue;
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                long k = Long.parseLong(r.readLine().trim());
                Integer n = by.get(k);
                by.put(k, n == null ? 1 : n + 1);
            } catch (Exception ignored) {
            }
        }
        if (by.size() < 2) return null; // one kind of core: "до N ГГц" already says it
        StringBuilder b = new StringBuilder();
        for (java.util.Map.Entry<Long, Integer> e : by.entrySet()) {
            if (b.length() > 0) b.append(" + ");
            b.append(e.getValue()).append(" × ")
                    .append(String.format(Locale.forLanguageTag("ru"), "%.1f", e.getKey() / 1e6)).append("\u00A0ГГц");
        }
        return b.toString();
    }

    /** The graphics chip, as the driver names it ("Adreno (TM) 840" becomes "Adreno 840"). */
    private static String gpu;

    static String gpu() {
        if (gpu != null) return gpu.isEmpty() ? null : gpu;
        String name = "";
        android.opengl.EGLDisplay d = android.opengl.EGL14.EGL_NO_DISPLAY;
        android.opengl.EGLContext ctx = android.opengl.EGL14.EGL_NO_CONTEXT;
        android.opengl.EGLSurface surf = android.opengl.EGL14.EGL_NO_SURFACE;
        try {
            d = android.opengl.EGL14.eglGetDisplay(android.opengl.EGL14.EGL_DEFAULT_DISPLAY);
            int[] v = new int[2];
            if (android.opengl.EGL14.eglInitialize(d, v, 0, v, 1)) {
                int[] attrs = {android.opengl.EGL14.EGL_RENDERABLE_TYPE, android.opengl.EGL14.EGL_OPENGL_ES2_BIT,
                        android.opengl.EGL14.EGL_SURFACE_TYPE, android.opengl.EGL14.EGL_PBUFFER_BIT,
                        android.opengl.EGL14.EGL_NONE};
                android.opengl.EGLConfig[] cfg = new android.opengl.EGLConfig[1];
                int[] num = new int[1];
                if (android.opengl.EGL14.eglChooseConfig(d, attrs, 0, cfg, 0, 1, num, 0) && num[0] > 0) {
                    ctx = android.opengl.EGL14.eglCreateContext(d, cfg[0], android.opengl.EGL14.EGL_NO_CONTEXT,
                            new int[]{android.opengl.EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, android.opengl.EGL14.EGL_NONE}, 0);
                    surf = android.opengl.EGL14.eglCreatePbufferSurface(d, cfg[0],
                            new int[]{android.opengl.EGL14.EGL_WIDTH, 1, android.opengl.EGL14.EGL_HEIGHT, 1,
                                    android.opengl.EGL14.EGL_NONE}, 0);
                    if (android.opengl.EGL14.eglMakeCurrent(d, surf, surf, ctx)) {
                        String r = android.opengl.GLES20.glGetString(android.opengl.GLES20.GL_RENDERER);
                        if (r != null) name = r.replace("(TM)", "").replace("(tm)", "").replaceAll("\\s+", " ").trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                if (d != android.opengl.EGL14.EGL_NO_DISPLAY) {
                    android.opengl.EGL14.eglMakeCurrent(d, android.opengl.EGL14.EGL_NO_SURFACE,
                            android.opengl.EGL14.EGL_NO_SURFACE, android.opengl.EGL14.EGL_NO_CONTEXT);
                    if (surf != android.opengl.EGL14.EGL_NO_SURFACE) android.opengl.EGL14.eglDestroySurface(d, surf);
                    if (ctx != android.opengl.EGL14.EGL_NO_CONTEXT) android.opengl.EGL14.eglDestroyContext(d, ctx);
                    android.opengl.EGL14.eglTerminate(d);
                }
            } catch (Throwable ignored) {
            }
        }
        gpu = name;
        return name.isEmpty() ? null : name;
    }

    /** "17.1.15.4": the firmware version from the build name, or the build name itself. */
    static String firmware() {
        String v = prop("ro.vivo.product.version");
        if (v.isEmpty()) v = Build.DISPLAY;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+(\\.\\d+){2,}").matcher(v);
        return m.find() ? m.group() : v;
    }

    /** "6.12.81": the Linux kernel, without the build tail. */
    static String kernel() {
        String k = System.getProperty("os.version", "");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^\\d+\\.\\d+(\\.\\d+)?").matcher(k);
        return m.find() ? m.group() : (k.isEmpty() ? null : k);
    }

    /** {diagonal in inches, pixels per inch} of the built-in screen, or null. */
    static float[] screenSize(Context c) {
        try {
            android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
            Display d = c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            d.getRealMetrics(dm);
            if (dm.xdpi < 50 || dm.ydpi < 50) return null;
            double w = dm.widthPixels / dm.xdpi, h = dm.heightPixels / dm.ydpi;
            double diag = Math.sqrt(w * w + h * h);
            float[] full = display(c);
            double px = Math.sqrt((double) full[0] * full[0] + (double) full[1] * full[1]);
            if (diag < 3 || diag > 20) return null;
            return new float[]{(float) diag, (float) (px / diag)};
        } catch (Exception e) {
            return null;
        }
    }

    /** {headline format, the others or null}: {"Dolby Vision", "HDR10, HDR10+, HLG"}; null without HDR. */
    @SuppressWarnings("deprecation")
    static String[] hdr(Context c) {
        try {
            Display d = c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            Display.HdrCapabilities hc = d.getHdrCapabilities();
            if (hc == null) return null;
            Set<Integer> t = new java.util.HashSet<>();
            for (int x : hc.getSupportedHdrTypes()) t.add(x);
            List<String> out = new ArrayList<>();
            // The best one first: it goes on the right, the rest underneath.
            if (t.contains(Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION)) out.add("Dolby Vision");
            if (t.contains(Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS)) out.add("HDR10+");
            if (t.contains(Display.HdrCapabilities.HDR_TYPE_HDR10)) out.add("HDR10");
            if (t.contains(Display.HdrCapabilities.HDR_TYPE_HLG)) out.add("HLG");
            if (out.isEmpty()) return null;
            return new String[]{out.get(0), out.size() > 1
                    ? android.text.TextUtils.join(", ", out.subList(1, out.size())) : null};
        } catch (Exception e) {
            return null;
        }
    }

    /** "Wi‑Fi 7" and so on, from what the Wi‑Fi chip supports; null if unknown. */
    static String wifi(Context c) {
        if (Build.VERSION.SDK_INT < 30) return null;
        try {
            android.net.wifi.WifiManager w = c.getApplicationContext().getSystemService(android.net.wifi.WifiManager.class);
            if (w == null) return null;
            if (w.isWifiStandardSupported(android.net.wifi.ScanResult.WIFI_STANDARD_11BE)) return "Wi\u2011Fi 7";
            if (w.isWifiStandardSupported(android.net.wifi.ScanResult.WIFI_STANDARD_11AX))
                return w.is6GHzBandSupported() ? "Wi\u2011Fi 6E" : "Wi\u2011Fi 6";
            if (w.isWifiStandardSupported(android.net.wifi.ScanResult.WIFI_STANDARD_11AC)) return "Wi\u2011Fi 5";
            return "Wi\u2011Fi 4";
        } catch (Throwable t) {
            return null;
        }
    }

    /** "2", "2 + eSIM": the SIM slots the phone has; null if unknown. */
    static String sims(Context c) {
        try {
            android.telephony.TelephonyManager tm = c.getSystemService(android.telephony.TelephonyManager.class);
            if (tm == null) return null;
            int n = Build.VERSION.SDK_INT >= 30 ? tm.getSupportedModemCount() : tm.getPhoneCount();
            if (n <= 0) return null;
            boolean esim = false;
            try {
                android.telephony.euicc.EuiccManager em = c.getSystemService(android.telephony.euicc.EuiccManager.class);
                esim = em != null && em.isEnabled();
            } catch (Throwable ignored) {
            }
            return n + (esim ? " + eSIM" : "");
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean has(Context c, String feature) {
        return c.getPackageManager().hasSystemFeature(feature);
    }

    /** One camera as the box would list it. */
    static final class Cam {
        boolean front;
        int mp;
        float f;      // aperture, 0 unknown
        int mm;       // 35 mm equivalent focal length, 0 unknown
    }

    /** The cameras an app can see, the parts of a multi-camera listed one by one, widest first. */
    static List<Cam> cameras(Context c) {
        List<Cam> out = new ArrayList<>();
        try {
            android.hardware.camera2.CameraManager cm = c.getSystemService(android.hardware.camera2.CameraManager.class);
            Set<String> seen = new java.util.HashSet<>();
            List<String> ids = new ArrayList<>();
            mainMm = 0;
            for (String id : cm.getCameraIdList()) {
                // The first back camera is the one apps open by default: the main one (a
                // multi-camera reports its main part's focal length).
                if (mainMm == 0) {
                    android.hardware.camera2.CameraCharacteristics ch = cm.getCameraCharacteristics(id);
                    Integer fc = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                    if (fc != null && fc == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK) {
                        mainMm = equivMm(ch);
                    }
                }
                ids.add(id);
                if (Build.VERSION.SDK_INT >= 28) {
                    ids.addAll(cm.getCameraCharacteristics(id).getPhysicalCameraIds());
                }
            }
            for (String id : ids) {
                android.hardware.camera2.CameraCharacteristics ch;
                try {
                    ch = cm.getCameraCharacteristics(id);
                } catch (Exception e) {
                    continue;
                }
                // A logical camera made of others: its parts are listed instead.
                if (Build.VERSION.SDK_INT >= 28 && !ch.getPhysicalCameraIds().isEmpty()) continue;
                Integer facing = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING);
                if (facing == null || facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_EXTERNAL) continue;
                android.util.Size px = null;
                if (Build.VERSION.SDK_INT >= 31) {
                    px = ch.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION);
                }
                if (px == null) px = ch.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE);
                if (px == null) continue;
                Cam cam = new Cam();
                cam.front = facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT;
                cam.mp = boxMp(px.getWidth() * (double) px.getHeight() / 1e6);
                float[] ap = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES);
                if (ap != null && ap.length > 0) cam.f = ap[0];
                cam.mm = equivMm(ch);
                String key = cam.front + "/" + cam.mp + "/" + cam.mm;
                if (cam.mp <= 0 || !seen.add(key)) continue;
                out.add(cam);
            }
        } catch (Throwable ignored) {
        }
        Collections.sort(out, (a, b) -> a.front != b.front ? (a.front ? 1 : -1) : Integer.compare(a.mm, b.mm));
        return out;
    }

    private static List<Cam> camCache;
    /** The main camera's 35 mm equivalent focal length, 0 unknown. */
    private static int mainMm;

    /** Focal length as on a 35 mm camera, from the lens and the sensor size; 0 unknown. */
    private static int equivMm(android.hardware.camera2.CameraCharacteristics ch) {
        float[] fl = ch.get(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        android.util.SizeF sz = ch.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
        if (fl == null || fl.length == 0 || sz == null || sz.getWidth() <= 0) return 0;
        return (int) Math.round(fl[0] * 43.27 / Math.hypot(sz.getWidth(), sz.getHeight()));
    }

    private static final int[] BOX_MP = {2, 5, 8, 12, 13, 16, 20, 24, 32, 40, 48, 50, 64, 100, 108, 200};

    /** Megapixels as the maker states them: 200.5 is sold as 200, 50.3 as 50. */
    private static int boxMp(double mp) {
        for (int b : BOX_MP) if (Math.abs(mp - b) <= b * 0.04) return b;
        return (int) Math.round(mp);
    }

    static List<Cam> camerasCached(Context c) {
        if (camCache == null) camCache = cameras(c);
        return camCache;
    }

    /** "Сверхширокая", "Основная", "Телефото" by the equivalent focal length. */
    static String camName(Cam c, int backCount) {
        if (c.front) return "Фронтальная";
        if (c.mm <= 0 || backCount == 1) return "Основная";
        int main = mainMm > 0 ? mainMm : 24;
        if (Math.abs(c.mm - main) <= 2) return "Основная";
        return c.mm < main ? "Сверхширокая" : "Телефото";
    }

    static String plural(long n, String one, String few, String many) {
        long a = n % 100, b = n % 10;
        if (a >= 11 && a <= 14) return many;
        if (b == 1) return one;
        if (b >= 2 && b <= 4) return few;
        return many;
    }
}

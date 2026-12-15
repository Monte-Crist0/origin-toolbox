package io.github.montecrist0.toolbox;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Notices what a system update changed in the phone's settings.
 *
 * Every check reads the secure / global / system settings tables (a few milliseconds) and keeps
 * the last snapshot. When the build fingerprint differs from the snapshot's, an update has been
 * installed: the differences are saved as a list the user can review and undo one by one.
 *
 * Settings that change by themselves in normal use (counters, brightness, timestamps) would
 * drown out the real changes, so a key that changes between ordinary checks a few times is
 * marked noisy and left out of update reports.
 */
final class SettingsWatch {
    private static final String[] TABLES = {"secure", "global", "system"};
    /** Stands for "no such setting" in snapshots and reports. */
    static final String MISSING = "\u0000missing";
    /** Changes outside updates before a key counts as noisy. */
    private static final int NOISY_AFTER = 2;

    static final class Change {
        final String key, before, after;
        boolean restored;

        Change(String key, String before, String after, boolean restored) {
            this.key = key;
            this.before = before;
            this.after = after;
            this.restored = restored;
        }
    }

    static final class Report {
        String fromBuild, toBuild;
        long time;
        final List<Change> changes = new ArrayList<>();
    }

    private SettingsWatch() {}

    // ---- reading settings ---------------------------------------------------------------

    static Map<String, String> readAll(Context c) {
        Map<String, String> out = new TreeMap<>();
        ContentResolver r = c.getContentResolver();
        for (String table : TABLES) {
            try (Cursor cur = r.query(Uri.parse("content://settings/" + table),
                    new String[]{"name", "value"}, null, null, null)) {
                if (cur == null) continue;
                while (cur.moveToNext()) {
                    String name = cur.getString(0);
                    if (name == null) continue;
                    String value = cur.getString(1);
                    out.put(table + "/" + name, value == null ? "" : value);
                }
            } catch (Exception e) {
                History.add(c, "не удалось прочитать настройки " + table + ": " + e);
            }
        }
        return out;
    }

    // ---- the check ----------------------------------------------------------------------

    /**
     * @param simulateUpdate treat this check as the first one after an update (for testing)
     * @return the number of changes found after an update, or -1 if this wasn't one
     */
    static synchronized int check(Context c, boolean simulateUpdate) {
        Map<String, String> now = readAll(c);
        if (now.isEmpty()) return -1;

        File snapFile = new File(c.getFilesDir(), "snapshot.json");
        JSONObject snap = readJson(snapFile);
        String build = Build.FINGERPRINT;
        int found = -1;

        if (snap != null) {
            Map<String, String> before = toMap(snap.optJSONObject("values"));
            String oldBuild = snap.optString("build");
            Map<String, Integer> noise = loadNoise(c);

            if (simulateUpdate || !build.equals(oldBuild)) {
                Report rep = new Report();
                rep.fromBuild = oldBuild;
                rep.toBuild = build;
                rep.time = System.currentTimeMillis();
                for (Map.Entry<String, String> e : before.entrySet()) {
                    String key = e.getKey();
                    if (isNoisy(noise, key) || AssistantGuard.owns(key)
                            || PasskeyGuard.owns(key)
                            || PowerCamera.owns(key)) continue;
                    String after = now.containsKey(key) ? now.get(key) : MISSING;
                    if (!e.getValue().equals(after)) {
                        rep.changes.add(new Change(key, e.getValue(), after, false));
                    }
                }
                saveReport(c, rep);
                found = rep.changes.size();
                History.add(c, (simulateUpdate ? "проверка как после обновления" : "обновление системы")
                        + ": изменено настроек — " + found);
                // Without the permission nothing can be put back, so only the app shows the list.
                if (found > 0 && Perms.canWriteSettings(c)) {
                    Notify.show(c, 2, "Обновление изменило настройки",
                            "Изменено: " + found + ". Нажмите, чтобы посмотреть.");
                }
            } else {
                boolean changed = false;
                Set<String> keys = new HashSet<>(before.keySet());
                keys.addAll(now.keySet());
                for (String key : keys) {
                    String a = before.containsKey(key) ? before.get(key) : MISSING;
                    String b = now.containsKey(key) ? now.get(key) : MISSING;
                    if (!a.equals(b)) {
                        Integer n = noise.get(key);
                        noise.put(key, n == null ? 1 : n + 1);
                        changed = true;
                    }
                }
                if (changed) saveNoise(c, noise);
                else return -1; // nothing to save
            }
        }

        try {
            JSONObject out = new JSONObject();
            out.put("build", build);
            out.put("time", System.currentTimeMillis());
            JSONObject values = new JSONObject();
            for (Map.Entry<String, String> e : now.entrySet()) values.put(e.getKey(), e.getValue());
            out.put("values", values);
            writeText(snapFile, out.toString());
        } catch (Exception e) {
            History.add(c, "не удалось сохранить снимок настроек: " + e);
        }
        return found;
    }

    /** Forgets the snapshot, the noisy keys and the last report (for testing). */
    static synchronized void reset(Context c) {
        for (String f : new String[]{"snapshot.json", "noise.json", "update_report.json"}) {
            new File(c.getFilesDir(), f).delete();
        }
        History.add(c, "слежение за настройками сброшено");
    }

    static boolean isNoisy(Map<String, Integer> noise, String key) {
        Integer n = noise.get(key);
        return n != null && n >= NOISY_AFTER;
    }

    static int snapshotSize(Context c) {
        JSONObject snap = readJson(new File(c.getFilesDir(), "snapshot.json"));
        return snap == null ? 0 : snap.optJSONObject("values") == null ? 0
                : snap.optJSONObject("values").length();
    }

    static int noisyCount(Context c) {
        int n = 0;
        for (Integer v : loadNoise(c).values()) if (v >= NOISY_AFTER) n++;
        return n;
    }

    // ---- undoing a change ---------------------------------------------------------------

    /** Writes the pre-update value back. Returns null on success, else an error text. */
    static String restore(Context c, Change ch) {
        int slash = ch.key.indexOf('/');
        String table = ch.key.substring(0, slash);
        String name = ch.key.substring(slash + 1);
        String value = MISSING.equals(ch.before) ? null : ch.before;
        ContentResolver r = c.getContentResolver();
        try {
            boolean ok;
            switch (table) {
                case "secure": ok = Settings.Secure.putString(r, name, value); break;
                case "global": ok = Settings.Global.putString(r, name, value); break;
                default: ok = Settings.System.putString(r, name, value); break;
            }
            if (!ok) return "система отказала";
        } catch (Exception e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        ch.restored = true;
        History.add(c, "вернул " + ch.key + " = " + show(ch.before));
        return null;
    }

    // ---- storage ------------------------------------------------------------------------

    static Report loadReport(Context c) {
        JSONObject o = readJson(new File(c.getFilesDir(), "update_report.json"));
        if (o == null) return null;
        Report rep = new Report();
        rep.fromBuild = o.optString("from");
        rep.toBuild = o.optString("to");
        rep.time = o.optLong("time");
        JSONArray arr = o.optJSONArray("changes");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject ch = arr.optJSONObject(i);
                rep.changes.add(new Change(ch.optString("key"), ch.optString("before"),
                        ch.optString("after"), ch.optBoolean("restored")));
            }
        }
        return rep;
    }

    static synchronized void saveReport(Context c, Report rep) {
        try {
            JSONObject o = new JSONObject();
            o.put("from", rep.fromBuild);
            o.put("to", rep.toBuild);
            o.put("time", rep.time);
            JSONArray arr = new JSONArray();
            for (Change ch : rep.changes) {
                JSONObject j = new JSONObject();
                j.put("key", ch.key);
                j.put("before", ch.before);
                j.put("after", ch.after);
                j.put("restored", ch.restored);
                arr.put(j);
            }
            o.put("changes", arr);
            writeText(new File(c.getFilesDir(), "update_report.json"), o.toString());
        } catch (Exception e) {
            History.add(c, "не удалось сохранить отчёт: " + e);
        }
    }

    private static Map<String, Integer> loadNoise(Context c) {
        Map<String, Integer> m = new TreeMap<>();
        JSONObject o = readJson(new File(c.getFilesDir(), "noise.json"));
        if (o != null) {
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                m.put(k, o.optInt(k));
            }
        }
        return m;
    }

    private static void saveNoise(Context c, Map<String, Integer> noise) {
        try {
            writeText(new File(c.getFilesDir(), "noise.json"), new JSONObject(noise).toString());
        } catch (Exception ignored) {
        }
    }

    private static Map<String, String> toMap(JSONObject o) {
        Map<String, String> m = new TreeMap<>();
        if (o == null) return m;
        Iterator<String> it = o.keys();
        while (it.hasNext()) {
            String k = it.next();
            m.put(k, o.optString(k));
        }
        return m;
    }

    private static JSONObject readJson(File f) {
        if (!f.exists()) return null;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            return new JSONObject(new String(buf, 0, off, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return null;
        }
    }

    private static void writeText(File f, String text) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(f)) throw new Exception("rename failed");
    }

    static String show(String v) {
        if (MISSING.equals(v)) return "(не было)";
        if (v.isEmpty()) return "(пусто)";
        return v.length() > 90 ? v.substring(0, 90) + "…" : v;
    }
}

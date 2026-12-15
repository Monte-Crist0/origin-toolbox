package io.github.montecrist0.toolbox;

import android.content.Context;
import android.os.Environment;
import android.os.Handler;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Copies photos, voice messages and videos right after a messenger saves them, so they survive
 * the sender deleting the message (WhatsApp then deletes its file too). Needs "All files access";
 * only folders messengers keep in shared storage can be read, not their private ones.
 */
final class MediaSaver {
    private MediaSaver() {}

    private static final String ROOT = Environment.getExternalStorageDirectory().getPath();

    static String[] dirs(String pkg) {
        String m = ROOT + "/Android/media/" + pkg;
        switch (pkg) {
            case "com.whatsapp": {
                String b = m + "/WhatsApp/Media/";
                return new String[]{b + "WhatsApp Images", b + "WhatsApp Video", b + "WhatsApp Voice Notes",
                        b + "WhatsApp Audio", b + "WhatsApp Documents", b + "WhatsApp Animated Gifs",
                        b + "WhatsApp Video Notes"};
            }
            case "com.whatsapp.w4b": {
                String b = m + "/WhatsApp Business/Media/";
                return new String[]{b + "WhatsApp Business Images", b + "WhatsApp Business Video",
                        b + "WhatsApp Business Voice Notes", b + "WhatsApp Business Audio",
                        b + "WhatsApp Business Documents"};
            }
            case "org.telegram.messenger":
            case "org.telegram.messenger.web":
                return new String[]{ROOT + "/Pictures/Telegram", ROOT + "/Movies/Telegram",
                        m + "/Telegram/Telegram Images", m + "/Telegram/Telegram Video",
                        m + "/Telegram/Telegram Audio", m + "/Telegram/Telegram Documents"};
            case "com.radolyn.ayugram":
                return new String[]{ROOT + "/Pictures/AyuGram", ROOT + "/Movies/AyuGram",
                        m + "/AyuGram/AyuGram Images", m + "/AyuGram/AyuGram Video",
                        m + "/AyuGram/AyuGram Audio", m + "/AyuGram/AyuGram Documents"};
            case "com.viber.voip":
                return new String[]{ROOT + "/Pictures/Viber", ROOT + "/Movies/Viber"};
            default:
                return new String[0];
        }
    }

    static boolean canRead() {
        return Environment.isExternalStorageManager();
    }

    static boolean saveVideo(Context c) {
        return MsgStore.prefs(c).getBoolean("save_video", true);
    }

    /** A messenger posted a message: its file usually lands within seconds, a video later. */
    static void scanSoon(Context c, Handler h, String pkg) {
        if (dirs(pkg).length == 0 || !canRead()) return;
        Object token = "scan:" + pkg;
        h.removeCallbacksAndMessages(token);
        for (long delay : new long[]{4_000, 30_000, 120_000}) {
            h.postAtTime(() -> scan(c, pkg), token, android.os.SystemClock.uptimeMillis() + delay);
        }
    }

    static void scanAll(Context c) {
        if (!canRead()) return;
        for (String pkg : MsgStore.APPS) if (dirs(pkg).length > 0) scan(c, pkg);
    }

    static synchronized void scan(Context c, String pkg) {
        MsgStore store = MsgStore.get(c);
        long now = System.currentTimeMillis();
        // Only fresh files: the copies are for messages that arrive while this is on.
        long since = Math.max(now - 15 * 60_000L, MsgStore.prefs(c).getLong("enabled_at", now));
        boolean any = false;
        for (String d : dirs(pkg)) {
            any |= walk(c, store, pkg, new File(d), since, now, 0);
        }
        if (any) {
            store.link(pkg);
            MsgStore.changed();
        }
    }

    private static boolean walk(Context c, MsgStore store, String pkg, File dir, long since, long now, int depth) {
        File[] fs = dir.listFiles();
        if (fs == null) return false;
        boolean any = false;
        for (File f : fs) {
            String name = f.getName();
            if (name.startsWith(".")) continue;
            if (f.isDirectory()) {
                // "Sent" and "Private" hold your own files; week folders hold voice notes.
                if (depth < 1 && !name.equals("Sent") && !name.equals("Private") && f.lastModified() >= since) {
                    any |= walk(c, store, pkg, f, since, now, depth + 1);
                }
                continue;
            }
            long mt = f.lastModified();
            if (mt < since || now - mt < 3_000) continue; // still being written: next pass
            String path = f.getPath();
            if (store.knowsFile(path)) continue;
            String kind = kindOf(dir.getPath(), name);
            long size = f.length();
            boolean copy = size > 0 && (MsgStore.VIDEO.equals(kind)
                    ? saveVideo(c) && size <= 30L * 1024 * 1024
                    : size <= 30L * 1024 * 1024);
            String dest = null;
            if (copy) {
                File out = new File(store.mediaDir(), mt + "_" + name);
                if (copyFile(f, out)) dest = out.getPath();
            }
            store.addMedia(pkg, path, dest, size, mt, kind);
            any = true;
        }
        return any;
    }

    static String kindOf(String dir, String name) {
        String n = name.toLowerCase(Locale.ROOT);
        String d = dir.toLowerCase(Locale.ROOT);
        String ext = n.contains(".") ? n.substring(n.lastIndexOf('.') + 1) : "";
        if (d.contains("voice") || n.startsWith("ptt-")) return MsgStore.VOICE;
        switch (ext) {
            case "jpg": case "jpeg": case "png": case "webp": case "heic": case "gif":
                return MsgStore.IMAGE;
            case "mp4": case "3gp": case "mov": case "webm": case "mkv":
                return MsgStore.VIDEO;
            case "opus": case "ogg": case "m4a": case "mp3": case "aac": case "wav": case "amr":
                return MsgStore.AUDIO;
            default:
                return MsgStore.DOC;
        }
    }

    private static boolean copyFile(File from, File to) {
        try (InputStream in = new FileInputStream(from); OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
            //noinspection ResultOfMethodCallIgnored
            to.setLastModified(from.lastModified());
            return true;
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            to.delete();
            return false;
        }
    }
}

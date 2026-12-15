package io.github.montecrist0.toolbox;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Messages caught from messenger notifications, and copies of the photos and voice messages
 * those messengers saved. Everything stays in the app's private storage on this phone.
 */
final class MsgStore extends SQLiteOpenHelper {
    /** Messengers whose notifications are kept. */
    static final String[] APPS = {
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web",
            "com.radolyn.ayugram", "org.thunderdog.challegram", "com.viber.voip", "com.instagram.android",
            "com.facebook.orca", "org.thoughtcrime.securesms", "com.skype.raider", "com.discord",
            "com.snapchat.android", "jp.naver.line.android",
    };

    static final int DELETED = 1;
    static final int EDITED = 2;

    /** Media kinds. */
    static final String IMAGE = "image", VIDEO = "video", VOICE = "voice", AUDIO = "audio", DOC = "doc";

    private static MsgStore instance;

    static synchronized MsgStore get(Context c) {
        if (instance == null) instance = new MsgStore(c.getApplicationContext());
        return instance;
    }

    private final Context c;

    private MsgStore(Context c) {
        super(c, "messages.db", null, 2);
        this.c = c;
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE msgs (_id INTEGER PRIMARY KEY, pkg TEXT, chat TEXT, sender TEXT,"
                + " text TEXT, time INTEGER, mine INTEGER DEFAULT 0, state INTEGER DEFAULT 0,"
                + " old TEXT, kind TEXT, media INTEGER, nkey TEXT, sig TEXT UNIQUE)");
        db.execSQL("CREATE INDEX msgs_chat ON msgs(pkg, chat, time)");
        db.execSQL("CREATE INDEX msgs_time ON msgs(time)");
        db.execSQL("CREATE TABLE media (_id INTEGER PRIMARY KEY, pkg TEXT, orig TEXT UNIQUE,"
                + " copy TEXT, size INTEGER, mtime INTEGER, kind TEXT, gone INTEGER DEFAULT 0,"
                + " msg INTEGER)");
        db.execSQL("CREATE INDEX media_time ON media(pkg, mtime)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
        if (from < 2) {
            // 2.9 kept Telegram's re-timed copies of a message as separate messages.
            db.execSQL("DELETE FROM msgs WHERE _id IN (SELECT b._id FROM msgs a JOIN msgs b"
                    + " ON a.pkg=b.pkg AND a.chat=b.chat AND ifnull(a.sender,'')=ifnull(b.sender,'')"
                    + " AND a.text=b.text AND b._id>a._id AND abs(a.time-b.time)<=90000 AND b.media IS NULL)");
        }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("messages", Context.MODE_PRIVATE);
    }

    /** The open messages screen, told when something new was kept. */
    static volatile Runnable onChange;

    static void changed() {
        Runnable r = onChange;
        if (r != null) r.run();
    }

    /** adb test hook: lets Toolbox's own test notifications through (see MessagesActivity). */
    static volatile boolean testMode;

    static boolean isMessenger(String pkg) {
        if (testMode && "io.github.montecrist0.toolbox".equals(pkg)) return true;
        for (String a : APPS) if (a.equals(pkg)) return true;
        return false;
    }

    // ---- messages -----------------------------------------------------------------------

    static final class Msg {
        long id, time;
        String pkg, chat, sender, text, old, kind;
        boolean mine;
        int state;
        long media;
        // joined from the media table
        String file;
        boolean fileGone;
        String fileKind;
    }

    /** Stable identity of one message inside one chat. */
    static String sig(String pkg, String chat, String sender, long time, String text) {
        return pkg + "\u0001" + chat + "\u0001" + (sender == null ? "" : sender) + "\u0001" + time
                + "\u0001" + text.hashCode();
    }

    /** Same message, any text: lets an edit or a "deleted" placeholder find the original. */
    /** Same text from the same sender within a minute and a half, no longer shown under its old time. */
    long findTwin(String pkg, String chat, String sender, String text, long time, java.util.Set<String> posted) {
        try (Cursor cur = getReadableDatabase().rawQuery(
                "SELECT _id, sig FROM msgs WHERE pkg=? AND chat=? AND ifnull(sender,'')=? AND text=?"
                        + " AND time BETWEEN ? AND ? ORDER BY abs(time-?) LIMIT 3",
                new String[]{pkg, chat, sender == null ? "" : sender, text, String.valueOf(time - 90_000),
                        String.valueOf(time + 90_000), String.valueOf(time)})) {
            while (cur.moveToNext()) {
                if (!posted.contains(cur.getString(1))) return cur.getLong(0);
            }
        }
        return -1;
    }

    void retime(long id, long time, String sig) {
        ContentValues v = new ContentValues();
        v.put("time", time);
        v.put("sig", sig);
        getWritableDatabase().updateWithOnConflict("msgs", v, "_id=" + id, null, SQLiteDatabase.CONFLICT_IGNORE);
    }

    long findByTime(String pkg, String chat, String sender, long time) {
        try (Cursor cur = getReadableDatabase().rawQuery(
                "SELECT _id FROM msgs WHERE pkg=? AND chat=? AND ifnull(sender,'')=? AND time=?"
                        + " ORDER BY _id DESC LIMIT 1",
                new String[]{pkg, chat, sender == null ? "" : sender, String.valueOf(time)})) {
            return cur.moveToFirst() ? cur.getLong(0) : -1;
        }
    }

    String sigOf(long id) {
        try (Cursor cur = getReadableDatabase().rawQuery("SELECT sig FROM msgs WHERE _id=" + id, null)) {
            return cur.moveToFirst() ? cur.getString(0) : null;
        }
    }

    boolean has(String sig) {
        try (Cursor cur = getReadableDatabase().rawQuery(
                "SELECT 1 FROM msgs WHERE sig=?", new String[]{sig})) {
            return cur.moveToFirst();
        }
    }

    /** True if the same text from the same chat was kept in the last few minutes (no timestamps). */
    boolean recentSame(String pkg, String chat, String text, long now) {
        try (Cursor cur = getReadableDatabase().rawQuery(
                "SELECT 1 FROM msgs WHERE pkg=? AND chat=? AND text=? AND time>?",
                new String[]{pkg, chat, text, String.valueOf(now - 15 * 60_000L)})) {
            return cur.moveToFirst();
        }
    }

    long insert(String pkg, String chat, String sender, String text, long time, boolean mine,
                String kind, String nkey, String sig) {
        ContentValues v = new ContentValues();
        v.put("pkg", pkg);
        v.put("chat", chat);
        v.put("sender", sender);
        v.put("text", text);
        v.put("time", time);
        v.put("mine", mine ? 1 : 0);
        v.put("kind", kind);
        v.put("nkey", nkey);
        v.put("sig", sig);
        return getWritableDatabase().insertWithOnConflict("msgs", null, v, SQLiteDatabase.CONFLICT_IGNORE);
    }

    void markDeleted(long id) {
        getWritableDatabase().execSQL("UPDATE msgs SET state=" + DELETED + " WHERE _id=" + id);
    }

    /** The message was edited: keep the first text, show the new one. */
    void markEdited(long id, String newText, String newSig) {
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor cur = db.rawQuery("SELECT text, old, state FROM msgs WHERE _id=" + id, null)) {
            if (!cur.moveToFirst()) return;
            if (cur.getInt(2) == DELETED) return;
            ContentValues v = new ContentValues();
            String first = cur.isNull(1) ? cur.getString(0) : cur.getString(1);
            boolean back = newText.equals(first); // edited back to what it was
            v.put("old", back ? null : first);
            v.put("text", newText);
            v.put("state", back ? 0 : EDITED);
            v.put("sig", newSig);
            db.updateWithOnConflict("msgs", v, "_id=" + id, null, SQLiteDatabase.CONFLICT_IGNORE);
        }
    }

    private static final String SELECT = "SELECT m._id, m.pkg, m.chat, m.sender, m.text, m.time,"
            + " m.mine, m.state, m.old, m.kind, m.media, f.copy, f.gone, f.kind, f.orig"
            + " FROM msgs m LEFT JOIN media f ON f._id = m.media";

    private static List<Msg> read(Cursor cur) {
        List<Msg> out = new ArrayList<>();
        while (cur.moveToNext()) {
            Msg m = new Msg();
            m.id = cur.getLong(0);
            m.pkg = cur.getString(1);
            m.chat = cur.getString(2);
            m.sender = cur.getString(3);
            m.text = cur.getString(4);
            m.time = cur.getLong(5);
            m.mine = cur.getInt(6) != 0;
            m.state = cur.getInt(7);
            m.old = cur.getString(8);
            m.kind = cur.getString(9);
            m.media = cur.isNull(10) ? 0 : cur.getLong(10);
            String copy = cur.getString(11), orig = cur.getString(14);
            m.fileGone = !cur.isNull(12) && cur.getInt(12) != 0;
            m.fileKind = cur.getString(13);
            if (copy != null && new File(copy).exists()) m.file = copy;
            else if (orig != null && !m.fileGone && new File(orig).exists()) m.file = orig;
            out.add(m);
        }
        cur.close();
        return out;
    }

    List<Msg> chatMessages(String pkg, String chat) {
        return read(getReadableDatabase().rawQuery(SELECT + " WHERE m.pkg=? AND m.chat=?"
                + " ORDER BY m.time, m._id", new String[]{pkg, chat}));
    }

    List<Msg> deleted(int limit) {
        return read(getReadableDatabase().rawQuery(SELECT + " WHERE m.state=" + DELETED
                + " ORDER BY m.time DESC LIMIT " + limit, null));
    }

    List<Msg> search(String q, int limit) {
        String like = "%" + q.replace("%", "").replace("_", "") + "%";
        return read(getReadableDatabase().rawQuery(SELECT
                + " WHERE m.text LIKE ? OR m.chat LIKE ? OR m.sender LIKE ? OR m.old LIKE ?"
                + " ORDER BY m.time DESC LIMIT " + limit, new String[]{like, like, like, like}));
    }

    static final class Chat {
        String pkg, chat, lastSender, lastText;
        long lastTime;
        int count, deleted;
        boolean lastMine;
    }

    List<Chat> chats() {
        List<Chat> out = new ArrayList<>();
        try (Cursor cur = getReadableDatabase().rawQuery(
                "SELECT pkg, chat, MAX(time), COUNT(*), SUM(state=" + DELETED + ") FROM msgs"
                        + " GROUP BY pkg, chat ORDER BY MAX(time) DESC", null)) {
            while (cur.moveToNext()) {
                Chat ch = new Chat();
                ch.pkg = cur.getString(0);
                ch.chat = cur.getString(1);
                ch.lastTime = cur.getLong(2);
                ch.count = cur.getInt(3);
                ch.deleted = cur.getInt(4);
                out.add(ch);
            }
        }
        for (Chat ch : out) {
            try (Cursor cur = getReadableDatabase().rawQuery(
                    "SELECT sender, text, mine FROM msgs WHERE pkg=? AND chat=? ORDER BY time DESC, _id DESC LIMIT 1",
                    new String[]{ch.pkg, ch.chat})) {
                if (cur.moveToFirst()) {
                    ch.lastSender = cur.getString(0);
                    ch.lastText = cur.getString(1);
                    ch.lastMine = cur.getInt(2) != 0;
                }
            }
        }
        return out;
    }

    int count(String where) {
        try (Cursor cur = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM msgs"
                + (where == null ? "" : " WHERE " + where), null)) {
            return cur.moveToFirst() ? cur.getInt(0) : 0;
        }
    }

    // ---- media --------------------------------------------------------------------------

    boolean knowsFile(String orig) {
        try (Cursor cur = getReadableDatabase().rawQuery(
                "SELECT 1 FROM media WHERE orig=?", new String[]{orig})) {
            return cur.moveToFirst();
        }
    }

    long addMedia(String pkg, String orig, String copy, long size, long mtime, String kind) {
        ContentValues v = new ContentValues();
        v.put("pkg", pkg);
        v.put("orig", orig);
        v.put("copy", copy);
        v.put("size", size);
        v.put("mtime", mtime);
        v.put("kind", kind);
        return getWritableDatabase().insertWithOnConflict("media", null, v, SQLiteDatabase.CONFLICT_IGNORE);
    }

    /**
     * Pairs files with the messages that announced them ("📷 Фото", "🎤 Голосовое сообщение"):
     * same messenger, same kind, closest in time.
     */
    void link(String pkg) {
        SQLiteDatabase db = getWritableDatabase();
        List<long[]> files = new ArrayList<>();
        List<String> kinds = new ArrayList<>();
        try (Cursor cur = db.rawQuery("SELECT _id, mtime, kind FROM media WHERE pkg=? AND msg IS NULL"
                + " AND mtime>?", new String[]{pkg, String.valueOf(System.currentTimeMillis() - 3 * 86_400_000L)})) {
            while (cur.moveToNext()) {
                files.add(new long[]{cur.getLong(0), cur.getLong(1)});
                kinds.add(cur.getString(2));
            }
        }
        for (int i = 0; i < files.size(); i++) {
            long fid = files.get(i)[0], t = files.get(i)[1];
            String kind = kinds.get(i);
            String kindCond = AUDIO.equals(kind) || VOICE.equals(kind)
                    ? "kind IN ('voice','audio')" : "kind='" + kind + "'";
            try (Cursor cur = db.rawQuery("SELECT _id FROM msgs WHERE pkg=? AND media IS NULL AND mine=0 AND "
                    + kindCond + " AND time BETWEEN ? AND ? ORDER BY abs(time-?) LIMIT 1",
                    new String[]{pkg, String.valueOf(t - 30 * 60_000L), String.valueOf(t + 3 * 60_000L),
                            String.valueOf(t)})) {
                if (cur.moveToFirst()) {
                    long mid = cur.getLong(0);
                    db.execSQL("UPDATE msgs SET media=" + fid + " WHERE _id=" + mid);
                    db.execSQL("UPDATE media SET msg=" + mid + " WHERE _id=" + fid);
                }
            }
        }
    }

    /** What a message announces, from its text: a photo, a voice message, a video... */
    static String kindOf(String text) {
        if (text == null || text.length() > 300) return null;
        String t = text.toLowerCase(Locale.ROOT);
        if (t.contains("голосов") || t.contains("voice") || t.contains("🎤") || t.contains("vocal")) return VOICE;
        if (t.contains("видеосообщ") || t.contains("video message") || t.contains("видео") || t.contains("video")
                || t.contains("🎥") || t.contains("📹")) return VIDEO;
        if (t.contains("фото") || t.contains("photo") || t.contains("изображ") || t.contains("image")
                || t.contains("📷") || t.contains("🖼") || t.contains("imagine")) return IMAGE;
        if (t.contains("аудио") || t.contains("audio") || t.contains("🎵")) return AUDIO;
        if (t.contains("документ") || t.contains("document") || t.contains("📄") || t.contains("файл")
                || t.contains("📎")) return DOC;
        return null;
    }

    // ---- storage ------------------------------------------------------------------------

    File mediaDir() {
        File d = new File(c.getFilesDir(), "media");
        //noinspection ResultOfMethodCallIgnored
        d.mkdirs();
        return d;
    }

    long dbBytes() {
        long n = 0;
        for (String s : new String[]{"", "-wal", "-shm", "-journal"}) {
            File f = c.getDatabasePath("messages.db" + s);
            if (f.exists()) n += f.length();
        }
        return n;
    }

    long mediaBytes() {
        long n = 0;
        File[] fs = mediaDir().listFiles();
        if (fs != null) for (File f : fs) n += f.length();
        return n;
    }

    /** Keep-days setting: 0 = forever. */
    static int keepDays(Context c) {
        return prefs(c).getInt("keep_days", 30);
    }

    /**
     * Hourly housekeeping. Copies of files the messenger still has are only a safety net for a
     * deletion, so they go after three days; copies whose original vanished stay. Then the
     * keep-days limit applies to everything.
     */
    void tidy() {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        List<Object[]> rows = new ArrayList<>();
        // A copy whose message was deleted is the point of all this: it stays.
        try (Cursor cur = db.rawQuery("SELECT f._id, f.orig, f.copy, f.mtime, f.gone FROM media f"
                + " LEFT JOIN msgs m ON m._id=f.msg WHERE f.copy IS NOT NULL AND f.orig NOT LIKE 'notif:%'"
                + " AND ifnull(m.state,0)!=" + DELETED, null)) {
            while (cur.moveToNext()) {
                rows.add(new Object[]{cur.getLong(0), cur.getString(1), cur.getString(2), cur.getLong(3), cur.getInt(4)});
            }
        }
        for (Object[] r : rows) {
            long id = (Long) r[0];
            File orig = new File((String) r[1]);
            boolean gone = (Integer) r[4] != 0;
            if (!gone && !orig.exists()) {
                db.execSQL("UPDATE media SET gone=1 WHERE _id=" + id);
            } else if (!gone && now - (Long) r[3] > 3 * 86_400_000L) {
                //noinspection ResultOfMethodCallIgnored
                new File((String) r[2]).delete();
                db.execSQL("UPDATE media SET copy=NULL WHERE _id=" + id);
            }
        }
        int days = keepDays(c);
        if (days > 0) deleteOlderThan(now - days * 86_400_000L);
    }

    void deleteOlderThan(long time) {
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor cur = db.rawQuery("SELECT copy FROM media WHERE copy IS NOT NULL AND mtime<" + time, null)) {
            while (cur.moveToNext()) {
                //noinspection ResultOfMethodCallIgnored
                new File(cur.getString(0)).delete();
            }
        }
        db.execSQL("DELETE FROM media WHERE mtime<" + time);
        db.execSQL("DELETE FROM msgs WHERE time<" + time);
        db.execSQL("UPDATE msgs SET media=NULL WHERE media IS NOT NULL AND media NOT IN (SELECT _id FROM media)");
    }

    void deleteChat(String pkg, String chat) {
        SQLiteDatabase db = getWritableDatabase();
        try (Cursor cur = db.rawQuery("SELECT f.copy FROM msgs m JOIN media f ON f._id=m.media"
                + " WHERE m.pkg=? AND m.chat=? AND f.copy IS NOT NULL", new String[]{pkg, chat})) {
            while (cur.moveToNext()) {
                //noinspection ResultOfMethodCallIgnored
                new File(cur.getString(0)).delete();
            }
        }
        db.execSQL("DELETE FROM media WHERE msg IN (SELECT _id FROM msgs WHERE pkg=? AND chat=?)",
                new Object[]{pkg, chat});
        db.delete("msgs", "pkg=? AND chat=?", new String[]{pkg, chat});
    }

    void clearAll() {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("msgs", null, null);
        db.delete("media", null, null);
        File[] fs = mediaDir().listFiles();
        if (fs != null) for (File f : fs) //noinspection ResultOfMethodCallIgnored
            f.delete();
        db.execSQL("VACUUM");
    }
}

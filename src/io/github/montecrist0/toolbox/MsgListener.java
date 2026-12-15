package io.github.montecrist0.toolbox;

import android.app.Notification;
import android.app.Person;
import android.content.ComponentName;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Parcelable;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Keeps the messages that messengers show in notifications, so a message the sender deletes
 * is still here. A deletion is recognised when a messenger re-posts its notification without a
 * message that was in it, or swaps the text for "This message was deleted".
 */
public class MsgListener extends NotificationListenerService {
    private static final Pattern COUNT_SUFFIX =
            Pattern.compile("\\s*[(\\[]\\d+\\s*[^)\\]]{0,30}[)\\]]\\s*$");
    /** What WhatsApp, Viber, Instagram and others put in place of a deleted message. */
    private static final String[] DELETED_TEXT = {
            "this message was deleted", "message deleted", "сообщение удалено", "сообщение было удалено",
            "это сообщение удалено", "данное сообщение удалено", "mesajul a fost șters",
            "acest mesaj a fost șters", "unsent a message", "отменил(-а) отправку", "отменила отправку",
            "отменил отправку", "deleted this message", "удалил(-а) сообщение", "удалил сообщение",
            "удалила сообщение",
    };

    private HandlerThread thread;
    private Handler handler;
    /** Last messages seen in each live notification, by notification key. */
    private final Map<String, List<Item>> last = new HashMap<>();

    private static final class Item {
        String sig, sender, text;
        long time;
        boolean mine;
    }

    static boolean enabled(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(new ComponentName(c, MsgListener.class).flattenToString());
    }

    /** Brings the listener back after vivo (or a force stop) unbound it. Harmless when bound. */
    /** The Toolbox switch (separate from the system's notification access). */
    static boolean on(Context c) {
        return MsgStore.prefs(c).getBoolean("on", true);
    }

    /** The listener the system has bound right now, if any (same process as the app). */
    private static volatile MsgListener live;

    /**
     * Off asks the system to unbind the listener (it stays unbound, even after a reboot, until
     * switched on); on asks for a bind again. Saved messages stay either way.
     */
    static void setOn(Context c, boolean on) {
        MsgStore.prefs(c).edit().putBoolean("on", on).apply();
        MsgListener l = live;
        if (!on && l != null) {
            try {
                l.requestUnbind();
            } catch (Exception ignored) {
            }
        }
        if (on) rebind(c);
        History.add(c, on ? "сохранение сообщений включено" : "сохранение сообщений выключено");
    }

    /** Running: switched on in Toolbox and allowed in system settings. */
    static boolean active(Context c) {
        return on(c) && enabled(c);
    }

    static void rebind(Context c) {
        if (!on(c) || !enabled(c) || connected) return;
        // Undoes requestUnbind (the off switch). Never toggle the component instead: on Android
        // 17 a disabled listener component loses its notification access for good.
        try {
            requestRebind(new ComponentName(c, MsgListener.class));
        } catch (Exception ignored) {
        }
    }

    /** True while the system has this listener connected (same process as the app). */
    static volatile boolean connected;

    @Override
    public void onListenerDisconnected() {
        connected = false;
        live = null;
    }

    static boolean isDeletedText(String text) {
        String t = text.toLowerCase(Locale.ROOT).replace("🚫", "").trim();
        if (t.length() > 60) return false;
        for (String d : DELETED_TEXT) if (t.contains(d)) return true;
        return false;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        thread = new HandlerThread("messages");
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    @Override
    public void onDestroy() {
        thread.quitSafely();
        super.onDestroy();
    }

    @Override
    public void onListenerConnected() {
        if (!on(this)) {
            // Switched off in Toolbox: step aside until switched on again.
            requestUnbind();
            return;
        }
        connected = true;
        live = this;
        handler.post(() -> {
            try {
                StatusBarNotification[] all = getActiveNotifications();
                if (all != null) for (StatusBarNotification sbn : all) handle(sbn);
            } catch (Exception ignored) {
                // a listener that is being unbound can't list
            }
        });
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (!MsgStore.isMessenger(sbn.getPackageName()) || !on(this)) return;
        handler.post(() -> {
            try {
                handle(sbn);
                MsgStore.changed();
            } catch (Exception e) {
                History.add(this, "сообщения: ошибка " + e);
            }
        });
        MediaSaver.scanSoon(this, handler, sbn.getPackageName());
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn, RankingMap map, int reason) {
        if (!MsgStore.isMessenger(sbn.getPackageName())) return;
        String key = sbn.getKey();
        handler.post(() -> last.remove(key));
    }

    private void handle(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        // A group summary repeats its chats, except when a messenger puts the only chat in the
        // summary itself (Telegram does with one chat): then it has the messages.
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0
                && (n.extras == null || n.extras.getParcelableArray(Notification.EXTRA_MESSAGES) == null)) return;
        if ((n.flags & Notification.FLAG_ONGOING_EVENT) != 0) return;
        String cat = n.category;
        if (cat != null && (cat.equals(Notification.CATEGORY_CALL) || cat.equals(Notification.CATEGORY_PROGRESS)
                || cat.equals(Notification.CATEGORY_SERVICE) || cat.equals(Notification.CATEGORY_SYSTEM)
                || cat.equals("missed_call"))) return;
        Bundle e = n.extras;
        if (e == null) return;
        String pkg = sbn.getPackageName();
        MsgStore store = MsgStore.get(this);

        String self = str(e.getCharSequence(Notification.EXTRA_SELF_DISPLAY_NAME));
        Object user = e.getParcelable(Notification.EXTRA_MESSAGING_PERSON);
        if (user instanceof Person && ((Person) user).getName() != null) self = ((Person) user).getName().toString();
        String conv = str(e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
        String title = str(e.getCharSequence(Notification.EXTRA_TITLE));
        Parcelable[] arr = e.getParcelableArray(Notification.EXTRA_MESSAGES);

        List<Item> items = new ArrayList<>();
        boolean styled = arr != null && arr.length > 0;
        String chat = clean(conv != null ? conv : title);
        if ((chat == null || chat.isEmpty()) && styled) {
            // No title: a one-to-one chat is named after the other person.
            for (Parcelable p : arr) {
                if (!(p instanceof Bundle)) continue;
                String who = rawSender((Bundle) p);
                if (who != null && !who.equals(self)) chat = who;
            }
        }
        if (chat == null || chat.isEmpty()) return;

        if (styled) {
            // All messages of this post first: an edit replaces a message, it doesn't sit next to it.
            Set<String> posted = new HashSet<>();
            for (Parcelable p : arr) {
                if (!(p instanceof Bundle)) continue;
                Bundle b = (Bundle) p;
                String text = str(b.getCharSequence("text"));
                String sender = senderOf(b, self, chat);
                if (text != null) posted.add(MsgStore.sig(pkg, chat, sender, b.getLong("time", sbn.getPostTime()), text));
            }
            for (Parcelable p : arr) {
                if (!(p instanceof Bundle)) continue;
                Bundle b = (Bundle) p;
                String text = str(b.getCharSequence("text"));
                if (text == null || text.isEmpty()) continue;
                long time = b.getLong("time", sbn.getPostTime());
                String raw = rawSender(b);
                boolean mine = raw == null || raw.equals(self);
                String sender = senderOf(b, self, chat);
                Item it = new Item();
                it.text = text;
                it.time = time;
                it.sender = sender;
                it.mine = mine;
                it.sig = MsgStore.sig(pkg, chat, sender, time, text);
                items.add(it);
                keep(store, pkg, chat, it, sbn.getKey(), b, posted);
            }
        } else {
            // Plain notification (Instagram, some Viber ones): only real chat messages.
            String ch = n.getChannelId() == null ? "" : n.getChannelId().toLowerCase(Locale.ROOT);
            boolean message = Notification.CATEGORY_MESSAGE.equals(cat) || ch.contains("direct")
                    || ch.contains("message") || ch.contains("msg") || ch.contains("chat");
            if (!message) return;
            CharSequence big = e.getCharSequence(Notification.EXTRA_BIG_TEXT);
            String text = str(big != null ? big : e.getCharSequence(Notification.EXTRA_TEXT));
            if (text == null || text.isEmpty()) return;
            long now = sbn.getPostTime();
            if (isDeletedText(text) || store.recentSame(pkg, chat, text, now)) return;
            String sig = MsgStore.sig(pkg, chat, null, now, text);
            store.insert(pkg, chat, null, text, now, false, MsgStore.kindOf(text), sbn.getKey(), sig);
            return;
        }

        // A message that was in this notification a moment ago and is gone now, while others
        // stayed, was deleted by the sender. Messages that just scrolled out (the list keeps
        // only the latest few) are older than everything shown, and the list didn't shrink.
        List<Item> prev = last.put(sbn.getKey(), items);
        if (prev == null) return;
        Set<String> now = new HashSet<>();
        long oldest = Long.MAX_VALUE;
        for (Item it : items) {
            now.add(it.sig);
            oldest = Math.min(oldest, it.time);
        }
        boolean overlap = false;
        for (Item p : prev) if (now.contains(p.sig)) overlap = true;
        if (!overlap) return;
        for (Item p : prev) {
            if (now.contains(p.sig) || p.mine) continue;
            if (sameTime(items, p)) continue; // edited, handled in keep()
            if (items.size() < prev.size() || p.time > oldest) {
                long id = store.findByTime(pkg, chat, p.sender, p.time);
                if (id >= 0) store.markDeleted(id);
            }
        }
    }

    private static String rawSender(Bundle b) {
        Object sp = b.getParcelable("sender_person");
        if (sp instanceof Person && ((Person) sp).getName() != null) return str(((Person) sp).getName());
        return str(b.getCharSequence("sender"));
    }

    /** Who wrote it, or null for you and for the other person of a one-to-one chat. */
    private static String senderOf(Bundle b, String self, String chat) {
        String s = rawSender(b);
        if (s == null || s.equals(self) || s.equals(chat)) return null;
        return s;
    }

    private static boolean sameTime(List<Item> items, Item p) {
        for (Item it : items) {
            if (it.time == p.time && eq(it.sender, p.sender)) return true;
        }
        return false;
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    /** Stores one message, or applies it to the one it replaces (edit or deletion). */
    private void keep(MsgStore store, String pkg, String chat, Item it, String nkey, Bundle b,
                      Set<String> posted) {
        if (store.has(it.sig)) return;
        // Telegram first shows a message with the time its push arrived, then again with the
        // real send time a few seconds off: the same message, not a new one.
        long twin = store.findTwin(pkg, chat, it.sender, it.text, it.time, posted);
        if (twin >= 0) {
            store.retime(twin, it.time, it.sig);
            return;
        }
        long existing = store.findByTime(pkg, chat, it.sender, it.time);
        // Two messages in the same second, both still shown: not an edit.
        if (existing >= 0 && posted.contains(store.sigOf(existing))) existing = -1;
        if (isDeletedText(it.text)) {
            if (existing >= 0) store.markDeleted(existing);
            return;
        }
        if (existing >= 0) {
            store.markEdited(existing, it.text, it.sig);
            return;
        }
        String type = b.getString("type");
        String kind = type != null ? kindOfMime(type) : MsgStore.kindOf(it.text);
        long id = store.insert(pkg, chat, it.sender, it.text, it.time, it.mine, kind, nkey, it.sig);
        if (id < 0) return;
        // Some messengers attach the picture itself to the notification.
        Object uri = b.getParcelable("uri");
        if (uri instanceof Uri && type != null && type.startsWith("image/")) {
            saveAttachment(store, pkg, (Uri) uri, it.time, id);
        } else if (kind != null) {
            store.link(pkg);
        }
    }

    private void saveAttachment(MsgStore store, String pkg, Uri uri, long time, long msgId) {
        File out = new File(store.mediaDir(), time + "_n" + msgId + ".jpg");
        try (InputStream in = getContentResolver().openInputStream(uri);
             OutputStream os = new FileOutputStream(out)) {
            if (in == null) return;
            byte[] buf = new byte[16384];
            int r;
            while ((r = in.read(buf)) > 0) os.write(buf, 0, r);
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            store.link(pkg); // no access: maybe the file on disk will do
            return;
        }
        long fid = store.addMedia(pkg, "notif:" + uri, out.getPath(), out.length(), time, MsgStore.IMAGE);
        if (fid > 0) store.getWritableDatabase().execSQL(
                "UPDATE msgs SET media=" + fid + " WHERE _id=" + msgId);
    }

    private static String kindOfMime(String type) {
        if (type.startsWith("image/")) return MsgStore.IMAGE;
        if (type.startsWith("video/")) return MsgStore.VIDEO;
        if (type.startsWith("audio/")) return MsgStore.VOICE;
        return MsgStore.DOC;
    }

    private static String str(CharSequence cs) {
        return cs == null ? null : cs.toString().replace("‎", "").replace("‏", "").trim();
    }

    /** "Friends (5 messages)" → "Friends". */
    private static String clean(String s) {
        if (s == null) return null;
        return COUNT_SUFFIX.matcher(s).replaceAll("").trim();
    }
}

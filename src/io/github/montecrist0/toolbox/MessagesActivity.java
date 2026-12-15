package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.Notification;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.MimeTypeMap;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Saved messenger messages: the chats, what senders deleted, search, and how much space it all
 * takes. Same vivo Settings look as the main screen.
 */
public class MessagesActivity extends Activity {
    private enum Screen { MAIN, CHAT, DELETED }

    private static final Locale RU = new Locale("ru");
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final ExecutorService IMAGES = Executors.newFixedThreadPool(2);

    private Ui ui;
    private int red;
    private ScrollView scroll;
    private LinearLayout page;
    private GlassHeader header;
    private View back, more;
    private TextView headerTitle;
    private FrameLayout searchBar;
    private EditText search;
    private View searchClear;
    private int insetTop, insetBottom, insetIme;
    private Screen screen = Screen.MAIN;
    private String chatPkg, chatName;
    private String query = "";
    private boolean scrollToEnd;
    private final Map<String, Drawable> icons = new HashMap<>();
    private MediaPlayer player;
    private TextView playing;

    /** What the screen shows, loaded off the main thread. */
    private static final class Data {
        List<MsgStore.Chat> chats;
        List<MsgStore.Msg> deleted, found, messages;
        int total, deletedCount;
        long dbBytes, mediaBytes;
    }

    private Data data;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        red = ui.dark ? 0xFFFF6961 : 0xFFE5484D;
        getWindow().getDecorView().setBackgroundColor(ui.bg);
        if (Build.VERSION.SDK_INT >= 30) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(ui.dark ? 0 : light, light);
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(ui.bg);
        page = ui.column();
        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(page);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        header = new GlassHeader(ui, scroll, page);
        buildHeader();
        root.addView(header, new FrameLayout.LayoutParams(-1, ui.dp(80)));
        buildSearch(root);
        setContentView(root);
        test(getIntent().getStringExtra("test"));
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = insets.getInsets(WindowInsets.Type.systemBars());
                insetTop = i.top;
                insetBottom = i.bottom;
                insetIme = insets.getInsets(WindowInsets.Type.ime()).bottom;
            } else {
                insetTop = insets.getSystemWindowInsetTop();
                insetBottom = insets.getSystemWindowInsetBottom();
            }
            layoutChrome();
            return insets;
        });
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> updateGlass());
    }

    // adb test hook (through MainActivity: --es msg_test ...): post|delete|edit|placeholder|off.
    // Only Toolbox's own test notification and its test chat are touched.
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        test(intent.getStringExtra("test"));
    }

    private void test(String what) {
        if (what == null) return;
        android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
        if ("off".equals(what)) {
            nm.cancel(4242);
            MsgStore.testMode = false;
            WORKER.execute(() -> {
                MsgStore.get(this).deleteChat("io.github.montecrist0.toolbox", "Аня");
            });
            load();
            return;
        }
        MsgStore.testMode = true;
        nm.createNotificationChannel(new android.app.NotificationChannel("test_msgs", "Тест",
                android.app.NotificationManager.IMPORTANCE_LOW));
        long t = MsgStore.prefs(this).getLong("test_t", 0);
        if ("post".equals(what) || t == 0) {
            t = System.currentTimeMillis() - 60_000;
            MsgStore.prefs(this).edit().putLong("test_t", t).apply();
        }
        android.app.Person me = new android.app.Person.Builder().setName("Я").build();
        android.app.Person ann = new android.app.Person.Builder().setName("Аня").build();
        Notification.MessagingStyle st = new Notification.MessagingStyle(me);
        String[] texts = {"Привет! Завтра в 10?", "Вот мой новый номер: 069 123 456", "Ок, договорились"};
        for (int i = 0; i < 3; i++) {
            if (i == 1 && !"post".equals(what) && !"retime".equals(what)) continue; // the second one gets "deleted"
            String text = texts[i];
            if (i == 2 && "edit".equals(what)) text = "Ок, но лучше в 11";
            long at = t + i * 1000 + (i == 2 && "retime".equals(what) ? 6000 : 0);
            if (i == 1 && "retime".equals(what)) continue;
            st.addMessage(text, at, ann);
        }
        if ("placeholder".equals(what)) {
            st = new Notification.MessagingStyle(me);
            st.addMessage("This message was deleted", t, ann);
            st.addMessage(texts[2], t + 2000, ann);
        }
        nm.notify(4242, new Notification.Builder(this, "test_msgs")
                .setSmallIcon(Res.drawable(this, "ic_tile"))
                .setStyle(st)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .build());
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (MsgListener.enabled(this) && !MsgStore.prefs(this).contains("enabled_at")) {
            MsgStore.prefs(this).edit().putLong("enabled_at", System.currentTimeMillis()).apply();
        }
        MsgListener.rebind(this);
        load();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MsgStore.onChange = () -> runOnUiThread(() -> {
            if (player == null) load(); // don't rebuild under a playing voice message
        });
    }

    @Override
    protected void onStop() {
        super.onStop();
        MsgStore.onChange = null;
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopPlayer();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (screen != Screen.MAIN) show(Screen.MAIN);
        else if (!query.isEmpty()) search.setText("");
        else super.onBackPressed();
    }

    private void show(Screen s) {
        stopPlayer();
        if (s != Screen.MAIN) hideKeyboard();
        screen = s;
        data = null;
        scrollToEnd = s == Screen.CHAT;
        render();
        scroll.scrollTo(0, 0);
        load();
    }

    private void openChat(String pkg, String chat) {
        chatPkg = pkg;
        chatName = chat;
        show(Screen.CHAT);
    }

    /** Reads what the current screen needs, then draws it. */
    private void load() {
        final Screen s = screen;
        final String q = query.trim(), pkg = chatPkg, chat = chatName;
        WORKER.execute(() -> {
            MsgStore st = MsgStore.get(this);
            Data d = new Data();
            if (s == Screen.CHAT) {
                d.messages = st.chatMessages(pkg, chat);
            } else if (s == Screen.DELETED) {
                d.deleted = st.deleted(500);
            } else if (!q.isEmpty()) {
                d.found = st.search(q, 200);
            } else {
                d.chats = st.chats();
                d.deleted = st.deleted(3);
                d.total = st.count(null);
                d.deletedCount = st.count("state=" + MsgStore.DELETED);
                d.dbBytes = st.dbBytes();
                d.mediaBytes = st.mediaBytes();
            }
            runOnUiThread(() -> {
                if (screen != s || isFinishing()) return;
                if (s == Screen.MAIN && !q.equals(query.trim())) return;
                data = d;
                render();
            });
        });
    }

    private void render() {
        int y = scroll.getScrollY();
        page.removeAllViews();
        switch (screen) {
            case CHAT: renderChat(); break;
            case DELETED: renderDeleted(); break;
            default: renderMain(); break;
        }
        layoutChrome();
        scroll.post(() -> {
            if (scrollToEnd && screen == Screen.CHAT && data != null) {
                scroll.fullScroll(View.FOCUS_DOWN);
                scrollToEnd = false;
            } else {
                scroll.scrollTo(0, y);
            }
            updateGlass();
        });
    }

    // ---- main ---------------------------------------------------------------------------

    private void renderMain() {
        boolean switchOn = MsgListener.on(this);
        boolean on = switchOn && MsgListener.enabled(this);
        boolean files = MediaSaver.canRead();
        String status;
        if (!switchOn) status = "Выключено · сохранённое остаётся";
        else if (!on) status = "Нужен доступ к уведомлениям";
        else if (data == null || data.chats == null) status = " ";
        else status = data.total == 0 ? "Включено · ждём первых сообщений"
                : "Сохранено " + plural(data.total, "сообщение", "сообщения", "сообщений")
                + (data.deletedCount > 0 ? " · удалено " + data.deletedCount : "");
        TextView st = ui.label(status, 15, on ? ui.sub : ui.amber, false);
        LinearLayout.LayoutParams sp = Ui.matchWrap(0);
        sp.leftMargin = ui.dp(6);
        page.addView(st, sp);

        ui.footnote(page, "Toolbox сохраняет входящие сообщения из уведомлений мессенджеров. Если собеседник "
                + "удалит или изменит сообщение, здесь останется исходный текст, а удалённое будет обведено красным.");
        LinearLayout top = ui.card(page, 16);
        VivoSwitch sw = new VivoSwitch(ui, switchOn);
        sw.setListener(v -> WORKER.execute(() -> {
            MsgListener.setOn(this, v);
            runOnUiThread(this::render);
        }));
        ui.addRow(top, ui.row(null, 0, "Сохранять сообщения", null, 0, sw, false), null);
        if (switchOn && (!MsgListener.enabled(this) || !files)) {
            ui.section(page, "Включение");
            LinearLayout card = ui.card(page, 0);
            if (!MsgListener.enabled(this)) {
                ui.addRow(card, ui.row(null, 0, "Доступ к уведомлениям",
                        "Так Toolbox видит новые сообщения", ui.sub,
                        ui.value("Включить", ui.accent), true), v -> openListenerSettings());
            }
            if (!files) {
                ui.addRow(card, ui.row(null, 0, "Фото и голосовые",
                        "Доступ к файлам, чтобы сохранять копии", ui.sub,
                        ui.value("Разрешить", ui.accent), true), v -> openFilesSettings());
            }
            if (!MsgListener.enabled(this)) {
                ui.footnote(page, "Если переключатель не нажимается: Настройки → Приложения → Origin Toolbox → ⋮ → "
                        + "«Разрешить ограниченные настройки», и снова сюда.");
            }
        }
        if (data == null) return;

        if (data.found != null) {
            ui.section(page, data.found.isEmpty() ? "Ничего не найдено" : "Найдено");
            if (!data.found.isEmpty()) messageRows(ui.card(page, 0), data.found, true);
            return;
        }

        if (!data.deleted.isEmpty()) {
            ui.section(page, "Удалённые");
            LinearLayout card = ui.card(page, 0);
            messageRows(card, data.deleted, true);
            Ui.Row all = ui.row(null, 0, "Все удалённые", null, 0,
                    ui.value(String.valueOf(data.deletedCount), ui.value), true);
            all.title.setTextColor(ui.accent);
            ui.addRow(card, all, v -> show(Screen.DELETED));
        }

        ui.section(page, "Чаты");
        if (data.chats.isEmpty()) {
            ui.footnote(page, on ? "Пока пусто. Сообщения появятся здесь, как только придут."
                    : "Включите доступ к уведомлениям, и сообщения начнут сохраняться.");
        } else {
            LinearLayout card = ui.card(page, 0);
            for (MsgStore.Chat ch : data.chats) {
                String last = (ch.lastMine ? "Вы: " : ch.lastSender != null ? ch.lastSender + ": " : "")
                        + oneLine(ch.lastText);
                Ui.Row r = ui.row(appIcon(ch.pkg), 40, ch.chat, last, ui.sub,
                        ui.value(ch.deleted > 0 ? "удалено " + ch.deleted : shortTime(ch.lastTime),
                                ch.deleted > 0 ? red : ui.value), false);
                tight(r);
                ui.addRow(card, r, v -> openChat(ch.pkg, ch.chat));
            }
        }

        ui.section(page, "Память");
        LinearLayout mem = ui.card(page, 0);
        ui.addRow(mem, ui.row(null, 0, "Занято", "Сообщения " + size(data.dbBytes) + " · файлы "
                + size(data.mediaBytes), ui.sub, ui.value(size(data.dbBytes + data.mediaBytes), ui.value),
                false), null);
        ui.addRow(mem, ui.row(null, 0, "Хранить", null, 0, ui.value(keepLabel(MsgStore.keepDays(this)),
                ui.value), true), v -> pickKeep());
        VivoSwitch video = new VivoSwitch(ui, MediaSaver.saveVideo(this));
        video.setListener(v -> MsgStore.prefs(this).edit().putBoolean("save_video", v).apply());
        ui.addRow(mem, ui.row(null, 0, "Сохранять видео", "До 30 МБ", ui.sub, video, false), null);
        Ui.Row clear = ui.row(null, 0, "Очистить всё", null, 0, null, false);
        clear.title.setTextColor(red);
        ui.addRow(mem, clear, v -> confirmClear());
        ui.footnote(page, "Всё хранится только на этом телефоне. Копии фото и голосовых "
                + "удаляются через 3 дня, если сообщение не удалили, поэтому место почти не занимают.");
        ui.footnote(page, "Видно то, что пришло уведомлением: если чат был открыт или звук выключен "
                + "без уведомлений, сообщения не будет. Голосовые и фото сохраняются из WhatsApp, "
                + "фото из Telegram и Viber — если там включено сохранение в галерею.");
    }

    /** Rows of single messages (deleted list, search results): tap opens the chat. */
    private void messageRows(LinearLayout card, List<MsgStore.Msg> list, boolean withChat) {
        for (MsgStore.Msg m : list) {
            String who = m.mine ? "Вы" : m.sender;
            String title = withChat ? m.chat + (who != null ? " · " + who : "") : (who != null ? who : m.chat);
            String text = oneLine(m.text);
            Ui.Row r = ui.row(appIcon(m.pkg), 32, title, text, m.state == MsgStore.DELETED ? ui.text : ui.sub,
                    ui.value(shortTime(m.time), ui.value), false);
            tight(r);
            r.title.setTextSize(14);
            r.title.setTextColor(ui.sub);
            r.subtitle.setTextSize(16);
            r.subtitle.setMaxLines(3);
            ui.addRow(card, r, v -> openChat(m.pkg, m.chat));
        }
    }

    private void tight(Ui.Row r) {
        r.title.setSingleLine(true);
        r.title.setEllipsize(TextUtils.TruncateAt.END);
        if (r.subtitle != null) {
            r.subtitle.setMaxLines(1);
            r.subtitle.setEllipsize(TextUtils.TruncateAt.END);
        }
        r.view.setPadding(ui.dp(16), ui.dp(10), ui.dp(18), ui.dp(10));
    }

    // ---- deleted --------------------------------------------------------------------------

    private void renderDeleted() {
        if (data == null) return;
        if (data.deleted.isEmpty()) {
            ui.footnote(page, "Удалённых сообщений пока нет.");
            return;
        }
        String day = null;
        LinearLayout card = null;
        for (MsgStore.Msg m : data.deleted) {
            String d = dayLabel(m.time);
            if (!d.equals(day)) {
                day = d;
                ui.section(page, d);
                card = ui.card(page, 0);
            }
            messageRows(card, java.util.Collections.singletonList(m), true);
        }
    }

    // ---- chat -----------------------------------------------------------------------------

    private void renderChat() {
        if (data == null) return;
        String day = null;
        boolean group = false;
        for (MsgStore.Msg m : data.messages) if (m.sender != null) group = true;
        for (MsgStore.Msg m : data.messages) {
            String d = dayLabel(m.time);
            if (!d.equals(day)) {
                day = d;
                TextView dl = ui.label(d, 13, ui.section, false);
                dl.setGravity(Gravity.CENTER);
                page.addView(dl, Ui.matchWrap(ui.dp(page.getChildCount() == 0 ? 4 : 18)));
            }
            page.addView(bubble(m, group));
        }
    }

    private void confirmDeleteChat() {
        new AlertDialog.Builder(this)
                .setTitle("Удалить переписку?")
                .setMessage("Сохранённые сообщения этого чата удалятся из Toolbox. В самом мессенджере ничего не изменится.")
                .setPositiveButton("Удалить", (dl, w) -> WORKER.execute(() -> {
                    MsgStore.get(this).deleteChat(chatPkg, chatName);
                    runOnUiThread(() -> show(Screen.MAIN));
                }))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private View bubble(MsgStore.Msg m, boolean group) {
        LinearLayout line = ui.row();
        line.setGravity(m.mine ? Gravity.END : Gravity.START);
        LinearLayout b = ui.column();
        b.setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(7));
        GradientDrawable bg = Ui.rounded(m.mine ? ui.accentTrack : ui.card, ui.dp(20));
        if (m.state == MsgStore.DELETED) bg.setStroke(ui.dp(1.5f), red);
        b.setBackground(bg);

        if (m.state == MsgStore.DELETED) {
            b.addView(ui.medium("Удалено отправителем", 12, red));
        }
        if (group && !m.mine && m.sender != null) {
            b.addView(ui.medium(m.sender, 13, ui.accent));
        }
        View media = mediaView(m);
        if (media != null) {
            LinearLayout.LayoutParams mp = Ui.matchWrap(ui.dp(4));
            mp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            b.addView(media, mp);
        }
        boolean placeholder = media != null && m.kind != null && m.text.length() < 40;
        if (!placeholder || m.file == null) {
            TextView t = ui.label(m.text, 16, ui.text, false);
            t.setTextIsSelectable(false);
            b.addView(t, new LinearLayout.LayoutParams(-2, -2));
        }
        if (m.state == MsgStore.EDITED && m.old != null) {
            TextView o = ui.label(m.old, 14, ui.sub, false);
            o.setPaintFlags(o.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(-2, -2);
            op.topMargin = ui.dp(4);
            b.addView(o, op);
        }
        String meta = (m.state == MsgStore.EDITED ? "изменено · " : "")
                + new SimpleDateFormat("HH:mm", RU).format(new Date(m.time));
        TextView time = ui.label(meta, 12, ui.sub, false);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-2, -2);
        tp.gravity = Gravity.END;
        tp.topMargin = ui.dp(2);
        b.addView(time, tp);
        b.setOnLongClickListener(v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("message", m.text));
            toast("Текст скопирован");
            return true;
        });

        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        line.addView(b, bp);
        // Bubbles leave a margin on the other side, like a chat.
        b.setMinimumWidth(ui.dp(72));
        line.setPadding(m.mine ? ui.dp(48) : 0, 0, m.mine ? 0 : ui.dp(48), 0);
        LinearLayout.LayoutParams lp = Ui.matchWrap(ui.dp(6));
        line.setLayoutParams(lp);
        return line;
    }

    /** A photo, a voice message player, or a button that opens a video or file. */
    private View mediaView(MsgStore.Msg m) {
        if (m.media == 0) {
            if (m.kind == null || m.mine) return null;
            boolean tg = m.pkg.startsWith("org.telegram") || m.pkg.equals("com.radolyn.ayugram");
            boolean wa = m.pkg.startsWith("com.whatsapp");
            String why = wa ? null
                    : tg && (MsgStore.VIDEO.equals(m.kind) || MsgStore.VOICE.equals(m.kind))
                    ? "Сам файл не сохранить: Telegram держит голосовые и кружочки у себя"
                    : m.pkg.equals("com.instagram.android") || m.pkg.equals("com.viber.voip")
                    ? "Сам файл не сохранить: приложение держит его у себя" : null;
            return why == null ? null : ui.label(why, 13, ui.sub, false);
        }
        if (m.file == null) {
            return m.fileGone ? ui.label("Файл удалён, копии нет", 14, ui.sub, false) : null;
        }
        String kind = m.fileKind != null ? m.fileKind : m.kind;
        File f = new File(m.file);
        if (MsgStore.IMAGE.equals(kind)) {
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setMaxWidth(ui.dp(240));
            iv.setMaxHeight(ui.dp(320));
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setClipToOutline(true);
            iv.setBackground(Ui.rounded(ui.line, ui.dp(14)));
            iv.setMinimumWidth(ui.dp(120));
            iv.setMinimumHeight(ui.dp(90));
            IMAGES.execute(() -> {
                Bitmap bm = decode(f, ui.dp(480));
                runOnUiThread(() -> {
                    if (bm != null) iv.setImageBitmap(bm);
                });
            });
            iv.setOnClickListener(v -> viewImage(f));
            return iv;
        }
        if (MsgStore.VOICE.equals(kind) || MsgStore.AUDIO.equals(kind)) {
            TextView t = ui.medium("▶  " + (MsgStore.VOICE.equals(kind) ? "Голосовое" : "Аудио")
                    + duration(f), 15, ui.accent);
            t.setPadding(ui.dp(12), ui.dp(8), ui.dp(16), ui.dp(8));
            t.setBackground(ui.ripple(Ui.rounded(ui.dark ? 0x22FFFFFF : 0x11000000, ui.dp(16))));
            t.setOnClickListener(v -> play(f, t, kind));
            return t;
        }
        TextView t = ui.medium((MsgStore.VIDEO.equals(kind) ? "▶  Открыть видео" : "📄  Открыть файл"), 15, ui.accent);
        t.setPadding(ui.dp(12), ui.dp(8), ui.dp(16), ui.dp(8));
        t.setBackground(ui.ripple(Ui.rounded(ui.dark ? 0x22FFFFFF : 0x11000000, ui.dp(16))));
        t.setOnClickListener(v -> openFile(f));
        return t;
    }

    private static Bitmap decode(File f, int max) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        int s = 1;
        while (o.outWidth / (s * 2) >= max || o.outHeight / (s * 2) >= max) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    private void viewImage(File f) {
        Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        iv.setBackgroundColor(0xFF000000);
        IMAGES.execute(() -> {
            Bitmap bm = decode(f, 2048);
            runOnUiThread(() -> iv.setImageBitmap(bm));
        });
        iv.setOnClickListener(v -> d.dismiss());
        d.setContentView(iv);
        d.show();
    }

    private String duration(File f) {
        try {
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            r.setDataSource(f.getPath());
            String ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            r.release();
            long s = Long.parseLong(ms) / 1000;
            return String.format(RU, " · %d:%02d", s / 60, s % 60);
        } catch (Exception e) {
            return "";
        }
    }

    private void play(File f, TextView t, String kind) {
        if (player != null && playing == t) {
            stopPlayer();
            return;
        }
        stopPlayer();
        try {
            player = new MediaPlayer();
            player.setDataSource(f.getPath());
            player.setOnCompletionListener(mp -> stopPlayer());
            player.prepare();
            player.start();
            playing = t;
            t.setText(t.getText().toString().replace("▶", "❚❚"));
        } catch (Exception e) {
            stopPlayer();
            toast("Не получилось воспроизвести");
        }
    }

    private void stopPlayer() {
        if (player != null) {
            try {
                player.release();
            } catch (Exception ignored) {
            }
            player = null;
        }
        if (playing != null) {
            playing.setText(playing.getText().toString().replace("❚❚", "▶"));
            playing = null;
        }
    }

    private void openFile(File f) {
        String ext = MimeTypeMap.getFileExtensionFromUrl(Uri.fromFile(f).toString());
        String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext == null ? "" : ext.toLowerCase(RU));
        Intent i = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(FilesProvider.uri(this, f), type != null ? type : "*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(i);
        } catch (Exception e) {
            toast("Нечем открыть этот файл");
        }
    }

    // ---- actions --------------------------------------------------------------------------

    private void openListenerSettings() {
        ComponentName cn = new ComponentName(this, MsgListener.class);
        try {
            startActivity(new Intent("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS")
                    .putExtra("android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME", cn.flattenToString()));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        }
    }

    private void openFilesSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        }
    }

    private static final int[] KEEP = {7, 30, 90, 0};

    private static String keepLabel(int days) {
        switch (days) {
            case 7: return "Неделю";
            case 30: return "Месяц";
            case 90: return "3 месяца";
            default: return "Всегда";
        }
    }

    private void pickKeep() {
        String[] names = new String[KEEP.length];
        int cur = 0;
        for (int i = 0; i < KEEP.length; i++) {
            names[i] = keepLabel(KEEP[i]);
            if (KEEP[i] == MsgStore.keepDays(this)) cur = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Хранить сообщения")
                .setSingleChoiceItems(names, cur, (d, w) -> {
                    MsgStore.prefs(this).edit().putInt("keep_days", KEEP[w]).apply();
                    d.dismiss();
                    WORKER.execute(() -> MsgStore.get(this).tidy());
                    load();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void confirmClear() {
        new AlertDialog.Builder(this)
                .setMessage("Удалить все сохранённые сообщения, фото и голосовые? Вернуть их не получится.")
                .setPositiveButton("Очистить", (d, w) -> WORKER.execute(() -> {
                    MsgStore.get(this).clearAll();
                    runOnUiThread(this::load);
                }))
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ---- chrome ---------------------------------------------------------------------------

    private void buildHeader() {
        LinearLayout bar = ui.row();
        FrameLayout b = new FrameLayout(this);
        b.setBackground(ui.ripple(ui.glass(ui.dp(22))));
        View chev = new View(this);
        chev.setBackground(ui.new Chevron(ui.heading, true));
        b.addView(chev, new FrameLayout.LayoutParams(-1, -1));
        b.setOnClickListener(v -> onBackPressed());
        b.setContentDescription("Назад");
        if (Build.VERSION.SDK_INT >= 28 && !ui.dark) b.setElevation(ui.dp(1));
        back = b;
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44));
        bp.rightMargin = ui.dp(14);
        bar.addView(b, bp);
        headerTitle = ui.label("", 20, ui.heading, true);
        headerTitle.setSingleLine(true);
        headerTitle.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(headerTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView dots = ui.label("⋮", 24, ui.heading, true);
        dots.setGravity(Gravity.CENTER);
        dots.setBackground(ui.ripple(ui.glass(ui.dp(22))));
        dots.setContentDescription("Ещё");
        dots.setOnClickListener(v -> {
            android.widget.PopupMenu pm = new android.widget.PopupMenu(this, v);
            pm.getMenu().add("Удалить переписку");
            pm.setOnMenuItemClickListener(item -> {
                confirmDeleteChat();
                return true;
            });
            pm.show();
        });
        more = dots;
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44));
        mp.leftMargin = ui.dp(12);
        bar.addView(dots, mp);
        bar.setPadding(ui.dp(22), 0, ui.dp(22), 0);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, ui.dp(44), Gravity.BOTTOM);
        p.bottomMargin = ui.dp(14 + GlassHeader.FADE_DP);
        header.addView(bar, p);
    }

    private void buildSearch(FrameLayout root) {
        searchBar = new FrameLayout(this);
        searchBar.setBackground(Ui.rounded(ui.dark ? 0xFF3B3B3B : 0xFFFFFFFF, ui.dp(26)));
        if (Build.VERSION.SDK_INT >= 28) searchBar.setElevation(ui.dp(ui.dark ? 0 : 3));
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(18), 0, ui.dp(8), 0);
        View mag = new View(this);
        mag.setBackground(ui.new Magnifier(ui.sub));
        row.addView(mag, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        search = new EditText(this);
        search.setBackground(null);
        search.setHint("Поиск по сообщениям");
        search.setHintTextColor(ui.sub);
        search.setTextColor(ui.text);
        search.setTextSize(17);
        search.setSingleLine(true);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setPadding(ui.dp(10), 0, ui.dp(4), 0);
        search.setOnEditorActionListener((v, id, e) -> {
            hideKeyboard();
            return true;
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                query = e.toString();
                searchClear.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                load();
            }
        });
        row.addView(search, new LinearLayout.LayoutParams(0, -1, 1));
        TextView clear = ui.label("✕", 16, ui.sub, false);
        clear.setGravity(Gravity.CENTER);
        clear.setBackground(ui.ripple(null));
        clear.setOnClickListener(v -> search.setText(""));
        clear.setContentDescription("Очистить");
        clear.setVisibility(View.GONE);
        searchClear = clear;
        row.addView(clear, new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)));
        searchBar.addView(row, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, ui.dp(52), Gravity.BOTTOM);
        lp.leftMargin = ui.dp(20);
        lp.rightMargin = ui.dp(20);
        root.addView(searchBar, lp);
    }

    private void hideKeyboard() {
        InputMethodManager im = getSystemService(InputMethodManager.class);
        if (im != null) im.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    private int headerHeight() {
        return insetTop + ui.dp(72 + GlassHeader.FADE_DP);
    }

    private void layoutChrome() {
        ViewGroup.LayoutParams hp = header.getLayoutParams();
        if (hp.height != headerHeight()) {
            hp.height = headerHeight();
            header.setLayoutParams(hp);
        }
        boolean main = screen == Screen.MAIN;
        more.setVisibility(screen == Screen.CHAT ? View.VISIBLE : View.GONE);
        headerTitle.setText(main ? "Сообщения" : screen == Screen.DELETED ? "Удалённые" : chatName);
        int top = headerHeight() - ui.dp(GlassHeader.FADE_DP - 4);
        boolean searchOn = main && (MsgListener.enabled(this) || data != null && data.chats != null && !data.chats.isEmpty());
        searchBar.setVisibility(searchOn ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) searchBar.getLayoutParams();
        int sb = Math.max(insetBottom, insetIme) + ui.dp(12);
        if (sp.bottomMargin != sb) {
            sp.bottomMargin = sb;
            searchBar.setLayoutParams(sp);
        }
        page.setPadding(ui.dp(screen == Screen.CHAT ? 16 : 24), top, ui.dp(screen == Screen.CHAT ? 16 : 24),
                searchOn ? Math.max(insetBottom, insetIme) + ui.dp(84) : insetBottom + ui.dp(36));
        updateGlass();
    }

    private void updateGlass() {
        int y = scroll.getScrollY();
        back.invalidate();
        header.setGlass(y / (float) ui.dp(16));
    }

    // ---- small helpers ----------------------------------------------------------------------

    private Drawable appIcon(String pkg) {
        Drawable d = icons.get(pkg);
        if (d == null) {
            try {
                d = getPackageManager().getApplicationIcon(pkg);
            } catch (Exception e) {
                d = getDrawable(Res.drawable(this, "ic_messages"));
            }
            icons.put(pkg, d);
        }
        return d;
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replace('\n', ' ');
    }

    private static String shortTime(long t) {
        Calendar now = Calendar.getInstance(), c = Calendar.getInstance();
        c.setTimeInMillis(t);
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR) && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR)) {
            return new SimpleDateFormat("HH:mm", RU).format(new Date(t));
        }
        return new SimpleDateFormat("d MMM", RU).format(new Date(t)).replace(".", "");
    }

    private static String dayLabel(long t) {
        Calendar now = Calendar.getInstance(), c = Calendar.getInstance();
        c.setTimeInMillis(t);
        int diff = (now.get(Calendar.YEAR) - c.get(Calendar.YEAR)) * 366
                + now.get(Calendar.DAY_OF_YEAR) - c.get(Calendar.DAY_OF_YEAR);
        if (diff == 0) return "Сегодня";
        if (diff == 1) return "Вчера";
        String f = now.get(Calendar.YEAR) == c.get(Calendar.YEAR) ? "d MMMM" : "d MMMM yyyy";
        return new SimpleDateFormat(f, RU).format(new Date(t));
    }

    private static String size(long bytes) {
        if (bytes < 1024 * 1024) return Math.max(1, bytes / 1024) + " КБ";
        return String.format(RU, "%.1f МБ", bytes / 1048576.0);
    }

    private static String plural(int n, String one, String few, String many) {
        int m10 = n % 10, m100 = n % 100;
        String w = m10 == 1 && m100 != 11 ? one
                : m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14) ? few : many;
        return n + " " + w;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }
}

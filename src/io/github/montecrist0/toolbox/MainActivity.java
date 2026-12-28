package io.github.montecrist0.toolbox;

import android.app.Activity;
import android.app.AlertDialog;
import android.provider.Settings;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The only screen of the app, in the style of vivo Settings: a big title, grouped cards of rows,
 * and a frosted header that the page scrolls under. Sub-pages (setup, history, update report,
 * app picker) are drawn into the same window.
 */
public class MainActivity extends Activity {
    /** Set by the hint notification's button: open the assistant picker right away. */
    static final String EXTRA_OPEN_PICKER = "open_picker";
    /** Set by the double-press notifications: "power_vivo" or "power_pick". */
    static final String EXTRA_FIX = "fix_what";

    private enum Screen { HOME, SETUP, HISTORY, REPORT, APPS, SPEED, AI, POWER, ADS, NOTIF, ICON, SECONDS, ABOUT, SETTINGS }


    /** One worker thread, so checks run in the order they were asked for. */
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();
    private static final Locale RU = new Locale("ru");

    private Ui ui;
    private ScrollView scroll;
    private LinearLayout page;
    private GlassHeader header;
    private View back;
    /** Home's settings button, top right. */
    private View gear;
    /** Home's two tabs: 0 features, 1 tiles for the shade. Kept across renders so it can animate. */
    private GlassTabs tabs;
    private int homeTab;
    private TextView headerTitle;
    private View bigTitle;
    /** Home's large title, drawn over the header so it can shrink into it while scrolling. */
    private TextView homeTitle;
    private long resumedAt;
    private final long startedAt = SystemClock.elapsedRealtime();
    private int insetTop, insetBottom, insetIme;
    /** The app picker's floating search bar (vivo puts search in a glass pill at the bottom). */
    private FrameLayout searchBar;
    private EditText search;
    private View searchClear;
    private LinearLayout appsList;
    private String query = "";
    private Screen screen = Screen.HOME;
    /** Apps the double press can open, loaded once in the background; null until then. */
    private volatile List<AppItem> apps;
    private Drawable googleIcon;

    private static final class AppItem {
        final String pkg;
        final String label;
        final Drawable icon;

        AppItem(String pkg, String label, Drawable icon) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
        }
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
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
        homeTitle = ui.label("Origin Toolbox", 33, ui.heading, true);
        homeTitle.setPivotX(0);
        homeTitle.setPivotY(0);
        homeTitle.setAlpha(0);
        root.addView(homeTitle, new FrameLayout.LayoutParams(-2, -2));
        buildSearch(root);
        tabs = new GlassTabs(ui, scroll, page, new String[]{"Функции", "Плитки"},
                new int[]{Res.drawable(this, "ic_tab_features"), Res.drawable(this, "ic_tab_tiles")}, homeTab);
        tabs.setListener(i -> {
            homeTab = i;
            render();
            scroll.post(() -> {
                scroll.scrollTo(0, 0);
                updateGlass();
            });
        });
        root.addView(tabs, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
        setContentView(root);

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

        Checks.schedule(this);
        // First launch: walk through setup before anything else.
        if (!Setup.prefs(this).getBoolean("seen_setup", false) && Setup.remaining(this) > 0) {
            screen = Screen.SETUP;
        }
        Setup.prefs(this).edit().putBoolean("seen_setup", true).apply();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    // adb test hooks (use -f 0x24000000 when the app is already open):
    //   --ez fix true              repair the assistant now (needs the permission)
    //   --ez simulate_update true  treat the next settings check as the first after an OTA
    //   --ez reset_watch true      forget the settings snapshot
    //   --ez hint_update true      hint mode: pretend the system was just updated
    private void handleIntent(Intent intent) {
        boolean fix = intent.getBooleanExtra("fix", false);
        boolean simulate = intent.getBooleanExtra("simulate_update", false);
        boolean reset = intent.getBooleanExtra("reset_watch", false);
        boolean hintUpdate = intent.getBooleanExtra("hint_update", false);
        boolean picker = intent.getBooleanExtra(EXTRA_OPEN_PICKER, false);
        String fixWhat = intent.getStringExtra(EXTRA_FIX);
        String tileMode = intent.getStringExtra("tile_mode");
        if (tileMode != null) {
            intent.removeExtra("tile_mode");
            Setup.prefs(this).edit().putString("tile_mode", tileMode).apply(); // "activity" = old way
        }
        for (String k : new String[]{"fix", "simulate_update", "reset_watch", "hint_update",
                EXTRA_OPEN_PICKER, EXTRA_FIX}) {
            intent.removeExtra(k);
        }
        if (reset) background(() -> SettingsWatch.reset(this));
        if (fix) background(() -> AssistantGuard.run(this, "вручную", true));
        if (simulate) background(() -> SettingsWatch.check(this, true));
        if (hintUpdate) background(() -> {
            AssistantHint.simulateUpdate(this);
            AssistantHint.check(this, "проверка как после обновления");
        });
        if (picker) AssistantHint.openPicker(this, true);
        if ("power_vivo".equals(fixWhat)) explainVivoSwitch();
        if ("power_pick".equals(fixWhat)) explainPicker();
        if ("adblock".equals(fixWhat)) explainAdBlockManual();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumedAt = SystemClock.elapsedRealtime();
        if (AssistantHint.justFixed) {
            AssistantHint.justFixed = false;
            toast("Готово, Circle to Search снова работает");
        }
        // Back from the picker: the watch is no longer needed (the app isn't frozen in front).
        if (SystemClock.elapsedRealtime() - AssistantHint.pickerOpenedAt > 2000) {
            PickerWatch.stop(this);
        }
        render();
        // Take a settings snapshot right away, so an update is noticed even before the
        // first hourly check.
        background(() -> {
            PowerCamera.check(this, "проверка");
            SettingsWatch.check(this, false);
            Setup.prefs(this).edit().putLong("last_check", System.currentTimeMillis()).apply();
        });
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        render();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (screen != Screen.HOME) {
            show(parentOf(screen));
        } else {
            super.onBackPressed();
        }
    }

    void refresh() {
        runOnUiThread(this::render);
    }

    private void background(Runnable work) {
        WORKER.execute(() -> {
            work.run();
            runOnUiThread(this::render);
        });
    }

    private void show(Screen s) {
        if (screen == Screen.APPS && s != Screen.APPS) resetSearch();
        screen = s;
        render();
        // render() puts the old scroll position back in a post; a new screen starts at the top
        scroll.post(() -> {
            scroll.scrollTo(0, 0);
            updateGlass();
        });
    }

    private void render() {
        if (isFinishing()) return;
        int y = scroll.getScrollY();
        page.removeAllViews();
        bigTitle = null;
        switch (screen) {
            case SETUP: renderSetup(); break;
            case HISTORY: renderHistory(); break;
            case REPORT: renderReport(); break;
            case APPS: renderApps(); break;
            case SPEED: renderSpeed(); break;
            case AI: renderAi(); break;
            case POWER: renderPower(); break;
            case ADS: renderAds(); break;
            case NOTIF: renderNotif(); break;
            case ICON: renderIcons(); break;
            case SECONDS: renderSeconds(); break;
            case SETTINGS: renderSettings(); break;
            case ABOUT: renderAbout(); break;
            default: renderHome(); break;
        }
        layoutChrome();
        scroll.post(() -> {
            scroll.scrollTo(0, y);
            updateGlass();
        });
    }

    // ---- chrome: glass header, back button, paddings ----------------------------------------

    private void buildHeader() {
        LinearLayout bar = ui.row();
        FrameLayout b = new FrameLayout(this);
        b.setBackground(ui.ripple(ui.glass(ui.dp(22))));
        View chev = new View(this);
        chev.setBackground(ui.new Chevron(ui.heading, true));
        b.addView(chev, new FrameLayout.LayoutParams(-1, -1));
        b.setOnClickListener(v -> show(parentOf(screen)));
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
        FrameLayout g = new FrameLayout(this);
        g.setBackground(ui.ripple(ui.glass(ui.dp(22))));
        ImageView gi = new ImageView(this);
        gi.setImageResource(Res.drawable(this, "ic_settings"));
        gi.setColorFilter(ui.heading);
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.CENTER);
        g.addView(gi, gp);
        g.setOnClickListener(v -> show(Screen.SETTINGS));
        g.setContentDescription("Настройки");
        if (Build.VERSION.SDK_INT >= 28 && !ui.dark) g.setElevation(ui.dp(1));
        gear = g;
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44));
        gl.leftMargin = ui.dp(14);
        bar.addView(g, gl);
        bar.setPadding(ui.dp(22), 0, ui.dp(22), 0);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, ui.dp(44), Gravity.BOTTOM);
        p.bottomMargin = ui.dp(6 + GlassHeader.FADE_DP);
        header.addView(bar, p);
    }

    private int headerHeight() {
        return insetTop + ui.dp(56 + GlassHeader.FADE_DP);
    }

    private void layoutChrome() {
        ViewGroup.LayoutParams hp = header.getLayoutParams();
        if (hp.height != headerHeight()) {
            hp.height = headerHeight();
            header.setLayoutParams(hp);
        }
        boolean home = screen == Screen.HOME;
        back.setVisibility(home ? View.GONE : View.VISIBLE);
        gear.setVisibility(home ? View.VISIBLE : View.GONE);
        headerTitle.setText(titleOf(screen));
        homeTitle.setVisibility(home ? View.VISIBLE : View.GONE);
        int top = home ? insetTop + ui.dp(56) : headerHeight() - ui.dp(GlassHeader.FADE_DP - 4);
        boolean apps = screen == Screen.APPS;
        searchBar.setVisibility(apps ? View.VISIBLE : View.GONE);
        tabs.setVisibility(home ? View.VISIBLE : View.GONE);
        FrameLayout.LayoutParams tp = (FrameLayout.LayoutParams) tabs.getLayoutParams();
        // The view keeps room around the bar for the swollen lens; place the bar itself.
        int bm = insetBottom + ui.dp(10) - tabs.marginY(), lm = ui.dp(16) - tabs.marginX();
        if (tp.bottomMargin != bm || tp.leftMargin != lm) {
            tp.bottomMargin = bm;
            tp.leftMargin = lm;
            tabs.setLayoutParams(tp);
        }
        FrameLayout.LayoutParams sp = (FrameLayout.LayoutParams) searchBar.getLayoutParams();
        int sb = Math.max(insetBottom, insetIme) + ui.dp(12);
        if (sp.bottomMargin != sb) {
            sp.bottomMargin = sb;
            searchBar.setLayoutParams(sp);
        }
        page.setPadding(ui.dp(24), top, ui.dp(24),
                (apps ? Math.max(insetBottom, insetIme) + ui.dp(84)
                        : insetBottom + ui.dp(home ? 100 : 36)));
        updateGlass();
    }

    private Screen parentOf(Screen s) {
        switch (s) {
            case APPS: return Screen.POWER;
            case ICON: case REPORT: case HISTORY: return Screen.SETTINGS;
            default: return Screen.HOME;
        }
    }

    private static String titleOf(Screen s) {
        switch (s) {
            case SETUP: return "Настройка";
            case HISTORY: return "История";
            case REPORT: return "Обновления системы";
            case APPS: return "Что открывать";
            case SPEED: return "Скорость анимации";
            case AI: return "AI";
            case POWER: return "Двойное нажатие";
            case ADS: return "Без рекламы";
            case NOTIF: return "История уведомлений";
            case ICON: return "Значок приложения";
            case SECONDS: return "Секунды в часах";
            case SETTINGS: return "Настройки";
            case ABOUT: return "О телефоне";
            default: return "Origin Toolbox";
        }
    }

    /** Glass shows once the page scrolls under the header; on home the small title fades in too. */
    private void updateGlass() {
        int y = scroll.getScrollY();
        if (back != null && back.getVisibility() == View.VISIBLE) back.invalidate();
        if (tabs != null && tabs.getVisibility() == View.VISIBLE) tabs.invalidate();
        if (screen == Screen.HOME) {
            // Large title: moves with the page and shrinks into the header, then stays there
            headerTitle.setAlpha(0);
            if (bigTitle != null && bigTitle.getHeight() > 0) {
                float h = bigTitle.getHeight();
                float cy0 = bigTitle.getTop() + h / 2f, cyT = insetTop + ui.dp(28);
                float range = Math.max(1, cy0 - cyT);
                float t = Math.max(0, Math.min(1, y / range));
                float sc = 1 + (20f / 33f - 1) * t;
                float x0 = bigTitle.getLeft(), x1 = ui.dp(22);
                homeTitle.setScaleX(sc);
                homeTitle.setScaleY(sc);
                homeTitle.setTranslationX(x0 + (x1 - x0) * t);
                homeTitle.setTranslationY(cy0 - Math.min(y, range) - h * sc / 2f);
                homeTitle.setAlpha(1);
            } else {
                homeTitle.setAlpha(0);
            }
            header.setGlass(Math.min(1, y / (float) ui.dp(24)));
        } else {
            headerTitle.setAlpha(1);
            header.setGlass(y / (float) ui.dp(16));
        }
    }

    // ---- home ---------------------------------------------------------------------------

    private void renderHome() {
        // Keeps the place; the visible large title is homeTitle, drawn over the header
        TextView title = ui.label("Origin Toolbox", 33, ui.heading, true);
        title.setVisibility(View.INVISIBLE);
        page.addView(title);
        bigTitle = title;

        if (homeTab == 1) {
            renderTiles();
            return;
        }

        boolean canWrite = Perms.canWriteSettings(this);
        int left = Setup.remaining(this);
        // Right after the app starts the system leaves the assistant setting empty for about a
        // second; don't show a false problem then, look again a little later.
        String in = AssistantGuard.interactor(this);
        boolean settling = (in == null || in.isEmpty())
                && SystemClock.elapsedRealtime() - startedAt < 6000;
        if (settling) {
            page.postDelayed(() -> { if (screen == Screen.HOME) render(); }, 1500);
            if (!Setup.isDone(this, Setup.STEPS[2])) left--;
        }
        boolean ctsProblem = left == 0 && !settling && ctsBroken();
        boolean holdProblem = Hold.needsAttention(this);
        PowerCamera.State power = PowerCamera.state(this);
        boolean attention = left > 0 || ctsProblem || holdProblem
                || power == PowerCamera.State.VIVO_OFF || power == PowerCamera.State.NOT_CHOSEN;

        if (attention) {
            TextView st = ui.label("Нужно ваше внимание", 15, ui.amber, false);
            LinearLayout.LayoutParams sp = Ui.matchWrap(ui.dp(4));
            sp.leftMargin = ui.dp(2);
            page.addView(st, sp);
        }

        // One row per feature: state on the right, its own screen behind the chevron
        ui.section(page, "Главное");
        LinearLayout main = ui.card(page, 0);
        String aiSub = left > 0 ? "Осталось " + plural(left, "шаг", "шага", "шагов") + " настройки"
                : ctsProblem ? "Circle to Search отключился после обновления"
                : holdProblem ? "Удержание нужно настроить" : null;
        ui.addRow(main, ui.row(googleIcon(), 36, "AI", aiSub, ui.amber,
                aiSub == null ? ui.value("Вкл", ui.value) : ui.value("Настроить", ui.accent), true),
                v -> show(Screen.AI));

        ui.section(page, "Управление");
        LinearLayout ctl = ui.card(page, 0);
        String pv;
        int pvColor = ui.value;
        switch (power) {
            case OFF: pv = "Выкл"; break;
            case VIVO_OFF: case NOT_CHOSEN: pv = "Настроить"; pvColor = ui.amber; break;
            default: pv = PowerCamera.targetLabel(this);
        }
        feature(ctl, targetIcon(), "Двойное нажатие", pv, pvColor, power != PowerCamera.State.OFF, Screen.POWER);
        float speedNow = SpeedUp.current(this);
        feature(ctl, getDrawable(Res.drawable(this, "ic_speedup")), "Скорость анимации",
                SpeedUp.label(speedNow), ui.value, speedNow < 0 || Math.abs(speedNow - 1f) > 0.01f, Screen.SPEED);
        if (ClockSeconds.available(this)) {
            boolean secOn = ClockSeconds.isOn(this);
            feature(ctl, getDrawable(Res.drawable(this, "ic_seconds")), "Секунды в часах",
                    secOn ? "Вкл" : "Выкл", ui.value, secOn, Screen.SECONDS);
        }

        ui.section(page, "Реклама и уведомления");
        LinearLayout quiet = ui.card(page, 0);
        boolean adOn = AdBlock.wanted(this), adPaused = AdBlock.paused(this);
        feature(quiet, getDrawable(Res.drawable(this, "ic_adblock")), "Без рекламы",
                adPaused ? "Пауза" : adOn ? "Вкл" : "Выкл", adPaused ? ui.amber : ui.value, adOn, Screen.ADS);
        boolean nhOn = NotifHistory.isOn(this);
        feature(quiet, getDrawable(Res.drawable(this, "ic_notif_history")), "История уведомлений",
                nhOn ? "Вкл" : "Выкл", ui.value, nhOn, Screen.NOTIF);

        ui.section(page, "Телефон");
        LinearLayout phone = ui.card(page, 0);
        feature(phone, getDrawable(Res.drawable(this, "ic_about")), "О телефоне", "", ui.value, true, Screen.ABOUT);

        TextView ver = ui.label("Origin Toolbox " + version(), 13, ui.section, false);
        ver.setGravity(Gravity.CENTER);
        page.addView(ver, Ui.matchWrap(ui.dp(28)));
        android.text.SpannableString by = new android.text.SpannableString("Developed by @monte_md");
        by.setSpan(new android.text.style.ForegroundColorSpan(ui.accent), 13, by.length(), 0);
        TextView dev = ui.label("", 13, ui.section, false);
        dev.setText(by);
        dev.setGravity(Gravity.CENTER);
        dev.setPadding(0, ui.dp(6), 0, ui.dp(6));
        dev.setBackground(ui.ripple(null));
        dev.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://t.me/monte_md")));
            } catch (Exception e) {
                toast("Telegram: @monte_md");
            }
        });
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-2, -2);
        dp.gravity = Gravity.CENTER_HORIZONTAL;
        dp.topMargin = ui.dp(2);
        page.addView(dev, dp);
    }

    /** A home row: icon, title, state on the right, chevron to the feature's own screen. */
    private void feature(LinearLayout card, Drawable icon, String title, String state, int stateColor,
                         boolean on, Screen to) {
        Ui.Row r = ui.addRow(card, ui.row(icon, 36, title, null, 0, ui.value(state, stateColor), true),
                v -> show(to));
        if (!on && r.icon != null) r.icon.setAlpha(0.4f);
    }

    /** The master switch at the top of a feature screen; the whole row toggles it, as in vivo Settings. */
    private Ui.Row masterSwitch(LinearLayout card, String title, String sub, int subColor,
                                boolean on, VivoSwitch.Listener l) {
        VivoSwitch sw = new VivoSwitch(ui, on);
        sw.setListener(l);
        return ui.addRow(card, ui.row(null, 0, title, sub, subColor, sw, false), v -> sw.performClick());
    }

    // ---- feature screens --------------------------------------------------------------------

    private boolean ctsBroken() {
        return Perms.canWriteSettings(this) ? AssistantGuard.needsFix(this)
                : AssistantHint.problem(this) != null;
    }

    /** Everything that opens Google's AI: Circle to Search and the two holds. */
    private void renderAi() {
        int left = Setup.remaining(this);
        ui.section(page, "Circle to Search");
        LinearLayout c = ui.card(page, 0);
        if (left > 0) {
            ui.addRow(c, ui.row(null, 0, "Настройка",
                    "Осталось " + plural(left, "шаг", "шага", "шагов"), ui.amber,
                    ui.value("Продолжить", ui.accent), true), v -> show(Screen.SETUP));
        } else if (ctsBroken()) {
            ui.addRow(c, ui.row(null, 0, "Circle to Search", "Отключился после обновления", ui.amber,
                    ui.value("Подключить", ui.accent), true), v -> {
                if (Perms.canWriteSettings(this)) {
                    background(() -> AssistantGuard.run(this, "вручную", true));
                } else {
                    explainReconnect();
                }
            });
        }
        if (Setup.isDone(this, Setup.STEPS[2])) {
            ui.addRow(c, accentRow("Попробовать"), v -> {
                String err = Cts.trigger(this);
                if (err != null) toast(err);
            });
        }
        renderHold();
    }

    private void renderPower() {
        PowerCamera.State power = PowerCamera.state(this);
        LinearLayout c = ui.card(page, 0);
        String sub = null;
        int subColor = ui.sub;
        if (power == PowerCamera.State.VIVO_OFF) { sub = "Выключено в настройках vivo"; subColor = ui.amber; }
        if (power == PowerCamera.State.NOT_CHOSEN) { sub = "Нужно выбрать Origin Toolbox"; subColor = ui.amber; }
        masterSwitch(c, "Двойное нажатие", sub, subColor, power != PowerCamera.State.OFF,
                on -> background(() -> {
                    PowerCamera.setEnabled(this, on);
                    PowerCamera.State s = PowerCamera.state(this);
                    if (s == PowerCamera.State.VIVO_OFF) runOnUiThread(this::explainVivoSwitch);
                    else if (s == PowerCamera.State.NOT_CHOSEN) runOnUiThread(this::explainPicker);
                }));
        if (power == PowerCamera.State.VIVO_OFF) {
            ui.addRow(c, accentRow("Включить в настройках vivo"), v -> explainVivoSwitch());
        } else if (power == PowerCamera.State.NOT_CHOSEN) {
            ui.addRow(c, accentRow("Выбрать Origin Toolbox"), v -> explainPicker());
        }
        ui.footnote(page, "Дважды нажмите кнопку питания – откроется то, что вы выбрали.");

        ui.section(page, "Что открывать");
        LinearLayout t = ui.card(page, 0);
        boolean camera = PowerCamera.target(this).isEmpty();
        ui.addRow(t, ui.row(targetIcon(), 36, PowerCamera.targetLabel(this),
                camera ? "Без разблокировки" : "После разблокировки", ui.sub, null, true),
                v -> show(Screen.APPS));
    }

    private void renderHold() {
        Hold.Vivo vivo = Hold.vivo(this);
        // Other makers' phones have no vivo assistant to replace
        if (vivo == Hold.Vivo.MISSING && !"vivo".equalsIgnoreCase(android.os.Build.MANUFACTURER)) return;

        ui.section(page, "Удержание");
        LinearLayout c = ui.card(page, 0);
        if (vivo == Hold.Vivo.MISSING) {
            if (getPackageManager().resolveActivity(Hold.vivoInstaller(), 0) == null) {
                ui.addRow(c, ui.row(null, 0, "Удержание", "Нужен ассистент vivo, "
                        + "а в этой прошивке его нет", ui.sub, null, false), null);
            } else {
                ui.addRow(c, ui.row(null, 0, "Удержание", "Нужен ассистент vivo", ui.amber,
                        ui.value("Установить", ui.accent), true), v -> explainVivoInstall());
            }
            return;
        }
        long shown = SystemClock.elapsedRealtime() - resumedAt;
        boolean paused = Hold.isPaused(this, shown);
        boolean on = paused || Hold.isOn(this);
        if (paused) {
            page.postDelayed(() -> { if (screen == Screen.AI) render(); }, Hold.VIVO_PAUSE_MS - shown + 50);
        }
        masterSwitch(c, "Удержание", null, 0, on, v -> {
            if (!Perms.canWriteSettings(this)) {
                Hold.expect(this, v);
                explainHoldService(v);
                render();
                return;
            }
            background(() -> Hold.setOn(this, v));
        });
        if (!on) return;

        if (vivo != Hold.Vivo.OK) {
            boolean off = vivo == Hold.Vivo.DISABLED;
            ui.addRow(c, ui.row(null, 0, "Ассистент vivo выключен", "Без него удержание не сработает",
                    ui.amber, ui.value("Включить", ui.accent), true), v -> {
                if (off) explainVivoDisabled(); else explainVivoAssistant(null);
            });
            return;
        }
        holdChoice("Кнопка питания", Hold.POWER, "Power Button Wake-up");
        holdChoice("Полоска внизу экрана", Hold.BAR, "System navigation wakeup");
    }

    private void holdChoice(String title, String source, String vivoSwitch) {
        ui.section(page, title);
        LinearLayout c = ui.card(page, 0);
        if (!Hold.vivoSwitchOn(this, source)) {
            ui.addRow(c, ui.row(null, 0, "Выключено у vivo", null, 0,
                    ui.value("Включить", ui.accent), true), v -> explainVivoAssistant(vivoSwitch))
                    .title.setTextColor(ui.amber);
            return;
        }
        String now = Hold.action(this, source);
        for (String a : Hold.ACTIONS) {
            boolean picked = a.equals(now);
            Ui.Row r = ui.addRow(c, ui.row(null, 0, Hold.label(a), null, 0,
                    picked ? ui.label("✓", 18, ui.accent, true) : null, false), v -> {
                Hold.setAction(this, source, a);
                render();
            });
            if (picked) r.title.setTextColor(ui.accent);
        }
    }

    /**
     * Without WRITE_SECURE_SETTINGS: Android's own accessibility list has the switch. Android
     * blocks it at first for apps installed from a file.
     */
    private void explainHoldService(boolean on) {
        guide(on ? "Включите удержание" : "Выключите удержание",
                "Откроются «Спец. возможности» (Accessibility). В самом низу найдите "
                        + "«Origin Toolbox: удержание» и "
                        + (on ? "включите." : "выключите.")
                        + (on ? " vivo покажет предупреждение, кнопка Allow (Разрешить) в нём "
                        + "заработает через 10 секунд.\n\nЕсли Android ответит, что настройка ограничена (Restricted setting): "
                        + "Настройки → Приложения → Origin Toolbox → ⋮ вверху справа → разрешите "
                        + "ограниченные настройки (Allow restricted settings) и включите ещё раз." : ""),
                "Открыть", () -> {
                    if (!Setup.open(this, new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) {
                        toast("Не удалось открыть. Настройки → Accessibility.");
                    }
                });
    }

    /** @param name vivo's switch to turn on, or null for the assistant's main one */
    private void explainVivoAssistant(String name) {
        guide(name == null ? "Включите ассистента vivo" : "Включите у vivo",
                "Откроется BlueLM Copilot. Нажмите ☰ слева вверху, откройте настройки и включите "
                        + (name == null ? "самого ассистента." : "«" + name + "».")
                        + " Если он сначала попросит согласие, примите его.",
                "Открыть", () -> {
                    Intent i = getPackageManager().getLaunchIntentForPackage(HoldService.VIVO);
                    if (i == null || !Setup.open(this, i)) {
                        toast("Не удалось открыть. Найдите BlueLM Copilot в настройках телефона.");
                    }
                });
    }

    /**
     * The assistant can be removed, but its APK stays in the firmware. No store offers it; the
     * firmware's stub opens the system installer for it.
     */
    private void explainVivoInstall() {
        guide("Установите ассистента vivo",
                "Он уже лежит в прошивке, скачивать ничего не нужно. Нажмите «Установить» и "
                        + "подтвердите. Потом один раз откройте BlueLM Copilot (蓝心小V), примите "
                        + "условия и вернитесь сюда.",
                "Установить", () -> {
                    if (!Setup.open(this, Hold.vivoInstaller())) {
                        toast("Не удалось открыть установку");
                    }
                });
    }

    private void explainVivoDisabled() {
        guide("Включите ассистента vivo",
                "Откроется страница приложения BlueLM Copilot. Нажмите Enable (Включить).",
                "Открыть", () -> Setup.open(this, new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.parse("package:" + HoldService.VIVO))));
    }

    private void renderAds() {
        boolean on = AdBlock.wanted(this), paused = AdBlock.paused(this);
        LinearLayout c = ui.card(page, 0);
        masterSwitch(c, "Без рекламы", paused ? "На паузе: эта сеть её не пропускает" : null, ui.amber, on,
                v -> {
                    if (!AdBlock.canSwitch(this)) {
                        explainAdBlockManual();
                        render();
                        return;
                    }
                    background(() -> {
                        AdBlock.set(this, v);
                        if (v && !AdBlock.works(this, 15_000)) {
                            AdBlock.set(this, false);
                            runOnUiThread(() -> toast("Сервер блокировки не отвечает, настройка возвращена"));
                        }
                    });
                });
        ui.footnote(page, "Реклама в играх и приложениях не загружается, а сами приложения "
                + "остаются в сети. Реклама за награду тоже пропадёт.");
        ui.footnote(page, "Работает через «Частный DNS» (AdGuard DNS). Рекламу, которую YouTube "
                + "и Instagram показывают со своих серверов, не убирает.");
        ui.footnote(page, "Есть плитка «Без рекламы» для шторки.");
    }

    /** Telegram-style icon picker: a grid of the looks, the chosen one ringed. */
    private void renderIcons() {
        String now = AppIcons.current(this);
        LinearLayout c = ui.card(page, 0);
        c.setPadding(ui.dp(8), ui.dp(16), ui.dp(8), ui.dp(12));
        LinearLayout line = null;
        for (int i = 0; i < AppIcons.IDS.length; i++) {
            if (i % 3 == 0) {
                line = ui.row();
                line.setGravity(Gravity.TOP);
                c.addView(line, Ui.matchWrap(i == 0 ? 0 : ui.dp(14)));
            }
            String id = AppIcons.IDS[i];
            boolean on = id.equals(now);
            LinearLayout cell = ui.column();
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            cell.setPadding(0, ui.dp(6), 0, ui.dp(6));
            cell.setBackground(ui.ripple(Ui.rounded(0, ui.dp(18))));
            FrameLayout frame = new FrameLayout(this);
            if (on) {
                android.graphics.drawable.GradientDrawable ring = Ui.rounded(0, ui.dp(24));
                ring.setStroke(ui.dp(2.5f), ui.accent);
                frame.setBackground(ring);
            }
            frame.setPadding(ui.dp(5), ui.dp(5), ui.dp(5), ui.dp(5));
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(new Ui.AppIcon(AppIcons.icon(this, id)));
            frame.addView(iv, new FrameLayout.LayoutParams(ui.dp(62), ui.dp(62)));
            cell.addView(frame, new LinearLayout.LayoutParams(ui.dp(72), ui.dp(72)));
            TextView name = ui.label(AppIcons.NAMES[i], 13, on ? ui.accent : ui.sub, false);
            name.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams np = Ui.matchWrap(ui.dp(6));
            cell.addView(name, np);
            cell.setOnClickListener(v -> {
                if (id.equals(AppIcons.current(this))) return;
                AppIcons.set(this, id);
                render();
                toast("Значок сменится через несколько секунд");
            });
            line.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        // keep the last row's cells the same width as the others
        while (line != null && line.getChildCount() < 3) line.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        ui.footnote(page, "Лаунчер может переставить значок на рабочем столе.");
    }

    private void renderNotif() {
        boolean on = NotifHistory.isOn(this);
        LinearLayout c = ui.card(page, 0);
        masterSwitch(c, "История уведомлений", null, 0, on, v -> {
            if (!Perms.canWriteSettings(this)) {
                explainNotifHistory();
                render();
                return;
            }
            background(() -> NotifHistory.set(this, v));
        });
        if (on) {
            ui.addRow(c, accentRow("Открыть историю"), v -> {
                if (!NotifHistory.open(this)) toast("Не удалось открыть историю");
            });
        }
        ui.footnote(page, "Android хранит уведомления за последние 24 часа, даже смахнутые. "
                + "Origin Toolbox их не читает.");
    }

    private void renderSeconds() {
        boolean on = ClockSeconds.isOn(this);
        LinearLayout c = ui.card(page, 0);
        masterSwitch(c, "Секунды в часах", null, 0, on, v -> {
            if (!Perms.canWriteSettings(this)) {
                explainSeconds();
                render();
                return;
            }
            background(() -> ClockSeconds.set(this, v));
        });
        ui.footnote(page, "Часы в строке состояния показывают секунды. Это функция Android, "
                + "которую vivo спрятала из настроек.");
    }

    /** Home, second tab: the shade tiles, and "Не гасить экран", which lives mostly as a tile. */
    private void renderTiles() {
        ui.section(page, "Не гасить экран");
        LinearLayout c = ui.card(page, 0);
        masterSwitch(c, "Не гасить экран", null, 0, KeepAwake.isOn(this), v -> {
            if (!KeepAwake.canSwitch(this)) {
                explainKeepAwake();
                render();
                return;
            }
            background(() -> KeepAwake.set(this, v));
        });
        ui.footnote(page, "Экран не гаснет сам, пока функция включена: удобно для рецепта, "
                + "схемы или чтения. Кнопка питания гасит его как обычно. После перезагрузки "
                + "выключается сама.");

        ui.section(page, "Плитки в шторке");
        LinearLayout t = ui.card(page, 0);
        tileRow(t, googleIcon(), "Circle to Search", TriggerTile.class, Tiles.CTS, "ic_tile");
        tileRow(t, getDrawable(Res.drawable(this, "ic_adblock")), "Без рекламы", AdBlockTile.class,
                Tiles.ADS, "ic_tile_adblock");
        tileRow(t, getDrawable(Res.drawable(this, "ic_keepawake")), "Не гасить экран", KeepAwakeTile.class,
                Tiles.AWAKE, "ic_tile_keepawake");
        ui.footnote(page, Tiles.canRequest()
                ? "Плитки работают прямо из шторки, не открывая Origin Toolbox."
                : "Добавьте плитки вручную: откройте шторку, нажмите карандаш и перетащите их.");
    }

    private void tileRow(LinearLayout card, Drawable icon, String title, Class<?> service, String key,
                         String tileIcon) {
        boolean added = Tiles.added(this, key);
        View trailing = added ? ui.value("В шторке", ui.value)
                : Tiles.canRequest() ? ui.value("Добавить", ui.accent) : null;
        ui.addRow(card, ui.row(icon, 36, title, null, 0, trailing, false),
                added || !Tiles.canRequest() ? null
                        : v -> Tiles.request(this, service, key, title, Res.drawable(this, tileIcon), this::render));
    }

    private void renderSettings() {
        int left = Setup.remaining(this);
        LinearLayout more = ui.card(page, 0);
        SettingsWatch.Report rep = SettingsWatch.loadReport(this);
        String upd = rep == null ? "Пока не было"
                : new SimpleDateFormat("d MMM", RU).format(new Date(rep.time)).replace(".", "");
        ui.addRow(more, ui.row(null, 0, "Значок приложения", null, 0,
                ui.value(AppIcons.name(AppIcons.current(this)), ui.value), true), v -> show(Screen.ICON));
        ui.addRow(more, ui.row(null, 0, "Обновления системы", null, 0, ui.value(upd, ui.value), true),
                v -> show(Screen.REPORT));
        ui.addRow(more, ui.row(null, 0, "История", null, 0, null, true), v -> show(Screen.HISTORY));
        ui.addRow(more, ui.row(null, 0, "Настройка", null, 0,
                ui.value(left == 0 ? "Готово" : (total() - left) + " из " + total(),
                        left == 0 ? ui.value : ui.amber), true), v -> show(Screen.SETUP));
    }

    private void explainKeepAwake() {
        guide("Разрешите изменять настройки",
                "Откроется экран Android. Включите переключатель «Разрешить изменение системных "
                        + "настроек» для Origin Toolbox и вернитесь сюда.",
                "Открыть", () -> {
                    if (!Setup.open(this, KeepAwake.permissionIntent(this))) toast("Не удалось открыть настройки");
                });
    }

    private void renderAbout() {
        ui.section(page, "Устройство");
        LinearLayout dev = ui.card(page, 0);
        String model = DeviceInfo.model();
        infoRow(dev, "Модель", model,
                model.toLowerCase(RU).contains(Build.MODEL.toLowerCase(RU)) ? null : Build.MODEL);
        String os = DeviceInfo.osName();
        infoRow(dev, "Система", os != null ? os : "Android " + Build.VERSION.RELEASE,
                os != null ? "Android " + Build.VERSION.RELEASE : null);
        infoRow(dev, "Версия прошивки", DeviceInfo.firmware());
        infoRow(dev, "Патч безопасности", DeviceInfo.patch());
        String kernel = DeviceInfo.kernel();
        if (kernel != null) infoRow(dev, "Ядро Linux", kernel);
        infoRow(dev, "Без перезагрузки", DeviceInfo.uptime());

        ui.section(page, "Процессор и память");
        LinearLayout mem = ui.card(page, 0);
        String chip = DeviceInfo.chip();
        if (chip != null) infoRow(mem, "Процессор", chip);
        infoRow(mem, "Ядра", DeviceInfo.cores(), DeviceInfo.clusters());
        String gpu = DeviceInfo.gpu();
        if (gpu != null) infoRow(mem, "Графика", gpu);
        long[] ram = DeviceInfo.ram(this);
        infoRow(mem, "Оперативная", DeviceInfo.ramBox(ram[0]), "Свободно " + DeviceInfo.ramFree(ram[1]));
        long[] st = DeviceInfo.storage(this);
        infoRow(mem, "Накопитель", DeviceInfo.gb(st[0]), "Свободно " + DeviceInfo.gb(st[1]));

        ui.section(page, "Экран");
        LinearLayout scr = ui.card(page, 0);
        float[] d = DeviceInfo.display(this);
        float[] size = DeviceInfo.screenSize(this);
        if (size != null) infoRow(scr, "Диагональ", DeviceInfo.one(size[0]) + "\u2033",
                Math.round(size[1]) + " точек на дюйм");
        if (d[0] > 0) infoRow(scr, "Разрешение", Math.round(d[1]) + " × " + Math.round(d[0]));
        infoRow(scr, "Частота обновления", "до " + DeviceInfo.hz(d[2]), "Сейчас " + DeviceInfo.hz(d[3]));
        String[] hdr = DeviceInfo.hdr(this);
        if (hdr != null) infoRow(scr, "HDR", hdr[0], hdr[1]);

        List<DeviceInfo.Cam> cams = DeviceInfo.camerasCached(this);
        if (!cams.isEmpty()) {
            ui.section(page, "Камеры");
            LinearLayout cc = ui.card(page, 0);
            int back = 0;
            for (DeviceInfo.Cam c : cams) if (!c.front) back++;
            for (DeviceInfo.Cam c : cams) {
                List<String> sub = new ArrayList<>();
                if (c.f > 0) sub.add("f/" + DeviceInfo.one(c.f));
                if (c.mm > 0) sub.add(c.mm + "\u00A0мм");
                infoRow(cc, DeviceInfo.camName(c, back), c.mp + "\u00A0Мп",
                        sub.isEmpty() ? null : TextUtils.join(" · ", sub));
            }
        }

        ui.section(page, "Связь и датчики");
        LinearLayout net = ui.card(page, 0);
        String wifi = DeviceInfo.wifi(this);
        if (wifi != null) infoRow(net, "Wi\u2011Fi", wifi);
        String sims = DeviceInfo.sims(this);
        if (sims != null) infoRow(net, "Слоты SIM", sims);
        if (DeviceInfo.has(this, PackageManager.FEATURE_NFC)) infoRow(net, "NFC", "Есть");
        if (DeviceInfo.has(this, PackageManager.FEATURE_CONSUMER_IR)) infoRow(net, "Инфракрасный порт", "Есть", "Пульт для техники");
        if (DeviceInfo.has(this, "android.hardware.uwb")) infoRow(net, "UWB", "Есть");
        boolean finger = DeviceInfo.has(this, PackageManager.FEATURE_FINGERPRINT);
        boolean face = DeviceInfo.has(this, PackageManager.FEATURE_FACE);
        if (finger || face) infoRow(net, "Разблокировка", finger && face ? "Отпечаток и лицо" : finger ? "Отпечаток" : "Лицо");
    }

    private void infoRow(LinearLayout card, String title, String value) {
        infoRow(card, title, value, null);
    }

    private void infoRow(LinearLayout card, String title, String value, String sub) {
        infoRow(card, title, value, sub, ui.value);
    }

    private void infoRow(LinearLayout card, String title, String value, String sub, int valueColor) {
        ui.addRow(card, ui.row(null, 0, title, sub, ui.sub, ui.value(value, valueColor), false), null);
    }

    private void explainSeconds() {
        guide("Включите секунды",
                "Откроется скрытое меню Android. Нажмите «Got it», затем «Status bar» (Строка "
                        + "состояния) → «Time» (Время) и выберите вариант с секундами.",
                "Открыть", () -> {
                    if (!ClockSeconds.openTuner(this)) toast("Не удалось открыть меню");
                });
    }

    private Ui.Row accentRow(String title) {
        Ui.Row r = ui.row(null, 0, title, null, 0, null, true);
        r.title.setTextColor(ui.accent);
        return r;
    }

    private Drawable googleIcon() {
        if (googleIcon == null) {
            try {
                googleIcon = getPackageManager().getApplicationIcon(AssistantGuard.GOOGLE);
            } catch (Exception e) {
                googleIcon = getDrawable(Res.drawable(this, "ic_tile"));
            }
        }
        return googleIcon;
    }

    private Drawable targetIcon() {
        try {
            String pkg = PowerCamera.target(this);
            return getPackageManager().getApplicationIcon(pkg.isEmpty() ? PowerCamera.CAMERA_PKG : pkg);
        } catch (Exception e) {
            return getDrawable(Res.drawable(this, "ic_tile"));
        }
    }

    private static int total() {
        int n = 0;
        for (Setup.Step s : Setup.STEPS) if (!s.optional) n++;
        return n;
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    // ---- guidance before system screens ------------------------------------------------------

    /** Says what to do on the next system screen, then opens it. */
    private void guide(String title, String text, String button, Runnable open) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(text)
                .setPositiveButton(button, (d, w) -> open.run())
                .setNegativeButton("Позже", null)
                .show();
    }

    private void explainVivoSwitch() {
        guide("Включите двойное нажатие",
                "Откроется страница vivo «Кошелёк и оплата». Пролистайте её вниз и включите "
                        + "переключатель «Double press the Power button to quickly swipe cards» "
                        + "(двойное нажатие кнопки питания). Это обычная настройка vivo, её можно "
                        + "выключить обратно.",
                "Открыть", () -> {
                    if (!Setup.open(this, PowerCamera.vivoSwitchIntent(this))) {
                        toast("Не удалось открыть. Настройки → Wallet & payment.");
                    }
                });
    }

    /** Without WRITE_SECURE_SETTINGS: the same thing by hand in vivo's settings. */
    private void explainAdBlockManual() {
        guide("Включите вручную",
                "Адрес " + AdBlock.HOST + " скопируется сам. На следующем экране выберите "
                        + "«Имя хоста поставщика частного DNS», вставьте адрес и сохраните. "
                        + "Выключается там же: «Автоматически».",
                "Открыть", () -> AdBlock.openSettings(this));
    }

    /** Without WRITE_SECURE_SETTINGS: Android's own screen has the switch. */
    private void explainNotifHistory() {
        guide("Включите историю",
                "Откроется экран Android на английском. Включите переключатель "
                        + "«Use notification history». Потом историю можно открывать здесь.",
                "Открыть", () -> {
                    if (!NotifHistory.open(this)) toast("Не удалось открыть экран истории");
                });
    }

    /** A Material icon from res/drawable, tinted. */
    private ImageView materialIcon(String name, int color) {
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(getDrawable(Res.drawable(this, name)));
        iv.setImageTintList(android.content.res.ColorStateList.valueOf(color));
        return iv;
    }

    /** Its own screen: big value, a slider that clicks from slow to fast, a live example. */
    private void renderSpeed() {
        boolean can = Perms.canWriteSettings(this);
        float now = SpeedUp.current(this);
        int idx = SpeedUp.indexOf(now);
        if (!can) {
            LinearLayout how = ui.card(page, 0);
            ui.addRow(how, accentRow("Как включить"), v -> explainSpeedUp());
            ui.footnote(page, "Пока можно только посмотреть пример.");
        }
        LinearLayout top = ui.card(page, can ? 0 : 18);
        top.setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(16));
        // Value in the middle, reset in the top right corner (shown only when changed)
        FrameLayout head = new FrameLayout(this);
        LinearLayout values = ui.column();
        TextView big = ui.medium(SpeedUp.label(now), 44, ui.heading);
        big.setGravity(Gravity.CENTER);
        values.addView(big, Ui.matchWrap(ui.dp(10)));
        TextView word = ui.label(SpeedUp.word(now), 15, ui.sub, false);
        word.setGravity(Gravity.CENTER);
        values.addView(word, Ui.matchWrap(ui.dp(2)));
        head.addView(values, new FrameLayout.LayoutParams(-1, -2));
        ImageView reset = materialIcon("ic_restart", ui.sub);
        reset.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        reset.setBackground(ui.ripple(Ui.rounded(0, ui.dp(24))));
        reset.setContentDescription("Вернуть стандартную");
        reset.setVisibility(idx == 3 ? View.GONE : View.VISIBLE);
        head.addView(reset, new FrameLayout.LayoutParams(ui.dp(48), ui.dp(48), Gravity.TOP | Gravity.END));
        top.addView(head, Ui.matchWrap(0));
        String[] labels = new String[SpeedUp.SPEEDS.length];
        for (int i = 0; i < labels.length; i++) labels[i] = SpeedUp.label(SpeedUp.SPEEDS[i]);
        SpeedSlider slider = new SpeedSlider(ui, labels, idx < 0 ? 3 : idx);
        top.addView(slider, Ui.matchWrap(ui.dp(20)));
        LinearLayout ends = ui.row();
        ends.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        ends.addView(materialIcon("ic_slow", ui.sub), new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        ends.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        ends.addView(materialIcon("ic_fast", ui.sub), new LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)));
        top.addView(ends, Ui.matchWrap(0));

        ui.section(page, "Пример");
        SpeedPreview preview = new SpeedPreview(ui);
        page.addView(preview, Ui.matchWrap(0));


        Runnable[] pick = new Runnable[1];
        int[] chosen = {idx < 0 ? 3 : idx};
        slider.listener = new SpeedSlider.Listener() {
            @Override public void onMove(int i) {
                float s = SpeedUp.SPEEDS[i];
                big.setText(SpeedUp.label(s));
                word.setText(SpeedUp.word(s));
            }
            @Override public void onPick(int i) {
                chosen[0] = i;
                pick[0].run();
            }
        };
        pick[0] = () -> {
            float s = SpeedUp.SPEEDS[chosen[0]];
            big.setText(SpeedUp.label(s));
            word.setText(SpeedUp.word(s));
            slider.setIndex(chosen[0]);
            preview.play(s);
            if (Perms.canWriteSettings(this)) {
                SpeedUp.set(this, s);
                reset.setVisibility(chosen[0] == 3 ? View.GONE : View.VISIBLE);
            }
        };
        reset.setOnClickListener(v -> {
            chosen[0] = 3;
            pick[0].run();
        });
        preview.postDelayed(() -> preview.play(now > 0 ? now : 1), 350);
    }

    /** Without WRITE_SECURE_SETTINGS: the same three switches in developer options. */
    private void explainSpeedUp() {
        if (!SpeedUp.developerMode(this)) {
            guide("Сначала режим разработчика",
                    "Откроется «About phone». Зайдите в «Version info» и нажмите 7 раз подряд "
                            + "на «Software version» – включится режим разработчика. "
                            + "Потом вернитесь сюда и нажмите переключатель ещё раз.",
                    "Открыть", () -> {
                        if (!Setup.open(this, new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS))) {
                            toast("Не удалось открыть. Settings → About phone.");
                        }
                    });
            return;
        }
        guide("Скорость анимации",
                "Откроется режим разработчика. Пролистайте до раздела «Drawing» и поставьте "
                        + "одинаковое значение в трёх пунктах: «Window animation scale», "
                        + "«Transition animation scale» и «Animator duration scale». "
                        + "Меньше – быстрее, 1x – стандартная.",
                "Открыть", () -> {
                    if (!Setup.open(this, new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))) {
                        toast("Не удалось открыть режим разработчика");
                    }
                });
    }

    private void explainPicker() {
        guide("Последний шаг",
                "Появится окно выбора. Нажмите «" + PowerCamera.PICKER_LABEL + "», затем «Всегда» "
                        + "(Always), чтобы телефон больше не спрашивал.",
                "Понятно", () -> {
                    if (!Setup.open(this, PowerCamera.pickerIntent(this))) {
                        toast("Не удалось открыть окно выбора");
                    }
                });
    }

    private void explainReconnect() {
        new AlertDialog.Builder(this)
                .setTitle("Подключить заново")
                .setMessage("Откроется окно выбора ассистента. Выберите None, затем Google и нажмите "
                        + "Change (Изменить). Это около 10 секунд.")
                .setPositiveButton("Открыть", (d, w) -> AssistantHint.openPicker(this, true))
                .setNeutralButton("Всё работает", (d, w) -> background(() -> {
                    AssistantHint.accept(this);
                    History.add(this, "отмечено, что Circle to Search работает");
                }))
                .setNegativeButton("Позже", null)
                .show();
    }

    // ---- what the double press opens --------------------------------------------------------

    private void renderApps() {
        List<AppItem> all = apps;
        if (all == null) {
            ui.footnote(page, "Загружаю приложения…");
            WORKER.execute(() -> {
                apps = loadApps();
                runOnUiThread(() -> { if (screen == Screen.APPS) render(); });
            });
            return;
        }
        appsList = ui.column();
        page.addView(appsList, new LinearLayout.LayoutParams(-1, -2));
        fillApps();
    }

    /** The picker list for the current search text; rebuilt on every keystroke. */
    private void fillApps() {
        if (appsList == null || apps == null) return;
        appsList.removeAllViews();
        String q = query.trim().toLowerCase(RU);
        String current = PowerCamera.target(this);
        LinearLayout first = null, rest = null;
        int shown = 0;
        for (AppItem a : apps) {
            boolean cam = a.pkg.equals(PowerCamera.CAMERA_PKG);
            if (!q.isEmpty() && !a.label.toLowerCase(RU).contains(q)
                    && !(cam && ("камера".contains(q) || "camera".contains(q)))) continue;
            shown++;
            boolean picked = cam ? current.isEmpty() : a.pkg.equals(current);
            TextView mark = picked ? ui.label("✓", 18, ui.accent, true) : null;
            Ui.Row r = ui.row(a.icon, 32, a.label, cam ? "По умолчанию · без разблокировки" : null,
                    ui.sub, mark, false);
            if (!cam) {
                // A long list: tighter rows, like the system app lists.
                r.view.setMinimumHeight(ui.dp(52));
                r.view.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(4));
                r.title.setTextSize(16);
            }
            if (picked) r.title.setTextColor(ui.accent);
            LinearLayout card;
            if (cam) {
                if (first == null) first = ui.card(appsList, 8);
                card = first;
            } else {
                if (rest == null) {
                    if (q.isEmpty()) ui.section(appsList, "Приложения");
                    rest = ui.card(appsList, q.isEmpty() ? 0 : 8);
                }
                card = rest;
            }
            ui.addRow(card, r, v -> {
                PowerCamera.setTarget(this, cam ? "" : a.pkg);
                toast("Двойное нажатие откроет: " + a.label);
                show(Screen.HOME);
            });
        }
        if (shown == 0) {
            TextView none = ui.footnote(appsList, "Ничего не найдено");
            none.setGravity(Gravity.CENTER);
        } else if (q.isEmpty()) {
            ui.footnote(appsList, "Остальные приложения откроются после разблокировки лицом или отпечатком.");
        }
    }

    private void buildSearch(FrameLayout root) {
        // A floating search pill at the bottom, like the one in vivo Settings.
        searchBar = new FrameLayout(this);
        searchBar.setBackground(ui.rounded(ui.dark ? 0xFF3B3B3B : 0xFFFFFFFF, ui.dp(26)));
        if (Build.VERSION.SDK_INT >= 28) {
            searchBar.setElevation(ui.dp(ui.dark ? 0 : 3));
        }
        LinearLayout row = ui.row();
        row.setPadding(ui.dp(18), 0, ui.dp(8), 0);
        View mag = new View(this);
        mag.setBackground(ui.new Magnifier(ui.sub));
        row.addView(mag, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));
        search = new EditText(this);
        search.setBackground(null);
        search.setHint("Поиск приложений");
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
                fillApps();
                scroll.scrollTo(0, 0);
                updateGlass();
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
        searchBar.setVisibility(View.GONE);
    }

    private void hideKeyboard() {
        InputMethodManager im = getSystemService(InputMethodManager.class);
        if (im != null) im.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    private void resetSearch() {
        if (search == null) return;
        hideKeyboard();
        query = "";
        search.setText("");
        appsList = null;
    }

    /** The camera first, then every app with a launcher icon, by name. */
    private List<AppItem> loadApps() {
        PackageManager pm = getPackageManager();
        List<ResolveInfo> found = pm.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        List<AppItem> out = new ArrayList<>();
        AppItem camera = null;
        Set<String> seen = new HashSet<>();
        for (ResolveInfo ri : found) {
            String pkg = ri.activityInfo.packageName;
            if (pkg.equals(getPackageName()) || !seen.add(pkg)) continue;
            AppItem a = new AppItem(pkg, String.valueOf(ri.loadLabel(pm)), ri.loadIcon(pm));
            if (pkg.equals(PowerCamera.CAMERA_PKG)) camera = a;
            else out.add(a);
        }
        Collator byName = Collator.getInstance(RU);
        out.sort((x, y) -> byName.compare(x.label, y.label));
        if (camera != null) out.add(0, camera);
        return out;
    }

    // ---- setup --------------------------------------------------------------------------

    private void renderSetup() {
        int done = total() - Setup.remaining(this);
        ui.footnote(page, done == total() ? "Всё настроено. Шаги можно пройти заново в любой момент."
                : "Готово " + done + " из " + total() + ". Нажимайте по порядку – "
                + "перед каждым системным экраном будет подсказка.");

        LinearLayout must = null, optional = null;
        for (Setup.Step s : Setup.STEPS) {
            boolean ok = Setup.isDone(this, s);
            LinearLayout card;
            if (s.optional) {
                if (optional == null) {
                    ui.section(page, "По желанию");
                    optional = ui.card(page, 0);
                }
                card = optional;
            } else {
                if (must == null) must = ui.card(page, 14);
                card = must;
            }
            Drawable mark = ui.new StepMark(ok);
            boolean opened = s.kind == Setup.Kind.MANUAL
                    && Setup.prefs(this).getBoolean("opened_" + s.id, false);
            TextView trailing = ok ? ui.value("Готово", ui.value)
                    : ui.value(opened ? "Отметить" : s.action, ui.accent);
            Ui.Row r = ui.row(mark, 26, s.title, ok ? null : s.why, ui.sub, trailing, !ok && !opened);
            if (opened && !ok) {
                // A manual step was opened: tapping "Отметить" confirms, the row opens it again.
                trailing.setOnClickListener(v -> {
                    Setup.markDone(this, s, true);
                    render();
                });
                trailing.setPadding(ui.dp(8), ui.dp(8), 0, ui.dp(8));
            }
            ui.addRow(card, r, ok ? null : v -> runStep(s));
        }
    }

    private void runStep(Setup.Step s) {
        Runnable go = () -> {
            String msg = Setup.run(this, s);
            if (msg != null) toast(msg);
            if (s.kind == Setup.Kind.MANUAL) {
                Setup.prefs(this).edit().putBoolean("opened_" + s.id, true).apply();
            }
        };
        if (s.hint != null) guide(s.title, s.hint, "Открыть", go);
        else go.run();
    }

    // ---- history ------------------------------------------------------------------------

    private void renderHistory() {
        String all = History.get(this);
        String today = new SimpleDateFormat("dd.MM", RU).format(new Date());
        Calendar y = Calendar.getInstance();
        y.add(Calendar.DAY_OF_YEAR, -1);
        String yesterday = new SimpleDateFormat("dd.MM", RU).format(y.getTime());
        String day = null;
        LinearLayout card = null;
        int shown = 0;
        for (String line : all.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.contains("DBG") || line.length() < 12) continue;
            String d = line.substring(0, 5), time = line.substring(6, 11);
            String what = capitalize(line.substring(11).trim());
            if (!d.equals(day)) {
                day = d;
                ui.section(page, d.equals(today) ? "Сегодня" : d.equals(yesterday) ? "Вчера" : dayName(d));
                card = ui.card(page, 0);
            }
            Ui.Row r = ui.row(null, 0, what, null, 0, ui.value(time, ui.value), false);
            r.title.setTextSize(15);
            ui.addRow(card, r, null);
            shown++;
        }
        if (shown == 0) ui.footnote(page, "Пока ничего не происходило.");
    }

    private static String dayName(String ddmm) {
        try {
            Date d = new SimpleDateFormat("dd.MM", RU).parse(ddmm);
            return new SimpleDateFormat("d MMMM", RU).format(d);
        } catch (Exception e) {
            return ddmm;
        }
    }

    // ---- update report ------------------------------------------------------------------

    private void renderReport() {
        SettingsWatch.Report rep = SettingsWatch.loadReport(this);
        if (rep == null) {
            ui.footnote(page, "Обновлений пока не было. После обновления vivo здесь появится, "
                    + "какие системные настройки оно поменяло.");
            return;
        }
        boolean canWrite = Perms.canWriteSettings(this);
        int n = rep.changes.size();
        String when = new SimpleDateFormat("d MMMM, HH:mm", RU).format(new Date(rep.time));
        ui.section(page, when + " · " + (n == 0 ? "без изменений"
                : plural(n, "изменение", "изменения", "изменений")));
        if (n == 0) return;
        LinearLayout card = ui.card(page, 0);
        for (SettingsWatch.Change ch : rep.changes) {
            TextView action = null;
            if (canWrite) {
                action = ch.restored ? ui.value("Возвращено", ui.value) : ui.value("Вернуть", ui.accent);
                if (!ch.restored) action.setOnClickListener(v -> background(() -> {
                    String err = SettingsWatch.restore(this, ch);
                    SettingsWatch.saveReport(this, rep);
                    if (err != null) runOnUiThread(() -> toast("Не получилось вернуть"));
                }));
            }
            Ui.Row r = ui.row(null, 0, ch.key, SettingsWatch.show(ch.before) + " → "
                    + SettingsWatch.show(ch.after), ui.sub, action, false);
            r.title.setTypeface(Typeface.MONOSPACE);
            r.title.setTextSize(14);
            r.subtitle.setMaxLines(3);
            r.subtitle.setEllipsize(TextUtils.TruncateAt.END);
            ui.addRow(card, r, null);
        }
        ui.footnote(page, "Это технический список для тех, кому интересно. Делать с ним ничего не нужно.");
    }

    // ---- bits ---------------------------------------------------------------------------

    private static String plural(int n, String one, String few, String many) {
        int m10 = n % 10, m100 = n % 100;
        String w = m10 == 1 && m100 != 11 ? one
                : m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14) ? few : many;
        return n + " " + w;
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}

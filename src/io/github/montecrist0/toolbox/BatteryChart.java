package io.github.montecrist0.toolbox;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The level since the last charge as hourly bars, after Samsung's battery chart, drawn in vivo's
 * kit: grey capsules for the battery, green ones on the charger under a pale band with a bolt, red
 * when low, the current hour in the accent colour and the estimate ahead as dashed outlines. The
 * hours run along the bottom; touch a bar (or slide along them) to read it.
 */
final class BatteryChart extends View {
    private static final long MIN = 60_000L, HOUR = 60 * MIN;

    private final Ui ui;
    private final BatteryLog.Report r;
    private final int green, red, grey;
    private final long now, t0, step, fcEnd;
    private final List<Bar> bars = new ArrayList<>();
    private final boolean anyLow, anyCharge;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF plot = new RectF();
    private final int slop;
    private int picked = -1;
    private float downX, downY;
    private boolean dragging;

    private static final class Bar {
        long from, to;
        int level;
        boolean plugged, forecast, current;
    }

    /** @param forecastMs time until empty (on battery) or full (charging); 0 or less for none. */
    BatteryChart(Ui ui, BatteryLog.Report r, int green, long forecastMs) {
        super(ui.c);
        this.ui = ui;
        this.r = r;
        this.green = green;
        this.red = ui.dark ? 0xFFF28B82 : 0xFFD93025;
        this.grey = ui.dark ? 0xFF3A3A3A : 0xFFE3E3E3;
        List<BatteryLog.Sample> s = r.chart;
        now = s.get(s.size() - 1).t;
        long span = Math.max(MIN, now - r.chartStart);
        int target = r.chargingNow ? 100 : 0;
        // The estimate takes at most 40 % of the width; beyond that it runs off the edge.
        long fc = forecastMs > 0 && r.level != target ? Math.min(forecastMs, (long) (span * 0.67)) : 0;
        fcEnd = forecastMs > 0 ? now + forecastMs : now;
        long end = now + fc;

        // A bar per hour, or per a few hours over a long stretch, or per quarter over a short one.
        long[] steps = {15 * MIN, 30 * MIN, HOUR, 2 * HOUR, 3 * HOUR, 4 * HOUR, 6 * HOUR, 12 * HOUR};
        long st = steps[steps.length - 1];
        for (long x : steps) if ((end - r.chartStart) / x + 1 <= 24) { st = x; break; }
        step = st;
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(r.chartStart);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (step >= HOUR) {
            cal.set(Calendar.MINUTE, 0);
            int h = (int) (step / HOUR);
            cal.set(Calendar.HOUR_OF_DAY, cal.get(Calendar.HOUR_OF_DAY) / h * h);
        } else {
            int m = (int) (step / MIN);
            cal.set(Calendar.MINUTE, cal.get(Calendar.MINUTE) / m * m);
        }
        t0 = cal.getTimeInMillis();

        boolean low = false, charge = false;
        for (long a = t0; a < end; a += step) {
            Bar b = new Bar();
            b.from = a;
            b.to = a + step;
            if (a <= now) {
                b.current = b.to > now;
                b.level = b.current ? r.level : levelAt(b.to);
                b.plugged = pluggedIn(a, Math.min(b.to, now));
            } else {
                b.forecast = true;
                float f = fc == 0 ? 1 : Math.min(1, (Math.min(b.to, end) - now) / (float) forecastMs);
                b.level = Math.round(r.level + (target - r.level) * f);
                b.plugged = r.chargingNow;
            }
            if (!b.forecast && !b.plugged && b.level <= 15) low = true;
            if (!b.forecast && b.plugged) charge = true;
            bars.add(b);
        }
        anyLow = low;
        anyCharge = charge;

        slop = ViewConfiguration.get(ui.c).getScaledTouchSlop();
        grid.setColor(ui.line);
        grid.setStrokeWidth(Math.max(1, ui.dp(0.7f)));
        label.setColor(ui.sub);
        label.setTextSize(ui.dp(12));
        setContentDescription(describe());
    }

    /** The level at a moment, between the readings around it. */
    private int levelAt(long t) {
        List<BatteryLog.Sample> s = r.chart;
        if (t <= s.get(0).t) return s.get(0).level;
        for (int i = 0; i < s.size() - 1; i++) {
            BatteryLog.Sample a = s.get(i), b = s.get(i + 1);
            if (t <= b.t) {
                float f = b.t == a.t ? 1 : (t - a.t) / (float) (b.t - a.t);
                return Math.round(a.level + (b.level - a.level) * f);
            }
        }
        return s.get(s.size() - 1).level;
    }

    /** Whether the phone was on the charger at any time in [a, b). */
    private boolean pluggedIn(long a, long b) {
        List<BatteryLog.Sample> s = r.chart;
        for (int i = 0; i < s.size(); i++) {
            BatteryLog.Sample x = s.get(i);
            if (!x.plugged) continue;
            long until = i + 1 < s.size() ? s.get(i + 1).t : now;
            if (x.t < Math.max(b, a + 1) && until >= a) return true;
        }
        return false;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), ui.dp(236));
    }

    private float slot() {
        return plot.width() / Math.max(1, bars.size());
    }

    private float y(int level) {
        return plot.bottom - plot.height() * level / 100f;
    }

    private int colorOf(Bar b) {
        if (b.plugged) return green;
        if (b.level <= 15) return red;
        return b.current ? ui.accent : grey;
    }

    @Override
    protected void onDraw(Canvas c) {
        label.setTextSize(ui.dp(12));
        float axis = label.measureText("100 %") + ui.dp(10);
        plot.set(0, ui.dp(44), getWidth() - axis, ui.dp(176));
        float slot = slot(), bw = Math.min(ui.dp(16), slot * 0.62f);

        // Grid at 0, 50 and 100, labelled on the right.
        label.setTextAlign(Paint.Align.LEFT);
        for (int lv : new int[]{0, 50, 100}) {
            float yy = y(lv);
            c.drawLine(plot.left, yy, plot.right, yy, grid);
            c.drawText(lv + " %", plot.right + ui.dp(8), yy + ui.dp(4), label);
        }

        // Each stretch on the charger: a pale green band with a bolt on top.
        for (int i = 0; i < bars.size(); ) {
            if (!bars.get(i).plugged || bars.get(i).forecast) { i++; continue; }
            int j = i;
            while (j + 1 < bars.size() && bars.get(j + 1).plugged && !bars.get(j + 1).forecast) j++;
            float l = plot.left + slot * i + (slot - bw) / 2 - ui.dp(3);
            float rr = plot.left + slot * j + (slot + bw) / 2 + ui.dp(3);
            fill.setColor((green & 0x00FFFFFF) | 0x26000000);
            c.drawRoundRect(new RectF(l, plot.top - ui.dp(10), rr, plot.bottom), ui.dp(8), ui.dp(8), fill);
            fill.setColor(green);
            float bh = ui.dp(16);
            bolt(c, (l + rr) / 2 - bh * 0.31f, plot.top - ui.dp(12) - bh, bh, fill);
            i = j + 1;
        }

        // The bars.
        Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeWidth(ui.dp(1.4f));
        dash.setPathEffect(new DashPathEffect(new float[]{ui.dp(3), ui.dp(3)}, 0));
        for (int i = 0; i < bars.size(); i++) {
            Bar b = bars.get(i);
            float cx = plot.left + slot * i + slot / 2;
            float top = Math.min(y(b.level), plot.bottom - bw);
            RectF box = new RectF(cx - bw / 2, top, cx + bw / 2, plot.bottom);
            if (b.forecast) {
                dash.setColor((colorOf(b) == grey ? ui.sub : colorOf(b)) & 0x00FFFFFF | 0x99000000);
                box.inset(ui.dp(0.7f), ui.dp(0.7f));
                c.drawRoundRect(box, bw / 2, bw / 2, dash);
                continue;
            }
            int col = colorOf(b);
            if (picked >= 0 && i != picked) col = (col & 0x00FFFFFF) | 0x66000000;
            if (i == picked && col == grey) col = ui.accent;
            fill.setColor(col);
            c.drawRoundRect(box, bw / 2, bw / 2, fill);
        }

        // Hours along the bottom.
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.ROOT);
        float ty = plot.bottom + ui.dp(20);
        int every = 1;
        float need = label.measureText("00:00") + ui.dp(14);
        while (slot * every < need) every++;
        label.setTextAlign(Paint.Align.LEFT);
        for (int i = 0; i < bars.size(); i += every) {
            String t = hm.format(new Date(bars.get(i).from));
            float xx = plot.left + slot * i + (slot - bw) / 2;
            if (xx + label.measureText(t) > plot.right + axis) break;
            c.drawText(t, xx, ty, label);
        }

        // Legend: what the colours mean.
        float ly = ui.dp(224), lx = 0;
        lx = legend(c, lx, ly, ui.dark ? 0xFF5A5A5A : 0xFFC8C8C8, "Батарея", false);
        if (anyCharge || r.chargingNow) lx = legend(c, lx, ly, green, "Зарядка", false);
        if (anyLow) lx = legend(c, lx, ly, red, "Мало заряда", false);
        if (bars.get(bars.size() - 1).forecast) legend(c, lx, ly, ui.sub, "Прогноз", true);

        if (picked >= 0 && picked < bars.size()) drawPicked(c, picked);
    }

    private float legend(Canvas c, float x, float y, int color, String text, boolean dashed) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        float r0 = ui.dp(4.5f);
        if (dashed) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(ui.dp(1.4f));
            p.setPathEffect(new DashPathEffect(new float[]{ui.dp(2), ui.dp(2)}, 0));
            r0 -= ui.dp(0.7f);
        }
        c.drawCircle(x + ui.dp(4.5f), y - ui.dp(4), r0, p);
        label.setTextAlign(Paint.Align.LEFT);
        label.setColor(ui.sub);
        c.drawText(text, x + ui.dp(14), y, label);
        return x + ui.dp(14) + label.measureText(text) + ui.dp(16);
    }

    /** The bar under the finger: its hours and level in a soft pill above the chart. */
    private void drawPicked(Canvas c, int i) {
        Bar b = bars.get(i);
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.ROOT);
        String time = b.current ? "Сейчас" : hm.format(new Date(b.from)) + "–" + hm.format(new Date(b.to));
        String text = time + "  ·  " + (b.forecast ? "≈ " : "") + b.level + " %"
                + (b.forecast ? "  ·  прогноз" : b.plugged ? "  ·  зарядка" : "");
        Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        tp.setTextSize(ui.dp(13));
        tp.setFakeBoldText(true);
        tp.setColor(ui.text);
        float w = tp.measureText(text) + ui.dp(20), h = ui.dp(26);
        float cx = plot.left + slot() * i + slot() / 2;
        float left = Math.max(0, Math.min(getWidth() - w, cx - w / 2));
        RectF box = new RectF(left, 0, left + w, h);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(ui.dark ? 0xFF333333 : 0xFFEDEDED);
        c.drawRoundRect(box, h / 2, h / 2, p);
        c.drawText(text, box.left + ui.dp(10), box.centerY() + ui.dp(4.5f), tp);
        p.setColor(ui.sub);
        p.setStrokeWidth(Math.max(1, ui.dp(1)));
        c.drawLine(cx, h, cx, y(b.level) - ui.dp(4), p);
    }

    private static void bolt(Canvas c, float l, float t, float h, Paint p) {
        float w = h * 0.62f;
        Path b = new Path();
        b.moveTo(l + w * 0.62f, t);
        b.lineTo(l, t + h * 0.58f);
        b.lineTo(l + w * 0.45f, t + h * 0.58f);
        b.lineTo(l + w * 0.36f, t + h);
        b.lineTo(l + w, t + h * 0.4f);
        b.lineTo(l + w * 0.55f, t + h * 0.4f);
        b.close();
        c.drawPath(b, p);
    }

    private int barAt(float x) {
        int i = (int) ((x - plot.left) / slot());
        return Math.max(0, Math.min(bars.size() - 1, i));
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                dragging = false;
                return true;
            case MotionEvent.ACTION_MOVE:
                float dx = e.getX() - downX, dy = e.getY() - downY;
                if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) {
                    picked = barAt(e.getX());
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragging) {
                    // A tap shows the bar; a tap on the same bar again hides it.
                    int i = barAt(e.getX());
                    picked = i == picked ? -1 : i;
                    performClick();
                }
                invalidate();
                dragging = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private String describe() {
        return "График батареи с " + new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(r.chartStart))
                + ": было " + r.startLevel + " %, сейчас " + r.level + " %"
                + (fcEnd > now ? ", " + (r.chargingNow ? "полная" : "разрядится") + " около "
                + new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date(fcEnd)) : "");
    }
}

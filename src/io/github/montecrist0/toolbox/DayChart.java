package io.github.montecrist0.toolbox;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Seven days of screen time as capsule bars, like the daily bars on vivo's, Samsung's and
 * Apple's battery pages: past days grey, the chosen day in the accent colour, a dashed line at the
 * average. Tap a day to choose it.
 */
final class DayChart extends View {
    interface OnPick {
        void picked(int day);
    }

    private final Ui ui;
    private final long[] ms, start;
    private final int[] used;
    private final long avg;
    private final OnPick onPick;
    private int picked;
    private final Paint bar = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF plot = new RectF();

    DayChart(Ui ui, long[] ms, long[] start, int[] used, OnPick onPick) {
        super(ui.c);
        this.ui = ui;
        this.ms = ms;
        this.start = start;
        this.used = used;
        this.onPick = onPick;
        this.picked = ms.length - 1;
        long sum = 0;
        int n = 0;
        for (int i = 0; i < ms.length - 1; i++) { // today isn't over: it'd pull the average down
            if (ms[i] > 0) { sum += ms[i]; n++; }
        }
        avg = n > 0 ? sum / n : 0;
        label.setTextSize(ui.dp(12));
        label.setTextAlign(Paint.Align.CENTER);
        setContentDescription("Время экрана по дням");
    }

    long average() {
        return avg;
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), ui.dp(176));
    }

    @Override
    protected void onDraw(Canvas c) {
        plot.set(0, ui.dp(26), getWidth(), ui.dp(140));
        long max = Math.max(avg, 3_600_000L);
        for (long v : ms) max = Math.max(max, v);
        float col = plot.width() / ms.length, bw = Math.min(ui.dp(22), col * 0.42f);
        SimpleDateFormat dow = new SimpleDateFormat("EEEEEE", new Locale("ru"));
        for (int i = 0; i < ms.length; i++) {
            float cx = plot.left + col * (i + 0.5f);
            float h = Math.max(bw, plot.height() * ms[i] / max);
            if (ms[i] == 0) h = ui.dp(4);
            RectF b = new RectF(cx - bw / 2, plot.bottom - h, cx + bw / 2, plot.bottom);
            bar.setColor(i == picked ? ui.accent : (ui.dark ? 0xFF3A3A3A : 0xFFE3E3E3));
            c.drawRoundRect(b, bw / 2, bw / 2, bar);

            String d = cap(dow.format(new Date(start[i])));
            float ly = plot.bottom + ui.dp(24);
            if (i == picked) {
                label.setFakeBoldText(true);
                label.setColor(ui.accent);
            } else {
                label.setFakeBoldText(false);
                label.setColor(ui.sub);
            }
            c.drawText(d, cx, ly, label);
            // The battery used that day, over its bar.
            if (used != null && used[i] >= 0) {
                label.setFakeBoldText(i == picked);
                label.setColor(i == picked ? ui.accent : ui.sub);
                c.drawText(used[i] + "%", cx, plot.bottom - h - ui.dp(7), label);
            }
        }
        label.setFakeBoldText(false);

        if (avg > 0) {
            float ay = plot.bottom - plot.height() * avg / max;
            Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
            dash.setColor(ui.sub);
            dash.setStrokeWidth(Math.max(1, ui.dp(1)));
            dash.setStyle(Paint.Style.STROKE);
            dash.setPathEffect(new DashPathEffect(new float[]{ui.dp(4), ui.dp(4)}, 0));
            Path p = new Path();
            p.moveTo(plot.left, ay);
            p.lineTo(plot.right, ay);
            c.drawPath(p, dash);
        }
    }

    private static String cap(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) return true;
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            int i = (int) (e.getX() / (getWidth() / (float) ms.length));
            i = Math.max(0, Math.min(ms.length - 1, i));
            if (i != picked) {
                picked = i;
                invalidate();
                if (onPick != null) onPick.picked(i);
            }
            performClick();
            return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}

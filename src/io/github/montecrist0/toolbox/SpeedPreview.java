package io.github.montecrist0.toolbox;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/**
 * A tiny home screen where one app opens into a window and closes again, at the chosen speed.
 * Timed by the clock, not by ValueAnimator, so the system animation setting does not bend it.
 */
final class SpeedPreview extends View {
    private static final int OPEN_MS = 400, HOLD_MS = 600, COLS = 4, ROWS = 2, APP = 5;
    private final Ui ui;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float speed = 1;
    private long start = -1;

    SpeedPreview(Ui ui) {
        super(ui.c);
        this.ui = ui;
        setContentDescription("Пример анимации");
    }

    void play(float speed) {
        this.speed = speed > 0 ? speed : 1;
        start = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), ui.dp(190));
    }

    private void cell(int i, RectF out) {
        float pad = ui.dp(22), size = ui.dp(40);
        float gapX = (getWidth() - 2 * pad - COLS * size) / (COLS - 1);
        float top = ui.dp(34), gapY = ui.dp(30);
        float x = pad + (i % COLS) * (size + gapX), y = top + (i / COLS) * (size + gapY);
        out.set(x, y, x + size, y + size);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        p.setColor(ui.dark ? 0xFF2C2C2E : 0xFFE9E9EE);
        c.drawRoundRect(0, 0, w, h, ui.dp(22), ui.dp(22), p);
        for (int i = 0; i < COLS * ROWS; i++) {
            cell(i, r);
            p.setColor(i == APP ? ui.accent : ui.line);
            c.drawRoundRect(r, ui.dp(11), ui.dp(11), p);
        }
        float t = 0;
        boolean running = false;
        if (start >= 0) {
            float open = OPEN_MS / speed, hold = HOLD_MS;
            float e = SystemClock.uptimeMillis() - start;
            if (e < open) {
                float x = e / open;
                t = 1 - (1 - x) * (1 - x);
                running = true;
            } else if (e < open + hold) {
                t = 1;
                running = true;
            } else if (e < 2 * open + hold) {
                float x = (e - open - hold) / open;
                t = 1 - x * x;
                running = true;
            } else {
                start = -1;
            }
        }
        if (t > 0) {
            cell(APP, r);
            float in = ui.dp(8);
            float l = lerp(r.left, in, t), tp = lerp(r.top, in, t);
            float rt = lerp(r.right, w - in, t), b = lerp(r.bottom, h - in, t);
            float rad = lerp(ui.dp(11), ui.dp(16), t);
            p.setColor(ui.accent);
            c.drawRoundRect(l, tp, rt, b, rad, rad, p);
            p.setColor(0x55FFFFFF);
            p.setAlpha((int) (0x55 * t));
            float bw = rt - l;
            c.drawRoundRect(l + bw * 0.08f, tp + (b - tp) * 0.14f, l + bw * 0.6f,
                    tp + (b - tp) * 0.14f + ui.dp(10) * t, ui.dp(5), ui.dp(5), p);
            c.drawRoundRect(l + bw * 0.08f, tp + (b - tp) * 0.34f, rt - bw * 0.08f,
                    b - (b - tp) * 0.1f, ui.dp(10), ui.dp(10), p);
            p.setAlpha(0xFF);
        }
        if (running) postInvalidateOnAnimation();
    }

    private static float lerp(float a, float b, float t) { return a + (b - a) * t; }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_UP) {
            performClick();
            play(speed);
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}

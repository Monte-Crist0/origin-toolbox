package io.github.montecrist0.toolbox;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** A slider with evenly spaced stops that clicks on each one, like a speed picker in a video player. */
final class SpeedSlider extends View {
    interface Listener {
        /** The finger is over stop i; nothing applied yet. */
        void onMove(int i);
        /** The finger let go on stop i. */
        void onPick(int i);
    }

    private final Ui ui;
    private final String[] labels;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int index, over;
    private float dragX = -1;
    Listener listener;

    SpeedSlider(Ui ui, String[] labels, int index) {
        super(ui.c);
        this.ui = ui;
        this.labels = labels;
        this.index = over = Math.max(0, index);
        p.setTextAlign(Paint.Align.CENTER);
    }

    void setIndex(int i) {
        index = over = i;
        invalidate();
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(MeasureSpec.getSize(w), ui.dp(66));
    }

    private float pad() { return ui.dp(22); }

    private float xOf(int i) {
        return pad() + (getWidth() - 2 * pad()) * i / (labels.length - 1);
    }

    private int nearest(float x) {
        int i = Math.round((x - pad()) / (getWidth() - 2 * pad()) * (labels.length - 1));
        return Math.max(0, Math.min(labels.length - 1, i));
    }

    @Override
    protected void onDraw(Canvas c) {
        float y = ui.dp(20), th = ui.dp(4);
        float thumb = dragX >= 0 ? Math.max(pad(), Math.min(getWidth() - pad(), dragX)) : xOf(index);
        p.setColor(ui.offTrack);
        c.drawRoundRect(pad(), y - th / 2, getWidth() - pad(), y + th / 2, th, th, p);
        p.setColor(ui.accent);
        c.drawRoundRect(pad(), y - th / 2, thumb, y + th / 2, th, th, p);
        for (int i = 0; i < labels.length; i++) {
            p.setColor(xOf(i) <= thumb ? ui.accent : ui.offTrack);
            c.drawCircle(xOf(i), y, ui.dp(4), p);
        }
        p.setColor(ui.accent);
        c.drawCircle(thumb, y, ui.dp(13), p);
        p.setColor(0xFFFFFFFF);
        c.drawCircle(thumb, y, ui.dp(5), p);
        p.setTextSize(ui.dp(13));
        for (int i = 0; i < labels.length; i++) {
            boolean on = i == over;
            p.setColor(on ? ui.accent : ui.value);
            p.setTypeface(Typeface.create("sans-serif-medium", on ? Typeface.BOLD : Typeface.NORMAL));
            c.drawText(labels[i], xOf(i), ui.dp(58), p);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                // fall through
            case MotionEvent.ACTION_MOVE:
                dragX = e.getX();
                int n = nearest(dragX);
                if (n != over) {
                    over = n;
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (listener != null) listener.onMove(n);
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                index = over = nearest(e.getX());
                dragX = -1;
                invalidate();
                performClick();
                if (listener != null) listener.onPick(index);
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragX = -1;
                over = index;
                invalidate();
                if (listener != null) listener.onMove(index);
                return true;
        }
        return super.onTouchEvent(e);
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }
}

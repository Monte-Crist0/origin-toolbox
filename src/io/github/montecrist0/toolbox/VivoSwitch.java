package io.github.montecrist0.toolbox;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * The OriginOS switch: off is a grey outlined pill with a hollow grey ring on the left; on is a
 * soft accent pill with an accent ring on the right that glows a little.
 */
@SuppressLint("ViewConstructor")
final class VivoSwitch extends View {
    interface Listener {
        void onChanged(boolean checked);
    }

    private final Ui ui;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private boolean checked;
    private float pos; // 0 = off, 1 = on
    private Listener listener;

    VivoSwitch(Ui ui, boolean checked) {
        super(ui.c);
        this.ui = ui;
        this.checked = checked;
        pos = checked ? 1 : 0;
        setLayerType(LAYER_TYPE_SOFTWARE, null); // for the glow (setShadowLayer)
        setOnClickListener(v -> toggle());
        setContentDescription("Переключатель");
    }

    void setListener(Listener l) {
        listener = l;
    }

    boolean isChecked() {
        return checked;
    }

    private void toggle() {
        checked = !checked;
        ValueAnimator a = ValueAnimator.ofFloat(pos, checked ? 1 : 0);
        a.setDuration(220);
        a.setInterpolator(new PathInterpolator(0.3f, 0f, 0.1f, 1f));
        a.addUpdateListener(an -> {
            pos = (float) an.getAnimatedValue();
            invalidate();
        });
        a.start();
        if (listener != null) listener.onChanged(checked);
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(ui.dp(54), ui.dp(34));
    }

    private static int mix(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF, aa = a >>> 24;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF, ba = b >>> 24;
        return ((int) (aa + (ba - aa) * t) << 24) | ((int) (ar + (br - ar) * t) << 16)
                | ((int) (ag + (bg - ag) * t) << 8) | (int) (ab + (bb - ab) * t);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), cy = h / 2f;
        float trackW = ui.dp(46), left = (w - trackW) / 2f;
        float offH = ui.dp(22), onH = ui.dp(15);
        float th = offH + (onH - offH) * pos;
        rect.set(left, cy - th / 2, left + trackW, cy + th / 2);

        // Track: an outline when off, a filled soft pill when on (cross-fade).
        paint.clearShadowLayer();
        if (pos < 1) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(2.6f));
            paint.setColor(ui.offTrack);
            paint.setAlpha((int) (255 * (1 - pos)));
            c.drawRoundRect(rect, th / 2, th / 2, paint);
        }
        if (pos > 0) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.accentTrack);
            paint.setAlpha((int) (255 * pos));
            c.drawRoundRect(rect, th / 2, th / 2, paint);
        }

        // Thumb: a ring with the card color inside.
        float r = ui.dp(10.5f) + ui.dp(2) * pos;
        float x0 = left + ui.dp(11), x1 = left + trackW - ui.dp(11);
        float cx = x0 + (x1 - x0) * pos;
        int ring = mix(ui.offThumb, ui.accent, pos);
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ui.card);
        if (pos > 0.5f) paint.setShadowLayer(ui.dp(5), 0, 0, (ui.accent & 0x00FFFFFF)
                | ((int) (0x70 * pos) << 24));
        c.drawCircle(cx, cy, r, paint);
        paint.clearShadowLayer();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(ui.dp(3.2f));
        paint.setColor(ring);
        c.drawCircle(cx, cy, r - ui.dp(1.6f), paint);
    }
}

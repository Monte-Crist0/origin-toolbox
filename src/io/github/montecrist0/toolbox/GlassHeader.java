package io.github.montecrist0.toolbox;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ScrollView;

/**
 * The OriginOS frosted header: the page scrolling under it shows through blurred, and the blur
 * fades out at the bottom edge instead of ending in a line. On Android 12+ the page is drawn a
 * second time into a blurred RenderNode (a real backdrop blur); older versions get a plain tint.
 * Children (back button, title) are drawn on top as usual.
 */
@SuppressLint("ViewConstructor")
final class GlassHeader extends FrameLayout {
    /** The bottom strip where the glass fades out; the header's controls sit above it. */
    static final int FADE_DP = 22;

    private final Ui ui;
    private final ScrollView scroll;
    private final View page;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mask = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Object node; // RenderNode, API 29+; Object so the class loads on older versions
    private float glass; // 0..1 how much of the effect is shown
    private int lastH = -1;

    GlassHeader(Ui ui, ScrollView scroll, View page) {
        super(ui.c);
        this.ui = ui;
        this.scroll = scroll;
        this.page = page;
        setWillNotDraw(false);
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    void setGlass(float g) {
        g = Math.max(0, Math.min(1, g));
        if (g != glass) {
            glass = g;
            invalidate();
        } else if (g > 0) {
            invalidate(); // the content under it moved
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        if (glass > 0) drawBackdrop(canvas);
        super.dispatchDraw(canvas);
    }

    private void drawBackdrop(Canvas canvas) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        int fade = ui.dp(FADE_DP);
        int layer = canvas.saveLayer(0, 0, w, h, null);

        boolean blurred = false;
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated()) {
            RenderNode n = node instanceof RenderNode ? (RenderNode) node : new RenderNode("glass");
            node = n;
            n.setPosition(0, 0, w, h);
            RecordingCanvas rc = n.beginRecording(w, h);
            rc.drawColor(ui.bg);
            rc.translate(scroll.getLeft() + page.getLeft() - getLeft(),
                    scroll.getTop() + page.getTop() - scroll.getScrollY() - getTop());
            page.draw(rc);
            n.endRecording();
            if (lastH != h) {
                float r = ui.dp(14);
                n.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP));
                lastH = h;
            }
            ((RecordingCanvas) canvas).drawRenderNode(n);
            blurred = true;
        }

        // Tint: darker (lighter in light mode) at the top, so the status bar stays readable.
        int base = ui.bg & 0x00FFFFFF;
        int top = blurred ? (ui.dark ? 0x99 : 0xA6) : 0xEB;
        int bottom = blurred ? (ui.dark ? 0x80 : 0x99) : 0xEB;
        paint.setShader(new LinearGradient(0, 0, 0, h, base | (top << 24), base | (bottom << 24),
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        // Fade the whole backdrop out over the last few dp, and by the scroll progress.
        int a = (int) (255 * glass);
        mask.setShader(new LinearGradient(0, h - fade, 0, h, (a << 24), 0x00000000,
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, w, h, mask);
        mask.setShader(null);
        canvas.restoreToCount(layer);
    }
}

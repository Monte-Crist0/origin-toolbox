package io.github.montecrist0.toolbox;

import android.annotation.SuppressLint;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RecordingCanvas;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ScrollView;

/**
 * The floating tab bar of OriginOS 7 apps, as in vivo Calendar ("Calendar | To-dos"), rebuilt
 * from a frame-by-frame recording of it:
 * - at rest the chosen tab sits in a dark inner capsule;
 * - a touch turns that capsule into a clear glass lens within ~0.1 s that swells past the bar
 *   (about 1.3x wider, ~16% taller than the bar), with a bright rim and a rainbow fringe; what is
 *   under it is magnified and drawn in the accent colour;
 * - the lens follows the finger on a spring, so it lags and overshoots; its speed stretches it
 *   wide and squashes it flat;
 * - on release it springs to the nearest tab (or the one a fling points at), shrinks and goes
 *   dark again in ~0.2 s.
 * On Android 13+ a shader does the magnification and the bending at the rim.
 */
@SuppressLint("ViewConstructor")
final class GlassTabs extends View implements Choreographer.FrameCallback {
    interface Listener {
        void onSelected(int index);
    }

    // Signed distance to a rounded rectangle; inside the lens the content is sampled closer to
    // the centre (magnification) and pulled inward along the rim normal (refraction).
    private static final String LENS = ""
            + "uniform shader content;\n"
            + "uniform float4 rect;\n"
            + "uniform float radius;\n"
            + "uniform float zoom;\n"
            + "uniform float edge;\n"
            + "uniform float bend;\n"
            + "half4 main(float2 p) {\n"
            + "  float2 c = (rect.xy + rect.zw) * 0.5;\n"
            + "  float2 hs = (rect.zw - rect.xy) * 0.5;\n"
            + "  float2 q = p - c;\n"
            + "  float r = min(radius, min(hs.x, hs.y));\n"
            + "  float2 k = abs(q) - (hs - float2(r));\n"
            + "  float sd = length(max(k, float2(0.0))) + min(max(k.x, k.y), 0.0) - r;\n"
            + "  if (sd > 1.0) return half4(0.0);\n"
            + "  float a = clamp(0.5 - sd, 0.0, 1.0);\n"
            + "  float2 n;\n"
            + "  if (k.x > 0.0 && k.y > 0.0) n = sign(q) * normalize(k);\n"
            + "  else if (k.x > k.y) n = float2(sign(q.x), 0.0);\n"
            + "  else n = float2(0.0, sign(q.y));\n"
            + "  float t = clamp(1.0 + sd / edge, 0.0, 1.0);\n"
            + "  float2 s = c + q / zoom - n * bend * t * t;\n"
            + "  return content.eval(s) * a;\n"
            + "}\n";

    private final Ui ui;
    private final ScrollView scroll;
    private final View page;
    private final String[] labels;
    private final Drawable[] icons;
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path track = new Path(), lens = new Path();
    /** Room around the bar for the swollen lens. */
    private final float mx, my;
    private final float pad, itemW, barH;
    private int selected;
    private Listener listener;
    private Object blurNode, lensNode, shader; // RenderNode / RuntimeShader, Object for old APIs

    // Physics, in px and seconds.
    private float x, vx, target;   // lens centre, relative to the bar's left edge
    private float press, glass;    // swell 0..1 (finger down), glass 0..1 (touched or moving)
    private boolean down, dragging, ticking;
    private float downX, lastX;
    private long lastMoveNs, lastFrameNs;
    private float fingerV;

    GlassTabs(Ui ui, ScrollView scroll, View page, String[] labels, int[] iconRes, int selected) {
        super(ui.c);
        this.ui = ui;
        this.scroll = scroll;
        this.page = page;
        this.labels = labels;
        icons = new Drawable[iconRes.length];
        for (int i = 0; i < iconRes.length; i++) icons[i] = ui.c.getDrawable(iconRes[i]).mutate();
        this.selected = selected;
        // Measured from vivo Calendar's bar: 55 dp tall, 82 dp a tab, 4.5 dp inset.
        pad = ui.dp(4.5f);
        itemW = ui.dp(82);
        barH = ui.dp(55);
        mx = ui.dp(28);
        my = ui.dp(16);
        x = target = centre(selected);
        text.setTextSize(ui.dp(12));
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, 700, false));
        rim.setStyle(Paint.Style.STROKE);
        setContentDescription(labels[selected]);
        if (Build.VERSION.SDK_INT >= 28) setOutlineSpotShadowColor(0x66000000);
        setElevation(ui.dp(6));
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline o) {
                o.setRoundRect(Math.round(mx), Math.round(my), Math.round(mx + barW()),
                        Math.round(my + barH), barH / 2f);
            }
        });
    }

    void setListener(Listener l) {
        listener = l;
    }

    /** Space the view keeps around the bar, so the layout can place the bar itself. */
    int marginX() {
        return Math.round(mx);
    }

    int marginY() {
        return Math.round(my);
    }

    private float barW() {
        return itemW * labels.length + 2 * pad;
    }

    private float centre(int i) {
        return pad + itemW * (i + 0.5f);
    }

    @Override
    protected void onMeasure(int w, int h) {
        setMeasuredDimension(Math.round(barW() + 2 * mx), Math.round(barH + 2 * my));
    }

    // ---- physics -------------------------------------------------------------------------------

    private void kick() {
        if (!ticking) {
            ticking = true;
            lastFrameNs = 0;
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    @Override
    public void doFrame(long now) {
        float dt = lastFrameNs == 0 ? 1 / 120f : Math.min(1 / 30f, (now - lastFrameNs) / 1e9f);
        lastFrameNs = now;
        // Following the finger: stiff and nearly critically damped; free: softer, overshoots.
        float w = down ? 30f : 22f, z = down ? 0.9f : 0.62f;
        for (int i = 0; i < 4; i++) {
            float h = dt / 4;
            float a = -w * w * (x - target) - 2 * z * w * vx;
            vx += a * h;
            x += vx * h;
        }
        boolean moving = Math.abs(vx) > ui.dp(60) || Math.abs(x - target) > ui.dp(3);
        boolean still = Math.abs(vx) < ui.dp(4) && Math.abs(x - target) < 0.5f;
        press = approach(press, down ? 1 : 0, down ? 0.04f : 0.07f, dt);
        glass = approach(glass, down || moving ? 1 : 0, down || moving ? 0.025f : 0.05f, dt); // dark again in ~0.2 s
        invalidate();
        if (!down && still && press < 0.002f && glass < 0.002f) {
            x = target;
            vx = 0;
            press = glass = 0;
            ticking = false;
            invalidate();
        } else {
            Choreographer.getInstance().postFrameCallback(this);
        }
    }

    private static float approach(float v, float to, float tau, float dt) {
        return to + (v - to) * (float) Math.exp(-dt / tau);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        Choreographer.getInstance().removeFrameCallback(this);
        ticking = false;
    }

    // ---- drawing -------------------------------------------------------------------------------

    @Override
    protected void onDraw(Canvas canvas) {
        if (getWidth() == 0) return;
        float bw = barW(), r0 = barH / 2f;
        canvas.save();
        canvas.translate(mx, my);
        track.reset();
        track.addRoundRect(0, 0, bw, barH, r0, r0, Path.Direction.CW);

        // Lens geometry: swell with the touch, stretch wide and flat with speed.
        // Past the first or last tab the lens doesn't move: it gathers, narrower and taller,
        // as in Calendar (about -10% wide, +10% tall at full pull), and springs back.
        float lo = centre(0), hi = centre(labels.length - 1);
        float xd = Math.max(lo, Math.min(hi, x)), over = Math.abs(x - xd);
        float q = over / (over + ui.dp(18));
        float s = Math.min(1, Math.abs(vx) / (itemW * 8)) * (1 - q);
        float w0 = itemW, h0 = barH - 2 * pad;
        float sw = press * (1 - s);
        float lw = (w0 + (w0 * 1.32f - w0) * sw) * (1 + 0.40f * s) * (1 - 0.14f * q);
        float lh = (h0 + (barH * 1.16f - h0) * sw) * (1 - 0.22f * s) * (1 + 0.12f * q);
        float l = xd - lw / 2, t = barH / 2 - lh / 2, r = xd + lw / 2, b = barH / 2 + lh / 2, lr = lh / 2;
        lens.reset();
        lens.addRoundRect(l, t, r, b, lr, lr, Path.Direction.CW);

        // The bar: the page behind blurred, the tint, the labels outside the lens.
        boolean hw = canvas.isHardwareAccelerated();
        canvas.save();
        canvas.clipPath(track);
        boolean blurred = Build.VERSION.SDK_INT >= 31 && hw && drawBackdrop(canvas);
        fill.setShader(null);
        fill.setColor(tint(blurred));
        canvas.drawRect(0, 0, bw, barH, fill);
        if (Build.VERSION.SDK_INT >= 26) canvas.clipOutPath(lens);
        drawItems(canvas, ui.dark ? 0xFFB4B4B4 : 0xFF7A7A7A);
        canvas.restore();
        rim.setStrokeWidth(Math.max(1, ui.dp(1)));
        rim.setShader(new LinearGradient(0, 0, 0, barH, ui.dark ? 0x55FFFFFF : 0xCCFFFFFF,
                ui.dark ? 0x10FFFFFF : 0x14000000, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(0.5f, 0.5f, bw - 0.5f, barH - 0.5f, r0, r0, rim);

        // The lens: glass while touched or moving, the dark capsule at rest.
        boolean lensDrawn = Build.VERSION.SDK_INT >= 33 && hw && drawLens(canvas, l, t, r, b, lr, blurred);
        if (!lensDrawn && glass > 0.01f) {
            // No shader: the same look, just without the magnification.
            canvas.save();
            canvas.clipPath(lens);
            fill.setColor(tint(blurred));
            canvas.drawRect(l, t, r, b, fill);
            drawItems(canvas, ui.accent);
            canvas.restore();
        }
        float dark = 1 - glass;
        if (!lensDrawn && dark > 0.01f) {
            int layer = canvas.saveLayerAlpha(l - 2, t - 2, r + 2, b + 2, Math.round(255 * dark));
            fill.setColor(ui.dark ? 0xFF1B1B1B : 0xFFFFFFFF);
            canvas.drawPath(lens, fill);
            canvas.clipPath(lens);
            drawItems(canvas, ui.accent);
            canvas.restoreToCount(layer);
        }
        drawRim(canvas, l, t, r, b, lr);
        canvas.restore();
    }

    private int tint(boolean blurred) {
        return blurred ? (ui.dark ? 0xC03A3A3A : 0xC8F2F2F4) : (ui.dark ? 0xF03A3A3A : 0xF5F2F2F4);
    }

    private void drawRim(Canvas c, float l, float t, float r, float b, float lr) {
        float sw = ui.dp(1.2f);
        // A faint edge on the dark capsule, a bright one on the glass.
        int a = Math.round(0xD8 * glass);
        if (a < 4) return;
        rim.setStrokeWidth(sw);
        rim.setShader(new LinearGradient(l, t, l, b, (a << 24) | 0xFFFFFF,
                (Math.round(a * 0.55f) << 24) | 0xFFFFFF, Shader.TileMode.CLAMP));
        c.drawRoundRect(l + sw / 2, t + sw / 2, r - sw / 2, b - sw / 2, lr, lr, rim);
        if (glass < 0.05f) return;
        // Rainbow fringe just inside the rim, strongest at the corners, like dispersion.
        int f = Math.round(0x60 * glass);
        int cy = (f << 24) | 0x40E0FF, or = (f << 24) | 0xFFB040, mg = (f << 24) | 0xC060FF, n = 0x00FFFFFF;
        rim.setShader(new SweepGradient((l + r) / 2, (t + b) / 2,
                new int[]{n, n, cy, n, n, or, n, n, mg, n, n, or, n, n},
                // corners of a wide pill sit near 1/8, 3/8, 5/8, 7/8 of the sweep
                new float[]{0f, 0.08f, 0.125f, 0.17f, 0.33f, 0.375f, 0.42f, 0.58f, 0.625f, 0.67f, 0.83f, 0.875f, 0.92f, 1f}));
        rim.setStrokeWidth(ui.dp(1.6f));
        float in = sw + ui.dp(0.8f);
        c.drawRoundRect(l + in, t + in, r - in, b - in, lr - in, lr - in, rim);
        rim.setShader(null);
    }

    private boolean drawBackdrop(Canvas canvas) {
        try {
            RenderNode n = blurNode instanceof RenderNode ? (RenderNode) blurNode : new RenderNode("tabs");
            if (blurNode == null) {
                float br = ui.dp(18);
                n.setRenderEffect(RenderEffect.createBlurEffect(br, br, Shader.TileMode.CLAMP));
            }
            blurNode = n;
            int w = getWidth(), h = getHeight();
            n.setPosition(0, 0, w, h);
            RecordingCanvas rc = n.beginRecording(w, h);
            rc.drawColor(ui.bg);
            rc.translate(scroll.getLeft() + page.getLeft() - getLeft(),
                    scroll.getTop() + page.getTop() - scroll.getScrollY() - getTop());
            page.draw(rc);
            n.endRecording();
            canvas.save();
            canvas.translate(-mx, -my);
            ((RecordingCanvas) canvas).drawRenderNode(n);
            canvas.restore();
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private void drawItems(Canvas c, int color) {
        text.setColor(color);
        int is = ui.dp(21);
        float iconTop = barH / 2f - ui.dp(16);
        float base = barH / 2f + ui.dp(17);
        for (int i = 0; i < labels.length; i++) {
            float cx = centre(i);
            Drawable d = icons[i];
            d.setTint(color);
            d.setBounds(Math.round(cx - is / 2f), Math.round(iconTop), Math.round(cx + is / 2f),
                    Math.round(iconTop + is));
            d.draw(c);
            c.drawText(labels[i], cx, base, text);
        }
    }

    /** What the glass sees: the page and the bar, every label in the accent colour. */
    private boolean drawLens(Canvas canvas, float l, float t, float r, float b, float lr, boolean blurred) {
        try {
            RenderNode node = lensNode instanceof RenderNode ? (RenderNode) lensNode : new RenderNode("lens");
            RuntimeShader sh = shader instanceof RuntimeShader ? (RuntimeShader) shader : new RuntimeShader(LENS);
            lensNode = node;
            shader = sh;
            int w = getWidth(), h = getHeight();
            node.setPosition(0, 0, w, h);
            RecordingCanvas rc = node.beginRecording(w, h);
            if (blurNode instanceof RenderNode) rc.drawRenderNode((RenderNode) blurNode);
            rc.translate(mx, my);
            rc.save();
            rc.clipPath(track);
            fill.setColor(tint(blurred));
            rc.drawRect(0, 0, barW(), barH, fill);
            float dark = 1 - glass;
            if (dark > 0.01f) {
                fill.setColor(ui.dark ? 0xFF1B1B1B : 0xFFFFFFFF);
                fill.setAlpha(Math.round(255 * dark));
                rc.drawPath(lens, fill);
                fill.setAlpha(255);
            }
            drawItems(rc, ui.accent);
            rc.restore();
            node.endRecording();
            sh.setFloatUniform("rect", l + mx, t + my, r + mx, b + my);
            sh.setFloatUniform("radius", lr);
            sh.setFloatUniform("zoom", 1f + 0.10f * press + 0.04f * glass);
            sh.setFloatUniform("edge", ui.dp(8) + ui.dp(3) * press);
            sh.setFloatUniform("bend", ui.dp(2.5f) * glass + ui.dp(3.5f) * press);
            node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(sh, "content"));
            canvas.save();
            canvas.translate(-mx, -my);
            ((RecordingCanvas) canvas).drawRenderNode(node);
            canvas.restore();
            // A whisper of white so the glass reads as glass over a dark page.
            if (glass > 0.01f) {
                fill.setColor(((Math.round((ui.dark ? 0x16 : 0x30) * glass)) << 24) | 0xFFFFFF);
                canvas.drawPath(lens, fill);
            }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    // ---- touch ---------------------------------------------------------------------------------

    @Override
    @SuppressLint("ClickableViewAccessibility")
    public boolean onTouchEvent(MotionEvent e) {
        float fx = e.getX() - mx;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (fx < -mx / 2 || fx > barW() + mx / 2) return false;
                down = true;
                dragging = false;
                downX = lastX = fx;
                fingerV = 0;
                lastMoveNs = e.getEventTime() * 1_000_000L;
                getParent().requestDisallowInterceptTouchEvent(true);
                follow(fx);
                kick();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(fx - downX) > ui.dp(4)) dragging = true;
                long ns = e.getEventTime() * 1_000_000L;
                float dts = Math.max(1e-3f, (ns - lastMoveNs) / 1e9f);
                fingerV = 0.6f * fingerV + 0.4f * (fx - lastX) / dts;
                lastX = fx;
                lastMoveNs = ns;
                follow(fx);
                kick();
                return true;
            case MotionEvent.ACTION_UP:
                down = false;
                int i;
                if (dragging) {
                    float projected = fx + fingerV * 0.12f; // a fling points to the next tab
                    i = Math.round((projected - pad) / itemW - 0.5f);
                } else {
                    i = (int) Math.floor((fx - pad) / itemW);
                }
                settle(Math.max(0, Math.min(labels.length - 1, i)));
                return true;
            case MotionEvent.ACTION_CANCEL:
                down = false;
                settle(selected);
                return true;
        }
        return false;
    }

    /** The lens goes to the finger; past the ends it stays and gathers (see onDraw). */
    private void follow(float fx) {
        float lo = centre(0), hi = centre(labels.length - 1);
        // The finger may go past the end; the lens only gathers, up to a point.
        fx = Math.max(lo - ui.dp(48), Math.min(hi + ui.dp(48), fx));
        target = fx;
    }

    private void settle(int i) {
        target = centre(i);
        kick();
        if (i != selected) {
            selected = i;
            setContentDescription(labels[i]);
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (listener != null) listener.onSelected(i);
        }
    }
}

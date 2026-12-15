package io.github.montecrist0.toolbox;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * OriginOS look for the code-built screens (no XML layouts, no AndroidX): the colors and sizes
 * of vivo Settings, measured from its screenshots (dark) and matched for light mode.
 */
final class Ui {
    final Context c;
    final boolean dark;
    final int bg, card, text, heading, sub, value, section, chevron, line, accent, accentTrack,
            offTrack, offThumb, amber, glassFill, glassBorder, pressed;

    Ui(Context c) {
        this.c = c;
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        bg = dark ? 0xFF000000 : 0xFFF4F4F6;
        card = dark ? 0xFF202020 : 0xFFFFFFFF;
        text = dark ? 0xFFE9E9E9 : 0xFF1A1A1A;
        heading = dark ? 0xFFD9D9D9 : 0xFF000000;
        sub = dark ? 0xFFB1B1B1 : 0xFF808080;
        value = dark ? 0xFFA6A6A6 : 0xFF8A8A8A;
        section = dark ? 0xFFA6A6A6 : 0xFF808080;
        chevron = dark ? 0xFF909090 : 0xFFB8B8B8;
        line = dark ? 0xFF414141 : 0xFFE8E8E8;
        accent = dark ? 0xFF4483F7 : 0xFF3E7BFA;
        accentTrack = dark ? 0xFF293D60 : 0xFFCFDEFE;
        offTrack = dark ? 0xFF5C5C5C : 0xFFC4C4C4;
        offThumb = dark ? 0xFF737373 : 0xFFC4C4C4;
        amber = dark ? 0xFFFFB340 : 0xFFD97B00;
        glassFill = dark ? 0x3BFFFFFF : 0xB3FFFFFF;
        glassBorder = dark ? 0x2BFFFFFF : 0x14000000;
        pressed = dark ? 0x1FFFFFFF : 0x14000000;
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static GradientDrawable rounded(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    /** Frosted-glass fill with a hairline rim: the back button, icon tiles. */
    GradientDrawable glass(float radiusPx) {
        GradientDrawable d = rounded(glassFill, radiusPx);
        d.setStroke(Math.max(1, dp(0.7f)), glassBorder);
        return d;
    }

    /** Press feedback; with no content it is masked to the view's bounds. */
    Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(pressed), content,
                content == null ? rounded(0xFFFFFFFF, 0) : null);
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    TextView label(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.08f);
        t.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        return t;
    }

    TextView medium(String s, float sp, int color) {
        TextView t = label(s, sp, color, false);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    /** Grey group caption above a card. */
    TextView section(LinearLayout page, String s) {
        TextView t = medium(s, 15, section);
        LinearLayout.LayoutParams p = matchWrap(dp(26));
        p.bottomMargin = dp(10);
        p.leftMargin = dp(6);
        page.addView(t, p);
        return t;
    }

    /** Small grey note under a card. */
    TextView footnote(LinearLayout page, String s) {
        TextView t = label(s, 13, section, false);
        LinearLayout.LayoutParams p = matchWrap(dp(10));
        p.leftMargin = dp(6);
        p.rightMargin = dp(6);
        page.addView(t, p);
        return t;
    }

    /** A rounded group of rows; rows go in with {@link #addRow}. */
    LinearLayout card(LinearLayout page, int topDp) {
        // Solid, like vivo Settings: glass is only for chrome that floats over content.
        LinearLayout l = column();
        l.setBackground(rounded(card, dp(28)));
        l.setClipToOutline(true); // row ripples follow the corners
        l.setPadding(0, dp(4), 0, dp(4));
        page.addView(l, matchWrap(dp(topDp)));
        return l;
    }

    /** One settings row, made by {@link #row}. */
    static final class Row {
        LinearLayout view;
        ImageView icon;
        TextView title, subtitle;
        int textStart;
    }

    /**
     * A vivo settings row: optional leading icon (iconDp 0 = none), title, optional subtitle,
     * optional trailing view, optional chevron.
     */
    Row row(Drawable icon, int iconDp, String title, String subtitle, int subtitleColor,
            View trailing, boolean chevronOn) {
        Row r = new Row();
        LinearLayout v = row();
        boolean tall = subtitle != null;
        v.setMinimumHeight(dp(icon != null ? 60 : 56));
        v.setPadding(dp(18), dp(tall ? 13 : 8), dp(18), dp(tall ? 13 : 8));
        r.textStart = dp(18);
        if (icon != null) {
            ImageView iv = new ImageView(c);
            iv.setImageDrawable(icon instanceof StepMark ? icon : new AppIcon(icon));
            iv.setScaleType(ImageView.ScaleType.FIT_XY);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(iconDp), dp(iconDp));
            ip.rightMargin = dp(14);
            v.addView(iv, ip);
            r.icon = iv;
            r.textStart = dp(18 + iconDp + 14);
        }
        LinearLayout texts = column();
        r.title = label(title, 17, text, false);
        texts.addView(r.title);
        if (subtitle != null) {
            r.subtitle = label(subtitle, 14, subtitleColor, false);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sp.topMargin = dp(2);
            texts.addView(r.subtitle, sp);
        }
        v.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (trailing != null) {
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tp.leftMargin = dp(12);
            v.addView(trailing, tp);
        }
        if (chevronOn) {
            View ch = new View(c);
            ch.setBackground(new Chevron(chevron, false));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(14), dp(24));
            cp.leftMargin = dp(trailing != null ? 4 : 12);
            v.addView(ch, cp);
        }
        r.view = v;
        return r;
    }

    /** Grey value text at the right end of a row. */
    TextView value(String s, int color) {
        TextView t = label(s, 15, color, false);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /** Adds a row to a card, with a hairline divider above it that starts at the row's text. */
    Row addRow(LinearLayout card, Row r, View.OnClickListener onClick) {
        if (card.getChildCount() > 0) {
            View d = new View(c);
            d.setBackgroundColor(line);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 1);
            p.leftMargin = r.textStart;
            card.addView(d, p);
        }
        if (onClick != null) {
            r.view.setBackground(ripple(null));
            r.view.setOnClickListener(onClick);
        }
        card.addView(r.view, matchWrap(0));
        return r;
    }

    static LinearLayout.LayoutParams matchWrap(int topMarginPx) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = topMarginPx;
        return p;
    }

    /** Thin vivo chevron, drawn as a path so it stays crisp. */
    final class Chevron extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean left;

        Chevron(int color, boolean left) {
            this.left = left;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeWidth(dp(left ? 2.6f : 2f));
        }

        @Override
        public void draw(Canvas canvas) {
            float cx = getBounds().exactCenterX(), cy = getBounds().exactCenterY();
            float half = left ? dp(8.5f) : dp(6.5f);
            float depth = half * 0.95f;
            Path p = new Path();
            float s = left ? 1 : -1;
            p.moveTo(cx + s * depth / 2, cy - half);
            p.lineTo(cx - s * depth / 2, cy);
            p.lineTo(cx + s * depth / 2, cy + half);
            canvas.drawPath(p, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Setup step marker: an accent disc with a check when done, an empty ring when not. */
    final class StepMark extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean done;

        StepMark(boolean done) {
            this.done = done;
        }

        @Override
        public void draw(Canvas canvas) {
            float s = Math.min(getBounds().width(), getBounds().height());
            float cx = getBounds().exactCenterX(), cy = getBounds().exactCenterY();
            float r = s / 2f - dp(2);
            if (done) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(accent);
                canvas.drawCircle(cx, cy, r + dp(1), paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2.2f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                paint.setColor(0xFFFFFFFF);
                Path p = new Path();
                p.moveTo(cx - r * 0.42f, cy + r * 0.02f);
                p.lineTo(cx - r * 0.1f, cy + r * 0.34f);
                p.lineTo(cx + r * 0.45f, cy - r * 0.3f);
                canvas.drawPath(p, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2.5f));
                paint.setColor(chevron);
                canvas.drawCircle(cx, cy, r, paint);
            }
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** A thin magnifying glass for search fields. */
    final class Magnifier extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Magnifier(int color) {
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(dp(1.8f));
            p.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            float s = Math.min(b.width(), b.height());
            float r = s * 0.32f, cx = b.left + s * 0.42f, cy = b.top + s * 0.42f;
            c.drawCircle(cx, cy, r, p);
            float d = r * 0.7071f;
            c.drawLine(cx + d, cy + d, b.left + s * 0.88f, b.top + s * 0.88f, p);
        }

        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /**
     * An app icon in the launcher's rounded-square shape. Adaptive icons are drawn from their
     * layers (full bleed); plain bitmaps are stretched to the tile and clipped, so vivo's square
     * system icons look the same as on the home screen.
     */
    static final class AppIcon extends Drawable {
        private final Drawable icon;
        private final Path clip = new Path();
        private final RectF r = new RectF();

        AppIcon(Drawable icon) {
            this.icon = icon;
        }

        @Override public int getIntrinsicWidth() { return 144; }
        @Override public int getIntrinsicHeight() { return 144; }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            r.set(b);
            clip.reset();
            float rad = b.width() * 0.3f;
            clip.addRoundRect(r, rad, rad, Path.Direction.CW);
            int save = canvas.save();
            canvas.clipPath(clip);
            if (icon instanceof AdaptiveIconDrawable) {
                AdaptiveIconDrawable a = (AdaptiveIconDrawable) icon;
                int out = b.width() / 4; // layers are 108dp for a 72dp visible area
                for (Drawable layer : new Drawable[]{a.getBackground(), a.getForeground()}) {
                    if (layer == null) continue;
                    layer.setBounds(b.left - out, b.top - out, b.right + out, b.bottom + out);
                    layer.draw(canvas);
                }
            } else {
                trimmed();
                if (bmp != null) {
                    canvas.drawBitmap(bmp, trim, b, paint);
                } else {
                    icon.setBounds(b);
                    icon.draw(canvas);
                }
            }
            canvas.restoreToCount(save);
        }

        private android.graphics.Bitmap bmp;
        private final android.graphics.Rect trim = new android.graphics.Rect();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private boolean tried;

        /**
         * vivo hands out its system icons as a square picture with empty margins around it; cut
         * the margins off once, so the picture fills the tile like on the home screen.
         */
        private void trimmed() {
            if (tried) return;
            tried = true;
            try {
                int n = 144;
                bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888);
                Canvas c = new Canvas(bmp);
                icon.setBounds(0, 0, n, n);
                icon.draw(c);
                int[] px = new int[n * n];
                bmp.getPixels(px, 0, n, 0, 0, n, n);
                int l = n, t = n, r = -1, btm = -1;
                for (int y = 0; y < n; y++) {
                    for (int x = 0; x < n; x++) {
                        if ((px[y * n + x] >>> 24) > 24) {
                            if (x < l) l = x;
                            if (x > r) r = x;
                            if (y < t) t = y;
                            if (y > btm) btm = y;
                        }
                    }
                }
                if (r < l || btm < t) { bmp = null; return; }
                trim.set(l, t, r + 1, btm + 1);
            } catch (Throwable e) {
                bmp = null;
            }
        }

        @Override public void setAlpha(int alpha) { icon.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { icon.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}

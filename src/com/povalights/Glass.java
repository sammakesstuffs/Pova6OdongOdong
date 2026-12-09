package com.povalights;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small "liquid glass" UI kit matching the Figma design (iOS 26 style, dark). */
public final class Glass {
    public static final int BLUE = Color.rgb(10, 132, 255);
    public static final int GREEN = Color.rgb(52, 199, 89);
    public static final int GREY_TEXT = Color.rgb(135, 132, 132);

    /** design px -> screen px (the Figma frames are 401 px wide) */
    public static float s = 1f;

    private Glass() {}

    public static int px(float designPx) { return Math.round(designPx * s); }

    // ------------------------------------------------------------------ glass surface

    /** Translucent dark glass with a bright rim that fades down, like the Figma "Liquid Glass - Clear". */
    public static class GlassDrawable extends Drawable {
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float radius;
        int tint = 0;

        public GlassDrawable(float radius) {
            this.radius = radius;
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1.2f, s * 1.1f));
        }

        public GlassDrawable tint(int c) { tint = c; invalidateSelf(); return this; }

        @Override public void draw(Canvas c) {
            RectF r = new RectF(getBounds());
            r.inset(rim.getStrokeWidth() / 2, rim.getStrokeWidth() / 2);
            float rad = Math.min(radius, r.height() / 2);
            if (tint != 0) {
                fill.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                        lighten(tint, 0.18f), tint, Shader.TileMode.CLAMP));
            } else {
                fill.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                        Color.argb(52, 255, 255, 255), Color.argb(18, 255, 255, 255), Shader.TileMode.CLAMP));
            }
            c.drawRoundRect(r, rad, rad, fill);
            rim.setShader(new LinearGradient(0, r.top, 0, r.bottom,
                    new int[]{Color.argb(140, 255, 255, 255), Color.argb(22, 255, 255, 255), Color.argb(60, 255, 255, 255)},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRoundRect(r, rad, rad, rim);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static int lighten(int c, float f) {
        int r = Color.red(c), g = Color.green(c), b = Color.blue(c);
        return Color.argb(Color.alpha(c), r + (int) ((255 - r) * f), g + (int) ((255 - g) * f), b + (int) ((255 - b) * f));
    }

    /** A glass card: vertical column with design padding. */
    public static LinearLayout card(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(new GlassDrawable(px(30)));
        l.setPadding(px(23), px(12), px(17), px(12));
        return l;
    }

    public static LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.leftMargin = px(14);
        lp.rightMargin = px(15);
        lp.topMargin = px(18);
        return lp;
    }

    // ------------------------------------------------------------------ text

    public static TextView label(Context c, String t, float sizePx, int color) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextColor(color);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(sizePx));
        v.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        v.setIncludeFontPadding(false);
        return v;
    }

    /** Row: label on the left, any view on the right. */
    public static LinearLayout row(Context c, View left, View right) {
        LinearLayout r = new LinearLayout(c);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(px(40));
        if ("popup".equals(left.getTag())) {
            // pickers keep their natural width so the chevron sits right after the text
            r.addView(left, new LinearLayout.LayoutParams(-2, -2));
            r.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
        } else {
            r.addView(left, new LinearLayout.LayoutParams(0, -2, 1));
        }
        if (right != null) r.addView(right);
        return r;
    }

    // ------------------------------------------------------------------ switch

    /** iOS-style switch: green pill track, white elongated knob. */
    public static class Switch extends View {
        public interface Listener { void onChange(boolean on); }
        private boolean on;
        private float pos;
        private Listener l;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        public Switch(Context c, boolean on, Listener l) {
            super(c);
            this.on = on;
            this.pos = on ? 1 : 0;
            this.l = l;
            setOnClickListener(v -> set(!this.on, true));
        }

        public void set(boolean v, boolean notify) {
            if (v == on && notify) return;
            on = v;
            ValueAnimator a = ValueAnimator.ofFloat(pos, on ? 1 : 0).setDuration(220);
            a.addUpdateListener(x -> { pos = (float) x.getAnimatedValue(); invalidate(); });
            a.start();
            if (notify && l != null) l.onChange(on);
        }

        public boolean isOn() { return on; }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(px(64), px(28)); }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = h / 2;
            int off = Color.argb(90, 120, 120, 128);
            p.setColor(blend(off, GREEN, pos));
            c.drawRoundRect(new RectF(0, 0, w, h), rad, rad, p);
            float kw = px(39), kh = px(24), m = px(2);
            float x = m + (w - kw - 2 * m) * pos;
            p.setColor(Color.WHITE);
            c.drawRoundRect(new RectF(x, m, x + kw, m + kh), kh / 2, kh / 2, p);
        }
    }

    static int blend(int a, int b, float t) {
        return Color.argb((int) (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t),
                (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    // ------------------------------------------------------------------ buttons

    /** Big liquid-glass pill button for the mode picker. */
    public static TextView modeButton(Context c, String t, boolean selected) {
        TextView b = new TextView(c);
        b.setText(t);
        b.setGravity(Gravity.CENTER);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(19));
        styleMode(b, selected);
        return b;
    }

    public static void styleMode(TextView b, boolean selected) {
        if (selected) {
            b.setBackground(new GlassDrawable(px(24)).tint(BLUE));
            b.setTextColor(Color.WHITE);
        } else {
            b.setBackground(new GlassDrawable(px(24)).tint(Color.argb(200, 150, 150, 150)));
            b.setTextColor(Color.rgb(92, 92, 92));
        }
    }

    /** Blue text with an up/down chevron; opens a chooser. */
    public static TextView popup(Context c, String t) {
        TextView v = new TextView(c) {
            final Paint cp = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas cv) {
                super.onDraw(cv);
                cp.setColor(BLUE);
                cp.setStyle(Paint.Style.STROKE);
                cp.setStrokeWidth(px(2));
                cp.setStrokeCap(Paint.Cap.ROUND);
                cp.setStrokeJoin(Paint.Join.ROUND);
                float x = getWidth() - px(8), cy = getHeight() / 2f, d = px(3.5f);
                Path pth = new Path();
                pth.moveTo(x - d, cy - px(1.5f)); pth.lineTo(x, cy - px(1.5f) - d); pth.lineTo(x + d, cy - px(1.5f));
                pth.moveTo(x - d, cy + px(1.5f)); pth.lineTo(x, cy + px(1.5f) + d); pth.lineTo(x + d, cy + px(1.5f));
                cv.drawPath(pth, cp);
            }
        };
        v.setText(t);
        v.setTextColor(BLUE);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(17));
        v.setPadding(0, px(10), px(22), px(10));
        v.setTag("popup");
        return v;
    }

    /** Small blue "▶ Play" pill. */
    public static TextView play(Context c) {
        TextView v = new TextView(c);
        v.setText("▶ Play");
        v.setTextColor(Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(14));
        v.setBackground(new GlassDrawable(px(14)).tint(BLUE));
        v.setLayoutParams(new LinearLayout.LayoutParams(px(66), px(28)));
        return v;
    }

    /** Round blue "+" glass button. */
    public static TextView plus(Context c) {
        TextView v = new TextView(c);
        v.setText("+");
        v.setTextColor(Color.WHITE);
        v.setGravity(Gravity.CENTER);
        v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(22));
        v.setBackground(new GlassDrawable(px(25)).tint(BLUE));
        return v;
    }

    // ------------------------------------------------------------------ slider

    /** iOS-style slider with tick marks and an elongated white knob. Optional slow/fast glyphs. */
    public static class Slider extends View {
        public interface Listener { void onChange(float v); }
        public interface Format { String text(float v); }
        private float v;                 // 0..1
        private Format fmt = x -> Math.round(x * 100) + "%";

        /** How the small number above the knob is written (v is 0..1). */
        public Slider format(Format f) { fmt = f; invalidate(); return this; }
        private final boolean glyphs;
        private final Listener l;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        public Slider(Context c, float value, boolean glyphs, Listener l) {
            super(c);
            this.v = value;
            this.glyphs = glyphs;
            this.l = l;
        }

        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), px(62)); }

        private float x0() { return glyphs ? px(58) : px(5); }
        private float x1() { return getWidth() - (glyphs ? px(58) : px(5)); }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) getParent().requestDisallowInterceptTouchEvent(true);
            float nv = (e.getX() - x0()) / (x1() - x0());
            v = Math.max(0, Math.min(1, nv));
            invalidate();
            if (l != null && (e.getAction() == MotionEvent.ACTION_MOVE || e.getAction() == MotionEvent.ACTION_UP)) l.onChange(v);
            return true;
        }

        @Override protected void onDraw(Canvas c) {
            float cy = getHeight() * 0.62f, a = x0(), b = x1();
            p.setColor(Color.argb(70, 120, 120, 128));
            c.drawRoundRect(new RectF(a, cy - px(3), b, cy + px(3)), px(3), px(3), p);
            p.setColor(Color.argb(140, 255, 255, 255));
            c.drawRoundRect(new RectF(a, cy - px(3), a + (b - a) * v, cy + px(3)), px(3), px(3), p);
            p.setColor(Color.argb(90, 160, 160, 160));
            for (int i = 1; i < 6; i++) c.drawCircle(a + (b - a) * i / 6f, cy + px(10), px(1.3f), p);
            if (glyphs) {
                p.setColor(Color.argb(120, 160, 160, 160));
                p.setTextSize(px(20));
                p.setTextAlign(Paint.Align.CENTER);
                c.drawText("‹", px(30), cy + px(7), p);
                c.drawText("»", getWidth() - px(30), cy + px(7), p);
            }
            float kw = px(38), kh = px(24), kx = a + (b - a) * v - kw / 2;
            kx = Math.max(a - kw / 4, Math.min(b - kw * 3 / 4, kx));
            p.setColor(Color.WHITE);
            c.drawRoundRect(new RectF(kx, cy - kh / 2, kx + kw, cy + kh / 2), kh / 2, kh / 2, p);
            // small value label above the knob
            p.setColor(Color.argb(200, 255, 255, 255));
            p.setTextSize(px(12));
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(fmt.text(v), kx + kw / 2, cy - kh / 2 - px(5), p);
        }
    }

    public static View divider(Context c) {
        View d = new View(c);
        d.setBackgroundColor(Color.argb(40, 255, 255, 255));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Math.max(1, px(0.6f)));
        lp.topMargin = px(4);
        d.setLayoutParams(lp);
        return d;
    }
}

package com.povalights;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Draws the Pova 6 back with its Y light bar and shows the LEDs live.
 * MIRROR: shows exactly what the app is sending to the real LEDs.
 * LOCAL: renders an animation on screen only (used when nothing is playing, and in the editor).
 *
 * The LED positions come from ARMS below (one polyline per arm, phone-back coordinates
 * 0..1). Each arm is a double row: LEDs are placed by their distance from the centre
 * (Geo.T) and their row. Replace ARMS with the exact layout when it's available.
 */
public class LedPreviewView extends View {
    /** Renders levels 0..1 for each LED at time t (seconds). */
    public interface Source { void render(double t, float[] out); }

    // x, y pairs in phone-back coordinates (0..1 across the width / height), from the centre outwards.
    // arm 0 = long arm going down-left (with the step), arm 1 = up, arm 2 = right.
    static final float[][] ARMS = {
            {0.647f, 0.198f, 0.610f, 0.223f, 0.579f, 0.246f, 0.547f, 0.254f, 0.512f, 0.260f, 0.477f, 0.270f},
            {0.703f, 0.168f, 0.707f, 0.027f},
            {0.720f, 0.178f, 0.906f, 0.208f},
    };
    /** half the distance between the two rows of each arm */
    static final float[] ROW_GAP = {0.010f, 0.014f, 0.010f};
    /** swap the two rows of an arm (the long arm's rows are wired the other way round) */
    static final boolean[] ROW_FLIP = {true, false, false};
    static final float ASPECT = 2.15f;        // phone back height / width
    static final float VIEW_TOP = 0.0f, VIEW_BOTTOM = 0.34f;   // the part of the back that is shown

    private final float[] lv = new float[Patterns.N];
    private final float[] px = new float[Patterns.N], py = new float[Patterns.N];
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Source source, fallback;
    private long t0 = System.currentTimeMillis();
    private String caption = "";
    private int laidW, laidH;

    public LedPreviewView(Context c) {
        super(c);
        StockFx.load(c);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    /** null = mirror the real LEDs. */
    public void setSource(Source s) { source = s; t0 = System.currentTimeMillis(); }

    /** Used in mirror mode while the real LEDs aren't being driven by the app. */
    public void setFallback(Source s) { fallback = s; }

    public void setCaption(String s) { caption = s == null ? "" : s; }

    @Override protected void onMeasure(int w, int h) {
        int width = MeasureSpec.getSize(w);
        if (photo != null) { setMeasuredDimension(width, Math.round(width * photo.getHeight() / (float) photo.getWidth())); return; }
        if (header && MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) { setMeasuredDimension(width, MeasureSpec.getSize(h)); return; }
        float shownH = (VIEW_BOTTOM - VIEW_TOP) * ASPECT;
        setMeasuredDimension(width, Math.round(width * shownH * 0.92f));
    }

    private float sx(float x) {
        if (photo != null) return (PH_X0 + x * PH_W) * getWidth() / photo.getWidth();
        return x * getWidth();
    }

    // ---- photo mode: LEDs drawn on top of the real phone picture (Figma design)
    private android.graphics.Bitmap photo;
    /** phone-back box inside the cropped photo (pixels of res/drawable-nodpi/phone_back.png) */
    static final float PH_X0 = 52.5f, PH_Y0 = 181f - 84f, PH_W = 451.5f;
    private final android.graphics.Path clip = new android.graphics.Path();

    public void setPhoto(android.graphics.Bitmap b) { photo = b; laidW = -1; requestLayout(); }

    /** Work out each LED's spot on screen from the arm polylines. */
    private void layoutLeds() {
        laidW = getWidth();
        laidH = getHeight();
        for (int a = 0; a < 3; a++) {
            // which LEDs of this arm come before the tip in index order (row 0) and after (row 1)
            int tipIdx = -1;
            float best = -1;
            for (int i = 0; i < Patterns.N; i++) if (Geo.ARM[i] == a && Geo.T[i] > best) { best = Geo.T[i]; tipIdx = i; }
            float[] pts = ARMS[a];
            float total = 0;
            for (int k = 2; k < pts.length; k += 2) total += dist(pts, k);
            for (int i = 0; i < Patterns.N; i++) {
                if (Geo.ARM[i] != a) continue;
                boolean doubleRow = Geo.DEFAULT.equals(currentSpec());
                int row = !doubleRow ? 0 : (i <= tipIdx ? 0 : 1);
                if (doubleRow && ROW_FLIP[a]) row = 1 - row;
                float d = Geo.T[i] * total * 0.96f + total * 0.02f;
                float x = pts[0], y = pts[1], nx = 0, ny = 0;
                float acc = 0;
                for (int k = 2; k < pts.length; k += 2) {
                    float seg = dist(pts, k);
                    float dx = pts[k] - pts[k - 2], dy = pts[k + 1] - pts[k - 1];
                    if (acc + seg >= d || k == pts.length - 2) {
                        float f = seg == 0 ? 0 : Math.min(1, (d - acc) / seg);
                        x = pts[k - 2] + dx * f;
                        y = pts[k - 1] + dy * f;
                        float len = (float) Math.hypot(dx, dy * ASPECT);
                        nx = -dy * ASPECT / len;
                        ny = dx / len / ASPECT;
                        break;
                    }
                    acc += seg;
                }
                float off = doubleRow ? (row == 0 ? -ROW_GAP[a] : ROW_GAP[a]) : 0;
                px[i] = sx(x + nx * off);
                py[i] = mapY(y + ny * off);
            }
        }
    }

    private String currentSpec() {
        return getContext().getSharedPreferences("p", Context.MODE_PRIVATE).getString("arms", Geo.DEFAULT)
                .replace("26-0,27-53,54-110", Geo.DEFAULT);
    }

    private float mapY(float y) {
        if (photo != null) return (PH_Y0 + y * PH_W * ASPECT) * getHeight() / photo.getHeight();
        return (y - VIEW_TOP) / (viewBottom() - VIEW_TOP) * getHeight();
    }

    /** bottom of the shown part of the back, so the drawing keeps its shape at any view height */
    private float viewBottom() {
        if (getWidth() == 0) return VIEW_BOTTOM;
        return VIEW_TOP + getHeight() / (getWidth() * ASPECT * 0.92f);
    }

    // ---- header mode: no caption, fades out at the bottom (Figma main screen)
    private boolean header;
    private final Paint fade = new Paint();
    public void setHeaderStyle(boolean h) { header = h; requestLayout(); }

    private static float dist(float[] p, int k) {
        return (float) Math.hypot(p[k] - p[k - 2], (p[k + 1] - p[k - 1]) * ASPECT);
    }

    @Override protected void onDraw(Canvas c) {
        if (getWidth() != laidW || getHeight() != laidH) layoutLeds();
        int w = getWidth(), h = getHeight();

        if (photo != null) {
            float rad = w * 0.06f;
            clip.reset();
            clip.addRoundRect(new RectF(0, 0, w, h), rad, rad, android.graphics.Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            c.drawBitmap(photo, null, new RectF(0, 0, w, h), paint);
        }
        if (photo == null) {
        // phone back
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.rgb(28, 30, 32));
        c.drawRoundRect(new RectF(0, 0, w, h + w * 0.1f), w * 0.09f, w * 0.09f, paint);
        // camera island + lenses
        paint.setColor(Color.rgb(38, 40, 43));
        c.drawRoundRect(new RectF(w * 0.055f, mapY(0.025f), w * 0.94f, mapY(0.32f)), w * 0.07f, w * 0.07f, paint);
        paint.setColor(Color.rgb(14, 14, 16));
        c.drawCircle(w * 0.215f, mapY(0.100f), w * 0.12f, paint);
        c.drawCircle(w * 0.215f, mapY(0.252f), w * 0.12f, paint);
        paint.setColor(Color.rgb(60, 62, 66));
        c.drawCircle(w * 0.488f, mapY(0.176f), w * 0.095f, paint);
        paint.setColor(Color.rgb(25, 30, 45));
        c.drawCircle(w * 0.215f, mapY(0.100f), w * 0.045f, paint);
        c.drawCircle(w * 0.215f, mapY(0.252f), w * 0.045f, paint);

        // light-bar channels (unlit)
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(w * 0.028f);
        paint.setColor(Color.rgb(48, 52, 58));
        for (float[] pts : ARMS)
            for (int k = 2; k < pts.length; k += 2)
                c.drawLine(sx(pts[k - 2]), mapY(pts[k - 1]), sx(pts[k]), mapY(pts[k + 1]), paint);
        paint.setStyle(Paint.Style.FILL);
        }

        // levels
        long now = System.currentTimeMillis();
        boolean live = false;
        if (source == null) {
            byte[] f = LedService.lastFrame;
            int st = LedService.stockPlaying;
            if (st != 0 && LedService.get() != null) {
                StockFx.render(st, now - LedService.stockStartMs, lv);
                live = true;
            } else if (f != null && now - LedService.lastFrameMs < 600) {
                for (int i = 0; i < Patterns.N; i++) lv[i] = (float) Math.pow((f[i] & 0xff) / 255f, 1 / 1.8);
                live = true;
            } else if (fallback != null) {
                fallback.render((now - t0) / 1000.0, lv);
            } else {
                java.util.Arrays.fill(lv, 0);
            }
        } else {
            source.render((now - t0) / 1000.0, lv);
            live = true;
        }

        // LEDs: soft glow + bright core
        float r = photo != null ? w * 0.0085f : w * 0.016f;
        for (int i = 0; i < Patterns.N; i++) {
            if (Geo.ARM[i] < 0) continue;
            float v = Math.max(0, Math.min(1, lv[i]));
            if (photo != null && v <= 0.02f) continue;   // the photo already shows the unlit light bar
            if (v > 0.02f) {
                int a = (int) (150 * v);
                glow.setShader(new RadialGradient(px[i], py[i], r * 3.2f,
                        Color.argb(a, 120, 200, 255), Color.argb(0, 120, 200, 255), Shader.TileMode.CLAMP));
                c.drawCircle(px[i], py[i], r * 3.2f, glow);
            }
            int base = 70;
            int col = Color.rgb(base + (int) ((235 - base) * v), base + (int) ((245 - base) * v), base + (int) ((255 - base) * v));
            paint.setColor(col);
            c.drawCircle(px[i], py[i], r * (0.75f + 0.25f * v), paint);
        }

        if (photo != null) { c.restore(); if (isShown()) postInvalidateOnAnimation(); return; }
        if (header) {
            // soft fade into the black page at the bottom and a little at the sides
            fade.setShader(new android.graphics.LinearGradient(0, h * 0.55f, 0, h,
                    Color.argb(0, 0, 0, 0), Color.argb(255, 0, 0, 0), Shader.TileMode.CLAMP));
            c.drawRect(0, h * 0.55f, w, h, fade);
            fade.setShader(new android.graphics.LinearGradient(0, 0, w * 0.06f, 0,
                    Color.argb(160, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w * 0.06f, h, fade);
            fade.setShader(new android.graphics.LinearGradient(w, 0, w * 0.94f, 0,
                    Color.argb(160, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP));
            c.drawRect(w * 0.94f, 0, w, h, fade);
            if (isShown()) postInvalidateOnAnimation();
            return;
        }
        // caption
        paint.setColor(Color.argb(200, 255, 255, 255));
        paint.setTextSize(w * 0.034f);
        String cap = !caption.isEmpty() ? caption : source != null ? "Preview"
                : live ? "Live: what your LEDs show now" : fallback != null ? "Preview (not playing on the LEDs)" : "LEDs idle";
        c.drawText(cap, w * 0.05f, h - w * 0.03f, paint);

        if (isShown()) postInvalidateOnAnimation();
    }
}

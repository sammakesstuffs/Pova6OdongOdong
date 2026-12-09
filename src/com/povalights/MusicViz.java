package com.povalights;

import android.media.audiofx.Visualizer;

/**
 * Adaptive music visualizer.
 * Loudness comes from the Visualizer's peak/RMS meter (in dB); bands come from
 * the FFT. Every signal is normalised against its own moving floor and ceiling,
 * so quiet and loud songs both use the full range without sitting at "always full".
 */
public final class MusicViz {
    public static final String[] STYLES = {"Line visualizer (bounces from the middle)", "Smooth grow from the middle", "Spectrum on all 3 arms", "Bass / Mid / Treble arms",
            "Beat pulse", "Center burst"};
    public static final String[] GROW_SOURCES = {"Whole song", "Bass", "Vocals / mids", "Treble",
            "Each arm different (bass / mids / treble)"};
    private static final int BANDS = 16;

    // settings (set by the service from preferences)
    public int growSource = 0;   // legacy (unused by the new source system)

    /** What a line follows. */
    public static final String[] SOURCES = {"Custom mix (sliders below)", "Overall volume", "Lows (bass, kick)",
            "Low-mids (warmth, toms)", "Mids (vocals, guitar)", "Highs (hi-hats, cymbals)", "Beats only (kick hits)"};
    public static final String[] REACTIONS = {"Beats (jumps on every hit)", "Loudness (follows how loud it is)"};
    public boolean perArm = false;
    public final boolean[] armOn = {true, true, true};
    public int[] armSource = {2, 4, 5};
    public int source = 0;
    public int reaction = 0;
    public float wVol = 0.5f, wLow = 1f, wMid = 0.5f, wHigh = 0.3f;
    public float gate = 0.05f, reach = 1f, minLen = 0f;
    public float fall = 1.5f;        // arm lengths per second
    public float smooth = 0.5f;      // 0 = snappy .. 1 = very smooth
    public boolean peakDot = true, beatFlash = true, gradient = true, idleGlow = true;

    private Visualizer viz;
    private byte[] fft, wave;
    /** live status for the app screen */
    public static volatile float uiLevel;
    public static volatile long lastSoundMs;
    public static volatile boolean running;
    private final Agc[] bandAgc = new Agc[BANDS];
    private final Agc loudAgc = new Agc(15f, 6f, 3f);
    private final float[] level = new float[BANDS], bandLin = new float[BANDS];
    private final float[] lineV = new float[5], lineAvg = new float[5], lineH = new float[3];
    private float volRaw, volFast;
    private float loud, bassAvg, beat;
    private boolean silent = true;
    private final float[] growH = new float[3], growPeak = new float[3], peakHold = new float[3];
    private final Visualizer.MeasurementPeakRms rms = new Visualizer.MeasurementPeakRms();
    private long lastNs;
    private int failCount;
    public static volatile boolean allowReattach = true;
    public String error;

    /** Moving floor/ceiling normaliser working in dB. */
    static final class Agc {
        float floor = -60, ceil = -20;
        final float minRange, floorRise, ceilFall;
        Agc(float minRange, float floorRise, float ceilFall) {
            this.minRange = minRange; this.floorRise = floorRise; this.ceilFall = ceilFall;
        }
        float apply(float db, float dt) {
            if (db > ceil) ceil = db; else ceil -= ceilFall * dt;
            if (db < floor) floor += (db - floor) * Math.min(1, dt * 4); else floor += floorRise * dt;
            if (ceil - floor < minRange) floor = ceil - minRange;
            if (floor < ceil - 45) floor = ceil - 45;
            return clamp01((db - floor) / (ceil - floor));
        }
    }

    public MusicViz() {
        for (int b = 0; b < BANDS; b++) bandAgc[b] = new Agc(12f, 5f, 4f);
    }

    public boolean start() {
        if (viz != null) return true;
        try {
            viz = new Visualizer(0);
            viz.setEnabled(false);
            int[] r = Visualizer.getCaptureSizeRange();
            viz.setCaptureSize(Math.min(1024, r[1]));
            viz.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
            viz.setEnabled(true);
            fft = new byte[viz.getCaptureSize()];
            wave = new byte[viz.getCaptureSize()];
            error = null;
            return true;
        } catch (Throwable t) {
            error = t.toString();
            viz = null;
            return false;
        }
    }

    public void stop() {
        running = false;
        if (viz != null) {
            try { viz.setEnabled(false); viz.release(); } catch (Throwable ignored) {}
            viz = null;
        }
    }

    /** @param sens 0.5..2 sensitivity */
    private final float[] binE = new float[AudioTap.BINS];
    private final int[] tapRms = new int[1];
    private long lastFreshMs, lastLogMs;
    public static volatile String audioSource = "";

    public void render(int style, float sens, float[] o) {
        long now = System.nanoTime();
        float dt = lastNs == 0 ? 0.025f : Math.max(0.005f, Math.min(0.1f, (now - lastNs) / 1e9f));
        lastNs = now;
        long ms = System.currentTimeMillis();
        boolean ok = false;
        AudioTap tap = AudioTap.current;
        if (tap != null) {
            // preferred: playback capture (keeps working with the screen off)
            if (viz != null) stop();
            ok = tap.read(binE, tapRms);
            rms.mRms = tapRms[0];
            audioSource = "screen-off capture";
        } else {
            if (viz == null && !start()) { Patterns.fill(o, 0); return; }
            audioSource = "visualizer";
            try {
                ok = viz.getFft(fft) == Visualizer.SUCCESS && viz.getWaveForm(wave) == Visualizer.SUCCESS;
                if (ok) {
                    double acc = 0;
                    for (byte b : wave) { int v = (b & 0xff) - 128; acc += v * v; }
                    double r = Math.sqrt(acc / wave.length) / 128.0;
                    rms.mRms = (int) Math.round(100 * 20 * Math.log10(r + 1e-5));
                    int nb = Math.min(binE.length, fft.length / 2);
                    for (int k = 0; k < nb; k++) { float re = fft[2 * k], im = fft[2 * k + 1]; binE[k] = re * re + im * im; }
                }
            } catch (Throwable t) { ok = false; }
            if (!ok && ++failCount > 20 && allowReattach) { failCount = 0; stop(); start(); }
        }
        if (ok) { failCount = 0; lastFreshMs = ms; analyse(sens, dt); }
        else if (ms - lastFreshMs > 500) {
            // no fresh audio: let everything fall back instead of freezing on the last frame
            java.util.Arrays.fill(binE, 0);
            rms.mRms = -9600;
            analyse(sens, dt);
        }
        if (ms - lastLogMs > 3000) {
            lastLogMs = ms;
            android.util.Log.i(AudioTap.TAG, "src=" + audioSource + " ok=" + ok + " rmsDb=" + rms.mRms / 100 + " level=" + lineV[3]);
        }
        running = true;
        uiLevel = lineV[3];
        if (!silent) lastSoundMs = ms;
        draw(style, o, dt);
        for (int i = 0; i < Patterns.N; i++) { int a = Geo.ARM[i]; if (a >= 0 && !armOn[a]) o[i] = 0; }
    }

    /** Feed analysis directly (used by tests). */
    void analyseFrom(byte[] f, int rmsMb, float sens, float dt) {
        fft = f;
        for (int k = 0; k < Math.min(binE.length, f.length / 2); k++) { float re = f[2 * k], im = f[2 * k + 1]; binE[k] = re * re + im * im; }
        rms.mRms = rmsMb;
        analyse(sens, dt);
    }

    private void analyse(float sens, float dt) {
        float db = rms.mRms / 100f;                // millibel -> dB, -96 .. 0
        silent = db < -70f;
        // attack / release smoothing time constants from the "smoothness" setting
        float attack = 40f - 32f * smooth;         // per second
        float release = 18f - 14f * smooth;

        float lv = silent ? 0 : loudAgc.apply(db, dt);
        lv = clamp01((lv - 0.05f) * 1.1f * sens);
        loud += (lv - loud) * Math.min(1, dt * (lv > loud ? attack : release));
        volRaw = lv;
        volFast += (lv - volFast) * Math.min(1, dt * 25f);

        int bins = binE.length;
        for (int b = 0; b < BANDS; b++) {
            int lo = (int) Math.max(1, Math.round(Math.pow(bins, (double) b / BANDS) * 0.9));
            int hi = (int) Math.max(lo, Math.round(Math.pow(bins, (double) (b + 1) / BANDS) * 0.9) - 1);
            hi = Math.min(hi, bins - 1);
            float e = 0;
            for (int k = lo; k <= hi; k++) {
                e += binE[k];
            }
            bandLin[b] = e / (hi - lo + 1);
            float bdb = (float) (10 * Math.log10(1e-3 + e / (hi - lo + 1)));
            float v = silent ? 0 : bandAgc[b].apply(bdb, dt);
            v = clamp01((v - 0.1f) * 1.15f * sens);
            level[b] += (v - level[b]) * Math.min(1, dt * (v > level[b] ? attack : release));
        }
        // fast "line visualizer" drive: energy of bass / mids / highs / everything, compared with
        // its own average over the last ~1.5 s, so every kick or snare makes the line jump.
        int[][] grp = {{0, 3}, {4, 9}, {10, 15}, {0, 15}, {2, 6}};
        for (int g = 0; g < 5; g++) {
            float e = 0;
            for (int b = grp[g][0]; b <= grp[g][1]; b++) e += bandLin[b];
            if (silent) { lineV[g] += (0 - lineV[g]) * Math.min(1, dt * 10); continue; }
            lineAvg[g] += (e - lineAvg[g]) * Math.min(1, dt * 0.7f);
            float r = e / (lineAvg[g] + 1e-3f);
            lineV[g] = clamp01((float) Math.pow(clamp01((r - 0.35f) / 1.9f), 0.8) * sens);
        }
        float bass = (level[0] + level[1] + level[2]) / 3f;
        bassAvg += (bass - bassAvg) * Math.min(1, dt * 2.5f);
        if (bass > bassAvg * 1.3f + 0.1f && bass > 0.4f && beat < 0.3f) beat = 1f;
        beat = Math.max(0, beat - dt * 5f);
    }

    private void draw(int style, float[] o, float dt) {
        int n = Patterns.N;
        if (style == 0) { line(o, dt); return; }
        style--;
        switch (style) {
            case 0: grow(o, dt); break;
            case 1: // full spectrum on every arm: bass at the centre, treble at the tips
                for (int i = 0; i < n; i++) {
                    if (Geo.ARM[i] < 0) { o[i] = 0; continue; }
                    float v = band(Geo.T[i] * (BANDS - 1));
                    o[i] = v * v;
                }
                break;
            case 2: { // one arm each for bass, mids and treble, growing from the centre
                boolean op = perArm; int[] oa = armSource;
                perArm = true; armSource = new int[]{2, 4, 5};
                grow(o, dt);
                perArm = op; armSource = oa;
                break;
            }
            case 3:
                Patterns.fill(o, clamp01(0.06f + 0.4f * avg(0, 2) + 0.8f * beat));
                break;
            default:
                for (int i = 0; i < n; i++) {
                    if (Geo.ARM[i] < 0) { o[i] = 0; continue; }
                    float d = Geo.T[i];
                    float v = band(d * (BANDS - 1));
                    o[i] = clamp01(v * v * 0.8f + beat * Math.max(0, 1 - d * 1.6f));
                }
        }
    }

    private final float[] ledV = new float[Patterns.N];

    private final float[] lineVel = new float[3], lineS = new float[5];

    /** Value 0..1 of one source. beats=true: compared with the recent average (punchy);
     *  beats=false: follows how loud that part of the music is. */
    private float srcValue(int src, boolean beats) {
        float vol = beats ? volFast * 0.6f + lineS[3] * 0.4f : volFast;
        float low = beats ? lineS[0] : avg(0, 3);
        float lmid = beats ? lineS[4] : avg(2, 6);
        float mid = beats ? lineS[1] : avg(4, 9);
        float high = beats ? lineS[2] : avg(10, 15);
        switch (src) {
            case 1: return vol;
            case 2: return low;
            case 3: return lmid;
            case 4: return mid;
            case 5: return high;
            case 6: return beat;
            default: {
                float sum = wVol + wLow + wMid + wHigh;
                if (sum < 0.01f) return 0;
                float v = (wVol * vol + wLow * low + wMid * mid + wHigh * high) / sum;
                float mx = Math.max(Math.max(wVol > 0 ? vol : 0, wLow > 0 ? low : 0), Math.max(wMid > 0 ? mid : 0, wHigh > 0 ? high : 0));
                return 0.6f * v + 0.4f * mx;   // keeps peaks of any mixed-in part visible
            }
        }
    }

    /** Noise gate, max reach and minimum length. */
    private float shape(float v) {
        v = clamp01((v - gate) / Math.max(0.05f, 1 - gate));
        if (silent) return 0;
        return clamp01(minLen + (reach - minLen) * v);
    }

    /** Line visualizer: each arm is a line from the centre that jumps up with the music and falls back with gravity. */
    private void line(float[] o, float dt) {
        // light smoothing of the raw drive so the line doesn't jitter frame to frame
        for (int g = 0; g < 5; g++) lineS[g] += (lineV[g] - lineS[g]) * Math.min(1, dt * (32f - 16f * smooth));
        float gravity = 9f - 5f * smooth;                    // arm lengths per second^2
        for (int a = 0; a < 3; a++) {
            float t = shape(srcValue(perArm ? armSource[a] : source, reaction == 0));
            if (t >= lineH[a]) {
                // rise: quick but eased, not a hard jump
                lineH[a] += (t - lineH[a]) * Math.min(1, dt * 28f);
                lineVel[a] = 0;
            } else {
                // fall: accelerate like gravity, so it drops smoothly instead of in steps
                lineVel[a] += gravity * dt;
                lineH[a] = Math.max(t, lineH[a] - lineVel[a] * dt);
            }
            if (lineH[a] >= growPeak[a]) { growPeak[a] = lineH[a]; peakHold[a] = 0.35f; }
            else if ((peakHold[a] -= dt) < 0) growPeak[a] = Math.max(lineH[a], growPeak[a] - 0.8f * dt);
        }
        float up = Math.min(1, dt * 30f), down = Math.min(1, dt * 14f);
        for (int i = 0; i < Patterns.N; i++) {
            int a = Geo.ARM[i];
            if (a < 0) { o[i] = 0; continue; }
            float step = Geo.STEP[a], x = Geo.T[i], h = lineH[a];
            float cover = h < 0.02f ? 0 : clamp01((h - x) / step + 1f);   // tip ring fades with the level
            float tgt = cover * (gradient ? 1f - 0.5f * x : 1f);
            if (peakDot && growPeak[a] > h + step && Math.abs(x - growPeak[a]) < step * 0.5f) tgt = Math.max(tgt, 0.7f);
            if (beatFlash && x <= step * 1.01f) tgt = Math.max(tgt, beat);
            if (idleGlow && x == 0f) tgt = Math.max(tgt, 0.2f);
            ledV[i] += (tgt - ledV[i]) * (tgt > ledV[i] ? up : down);
            o[i] = clamp01(ledV[i]);
        }
    }
    private final boolean[] lit = new boolean[Patterns.N];

    /**
     * Stock 10 style: rings light up from the centre of the Y outwards (same order as
     * Stock 10) as far as the music reaches. Each LED fades on/off smoothly and a ring
     * only switches when the level clearly passes it, so it doesn't flicker.
     */
    private void grow(float[] o, float dt) {
        for (int a = 0; a < 3; a++) {
            float target = shape(srcValue(perArm ? armSource[a] : source, false));
            if (target > growH[a]) growH[a] += (target - growH[a]) * Math.min(1, dt * (35f - 25f * smooth));
            else growH[a] = Math.max(target, growH[a] - fall * dt);
            if (growH[a] >= growPeak[a]) { growPeak[a] = growH[a]; peakHold[a] = 0.5f; }
            else if ((peakHold[a] -= dt) < 0) growPeak[a] = Math.max(growH[a], growPeak[a] - 0.5f * dt);
        }
        float up = Math.min(1, dt * 30f);                       // ~30 ms fade in
        float down = Math.min(1, dt * (6f + 10f * (1 - smooth))); // softer fade out
        for (int i = 0; i < Patterns.N; i++) {
            int a = Geo.ARM[i];
            if (a < 0) { o[i] = 0; continue; }
            float step = Geo.STEP[a], x = Geo.T[i], h = growH[a];
            // hysteresis: a ring turns on when the level reaches it, and only turns off
            // once the level has dropped clearly below it (no edge flicker)
            if (h <= 0.02f) lit[i] = false;
            else if (!lit[i] && x <= h + step * 0.3f) lit[i] = true;
            else if (lit[i] && x > h + step * 1.6f) lit[i] = false;
            boolean on = lit[i];
            float tgt = on ? (gradient ? 1f - 0.5f * x : 1f) : 0f;
            if (peakDot && growPeak[a] > h + step * 0.5f && Math.abs(x - growPeak[a]) < step * 0.5f) tgt = Math.max(tgt, 0.7f);
            if (beatFlash && x <= step * 1.01f) tgt = Math.max(tgt, beat);
            if (idleGlow && x == 0f) tgt = Math.max(tgt, 0.25f);
            ledV[i] += (tgt - ledV[i]) * (tgt > ledV[i] ? up : down);
            o[i] = clamp01(ledV[i]);
        }
    }

    private static int centreLed(int arm) {
        int best = -1;
        float bt = 2;
        for (int i = 0; i < Patterns.N; i++) if (Geo.ARM[i] == arm && Geo.T[i] < bt) { bt = Geo.T[i]; best = i; }
        return best;
    }

    private float band(float x) {
        int a = Math.max(0, Math.min(BANDS - 1, (int) x));
        float f = x - a;
        return level[a] * (1 - f) + level[Math.min(BANDS - 1, a + 1)] * f;
    }

    private float avg(int a, int b) {
        float s = 0;
        for (int i = a; i <= b; i++) s += level[i];
        return s / (b - a + 1);
    }

    static float clamp01(float v) { return v < 0 ? 0 : (v > 1 ? 1 : v); }
}

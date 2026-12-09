package com.povalights;

import java.util.Random;

/**
 * Procedural animations. Each renders levels 0..1 for every LED, in the stock
 * "path order" taken from /vendor/bin/lighteffect. pos[i] is the LED's position
 * along that path (0..1), with small gaps where the stock layout has breaks.
 */
public final class Patterns {
    public static final int N = 111;
    private static final int[] SLOT = {1,2,3,4,6,7,8,9,11,12,13,14,16,17,18,19,21,22,23,24,26,27,28,29,30,31,32,33,34,35,36,38,39,40,41,43,44,45,46,48,49,50,51,53,54,55,56,58,59,60,61,63,64,65,71,72,73,75,76,77,79,80,81,83,84,85,87,88,89,90,91,92,93,94,95,96,98,99,100,102,103,104,106,107,108,110,111,112,113,115,116,117,119,120,121,123,124,125,127,128,129,130,131,132,134,135,136,137,139,140,141};
    public static final float[] POS = new float[N];
    static {
        for (int i = 0; i < N; i++) POS[i] = (SLOT[i] - 1) / 140f;
    }

    public static final String[] NAMES = {
            "Breathe", "Comet", "Bounce", "Wave", "Sparkle", "Strobe",
            "Heartbeat", "Fill", "Scanner", "Ripple", "Glitch",
            "Radiate (Y)", "Spin (Y)", "Arm chase (Y)", "Static on"
    };

    private static final Random RND = new Random();
    private static final float[] spark = new float[N];

    /** t in seconds (already multiplied by speed). */
    public static void render(int id, double t, float[] o) {
        switch (id) {
            case 0: { // Breathe
                float v = (float) (0.5 - 0.5 * Math.cos(t * 2 * Math.PI / 3.0));
                fill(o, 0.05f + 0.95f * v * v);
                break;
            }
            case 1: comet(o, (float) frac(t / 1.6), 0.18f, false); break;
            case 2: { // Bounce
                double p = frac(t / 2.4);
                p = p < 0.5 ? p * 2 : 2 - p * 2;
                comet(o, (float) p, 0.12f, true);
                break;
            }
            case 3: // Wave
                for (int i = 0; i < N; i++) {
                    double v = 0.5 + 0.5 * Math.sin(2 * Math.PI * (POS[i] * 2.5 - t * 0.8));
                    o[i] = (float) (v * v * v);
                }
                break;
            case 4: // Sparkle
                for (int i = 0; i < N; i++) {
                    spark[i] *= 0.90f;
                    if (RND.nextFloat() < 0.025f) spark[i] = 1f;
                    o[i] = spark[i];
                }
                break;
            case 5: fill(o, frac(t * 6) < 0.35 ? 1f : 0f); break; // Strobe
            case 6: { // Heartbeat
                double p = frac(t / 1.1);
                float v = (float) (pulse(p, 0.0, 0.10) + 0.7 * pulse(p, 0.22, 0.10));
                fill(o, Math.min(1f, v));
                break;
            }
            case 7: { // Fill and drain
                double p = frac(t / 3.0);
                float lvl = (float) (p < 0.5 ? p * 2 : 2 - p * 2);
                for (int i = 0; i < N; i++) o[i] = POS[i] <= lvl ? 1f : 0f;
                break;
            }
            case 8: { // Scanner: two heads meeting in the middle
                double p = frac(t / 1.8) * 0.5;
                for (int i = 0; i < N; i++) {
                    float d = (float) Math.min(Math.abs(POS[i] - p), Math.abs(POS[i] - (1 - p)));
                    o[i] = Math.max(0f, 1f - d / 0.08f);
                }
                break;
            }
            case 9: { // Ripple from the centre of the path
                for (int i = 0; i < N; i++) {
                    double d = Math.abs(POS[i] - 0.5) * 2;
                    double v = 0.5 + 0.5 * Math.cos(2 * Math.PI * (d * 3 - t * 1.2));
                    o[i] = (float) (Math.pow(v, 4) * (1 - 0.5 * d));
                }
                break;
            }
            case 10: { // Glitch
                if (RND.nextFloat() < 0.15f) {
                    int a = RND.nextInt(N), len = 3 + RND.nextInt(20);
                    fill(o, 0f);
                    for (int i = a; i < Math.min(N, a + len); i++) o[i] = 1f;
                } else {
                    for (int i = 0; i < N; i++) o[i] *= 0.7f;
                }
                break;
            }
            case 11: { // Radiate: rings travelling from the Y centre to the tips
                double ph = frac(t / 1.2);
                for (int i = 0; i < N; i++) {
                    if (Geo.ARM[i] < 0) { o[i] = 0; continue; }
                    double d = Math.abs(Geo.T[i] - ph);
                    o[i] = (float) Math.max(0, 1 - d / 0.18);
                }
                break;
            }
            case 12: // Spin: brightness rotates around the three arms
                for (int i = 0; i < N; i++) {
                    int a = Geo.ARM[i];
                    if (a < 0) { o[i] = 0; continue; }
                    double v = Math.cos(2 * Math.PI * (t / 1.5 - a / 3.0 - Geo.T[i] * 0.15));
                    o[i] = (float) Math.pow(Math.max(0, v), 3);
                }
                break;
            case 13: { // Arm chase: each arm sweeps out in turn
                double ph = t / 0.7;
                int arm = (int) Math.floor(ph) % 3;
                float p = (float) frac(ph);
                for (int i = 0; i < N; i++) {
                    if (Geo.ARM[i] != arm) { o[i] *= 0.8f; continue; }
                    float d = p * 1.2f - Geo.T[i];
                    o[i] = d >= 0 && d < 0.3f ? 1 - d / 0.3f : o[i] * 0.8f;
                }
                break;
            }
            default: fill(o, 1f);
        }
    }

    private static void comet(float[] o, float head, float tail, boolean both) {
        for (int i = 0; i < N; i++) {
            float d = head - POS[i];
            if (both) d = Math.abs(d);
            else if (d < 0) d += 1f;
            o[i] = d >= 0 && d < tail ? (1 - d / tail) * (1 - d / tail) : 0f;
        }
    }

    private static double pulse(double p, double at, double w) {
        double d = (p - at) / w;
        return d < 0 || d > 1 ? 0 : Math.sin(Math.PI * d);
    }

    static double frac(double x) { return x - Math.floor(x); }

    static void fill(float[] o, float v) { for (int i = 0; i < N; i++) o[i] = v; }
}

package com.povalights;

import android.content.Context;

import org.json.JSONObject;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * On-screen replicas of the stock effects. The timelines in assets/stockfx.json were
 * decoded from the effect tables inside /vendor/bin/lighteffect: for every LED a list of
 * (duration, brightness) keys, either stepped or faded between keys.
 */
public final class StockFx {
    private static final class Fx {
        boolean breathe;
        int len;
        boolean[] fade = new boolean[Patterns.N];
        int[][] dur = new int[Patterns.N][], lvl = new int[Patterns.N][];
    }

    private static Map<Integer, Fx> all;

    public static synchronized void load(Context c) {
        if (all != null) return;
        all = new HashMap<>();
        try (InputStream in = c.getAssets().open("stockfx.json")) {
            byte[] b = new byte[in.available()];
            int n = 0;
            while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
            JSONObject root = new JSONObject(new String(b, 0, n, "UTF-8"));
            for (Iterator<String> it = root.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONObject o = root.getJSONObject(k);
                Fx f = new Fx();
                f.len = Math.max(100, o.optInt("len", 1000));
                f.breathe = "breathe".equals(o.optString("t"));
                JSONObject leds = o.optJSONObject("leds");
                if (leds != null) {
                    for (Iterator<String> li = leds.keys(); li.hasNext(); ) {
                        String ls = li.next();
                        int i = Integer.parseInt(ls);
                        if (i < 0 || i >= Patterns.N) continue;
                        org.json.JSONArray a = leds.getJSONArray(ls);
                        f.fade[i] = a.getInt(0) == 1;
                        org.json.JSONArray keys = a.getJSONArray(1);
                        f.dur[i] = new int[keys.length()];
                        f.lvl[i] = new int[keys.length()];
                        for (int q = 0; q < keys.length(); q++) {
                            f.dur[i][q] = keys.getJSONArray(q).getInt(0);
                            f.lvl[i][q] = keys.getJSONArray(q).getInt(1);
                        }
                    }
                }
                all.put(Integer.parseInt(k), f);
            }
        } catch (Exception e) {
            android.util.Log.w("OdongViz", "stockfx load failed", e);
        }
    }

    public static boolean has(int effect) { return effect == 12 || (all != null && all.containsKey(effect)); }

    /** Render stock effect `effect` at time ms (looping). */
    public static void render(int effect, long ms, float[] out) {
        if (effect == 12) { Patterns.fill(out, 1f); return; }
        Fx f = all == null ? null : all.get(effect);
        if (f == null) { Patterns.fill(out, 0); return; }
        long t = ms % (f.len + 300);   // short pause between repeats
        if (f.breathe) {
            float v = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * t / f.len));
            Patterns.fill(out, v * v);
            return;
        }
        for (int i = 0; i < Patterns.N; i++) {
            int[] d = f.dur[i], l = f.lvl[i];
            float v = 0;
            if (d != null) {
                long acc = 0;
                int prev = 0;
                for (int k = 0; k < d.length; k++) {
                    if (t < acc + d[k]) {
                        v = f.fade[i] && d[k] > 0
                                ? (prev + (l[k] - prev) * (float) (t - acc) / d[k]) / 255f
                                : l[k] / 255f;
                        break;
                    }
                    acc += d[k];
                    prev = l[k];
                }
            }
            out[i] = v;
        }
    }
}

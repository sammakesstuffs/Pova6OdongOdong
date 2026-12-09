package com.povalights;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * A user-made animation: a list of steps played in order and looped.
 * A step marked "with previous" plays at the same time as the step before it.
 */
public final class UserAnim {
    public static final String[] ACTIONS = {
            "Solid", "Fade in", "Fade out", "Sweep out (centre → tip)", "Sweep in (tip → centre)",
            "Comet out", "Comet in", "Blink", "Pulse", "Sparkle", "Wave out", "Pause (dark)"
    };

    public static final class Step {
        public int target, action = 0, dur = 500, level = 100; // level 0..100
        public boolean withPrev;

        JSONObject json() throws Exception {
            return new JSONObject().put("t", target).put("a", action).put("d", dur).put("l", level).put("w", withPrev);
        }

        static Step from(JSONObject o) {
            Step s = new Step();
            s.target = o.optInt("t", 0);
            s.action = o.optInt("a", 0);
            s.dur = Math.max(50, o.optInt("d", 500));
            s.level = o.optInt("l", 100);
            s.withPrev = o.optBoolean("w", false);
            return s;
        }
    }

    public int id;
    public String name = "My animation";
    public final List<Step> steps = new ArrayList<>();

    // ---------------------------------------------------------------- storage

    public JSONObject json() throws Exception {
        JSONArray a = new JSONArray();
        for (Step s : steps) a.put(s.json());
        return new JSONObject().put("id", id).put("name", name).put("steps", a);
    }

    public static UserAnim from(JSONObject o) {
        UserAnim u = new UserAnim();
        u.id = o.optInt("id", 0);
        u.name = o.optString("name", "Animation");
        JSONArray a = o.optJSONArray("steps");
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject s = a.optJSONObject(i);
            if (s != null) u.steps.add(Step.from(s));
        }
        return u;
    }

    public static List<UserAnim> loadAll(SharedPreferences p) {
        List<UserAnim> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("anims", "[]"));
            for (int i = 0; i < a.length(); i++) l.add(from(a.getJSONObject(i)));
        } catch (Exception ignored) {}
        return l;
    }

    public static void saveAll(SharedPreferences p, List<UserAnim> l) {
        JSONArray a = new JSONArray();
        try { for (UserAnim u : l) a.put(u.json()); } catch (Exception ignored) {}
        p.edit().putString("anims", a.toString()).apply();
        cache = null;
    }

    private static List<UserAnim> cache;
    private static String cacheSrc;

    public static synchronized UserAnim find(SharedPreferences p, int id) {
        String src = p.getString("anims", "[]");
        if (cache == null || !src.equals(cacheSrc)) { cache = loadAll(p); cacheSrc = src; }
        for (UserAnim u : cache) if (u.id == id) return u;
        return null;
    }

    public static int newId(List<UserAnim> l) {
        int m = 0;
        for (UserAnim u : l) m = Math.max(m, u.id);
        return m + 1;
    }

    // ---------------------------------------------------------------- render

    private static final Random RND = new Random();
    private final float[] spark = new float[Patterns.N];

    /** Total loop length in ms. */
    public int length() {
        int total = 0, block = 0;
        for (int i = 0; i < steps.size(); i++) {
            Step s = steps.get(i);
            if (i == 0 || !s.withPrev) { total += block; block = 0; }
            block = Math.max(block, s.dur);
        }
        return Math.max(50, total + block);
    }

    public void render(double tSec, float[] o) {
        Patterns.fill(o, 0);
        if (steps.isEmpty()) return;
        int len = length();
        int t = (int) ((long) (tSec * 1000) % len);
        // find the block containing t
        int start = 0, i = 0;
        while (i < steps.size()) {
            int j = i + 1;
            int block = steps.get(i).dur;
            while (j < steps.size() && steps.get(j).withPrev) { block = Math.max(block, steps.get(j).dur); j++; }
            if (t < start + block || j >= steps.size()) {
                int local = t - start;
                for (int k = i; k < j; k++) apply(steps.get(k), local, o);
                return;
            }
            start += block;
            i = j;
        }
    }

    private void apply(Step s, int localMs, float[] o) {
        float p = Math.min(1f, localMs / (float) s.dur);
        float lv = s.level / 100f;
        double sec = localMs / 1000.0;
        for (int i = 0; i < Patterns.N; i++) {
            if (!Geo.in(s.target, i)) continue;
            float x = Geo.T[i], v;
            switch (s.action) {
                case 0: v = 1; break;
                case 1: v = p; break;
                case 2: v = 1 - p; break;
                case 3: v = x <= p ? 1 : 0; break;
                case 4: v = x >= 1 - p ? 1 : 0; break;
                case 5: v = tail(p * 1.25f - x); break;
                case 6: v = tail(x - (1 - p * 1.25f)); break;
                case 7: v = Patterns.frac(sec * 5) < 0.5 ? 1 : 0; break;
                case 8: v = (float) (0.5 - 0.5 * Math.cos(p * 2 * Math.PI)); break;
                case 9:
                    spark[i] *= 0.88f;
                    if (RND.nextFloat() < 0.03f) spark[i] = 1f;
                    v = spark[i];
                    break;
                case 10: {
                    double w = 0.5 + 0.5 * Math.sin(2 * Math.PI * (x * 1.5 - sec * 1.5));
                    v = (float) (w * w * w);
                    break;
                }
                default: v = 0;
            }
            o[i] = Math.max(o[i], v * lv);
        }
    }

    private static float tail(float d) {
        return d >= 0 && d < 0.25f ? (1 - d / 0.25f) * (1 - d / 0.25f) : 0f;
    }
}

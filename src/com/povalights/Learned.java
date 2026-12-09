package com.povalights;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Learns the shape of a stock effect by recording what it actually shows on the
 * LEDs (povaled record reads the chip while /vendor/bin/lighteffect plays).
 * From the recording we keep, per LED, *when* it lights up during the build-up
 * (ORDER, 0..1, -1 = never) and how bright it is at the fullest moment (PROFILE).
 * The visualizer then replays that same shape, driven by the music.
 */
public final class Learned {
    public static float[] ORDER;      // null = nothing learned yet
    public static float[] PROFILE;
    public static List<int[]> FRAMES = new ArrayList<>();
    public static int[] FRAME_MS = new int[0];
    private static String loadedKey = "";

    public static synchronized void load(Context c, SharedPreferences p) {
        String key = p.getString("learnOrder", "");
        if (key.equals(loadedKey)) return;
        loadedKey = key;
        ORDER = parse(key);
        PROFILE = parse(p.getString("learnProfile", ""));
        List<int[]> fr = new ArrayList<>();
        List<Integer> ms = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new FileReader(new File(c.getFilesDir(), "learned_frames.txt")))) {
            String line;
            while ((line = r.readLine()) != null) {
                int[] f = row(line);
                if (f != null) { ms.add(f[0]); int[] v = new int[Patterns.N]; System.arraycopy(f, 1, v, 0, Patterns.N); fr.add(v); }
            }
        } catch (Exception ignored) {}
        FRAMES = fr;
        FRAME_MS = new int[ms.size()];
        for (int i = 0; i < ms.size(); i++) FRAME_MS[i] = ms.get(i);
    }

    private static float[] parse(String s) {
        if (s == null || s.isEmpty()) return null;
        String[] a = s.split(",");
        if (a.length != Patterns.N) return null;
        float[] f = new float[a.length];
        try { for (int i = 0; i < a.length; i++) f[i] = Float.parseFloat(a[i]); } catch (Exception e) { return null; }
        return f;
    }

    private static int[] row(String line) {
        String[] a = line.trim().split(" ");
        if (a.length != Patterns.N + 1) return null;
        int[] r = new int[a.length];
        try { for (int i = 0; i < a.length; i++) r[i] = Integer.parseInt(a[i]); } catch (Exception e) { return null; }
        return r;
    }

    /** Record a stock effect and learn its shape. Runs as root; blocks for ~9 s. Returns a status message. */
    public static String capture(Context c, SharedPreferences p, int effect) {
        String h = Root.helper(c);
        String code = Root.stockCode(p.getInt("stockMode", 1), 1, effect, 9);
        String cmd = "pkill -f " + Root.STOCK_BIN + "; " + Root.STOCK_BIN + " " + code + " & sleep 0.05; "
                + h + " record 8000 20; pkill -f " + Root.STOCK_BIN + "; " + h + " off";
        List<int[]> rows = new ArrayList<>();
        try {
            Process pr = new ProcessBuilder("su", "-c", cmd).start();
            pr.getOutputStream().close();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) { int[] f = row(line); if (f != null) rows.add(f); }
            }
            pr.waitFor();
        } catch (Exception e) {
            return "Capture failed: " + e.getMessage();
        }
        String res = learn(rows, p);
        if (res.startsWith("OK")) {
            try (FileWriter w = new FileWriter(new File(c.getFilesDir(), "learned_frames.txt"))) {
                for (int[] f : rows) {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < f.length; i++) sb.append(i > 0 ? " " : "").append(f[i]);
                    w.write(sb.append('\n').toString());
                }
            } catch (Exception ignored) {}
            p.edit().putInt("learnFrom", effect).apply();
            loadedKey = "";
        }
        return res;
    }

    /** Pure analysis; rows are {ms, v0..v110}. Package-private for tests. */
    static String learn(List<int[]> rows, SharedPreferences p) {
        int n = Patterns.N;
        if (rows.size() < 5) return "No data recorded (" + rows.size() + " samples). Is the LED controller reachable?";
        int[] tot = new int[rows.size()];
        int maxTot = 0;
        int[] maxV = new int[n];
        for (int f = 0; f < rows.size(); f++) {
            int[] r = rows.get(f);
            for (int i = 0; i < n; i++) { tot[f] += r[i + 1]; maxV[i] = Math.max(maxV[i], r[i + 1]); }
            maxTot = Math.max(maxTot, tot[f]);
        }
        if (maxTot < 50) return "The effect stayed dark while recording. Try another mode digit or effect.";
        int start = 0;
        while (start < rows.size() && tot[start] == 0) start++;
        int peak = start;
        while (peak < rows.size() - 1 && tot[peak] < 0.95 * maxTot) peak++;
        float span = Math.max(1, rows.get(peak)[0] - rows.get(start)[0]);
        float[] order = new float[n];
        float[] prof = new float[n];
        int lit = 0;
        for (int i = 0; i < n; i++) {
            order[i] = -1;
            if (maxV[i] < 10) continue;
            for (int f = start; f < rows.size(); f++) {
                if (rows.get(f)[i + 1] >= 0.35f * maxV[i]) {
                    order[i] = Math.min(1f, (rows.get(f)[0] - rows.get(start)[0]) / span);
                    break;
                }
            }
            int atPeak = rows.get(peak)[i + 1];
            prof[i] = Math.max(0.35f, Math.max(atPeak, maxV[i] * 0.5f) / 255f);
            lit++;
        }
        StringBuilder so = new StringBuilder(), sp = new StringBuilder();
        for (int i = 0; i < n; i++) {
            so.append(i > 0 ? "," : "").append(String.format(Locale.US, "%.3f", order[i]));
            sp.append(i > 0 ? "," : "").append(String.format(Locale.US, "%.3f", Math.min(1f, prof[i])));
        }
        if (p != null) p.edit().putString("learnOrder", so.toString()).putString("learnProfile", sp.toString()).apply();
        else { ORDER = order; PROFILE = prof; }
        return "OK: learned " + lit + " LEDs from " + rows.size() + " samples (build-up " + Math.round(span) + " ms)";
    }
}

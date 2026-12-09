package com.povalights;

/**
 * Y-shape geometry. The 111 LEDs are split into 3 arms, each given as an index
 * range written from the centre of the Y towards the tip, e.g. "26-0,27-53,54-110".
 * ARM[i] = arm (0..2) of LED i, or -1; T[i] = 0 at the centre .. 1 at the tip.
 */
public final class Geo {
    public static final String DEFAULT = "auto";
    private static final String OLD_GUESS = "26-0,27-53,54-110";
    /* Real geometry, read out of Stock 10's timing table in /vendor/bin/lighteffect:
     * Stock 10 lights every LED as a wave that starts at the centre of the Y and runs
     * out to the tips (each arm is a double row, so a path goes centre -> tip -> centre). */
    private static final int[] AUTO_ARM = {0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2};
    private static final float[] AUTO_T = {0.000f,0.000f,0.000f,0.000f,0.111f,0.111f,0.111f,0.222f,0.222f,0.222f,0.333f,0.333f,0.333f,0.444f,0.444f,0.444f,0.556f,0.556f,0.556f,0.556f,0.667f,0.667f,0.667f,0.778f,0.833f,0.889f,0.944f,1.000f,0.944f,0.889f,0.833f,0.778f,0.667f,0.667f,0.667f,0.556f,0.556f,0.556f,0.556f,0.444f,0.444f,0.444f,0.333f,0.333f,0.333f,0.222f,0.222f,0.222f,0.111f,0.111f,0.111f,0.000f,0.000f,0.000f,0.000f,0.000f,0.000f,0.125f,0.125f,0.125f,0.250f,0.250f,0.375f,0.375f,0.500f,0.500f,0.625f,0.625f,0.750f,0.750f,0.875f,0.938f,1.000f,0.938f,0.875f,0.750f,0.625f,0.625f,0.500f,0.500f,0.375f,0.375f,0.250f,0.250f,0.250f,0.125f,0.125f,0.000f,0.000f,0.000f,0.000f,0.000f,0.286f,0.143f,0.286f,0.429f,0.571f,0.571f,0.857f,0.929f,1.000f,0.929f,0.857f,0.714f,0.571f,0.429f,0.429f,0.286f,0.143f,0.143f,0.000f};
    public static final int[] ARM = new int[Patterns.N];
    public static final float[] T = new float[Patterns.N];
    public static final int[] COUNT = new int[3];
    /** spacing between neighbouring LED rings along each arm (0..1 units) */
    public static final float[] STEP = {0.1f, 0.1f, 0.1f};

    private static void computeSteps() {
        for (int a = 0; a < 3; a++) {
            java.util.TreeSet<Float> lv = new java.util.TreeSet<>();
            for (int i = 0; i < Patterns.N; i++) if (ARM[i] == a) lv.add(Math.round(T[i] * 1000) / 1000f);
            STEP[a] = lv.size() > 1 ? 1f / (lv.size() - 1) : 1f;
        }
    }
    private static String current;
    static { load("auto"); }



    public static synchronized boolean load(String spec) {
        if (spec == null || spec.isEmpty() || spec.equals(OLD_GUESS)) spec = DEFAULT;
        if (spec.equals(current)) return true;
        if (spec.equals("auto")) {
            int[] cnt = new int[3];
            for (int i = 0; i < Patterns.N; i++) { ARM[i] = AUTO_ARM[i]; T[i] = AUTO_T[i]; cnt[AUTO_ARM[i]]++; }
            System.arraycopy(cnt, 0, COUNT, 0, 3);
            current = spec;
            computeSteps();
            return true;
        }
        int[] arm = new int[Patterns.N];
        float[] t = new float[Patterns.N];
        java.util.Arrays.fill(arm, -1);
        int[] cnt = new int[3];
        try {
            String[] parts = spec.replace(" ", "").split(",");
            if (parts.length != 3) return false;
            for (int a = 0; a < 3; a++) {
                String[] se = parts[a].split("-");
                int s = Integer.parseInt(se[0]), e = Integer.parseInt(se[1]);
                int n = Math.abs(e - s) + 1, step = e >= s ? 1 : -1;
                for (int k = 0; k < n; k++) {
                    int i = s + k * step;
                    if (i < 0 || i >= Patterns.N) return false;
                    arm[i] = a;
                    t[i] = n == 1 ? 0 : k / (float) (n - 1);
                }
                cnt[a] = n;
            }
        } catch (Exception ex) {
            return false;
        }
        System.arraycopy(arm, 0, ARM, 0, arm.length);
        System.arraycopy(t, 0, T, 0, t.length);
        System.arraycopy(cnt, 0, COUNT, 0, 3);
        current = spec;
        computeSteps();
        return true;
    }

    /** Target masks used by the animation maker. */
    public static final String[] TARGETS = {"All arms", "Arm 1", "Arm 2", "Arm 3", "Arms 1+2", "Arms 1+3", "Arms 2+3"};
    private static final int[] MASKS = {7, 1, 2, 4, 3, 5, 6};

    public static boolean in(int target, int i) {
        int a = ARM[i];
        return a >= 0 && (MASKS[Math.max(0, Math.min(6, target))] & (1 << a)) != 0;
    }
}

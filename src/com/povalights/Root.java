package com.povalights;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

/** Root helpers: run commands with su and manage the povaled stream process. */
public final class Root {
    public static final String STOCK_BIN = "/vendor/bin/lighteffect";
    private static String helperPath;

    private Root() {}

    /** Copy the bundled povaled binary into app storage (once per install). */
    public static synchronized String helper(Context c) {
        if (helperPath != null) return helperPath;
        File f;
        try {
            // versioned file name: a running old copy can't block the update ("text file busy")
            long ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
            f = new File(c.getFilesDir(), "povaled-" + ver);
            if (!f.exists() || f.length() == 0) {
                File[] old = c.getFilesDir().listFiles();
                if (old != null) for (File o : old) if (o.getName().startsWith("povaled") && !o.equals(f)) o.delete();
                try (InputStream in = c.getAssets().open("povaled");
                     OutputStream out = new FileOutputStream(f)) {
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                }
            }
            f.setExecutable(true, false);
            f.setReadable(true, false);
        } catch (Exception e) {
            e.printStackTrace();
            f = new File(c.getFilesDir(), "povaled");
        }
        helperPath = f.getAbsolutePath();
        return helperPath;
    }

    /** Run a root command and wait (with timeout). Returns exit code, or -1. */
    public static int run(String cmd, long timeoutMs) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            p.getOutputStream().close();
            drain(p);
            if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                p.destroy();
                return -1;
            }
            return p.exitValue();
        } catch (Exception e) {
            return -1;
        }
    }

    public static Process spawn(String cmd) throws Exception {
        Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
        drain(p);
        return p;
    }

    private static void drain(final Process p) {
        Thread t = new Thread(() -> {
            try (InputStream in = p.getInputStream()) {
                byte[] b = new byte[1024];
                while (in.read(b) >= 0) { /* discard */ }
            } catch (Exception ignored) {}
        });
        t.setDaemon(true);
        t.start();
    }

    public static boolean hasRoot() {
        return run("id", 8000) == 0;
    }

    /** Stop any running stock effect. */
    public static void killStock() {
        run("pkill -f " + STOCK_BIN + " ; true", 3000);
    }

    /** Build the 5-digit argument: mode, loop, effect(2), brightness. */
    public static String stockCode(int mode, int loop, int effect, int bright) {
        return "" + clamp(mode, 0, 9) + clamp(loop, 0, 9)
                + String.format(java.util.Locale.US, "%02d", clamp(effect, 0, 99))
                + clamp(bright, 0, 9);
    }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    /** Persistent "povaled stream" process fed with binary frames. */
    public static final class Stream {
        private Process proc;
        private OutputStream out;

        public synchronized boolean open(Context c, int gccr) {
            if (out != null) return true;
            try {
                proc = spawn(helper(c) + " stream");
                out = proc.getOutputStream();
                gccr(gccr);
                return true;
            } catch (Exception e) {
                close();
                return false;
            }
        }

        public synchronized boolean isOpen() { return out != null; }

        public synchronized void frame(byte[] levels) {
            if (out == null) return;
            try {
                out.write('F');
                out.write(levels);
                out.flush();
            } catch (Exception e) {
                close();
            }
        }

        public synchronized void gccr(int v) {
            if (out == null) return;
            try {
                out.write('G');
                out.write(clamp(v, 0, 255));
                out.flush();
            } catch (Exception e) {
                close();
            }
        }

        /** Re-initialise the chip (after the phone's sleep handling may have reset it). */
        public synchronized void reinit(int gccr) {
            if (out == null) return;
            try {
                out.write('I');
                out.write('G');
                out.write(clamp(gccr, 0, 255));
                out.flush();
            } catch (Exception e) {
                close();
            }
        }

        public synchronized void close() {
            try {
                if (out != null) {
                    out.write('Q');
                    out.flush();
                    out.close();
                }
            } catch (Exception ignored) {}
            if (proc != null) {
                try { proc.waitFor(1500, TimeUnit.MILLISECONDS); } catch (Exception ignored) {}
                proc.destroy();
            }
            out = null;
            proc = null;
        }
    }
}

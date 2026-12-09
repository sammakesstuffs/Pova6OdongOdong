package com.povalights;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.util.Log;

/**
 * Hears what the phone is playing through Android's playback-capture API (the same one
 * screen recorders use for internal audio). Unlike the old Visualizer API this keeps
 * working with the screen off. Produces FFT bin energies + RMS for MusicViz.
 */
public final class AudioTap {
    static final String TAG = "OdongViz";
    public static final int N = 1024, BINS = N / 2;

    public static volatile AudioTap current;

    private final MediaProjection proj;
    private AudioRecord rec;
    private Thread th;
    private volatile boolean run;

    // latest analysis (guarded by this)
    private final float[] binE = new float[BINS];
    private int rmsMb = -9600;
    private long seq, seqMs;

    public AudioTap(MediaProjection p) { proj = p; }

    public boolean start() {
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(proj)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(44100)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            rec = new AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(N * 2 * 8)
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build();
            rec.startRecording();
        } catch (Throwable t) {
            Log.w(TAG, "playback capture failed", t);
            return false;
        }
        run = true;
        th = new Thread(this::loop, "audio-tap");
        th.setPriority(Thread.MAX_PRIORITY);
        th.start();
        current = this;
        Log.i(TAG, "playback capture started");
        return true;
    }

    public void stop() {
        run = false;
        if (current == this) current = null;
        try { if (rec != null) { rec.stop(); rec.release(); } } catch (Throwable ignored) {}
        rec = null;
    }

    /** Copy the newest analysis into out[]; returns false if nothing new for 400 ms. */
    public synchronized boolean read(float[] out, int[] rms) {
        System.arraycopy(binE, 0, out, 0, BINS);
        rms[0] = rmsMb;
        return seq > 0 && System.currentTimeMillis() - seqMs < 400;
    }

    private void loop() {
        short[] buf = new short[N];
        float[] re = new float[N], im = new float[N], win = new float[N];
        for (int i = 0; i < N; i++) win[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (N - 1)));
        float[] e = new float[BINS];
        while (run) {
            int got = 0;
            while (got < N && run) {
                int r = rec.read(buf, got, N - got);
                if (r <= 0) { try { Thread.sleep(5); } catch (InterruptedException ignored) {} continue; }
                got += r;
            }
            if (!run) break;
            double acc = 0;
            for (int i = 0; i < N; i++) {
                float x = buf[i] / 32768f;
                acc += x * x;
                re[i] = x * win[i];
                im[i] = 0;
            }
            fft(re, im);
            float k = 254f / N * 2f;   // Hann window halves the amplitude; roughly Visualizer's byte scale
            for (int i = 0; i < BINS; i++) {
                float mr = re[i] * k, mi = im[i] * k;
                e[i] = mr * mr + mi * mi;
            }
            double rms = Math.sqrt(acc / N);
            synchronized (this) {
                System.arraycopy(e, 0, binE, 0, BINS);
                rmsMb = (int) Math.round(100 * 20 * Math.log10(rms * 1.414 + 1e-5));
                seq++;
                seqMs = System.currentTimeMillis();
            }
        }
    }

    /** In-place iterative radix-2 FFT. */
    static void fft(float[] re, float[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len;
            float wr = (float) Math.cos(ang), wi = (float) Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                float cr = 1, ci = 0;
                for (int j = 0; j < len / 2; j++) {
                    int a = i + j, b = a + len / 2;
                    float ur = re[a], ui = im[a];
                    float vr = re[b] * cr - im[b] * ci, vi = re[b] * ci + im[b] * cr;
                    re[a] = ur + vr; im[a] = ui + vi;
                    re[b] = ur - vr; im[b] = ui - vi;
                    float ncr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = ncr;
                }
            }
        }
    }
}

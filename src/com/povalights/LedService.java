package com.povalights;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.PowerManager;
import android.telephony.TelephonyManager;

import java.util.ArrayList;
import java.util.List;

/** Foreground service that owns the LEDs: base mode + event overlays. */
public class LedService extends Service {
    public static final String ACTION_NOTIF = "com.povalights.NOTIF";
    public static final String ACTION_STOP = "com.povalights.STOP";
    public static final String ACTION_PREVIEW = "com.povalights.PREVIEW";
    public static final String ACTION_RELOAD = "com.povalights.RELOAD";
    public static final String ACTION_PROJECTION = "com.povalights.PROJECTION";
    private AudioTap tap;
    private android.media.projection.MediaProjection projection;

    public static final int BASE_OFF = 0, BASE_CUSTOM = 1, BASE_PARTY = 2, BASE_VIZ = 3;
    private static final int PRI_CHARGE = 1, PRI_NOTIF = 2, PRI_PREVIEW = 3, PRI_CALL = 4;

    private static volatile LedService instance;
    /** Last frame sent to the LEDs (after gamma), for the on-screen preview. */
    public static volatile byte[] lastFrame;
    public static volatile long lastFrameMs;
    /** Stock effect currently playing on the real LEDs (0 = none), for the on-screen preview. */
    public static volatile int stockPlaying;
    public static volatile long stockStartMs;
    public static LedService get() { return instance; }

    public static void start(Context c, String action) {
        Intent i = new Intent(c, LedService.class);
        if (action != null) i.setAction(action);
        c.startForegroundService(i);
    }

    private static final class Overlay {
        final Fx fx; final int pri; final boolean forever; final long until;
        boolean started;
        Overlay(Fx fx, int pri, boolean forever, long durMs) {
            this.fx = fx; this.pri = pri; this.forever = forever;
            this.until = System.currentTimeMillis() + durMs;
        }
    }

    private SharedPreferences prefs;
    private final Root.Stream stream = new Root.Stream();
    private final MusicViz viz = new MusicViz();
    private volatile Overlay overlay;
    private volatile boolean running, paused;
    private Thread engine;
    private final Object lock = new Object();
    private PowerManager.WakeLock wake;
    private Process stockProc;
    private String lastSrc = "";
    private long srcStart, lastNotif, idleSince;
    private int partyIdx;
    private long partyStart;
    private boolean partyStockStarted;
    private int sentGccr = -1;
    private volatile long vizRestartAt;
    private volatile long[] reinitAt = new long[0];
    private long lastMusicCheck, lastVizRestart;
    private boolean musicActive, audioTweaked;
    private String savedOffload, savedDeep;

    private final BroadcastReceiver rx = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(a)) {
                String st = i.getStringExtra(TelephonyManager.EXTRA_STATE);
                if (TelephonyManager.EXTRA_STATE_RINGING.equals(st)) {
                    if (prefs.getBoolean("callOn", true))
                        push(new Overlay(Fx.parse(prefs.getString("callFx", "c:8")), PRI_CALL, true, 0));
                } else {
                    Overlay o = overlay;
                    if (o != null && o.pri == PRI_CALL) { overlay = null; poke(); }
                }
            } else if (Intent.ACTION_SCREEN_OFF.equals(a) || Intent.ACTION_SCREEN_ON.equals(a)) {
                // audio often moves to a different output when the screen turns off/on;
                // re-attach the visualizer so it keeps hearing the music
                long t0 = System.currentTimeMillis();
                // don't recreate the visualizer here: a new one made while the screen is off
                // gets no audio. Keep the one we have and only refresh the LED chip.
                reinitAt = new long[]{t0 + 800, t0 + 3000};
                new Thread(() -> Root.run("echo 1 > /sys/class/leds/aw20216_led/hwen", 3000)).start();
            } else if (Intent.ACTION_POWER_CONNECTED.equals(a)) {
                if (prefs.getBoolean("chargeOn", true))
                    push(new Overlay(Fx.parse(prefs.getString("chargeFx", "c:7")), PRI_CHARGE, false, 3500));
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        prefs = getSharedPreferences("p", MODE_PRIVATE);
        wake = ((PowerManager) getSystemService(POWER_SERVICE))
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "povalights:engine");
        wake.setReferenceCounted(false);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("svc", "LED service", NotificationManager.IMPORTANCE_MIN));
        IntentFilter f = new IntentFilter();
        f.addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
        else registerReceiver(rx, f);
        final String helper = Root.helper(this);
        // stop helper copies left over from an older version before we start ours
        new Thread(() -> Root.run("for p in $(pgrep -f povaled); do grep -q '" + helper
                + "' /proc/$p/cmdline 2>/dev/null || kill $p; done; true", 5000)).start();
        final String pk = getPackageName();
        new Thread(() -> Root.run("dumpsys deviceidle whitelist +" + pk
                + "; cmd appops set " + pk + " RUN_ANY_IN_BACKGROUND allow"
                + "; pm grant " + pk + " android.permission.RECORD_AUDIO"
                // allow audio capture always, not only while the app is on screen
                + "; cmd appops set " + pk + " RECORD_AUDIO allow"
                + "; cmd appops set " + pk + " android:record_audio allow"
                + "; cmd appops set " + pk + " PROJECT_MEDIA allow; true", 8000)).start();
        running = true;
        engine = new Thread(this::loop, "led-engine");
        engine.start();
    }

    private Notification buildNotif() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1,
                new Intent(this, LedService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        String[] modes = {"Events only", "Animation loop", "Party mode", "Music visualizer"};
        return new Notification.Builder(this, "svc")
                .setSmallIcon(android.R.drawable.star_on)
                .setContentTitle("Odong Odong: " + modes[prefs.getInt("base", 0)])
                .setContentText("Use the Quick Settings tiles to switch")
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                .setOngoing(true)
                .build();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String a = intent != null ? intent.getAction() : null;
        boolean proj = ACTION_PROJECTION.equals(a) || projection != null;
        promote(proj);
        if (ACTION_PROJECTION.equals(a)) startCapture(intent);
        if (ACTION_STOP.equals(a)) {
            prefs.edit().putBoolean("enabled", false).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_NOTIF.equals(a)) onNotification();
        if (ACTION_PREVIEW.equals(a) && intent != null) {
            push(new Overlay(Fx.parse(intent.getStringExtra("fx")), PRI_PREVIEW, false, intent.getIntExtra("dur", 4000)));
        }
        if (ACTION_RELOAD.equals(a)) {
            sentGccr = -1;
            Tiles.refresh(this);
            getSystemService(NotificationManager.class).notify(1, buildNotif());
            poke();
        }
        return START_STICKY;
    }

    /** Foreground types: special use + microphone (+ media projection when capturing audio). */
    private void promote(boolean proj) {
        int base = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE;
        int[] tries = proj
                ? new int[]{base | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                            base | ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION, base}
                : new int[]{base | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE, base};
        for (int t : tries) {
            try { startForeground(1, buildNotif(), t); return; } catch (Exception ignored) {}
        }
    }

    /** Start screen-off-proof audio capture from the permission the activity obtained. */
    private void startCapture(Intent intent) {
        try {
            int code = intent.getIntExtra("code", 0);
            Intent data = intent.getParcelableExtra("data");
            if (data == null) return;
            stopCapture();
            android.media.projection.MediaProjectionManager mpm =
                    getSystemService(android.media.projection.MediaProjectionManager.class);
            projection = mpm.getMediaProjection(code, data);
            if (projection == null) return;
            projection.registerCallback(new android.media.projection.MediaProjection.Callback() {
                @Override public void onStop() {
                    android.util.Log.i(AudioTap.TAG, "projection stopped by system");
                    if (tap != null) tap.stop();
                    tap = null;
                    projection = null;
                }
            }, new android.os.Handler(android.os.Looper.getMainLooper()));
            tap = new AudioTap(projection);
            if (!tap.start()) { tap = null; }
        } catch (Exception e) {
            android.util.Log.w(AudioTap.TAG, "capture start failed", e);
        }
    }

    private void stopCapture() {
        if (tap != null) tap.stop();
        tap = null;
        if (projection != null) { try { projection.stop(); } catch (Exception ignored) {} }
        projection = null;
    }

    public boolean capturing() { return tap != null; }

    private void onNotification() {
        if (!prefs.getBoolean("notifOn", true)) return;
        long now = System.currentTimeMillis();
        if (now - lastNotif < 2500) return;
        if (prefs.getBoolean("notifScreenOff", false)
                && ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive()) return;
        lastNotif = now;
        push(new Overlay(Fx.parse(prefs.getString("notifFx", "c:1")), PRI_NOTIF, false, 3000));
    }

    private void push(Overlay o) {
        Overlay cur = overlay;
        if (cur != null && cur.pri > o.pri) return;
        if (o.fx.kind == 'n') return;
        overlay = o;
        poke();
    }

    private void poke() { synchronized (lock) { lock.notifyAll(); } }

    // ---------------------------------------------------------------- engine

    private List<String> loopOrder = new ArrayList<>();
    private String loopSig = "";

    /** Items for "Animation loop": everything, or the user's playlist. */
    public static List<String> loopItems(SharedPreferences prefs) {
        List<String> l = new ArrayList<>();
        if (prefs.getBoolean("loopAll", true)) {
            for (UserAnim u : UserAnim.loadAll(prefs)) l.add("u:" + u.id);
            for (int i = 0; i < Patterns.NAMES.length - 1; i++) l.add("c:" + i);
            for (int st : Fx.STOCK) if (st != 12) l.add("s:" + st);
        } else {
            for (String k : prefs.getString("playlist", "c:1,c:11,s:1").split(","))
                if (k.length() > 2) {
                    if (k.startsWith("u:") && UserAnim.find(prefs, Fx.parse(k).id) == null) continue;
                    l.add(k);
                }
        }
        return l;
    }

    private String partySource(long now) {
        List<String> items = loopItems(prefs);
        if (items.isEmpty()) return "n:0";
        boolean shuffle = prefs.getBoolean("loopShuffle", false);
        String sig = items.toString() + shuffle;
        if (!sig.equals(loopSig) || partyIdx >= loopOrder.size()) {
            if (!sig.equals(loopSig)) partyIdx = 0;
            loopOrder = new ArrayList<>(items);
            if (shuffle) java.util.Collections.shuffle(loopOrder);
            loopSig = sig;
            if (partyIdx >= loopOrder.size()) partyIdx = 0;
        }
        if (partyStart == 0) partyStart = now;
        String cur = loopOrder.get(partyIdx);
        long secs = prefs.getInt("loopSecs", 8) * 1000L;
        if (!cur.startsWith("s:") && now - partyStart > secs) {
            partyIdx++;
            partyStart = now;
            partyStockStarted = false;
            if (partyIdx >= loopOrder.size()) { partyIdx = 0; if (shuffle) java.util.Collections.shuffle(loopOrder); }
            cur = loopOrder.get(partyIdx);
        }
        return cur;
    }

    private void loop() {
        float[] lv = new float[Patterns.N];
        byte[] out = new byte[Patterns.N];
        while (running) {
            if (paused) { sleep(100); continue; }
            long now = System.currentTimeMillis();
            Overlay ov = overlay;
            if (ov != null && !ov.forever && ov.fx.kind != 's' && now > ov.until) { overlay = null; ov = null; }

            Geo.load(prefs.getString("arms", Geo.DEFAULT));
            int base = prefs.getInt("base", BASE_OFF);
            String src;
            if (ov != null) src = ov.fx.key();
            else if (base == BASE_CUSTOM) src = prefs.getString("loopFx", "c:1");
            else if (base == BASE_PARTY) src = partySource(now);
            else if (base == BASE_VIZ) src = "v:" + prefs.getInt("vizStyle", 0);
            else src = "n:0";
            src = (ov != null ? "o" + System.identityHashCode(ov) + "/" : "") + src;

            if (!src.equals(lastSrc)) {
                stopStock();
                if (lastSrc.contains("v:") && !src.contains("v:")) { viz.stop(); audioTweak(false); }
                if (src.contains("v:") && !lastSrc.contains("v:")) audioTweak(prefs.getBoolean("vScreenOff", true));
                lastSrc = src;
                srcStart = now;
            }
            Fx fx = Fx.parse(src.substring(src.indexOf('/') + 1));

            if (fx.kind == 's') {
                wake.acquire(15000);
                stream.close();
                if (stockProc == null) {
                    boolean shouldStart = ov == null || ov.forever || !ov.started;
                    if (ov == null && partyStockStarted) shouldStart = false;
                    if (shouldStart) {
                        int loopN = (ov != null && ov.forever) || (ov == null && base == BASE_CUSTOM) ? 9 : 1;
                        String code = Root.stockCode(prefs.getInt("stockMode", 1), loopN, fx.id,
                                prefs.getInt("stockBright", 6));
                        try { stockProc = Root.spawn(Root.STOCK_BIN + " " + code); } catch (Exception e) { stockProc = null; }
                        stockPlaying = fx.id;
                        stockStartMs = System.currentTimeMillis();
                        if (ov != null) ov.started = true;
                        if (ov == null) partyStockStarted = true;
                    } else {
                        stockFinished(ov);
                    }
                } else if (!stockProc.isAlive() || now - srcStart > 30000) {
                    stockProc = null;
                    stockPlaying = 0;
                    if (ov == null || !ov.forever) stockFinished(ov);
                    else srcStart = now; // calls: restart the stock loop
                }
                sleep(40);
                continue;
            }

            if (fx.kind == 'n') {
                if (stream.isOpen()) {
                    if (idleSince == 0) { idleSince = now; java.util.Arrays.fill(out, (byte) 0); stream.frame(out); }
                    if (now - idleSince > 1500) { stream.close(); sentGccr = -1; }
                }
                wake.release();
                synchronized (lock) { try { lock.wait(stream.isOpen() ? 200 : 2000); } catch (InterruptedException ignored) {} }
                continue;
            }
            idleSince = 0;
            wake.acquire(15000);
            int gccr = prefs.getInt("gccr", 24);
            if (!stream.isOpen()) { stream.open(this, gccr); sentGccr = gccr; }
            if (gccr != sentGccr) { stream.gccr(gccr); sentGccr = gccr; }
            long[] ra = reinitAt;
            for (int k = 0; k < ra.length; k++) if (ra[k] != 0 && now >= ra[k]) { ra[k] = 0; stream.reinit(gccr); }

            double t = (now - srcStart) / 1000.0;
            if (src.contains("v:")) {
                Learned.load(this, prefs);
                viz.perArm = prefs.getBoolean("vPerArm", false);
                viz.source = prefs.getInt("vSrc", 6);
                for (int a = 0; a < 3; a++) viz.armOn[a] = prefs.getBoolean("vArmOn" + a, true);
                viz.armSource[0] = prefs.getInt("vArm0", 4);
                viz.armSource[1] = prefs.getInt("vArm1", 2);
                viz.armSource[2] = prefs.getInt("vArm2", 3);
                viz.reaction = prefs.getInt("vReact", 0);
                viz.wVol = prefs.getInt("vWVol", 50) / 100f;
                viz.wLow = prefs.getInt("vWLow", 100) / 100f;
                viz.wMid = prefs.getInt("vWMid", 50) / 100f;
                viz.wHigh = prefs.getInt("vWHigh", 30) / 100f;
                viz.gate = prefs.getInt("vGate", 5) / 100f;
                viz.reach = prefs.getInt("vReach", 100) / 100f;
                viz.minLen = prefs.getInt("vMin", 0) / 100f;
                viz.fall = prefs.getFloat("sFall", 1.2f);
                viz.peakDot = prefs.getBoolean("sPeak", false);
                viz.beatFlash = prefs.getBoolean("sBeat", false);
                viz.gradient = prefs.getBoolean("sGrad", false);
                viz.idleGlow = prefs.getBoolean("growIdle", true);
                viz.smooth = prefs.getInt("sSmooth", 60) / 100f;
                // keep the visualizer alive with the screen off
                if (now - lastMusicCheck > 1000) {
                    lastMusicCheck = now;
                    musicActive = ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).isMusicActive();
                }
                boolean screenOn = ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive();
                MusicViz.allowReattach = screenOn;
                // only re-attach while the screen is on (a visualizer created with the screen off hears nothing)
                boolean deaf = screenOn && musicActive && now - MusicViz.lastSoundMs > 1500;
                if ((vizRestartAt != 0 && now >= vizRestartAt) || (deaf && now - lastVizRestart > 3000)) {
                    vizRestartAt = 0;
                    lastVizRestart = now;
                    viz.stop();
                    viz.start();
                }
                viz.render(fx.id, prefs.getFloat("sens", 1f), lv);
            } else if (fx.kind == 'u') {
                UserAnim u = UserAnim.find(prefs, fx.id);
                if (u != null) u.render(t, lv); else Patterns.fill(lv, 0);
            } else if (fx.kind == 'a') {
                for (int i = 0; i < Patterns.N; i++)
                    lv[i] = Geo.ARM[i] == fx.id ? 1f - 0.85f * Geo.T[i] : 0f;
            } else if (fx.kind == 'l') {
                Patterns.fill(lv, 0);
                if (fx.id >= 0 && fx.id < Patterns.N) lv[fx.id] = 1f;
            } else {
                float speed = prefs.getFloat("speed", 1f);
                
                Patterns.render(fx.id, t * speed, lv);
            }
            for (int i = 0; i < Patterns.N; i++) {
                float v = Math.max(0, Math.min(1, lv[i]));
                out[i] = (byte) Math.round(255 * Math.pow(v, 1.8));
            }
            stream.frame(out);
            lastFrame = out.clone();
            lastFrameMs = System.currentTimeMillis();
            long spent = System.currentTimeMillis() - now;
            sleep(Math.max(2, 16 - spent));   // ~60 fps; the helper skips frames the chip can't keep up with
        }
        stopStock();
        viz.stop();
        audioTweak(false);
        stream.close();
        Root.run(Root.helper(this) + " off", 3000);
        if (wake.isHeld()) wake.release();
    }

    /**
     * With the screen off Android moves music to the offload / deep-buffer outputs, which the
     * visualizer can't hear. While the visualizer runs we ask it to keep music on the normal output.
     */
    private void audioTweak(boolean on) {
        if (on == audioTweaked) return;
        audioTweaked = on;
        final boolean en = on;
        new Thread(() -> {
            if (en) {
                Root.run("getprop audio.offload.disable > " + getFilesDir() + "/aud_off; getprop audio.deep_buffer.media > "
                        + getFilesDir() + "/aud_deep; setprop audio.offload.disable 1; setprop audio.deep_buffer.media false", 5000);
            } else {
                String d = getFilesDir().getAbsolutePath();
                Root.run("o=$(cat " + d + "/aud_off 2>/dev/null); p=$(cat " + d + "/aud_deep 2>/dev/null); "
                        + "setprop audio.offload.disable \"${o:-0}\"; setprop audio.deep_buffer.media \"${p:-true}\"", 5000);
            }
        }).start();
    }

    private void stockFinished(Overlay ov) {
        if (ov != null) {
            if (overlay == ov) overlay = null;
        } else {
            int b = prefs.getInt("base", 0);
            if (b == BASE_CUSTOM) { partyStockStarted = false; return; } // single loop: play it again
            if (b != BASE_PARTY) return;
            partyIdx++;
            partyStart = 0;
            partyStockStarted = false;
        }
    }

    private void stopStock() {
        stockPlaying = 0;
        if (stockProc != null) {
            boolean alive = stockProc.isAlive();
            stockProc.destroy();
            stockProc = null;
            Root.killStock();
            if (alive) Root.run(Root.helper(this) + " off", 3000); // don't leave a frozen frame lit
        }
        partyStockStarted = false;
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) {} }

    /** Run a one-off povaled tool command (sweep, all, off) with the engine paused. */
    public void tool(final String args) {
        new Thread(() -> {
            paused = true;
            sleep(150);
            stream.close();
            Root.killStock();
            Root.run(Root.helper(this) + " " + args, 30000);
            sentGccr = -1;
            paused = false;
            poke();
        }).start();
    }

    /** Learn a stock effect's shape (engine paused while it records). */
    public void learn(final int effect, final java.util.function.Consumer<String> done) {
        new Thread(() -> {
            paused = true;
            sleep(150);
            stream.close();
            stopStock();
            String r = Learned.capture(this, prefs, effect == 0 ? 10 : effect);
            sentGccr = -1;
            paused = false;
            poke();
            done.accept(r);
        }).start();
    }

    @Override public void onDestroy() {
        running = false;
        stopCapture();
        poke();
        try { unregisterReceiver(rx); } catch (Exception ignored) {}
        try { engine.join(3000); } catch (InterruptedException ignored) {}
        instance = null;
        Tiles.refresh(this);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}

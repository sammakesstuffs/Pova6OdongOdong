package com.povalights;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

public class AdvancedActivity extends Activity {
    private SharedPreferences p;
    private LinearLayout root;
    private TextView status, audioStatus;
    private LedPreviewView preview;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable tick = new Runnable() { public void run() { updAudio(); ui.postDelayed(this, 250); } };
    private final int accent = Color.rgb(90, 200, 255);

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = getSharedPreferences("p", MODE_PRIVATE);
        ScrollView sv = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, dp(48));
        sv.addView(root);
        setContentView(sv);
        requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
        checkRoot();
    }

    @Override protected void onPause() { super.onPause(); ui.removeCallbacks(tick); }

    private void updAudio() {
        if (audioStatus == null) return;
        if (!MusicViz.running) { audioStatus.setText("Audio: visualizer not running (choose Music visualizer above)."); return; }
        long ago = System.currentTimeMillis() - MusicViz.lastSoundMs;
        int bars = Math.round(MusicViz.uiLevel * 20);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 20; i++) b.append(i < bars ? '█' : '░');
        audioStatus.setText(ago < 1500 ? "Audio (" + MusicViz.audioSource + ")  " + b
                : "Audio: hearing nothing. Play music; if it stays silent, the music app may bypass the "
                  + "visualizer (try turning off 'audio offload' / gapless in its settings, or another player).");
    }

    @Override protected void onResume() {
        super.onResume();
        ui.removeCallbacks(tick);
        ui.post(tick);
        String st = status != null ? status.getText().toString() : "Checking root…";
        root.removeAllViews();
        build();
        status.setText(st);
    }

    private void build() {
        TextView title = new TextView(this);
        title.setText("Pova 6 Odong Odong");
        title.setTextSize(26);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(accent);
        root.addView(title);
        status = text("Checking root…", 13);
        root.addView(status);
        preview = new LedPreviewView(this);
        preview.setFallback((t, out) -> {
            int base = p.getInt("base", 0);
            if (base == 1) Patterns.render(p.getInt("pattern", 1), t * p.getFloat("speed", 1f), out);
            else if (base == 2) Patterns.render((int) (t / 7) % (Patterns.NAMES.length - 1), t, out);
            else Patterns.fill(out, 0);
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = dp(10);
        root.addView(preview, plp);

        // ---- service
        LinearLayout c = card("Service");
        Switch en = sw(c, "Enable LED service", "enabled", false);
        en.setOnCheckedChangeListener((v, on) -> {
            p.edit().putBoolean("enabled", on).apply();
            if (on) LedService.start(this, null);
            else stopService(new Intent(this, LedService.class));
        });
        seek(c, "Brightness (LED current)", "gccr", 4, 96, 24, 1, null);
        c.addView(text("Stock firmware uses about 19–26. Higher values are brighter and run the LEDs harder.", 12));

        // ---- base mode
        c = card("Background mode");
        RadioGroup rg = new RadioGroup(this);
        String[] modes = {"Off (events only)", "Animation loop (one animation, repeated)",
                "Party mode (mix of animations)", "Music visualizer"};
        int[] ids = {100, 101, 102, 103};
        for (int i = 0; i < modes.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setText(modes[i]);
            rb.setId(ids[i]);
            rg.addView(rb);
        }
        int base = p.getInt("base", 0);
        rg.check(100 + base);
        rg.setOnCheckedChangeListener((g, id) -> { p.edit().putInt("base", id - 100).apply(); reload(); });
        c.addView(rg);

        c = card("Animation loop");
        c.addView(text("Repeats one animation of your choice: stock, built-in or your own ★.", 12));
        fxSpinner(c, "loopFx", "c:1");
        seek(c, "Built-in animation speed", "speed", 25, 300, 100, 100f, "x");

        c = card("Party mode");
        final Switch allSw = sw(c, "Use everything (all stock, built-in and ★ animations)", "loopAll", true);
        final Button choose = button(c, "");
        final Runnable updChoose = () -> {
            int n = LedService.loopItems(p).size();
            choose.setText(p.getBoolean("loopAll", true) ? "Using all " + n + " animations"
                    : "Choose playlist… (" + n + " selected)");
            choose.setEnabled(!p.getBoolean("loopAll", true));
        };
        updChoose.run();
        allSw.setOnCheckedChangeListener((v, on) -> { p.edit().putBoolean("loopAll", on).apply(); updChoose.run(); reload(); });
        choose.setOnClickListener(v -> choosePlaylist(updChoose));
        sw(c, "Shuffle", "loopShuffle", false);
        seek(c, "Seconds per animation (stock effects play once)", "loopSecs", 3, 30, 8, 1, null);

        c = card("Music visualizer");
        c.addView(label("Style"));
        spinnerInt(c, MusicViz.STYLES, "vizStyle", 0);
        final Switch cap = sw(c, "Screen-off mode: hear music through system audio capture (recommended)", "vCapture", true);
        cap.setOnCheckedChangeListener((v, on) -> {
            p.edit().putBoolean("vCapture", on).apply();
            if (on) requestCapture();
            else LedService.start(this, LedService.ACTION_RELOAD);
        });
        c.addView(text("Uses the same internal-audio capture as screen recorders, so the visualizer keeps "
                + "working with the screen off. Android may show a cast/recording icon while it runs.", 12));
        sw(c, "Keep music off the power-saving audio path", "vScreenOff", true);
        audioStatus = text("", 12);
        c.addView(audioStatus);

        c = card("Visualizer: what it reacts to");
        c.addView(label("Reaction"));
        spinnerInt(c, MusicViz.REACTIONS, "vReact", 0);
        final Switch per = sw(c, "Different sound for each arm", "vPerArm", false);
        final LinearLayout one = new LinearLayout(this);
        one.setOrientation(LinearLayout.VERTICAL);
        one.addView(label("All arms follow"));
        spinnerInt(one, MusicViz.SOURCES, "vSrc", 6);
        c.addView(one);
        final LinearLayout three = new LinearLayout(this);
        three.setOrientation(LinearLayout.VERTICAL);
        String[] armNames = {"Arm 1 (long arm)", "Arm 2", "Arm 3 (short arm)"};
        int[] armDef = {4, 2, 3};
        for (int a = 0; a < 3; a++) {
            three.addView(label(armNames[a] + " follows"));
            spinnerInt(three, MusicViz.SOURCES, "vArm" + a, armDef[a]);
        }
        c.addView(three);
        final Runnable vis = () -> {
            boolean pa = p.getBoolean("vPerArm", false);
            one.setVisibility(pa ? View.GONE : View.VISIBLE);
            three.setVisibility(pa ? View.VISIBLE : View.GONE);
        };
        vis.run();
        per.setOnCheckedChangeListener((v, on) -> { p.edit().putBoolean("vPerArm", on).apply(); vis.run(); });
        c.addView(label("Custom mix (for anything set to \"Custom mix\")"));
        seek(c, "Overall volume", "vWVol", 0, 100, 50, 1, "%");
        seek(c, "Lows (bass)", "vWLow", 0, 100, 100, 1, "%");
        seek(c, "Mids (vocals)", "vWMid", 0, 100, 50, 1, "%");
        seek(c, "Highs (treble)", "vWHigh", 0, 100, 30, 1, "%");

        c = card("Visualizer: look and feel");
        seek(c, "Sensitivity", "sens", 50, 200, 100, 100f, "x");
        seek(c, "Smoothness (low = snappy, high = smooth)", "sSmooth", 0, 100, 60, 1, null);
        seek(c, "Noise gate (ignore quiet parts below)", "vGate", 0, 60, 5, 1, "%");
        seek(c, "Max reach (how far lines can go)", "vReach", 20, 100, 100, 1, "%");
        seek(c, "Minimum length while music plays", "vMin", 0, 60, 0, 1, "%");
        seek(c, "Fall speed (Smooth grow style)", "sFall", 30, 400, 120, 100f, "");
        sw(c, "Peak ring (shows the recent highest point)", "sPeak", false);
        sw(c, "Flash the middle on beats", "sBeat", false);
        sw(c, "Brighter near the middle", "sGrad", false);
        sw(c, "Soft glow in the middle when quiet", "growIdle", true);

        // ---- animation maker
        c = card("Animation maker");
        c.addView(text("Make your own animations from simple steps (which arm, what it does, how long). "
                + "They appear as ★ in every effect list.", 12));
        Button mk = button(c, "Open animation maker");
        mk.setOnClickListener(v -> startActivity(new Intent(this, AnimEditorActivity.class)));

        // ---- events
        c = card("Events");
        sw(c, "Notifications", "notifOn", true);
        fxSpinner(c, "notifFx", "c:1");
        sw(c, "Only when screen is off", "notifScreenOff", false);
        Button na = button(c, "Grant notification access");
        na.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        sw(c, "Incoming calls (loops while ringing)", "callOn", true);
        fxSpinner(c, "callFx", "c:8");
        sw(c, "Charger connected", "chargeOn", true);
        fxSpinner(c, "chargeFx", "c:7");

        // ---- stock
        c = card("Stock effects (/vendor/bin/lighteffect)");
        seek(c, "Mode digit (variant)", "stockMode", 0, 9, 1, 1, null);
        seek(c, "Brightness digit", "stockBright", 0, 9, 6, 1, null);
        List<Fx> all = Fx.all(p);
        final Spinner pick = new Spinner(this);
        pick.setAdapter(adapter(labels(all)));
        c.addView(pick);
        Button play = button(c, "Preview selected effect");
        play.setOnClickListener(v -> preview(all.get(pick.getSelectedItemPosition()).key()));
        Button screenOnly = button(c, "Show on screen only");
        screenOnly.setOnClickListener(v -> showOnScreen(all.get(pick.getSelectedItemPosition())));

        // ---- arm layout
        c = card("Y layout (advanced)");
        c.addView(text("The centre of the Y is now taken from Stock 10 automatically, so you don't need this. "
                + "Only if something looks wrong: tell the app where the middle of the Y is. For each arm: move the LED finder until the LED "
                + "touching the centre is lit and tap \"Set centre end\", then light that arm's tip LED and tap \"Set tip\".", 12));
        final int[] picks = parseArms(p.getString("arms", Geo.DEFAULT));
        final int[] armSel = {0};
        final int[] led = {0};
        RadioGroup armRg = new RadioGroup(this);
        armRg.setOrientation(RadioGroup.HORIZONTAL);
        for (int a = 0; a < 3; a++) {
            RadioButton rb = new RadioButton(this);
            rb.setText("Arm " + (a + 1) + "  ");
            rb.setId(200 + a);
            armRg.addView(rb);
        }
        armRg.check(200);
        armRg.setOnCheckedChangeListener((g, id) -> armSel[0] = id - 200);
        c.addView(armRg);

        final TextView fl = label("");
        c.addView(fl);
        final SeekBar finder = new SeekBar(this);
        finder.setMax(Patterns.N - 1);
        final Runnable showLed = () -> { fl.setText("LED finder: #" + led[0]); previewFx("l:" + led[0], 8000); };
        fl.setText("LED finder: #0");
        finder.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int prog, boolean u) { if (u) { led[0] = prog; showLed.run(); } }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        c.addView(finder);
        LinearLayout nudge = new LinearLayout(this);
        c.addView(nudge);
        for (int d : new int[]{-5, -1, 1, 5}) {
            Button nb = new Button(this);
            nb.setText(d > 0 ? "+" + d : "" + d);
            nb.setOnClickListener(v -> {
                led[0] = Math.max(0, Math.min(Patterns.N - 1, led[0] + d));
                finder.setProgress(led[0]);
                showLed.run();
            });
            nudge.addView(nb, new LinearLayout.LayoutParams(0, -2, 1));
        }
        final TextView spec = text("", 13);
        final Runnable updSpec = () -> spec.setText("Arm 1: " + picks[0] + " → " + picks[1]
                + "    Arm 2: " + picks[2] + " → " + picks[3] + "    Arm 3: " + picks[4] + " → " + picks[5]);
        LinearLayout setRow = new LinearLayout(this);
        c.addView(setRow);
        Button sc = new Button(this);
        sc.setText("Set centre end");
        sc.setAllCaps(false);
        sc.setOnClickListener(v -> { picks[armSel[0] * 2] = led[0]; updSpec.run(); });
        setRow.addView(sc, new LinearLayout.LayoutParams(0, -2, 1));
        Button st = new Button(this);
        st.setText("Set tip");
        st.setAllCaps(false);
        st.setOnClickListener(v -> { picks[armSel[0] * 2 + 1] = led[0]; updSpec.run(); });
        setRow.addView(st, new LinearLayout.LayoutParams(0, -2, 1));
        updSpec.run();
        c.addView(spec);
        LinearLayout ar = new LinearLayout(this);
        c.addView(ar);
        Button save = new Button(this);
        save.setText("Save layout");
        save.setAllCaps(false);
        save.setOnClickListener(v -> {
            String sp = picks[0] + "-" + picks[1] + "," + picks[2] + "-" + picks[3] + "," + picks[4] + "-" + picks[5];
            if (overlaps(picks)) {
                android.widget.Toast.makeText(this, "Two arms overlap — check the numbers", android.widget.Toast.LENGTH_LONG).show();
            } else if (Geo.load(sp)) {
                p.edit().putString("arms", sp).apply();
                android.widget.Toast.makeText(this, "Saved: " + sp, android.widget.Toast.LENGTH_SHORT).show();
                reload();
            }
        });
        ar.addView(save, new LinearLayout.LayoutParams(0, -2, 1));
        Button rst = new Button(this);
        rst.setText("Reset");
        rst.setAllCaps(false);
        rst.setOnClickListener(v -> {
            int[] d = parseArms(Geo.DEFAULT);
            System.arraycopy(d, 0, picks, 0, 6);
            p.edit().putString("arms", Geo.DEFAULT).apply();
            updSpec.run();
            reload();
        });
        ar.addView(rst, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout show = new LinearLayout(this);
        c.addView(show);
        for (int a = 0; a < 3; a++) {
            final int arm = a;
            Button b2 = new Button(this);
            b2.setText("Show arm " + (a + 1));
            b2.setAllCaps(false);
            b2.setOnClickListener(v -> previewFx("a:" + arm, 4000));
            show.addView(b2, new LinearLayout.LayoutParams(0, -2, 1));
        }
        c.addView(text("\"Show arm\" lights the saved arm, brightest at its centre end.", 12));

        // ---- tools
        c = card("Hardware tools");
        c.addView(text("LED sweep lights each of the 111 LEDs in path order (about 7 s). Film it to map the Y shape.", 12));
        LinearLayout row = new LinearLayout(this);
        c.addView(row);
        toolBtn(row, "All on", "all 255");
        toolBtn(row, "Sweep", "sweep 60");
        toolBtn(row, "Off", "off");
    }

    // ------------------------------------------------------------ helpers

    private void preview(String fx) { previewFx(fx, 4000); }

    /** Play any effect in the on-screen preview for a few seconds without touching the LEDs. */
    private void showOnScreen(final Fx fx) {
        if (preview == null) return;
        final long end = System.currentTimeMillis() + 6000;
        preview.setSource((t, out) -> {
            if (fx.kind == 's') StockFx.render(fx.id, (long) (t * 1000), out);
            else if (fx.kind == 'c') Patterns.render(fx.id, t * p.getFloat("speed", 1f), out);
            else if (fx.kind == 'u') { UserAnim u = UserAnim.find(p, fx.id); if (u != null) u.render(t, out); }
            if (System.currentTimeMillis() > end) ui.post(() -> { preview.setSource(null); preview.setCaption(""); });
        });
        preview.setCaption("On-screen preview: " + fx.label());
        ((ScrollView) root.getParent()).smoothScrollTo(0, 0);
    }

    private static final int REQ_CAPTURE = 42;

    /** Ask for internal-audio capture (auto-approved via root appops when possible). */
    private void requestCapture() {
        new Thread(() -> {
            Root.run("cmd appops set " + getPackageName() + " PROJECT_MEDIA allow; true", 5000);
            runOnUiThread(() -> {
                try {
                    android.media.projection.MediaProjectionManager mpm =
                            getSystemService(android.media.projection.MediaProjectionManager.class);
                    startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE);
                } catch (Exception ignored) {}
            });
        }).start();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_CAPTURE && res == RESULT_OK && data != null) {
            p.edit().putBoolean("enabled", true).apply();
            startForegroundService(new Intent(this, LedService.class).setAction(LedService.ACTION_PROJECTION)
                    .putExtra("code", res).putExtra("data", data));
        }
    }

    private static int[] parseArms(String spec) {
        int[] r = {0, 26, 27, 53, 54, 110};
        try {
            String[] parts = spec.split(",");
            for (int a = 0; a < 3; a++) {
                String[] se = parts[a].trim().split("-");
                r[a * 2] = Integer.parseInt(se[0]);
                r[a * 2 + 1] = Integer.parseInt(se[1]);
            }
        } catch (Exception ignored) {}
        return r;
    }

    private static boolean overlaps(int[] p) {
        for (int a = 0; a < 3; a++) for (int b = a + 1; b < 3; b++) {
            int a0 = Math.min(p[a * 2], p[a * 2 + 1]), a1 = Math.max(p[a * 2], p[a * 2 + 1]);
            int b0 = Math.min(p[b * 2], p[b * 2 + 1]), b1 = Math.max(p[b * 2], p[b * 2 + 1]);
            if (a0 <= b1 && b0 <= a1) return true;
        }
        return false;
    }

    private void choosePlaylist(Runnable done) {
        final List<Fx> list = Fx.all(p);
        final String[] labels = labels(list);
        final boolean[] checked = new boolean[list.size()];
        java.util.Set<String> cur = new java.util.HashSet<>(java.util.Arrays.asList(
                p.getString("playlist", "c:1,c:11,s:1").split(",")));
        for (int i = 0; i < list.size(); i++) checked[i] = cur.contains(list.get(i).key());
        new android.app.AlertDialog.Builder(this)
                .setTitle("Party mode animations")
                .setMultiChoiceItems(labels, checked, (d, i, on) -> checked[i] = on)
                .setPositiveButton("Save", (d, w) -> {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < list.size(); i++)
                        if (checked[i]) sb.append(sb.length() > 0 ? "," : "").append(list.get(i).key());
                    p.edit().putString("playlist", sb.toString()).apply();
                    done.run();
                    reload();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void previewFx(String fx, int dur) {
        if (!p.getBoolean("enabled", false)) p.edit().putBoolean("enabled", true).apply();
        Intent i = new Intent(this, LedService.class).setAction(LedService.ACTION_PREVIEW)
                .putExtra("fx", fx).putExtra("dur", dur);
        startForegroundService(i);
    }

    private void reload() {
        Tiles.refresh(this);
        if (LedService.get() != null) LedService.start(this, LedService.ACTION_RELOAD);
    }

    private void checkRoot() {
        new Thread(() -> {
            boolean r = Root.hasRoot();
            String h = Root.helper(this);
            int dev = r ? Root.run("test -e /dev/aw20216_i2c", 5000) : 1;
            final String s = !r ? "No root access — grant root to Pova 6 Odong Odong in KernelSU."
                    : dev != 0 ? "Root OK, but /dev/aw20216_i2c was not found."
                    : "Root OK · AW20216 LED controller found";
            if (r) {
                String pk = getPackageName();
                Root.run("pm grant " + pk + " android.permission.RECORD_AUDIO; pm grant " + pk
                        + " android.permission.READ_PHONE_STATE; pm grant " + pk + " android.permission.POST_NOTIFICATIONS; "
                        + "cmd notification allow_listener " + pk + "/" + pk + ".NotifListener; true", 10000);
            }
            runOnUiThread(() -> status.setText(s));
            if (r && p.getBoolean("enabled", false)) runOnUiThread(() -> LedService.start(this, null));
            if (r && p.getBoolean("vCapture", true) && p.getInt("base", 0) == 3) {
                try { Thread.sleep(800); } catch (InterruptedException ignored) {}
                LedService s2 = LedService.get();
                if (s2 == null || !s2.capturing()) runOnUiThread(this::requestCapture);
            }
        }).start();
    }

    private void toolBtn(LinearLayout row, String t, String args) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setOnClickListener(v -> {
            LedService s = LedService.get();
            if (s != null) s.tool(args);
            else new Thread(() -> Root.run(Root.helper(this) + " " + args, 30000)).start();
        });
        row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private LinearLayout card(String t) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(28, 255, 255, 255));
        bg.setCornerRadius(dp(14));
        c.setBackground(bg);
        c.setPadding(dp(14), dp(10), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(14);
        root.addView(c, lp);
        TextView h = text(t, 16);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(accent);
        c.addView(h);
        return c;
    }

    private TextView text(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private TextView label(String s) {
        TextView t = text(s, 13);
        t.setPadding(0, dp(10), 0, 0);
        t.setAlpha(0.8f);
        return t;
    }

    private Switch sw(LinearLayout c, String t, String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(t);
        s.setTextSize(15);
        s.setPadding(0, dp(8), 0, dp(8));
        s.setChecked(p.getBoolean(key, def));
        s.setOnCheckedChangeListener((v, on) -> { p.edit().putBoolean(key, on).apply(); reload(); });
        c.addView(s);
        return s;
    }

    private Button button(LinearLayout c, String t) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        c.addView(b);
        return b;
    }

    /** Integer or float pref slider; scale>1 stores value/scale as float. */
    private void seek(LinearLayout c, String t, String key, int min, int max, int def, float scale, String unit) {
        final TextView l = label(t);
        c.addView(l);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        int cur = scale > 1 ? Math.round(p.getFloat(key, def / scale) * scale) : p.getInt(key, def);
        sb.setProgress(cur - min);
        final Runnable upd = () -> {
            int v = sb.getProgress() + min;
            l.setText(t + ": " + (scale > 1 ? String.format(java.util.Locale.US, "%.2f%s", v / scale, unit) : v + (unit != null ? unit : "")));
        };
        upd.run();
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int prog, boolean u) {
                upd.run();
                int v = prog + min;
                if (scale > 1) p.edit().putFloat(key, v / scale).apply();
                else p.edit().putInt(key, v).apply();
                if ("gccr".equals(key)) reload();
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) { reload(); }
        });
        c.addView(sb);
    }

    private void spinnerInt(LinearLayout c, String[] items, String key, int def) {
        Spinner s = new Spinner(this);
        s.setAdapter(adapter(items));
        s.setSelection(Math.min(items.length - 1, p.getInt(key, def)));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                if (p.getInt(key, def) != pos) { p.edit().putInt(key, pos).apply(); reload(); }
            }
            @Override public void onNothingSelected(AdapterView<?> a) {}
        });
        c.addView(s);
    }

    private void fxSpinner(LinearLayout c, String key, String def) {
        final List<Fx> list = Fx.all(p);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        Spinner s = new Spinner(this);
        s.setAdapter(adapter(labels(list)));
        String cur = p.getString(key, def);
        for (int i = 0; i < list.size(); i++) if (list.get(i).key().equals(cur)) s.setSelection(i);
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> a, View v, int pos, long id) {
                if (!list.get(pos).key().equals(p.getString(key, def))) { p.edit().putString(key, list.get(pos).key()).apply(); reload(); }
            }
            @Override public void onNothingSelected(AdapterView<?> a) {}
        });
        row.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
        Button pv = new Button(this);
        pv.setText("▶");
        pv.setOnClickListener(v -> preview(list.get(s.getSelectedItemPosition()).key()));
        row.addView(pv);
        c.addView(row);
    }

    private ArrayAdapter<String> adapter(String[] items) {
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return a;
    }

    private static String[] labels(List<Fx> l) {
        String[] s = new String[l.size()];
        for (int i = 0; i < s.length; i++) s[i] = l.get(i).label();
        return s;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}

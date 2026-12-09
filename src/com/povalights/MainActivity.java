package com.povalights;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Main screen, built from the Figma design (liquid-glass, dark). Old full settings live in AdvancedActivity. */
public class MainActivity extends Activity {
    private SharedPreferences p;
    private LinearLayout content;
    private final TextView[] modeBtns = new TextView[4];
    private LedPreviewView preview;
    private TextView status;
    private static final int REQ_CAPTURE = 42;
    private static final String[] MODES = {"Events Only", "Loop", "Party Mode", "Visualizer"};
    private static final String[] SRC_SHORT = {"Mix", "Volume", "Lows", "Low-Mids", "Mids", "Highs", "Beat"};

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        p = getSharedPreferences("p", MODE_PRIVATE);
        Window w = getWindow();
        w.setStatusBarColor(Color.BLACK);
        w.setNavigationBarColor(Color.BLACK);
        Glass.s = getResources().getDisplayMetrics().widthPixels / 401f;
        StockFx.load(this);
        requestPermissions(new String[]{Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}, 1);
        checkRoot();
    }

    @Override protected void onResume() {
        super.onResume();
        build();
    }

    private int base() { int x = p.getInt("base", 0); return Math.max(0, Math.min(3, x)); }

    private void build() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.BLACK);
        sv.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, Glass.px(40));
        sv.addView(col);

        // ---------------- header: photo with live LEDs, "Enabled" pill, mode buttons
        FrameLayout head = new FrameLayout(this);
        col.addView(head, new LinearLayout.LayoutParams(-1, Glass.px(530)));

        preview = new LedPreviewView(this);
        preview.setHeaderStyle(true);
        preview.setFallback((t, out) -> {
            int b = base();
            if (b == 1) renderFx(Fx.parse(p.getString("loopFx", "c:1")), t, out);
            else if (b == 2) Patterns.render((int) (t / 7) % (Patterns.NAMES.length - 1), t, out);
            else Patterns.fill(out, 0);
        });
        head.addView(preview, at(3, 104, 395, 340));   // starts below the Enabled pill

        LinearLayout en = new LinearLayout(this);
        en.setGravity(Gravity.CENTER_VERTICAL);
        en.setBackground(new Glass.GlassDrawable(Glass.px(29)));
        en.setPadding(Glass.px(24), 0, Glass.px(18), 0);
        en.addView(Glass.label(this, "Enabled", 20, Color.WHITE), new LinearLayout.LayoutParams(0, -2, 1));
        en.addView(new Glass.Switch(this, p.getBoolean("enabled", false), on -> {
            p.edit().putBoolean("enabled", on).apply();
            if (on) LedService.start(this, null);
            else stopService(new Intent(this, LedService.class));
            Tiles.refresh(this);
        }));
        head.addView(en, at(13, 34, 375, 58));

        int[][] pos = {{57, 400}, {205, 400}, {57, 465}, {205, 465}};
        for (int i = 0; i < 4; i++) {
            final int m = i;
            modeBtns[i] = Glass.modeButton(this, MODES[i], base() == i);
            modeBtns[i].setOnClickListener(v -> setMode(m));
            head.addView(modeBtns[i], at(pos[i][0], pos[i][1], 130, 47));
        }

        // ---------------- mode-specific content
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        col.addView(content);
        fillContent();

        // ---------------- more
        LinearLayout more = Glass.card(this);
        more.addView(link("Animation maker", () -> startActivity(new Intent(this, AnimEditorActivity.class))));
        more.addView(Glass.divider(this));
        more.addView(link("More settings", () -> startActivity(new Intent(this, AdvancedActivity.class))));
        col.addView(more, Glass.cardLp());
        status = Glass.label(this, "", 13, Glass.GREY_TEXT);
        status.setPadding(Glass.px(28), Glass.px(14), Glass.px(20), 0);
        col.addView(status);
        setContentView(sv);
        checkRootStatus();
    }

    private FrameLayout.LayoutParams at(int x, int y, int w, int h) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Glass.px(w), Glass.px(h));
        lp.leftMargin = Glass.px(x);
        lp.topMargin = Glass.px(y);
        return lp;
    }

    private void setMode(int m) {
        p.edit().putInt("base", m).apply();
        for (int i = 0; i < 4; i++) Glass.styleMode(modeBtns[i], i == m);
        fillContent();
        reload();
        if (m == 3 && p.getBoolean("vCapture", true) && p.getBoolean("enabled", false)) {
            LedService s = LedService.get();
            if (s == null || !s.capturing()) requestCapture();
        }
    }

    private void reload() {
        Tiles.refresh(this);
        if (LedService.get() != null) LedService.start(this, LedService.ACTION_RELOAD);
    }

    // ------------------------------------------------------------------ per-mode content

    private void fillContent() {
        content.removeAllViews();
        switch (base()) {
            case 0: events(); break;
            case 1: loop(); break;
            case 2: party(); break;
            default: visualizer();
        }
    }

    private void events() {
        eventCard("Notifications", "notifOn", "notifFx", "c:1", true);
        eventCard("Incoming Calls", "callOn", "callFx", "c:8", false);
        eventCard("Charger Connected", "chargeOn", "chargeFx", "c:7", false);
    }

    private void eventCard(String title, String onKey, String fxKey, String def, boolean screenOff) {
        LinearLayout c = Glass.card(this);
        c.addView(Glass.row(this, Glass.label(this, title, 20, Color.WHITE), sw(onKey, true)));
        c.addView(fxRow(fxKey, def));
        if (screenOff) c.addView(Glass.row(this, Glass.label(this, "Only When Screen Off", 18, Color.WHITE), sw("notifScreenOff", false)));
        content.addView(c, Glass.cardLp());
    }

    private void loop() {
        LinearLayout c = Glass.card(this);
        c.addView(fxRow("loopFx", "c:1"));
        TextView sp = Glass.label(this, "Speed", 20, Color.WHITE);
        sp.setPadding(0, Glass.px(6), 0, Glass.px(6));
        c.addView(sp);
        c.addView(Glass.divider(this));
        float speed = p.getFloat("speed", 1f);
        c.addView(new Glass.Slider(this, (speed - 0.25f) / 2.75f, true, v -> {
            p.edit().putFloat("speed", 0.25f + v * 2.75f).apply();
        }).format(v -> String.format(java.util.Locale.US, "%.2fx", 0.25f + v * 2.75f)));
        content.addView(c, Glass.cardLp());
    }

    private void party() {
        LinearLayout c1 = Glass.card(this);
        final Glass.Switch[] playSw = new Glass.Switch[1];
        final Glass.Switch all = new Glass.Switch(this, p.getBoolean("loopAll", true), on -> {
            p.edit().putBoolean("loopAll", on).apply();
            if (playSw[0] != null) playSw[0].set(!on, false);
            reload();
        });
        c1.addView(Glass.row(this, Glass.label(this, "Use Everything", 20, Color.WHITE), all));
        content.addView(c1, Glass.cardLp());

        LinearLayout c2 = Glass.card(this);
        playSw[0] = new Glass.Switch(this, !p.getBoolean("loopAll", true), on -> {
            p.edit().putBoolean("loopAll", !on).apply();
            all.set(!on, false);
            reload();
        });
        c2.addView(Glass.row(this, Glass.label(this, "Playlist", 20, Color.WHITE), playSw[0]));
        final List<String> items = playlist();
        for (int i = 0; i < items.size(); i++) {
            final int idx = i;
            Fx f = withName(Fx.parse(items.get(i)));
            TextView pop = Glass.popup(this, shortLabel(f));
            pop.setOnClickListener(v -> chooseFx("Change animation", key -> {
                items.set(idx, key); savePlaylist(items); fillContent();
            }));
            pop.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setMessage("Remove " + shortLabel(f) + " from the playlist?")
                        .setPositiveButton("Remove", (d, w) -> { items.remove(idx); savePlaylist(items); fillContent(); })
                        .setNegativeButton("Cancel", null).show();
                return true;
            });
            TextView play = Glass.play(this);
            play.setOnClickListener(v -> previewOnLeds(items.get(idx)));
            c2.addView(Glass.row(this, pop, play));
        }
        TextView plus = Glass.plus(this);
        plus.setOnClickListener(v -> chooseFx("Add to playlist", key -> { items.add(key); savePlaylist(items); fillContent(); }));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(Glass.px(50), Glass.px(50));
        plp.gravity = Gravity.CENTER_HORIZONTAL;
        plp.topMargin = Glass.px(4);
        plp.bottomMargin = Glass.px(4);
        c2.addView(plus, plp);
        TextView hint = Glass.label(this, "Long-press an animation to remove it.", 13, Glass.GREY_TEXT);
        hint.setGravity(Gravity.CENTER);
        c2.addView(hint);
        content.addView(c2, Glass.cardLp());
    }

    private List<String> playlist() {
        List<String> l = new ArrayList<>();
        for (String k : p.getString("playlist", "c:3,c:1").split(",")) if (k.length() > 2) l.add(k);
        return l;
    }

    private void savePlaylist(List<String> l) {
        p.edit().putString("playlist", android.text.TextUtils.join(",", l)).apply();
        reload();
    }

    private void visualizer() {
        LinearLayout c1 = Glass.card(this);
        final String[] styles = new String[MusicViz.STYLES.length];
        for (int i = 0; i < styles.length; i++) styles[i] = title(MusicViz.STYLES[i].replaceAll(" \\(.*\\)", ""));
        TextView stylePop = Glass.popup(this, styles[Math.min(styles.length - 1, p.getInt("vizStyle", 0))]);
        stylePop.setOnClickListener(v -> choose("Visualizer style", styles, i -> {
            p.edit().putInt("vizStyle", i).apply(); reload(); fillContent();
        }));
        TextView play = Glass.play(this);
        play.setOnClickListener(v -> {
            p.edit().putBoolean("enabled", true).putInt("base", 3).apply();
            LedService.start(this, LedService.ACTION_RELOAD);
            if (p.getBoolean("vCapture", true)) requestCapture();
            build();
        });
        c1.addView(Glass.row(this, stylePop, play));
        c1.addView(Glass.row(this, Glass.label(this, "Screen Off Mode", 20, Color.WHITE),
                new Glass.Switch(this, p.getBoolean("vCapture", true), on -> {
                    p.edit().putBoolean("vCapture", on).apply();
                    if (on) requestCapture(); else reload();
                })));
        content.addView(c1, Glass.cardLp());

        TextView h = Glass.label(this, "What To React?", 20, Glass.GREY_TEXT);
        h.setPadding(Glass.px(22), Glass.px(30), 0, 0);
        content.addView(h);

        LinearLayout c2 = Glass.card(this);
        c2.addView(srcRow("vSrc", 6));
        c2.addView(Glass.row(this, Glass.label(this, "Different sound for each beam", 20, Color.WHITE), sw("vPerArm", false)));
        LinearLayout.LayoutParams lp2 = Glass.cardLp();
        lp2.topMargin = Glass.px(12);
        content.addView(c2, lp2);

        int[] def = {4, 2, 3};
        for (int a = 0; a < 3; a++) {
            LinearLayout c = Glass.card(this);
            c.addView(Glass.row(this, Glass.label(this, "Arm " + (a + 1), 20, Color.WHITE), sw("vArmOn" + a, true)));
            c.addView(srcRow("vArm" + a, def[a]));
            content.addView(c, Glass.cardLp());
        }

        content.addView(sliderCard("Sensitivity", (p.getFloat("sens", 1f) - 0.5f) / 1.5f,
                v -> p.edit().putFloat("sens", 0.5f + 1.5f * v).apply(),
                v -> String.format(java.util.Locale.US, "%.2fx", 0.5f + 1.5f * v)), Glass.cardLp());
        content.addView(sliderCard("Smoothness", p.getInt("sSmooth", 60) / 100f,
                v -> p.edit().putInt("sSmooth", Math.round(v * 100)).apply(),
                v -> String.valueOf(Math.round(v * 100))), Glass.cardLp());
    }

    private LinearLayout sliderCard(String t, float v, Glass.Slider.Listener l, Glass.Slider.Format f) {
        LinearLayout c = Glass.card(this);
        TextView lab = Glass.label(this, t, 20, Color.WHITE);
        lab.setPadding(0, Glass.px(6), 0, 0);
        c.addView(lab);
        c.addView(new Glass.Slider(this, v, false, l).format(f));
        return c;
    }

    // ------------------------------------------------------------------ widgets bound to prefs

    private Glass.Switch sw(String key, boolean def) {
        return new Glass.Switch(this, p.getBoolean(key, def), on -> { p.edit().putBoolean(key, on).apply(); reload(); });
    }

    /** Source picker for the visualizer (stored as an index into MusicViz.SOURCES). */
    private View srcRow(String key, int def) {
        int cur = Math.max(0, Math.min(SRC_SHORT.length - 1, p.getInt(key, def)));
        TextView pop = Glass.popup(this, SRC_SHORT[cur]);
        pop.setOnClickListener(v -> choose("React to", SRC_SHORT, i -> {
            p.edit().putInt(key, i).apply(); pop.setText(SRC_SHORT[i]); reload();
        }));
        return Glass.row(this, pop, null);
    }

    /** Effect picker + Play (plays on the real LEDs). */
    private View fxRow(String key, String def) {
        Fx cur = withName(Fx.parse(p.getString(key, def)));
        TextView pop = Glass.popup(this, shortLabel(cur));
        pop.setOnClickListener(v -> chooseFx("Choose animation", k -> {
            p.edit().putString(key, k).apply(); pop.setText(shortLabel(withName(Fx.parse(k)))); reload();
        }));
        TextView play = Glass.play(this);
        play.setOnClickListener(v -> previewOnLeds(p.getString(key, def)));
        return Glass.row(this, pop, play);
    }

    private View link(String t, Runnable r) {
        TextView v = Glass.label(this, t + "  ›", 18, Color.WHITE);
        v.setPadding(0, Glass.px(12), 0, Glass.px(12));
        v.setOnClickListener(x -> r.run());
        return v;
    }

    interface IntCb { void on(int i); }
    interface StrCb { void on(String k); }

    private void choose(String title, String[] items, IntCb cb) {
        new AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle(title).setItems(items, (d, i) -> cb.on(i)).show();
    }

    private void chooseFx(String title, StrCb cb) {
        final List<Fx> all = Fx.all(p);
        String[] labels = new String[all.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = all.get(i).kind == 's' ? all.get(i).label() : shortLabel(all.get(i));
        choose(title, labels, i -> cb.on(all.get(i).key()));
    }

    private Fx withName(Fx f) {
        if (f.kind == 'u') { UserAnim u = UserAnim.find(p, f.id); if (u != null) f.name = u.name; }
        return f;
    }

    private static String shortLabel(Fx f) {
        String s = f.label().replace("★ ", "★");
        if (f.kind == 'c') s = title(s.replaceAll(" \\(Y\\)", ""));
        return s;
    }

    private static String title(String s) {
        StringBuilder b = new StringBuilder();
        for (String w : s.split(" ")) {
            if (w.isEmpty()) continue;
            if (b.length() > 0) b.append(' ');
            b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return b.toString();
    }

    private void renderFx(Fx f, double t, float[] out) {
        if (f.kind == 's') StockFx.render(f.id, (long) (t * 1000), out);
        else if (f.kind == 'c') Patterns.render(f.id, t * p.getFloat("speed", 1f), out);
        else if (f.kind == 'u') { UserAnim u = UserAnim.find(p, f.id); if (u != null) u.render(t, out); else Patterns.fill(out, 0); }
        else Patterns.fill(out, 0);
    }

    private void previewOnLeds(String fx) {
        p.edit().putBoolean("enabled", true).apply();
        startForegroundService(new Intent(this, LedService.class).setAction(LedService.ACTION_PREVIEW)
                .putExtra("fx", fx).putExtra("dur", 4000));
    }

    // ------------------------------------------------------------------ root, capture

    private volatile String rootStatus = "";

    private void checkRootStatus() { if (status != null) status.setText(rootStatus); }

    private void checkRoot() {
        new Thread(() -> {
            boolean r = Root.hasRoot();
            Root.helper(this);
            int dev = r ? Root.run("test -e /dev/aw20216_i2c", 5000) : 1;
            rootStatus = !r ? "No root access. Grant root to Pova 6 Odong Odong in KernelSU."
                    : dev != 0 ? "Root OK, but /dev/aw20216_i2c was not found."
                    : "Root OK · AW20216 LED controller found";
            if (r) {
                String pk = getPackageName();
                Root.run("pm grant " + pk + " android.permission.RECORD_AUDIO; pm grant " + pk
                        + " android.permission.READ_PHONE_STATE; pm grant " + pk + " android.permission.POST_NOTIFICATIONS; "
                        + "cmd notification allow_listener " + pk + "/" + pk + ".NotifListener; true", 10000);
            }
            runOnUiThread(this::checkRootStatus);
            if (r && p.getBoolean("enabled", false)) runOnUiThread(() -> LedService.start(this, null));
            if (r && p.getBoolean("vCapture", true) && p.getInt("base", 0) == 3 && p.getBoolean("enabled", false)) {
                try { Thread.sleep(800); } catch (InterruptedException ignored) {}
                LedService s2 = LedService.get();
                if (s2 == null || !s2.capturing()) runOnUiThread(this::requestCapture);
            }
        }).start();
    }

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
}

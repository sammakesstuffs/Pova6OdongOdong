package com.povalights;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.List;

/** "Animation maker": build your own LED animations from simple steps. */
public class AnimEditorActivity extends Activity {
    private SharedPreferences p;
    private LinearLayout root;
    private List<UserAnim> anims;
    private UserAnim editing;
    private final int accent = Color.rgb(90, 200, 255);

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Animation maker");
        p = getSharedPreferences("p", MODE_PRIVATE);
        ScrollView sv = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(48));
        sv.addView(root);
        setContentView(sv);
        anims = UserAnim.loadAll(p);
        showList();
    }

    @Override public void onBackPressed() {
        if (editing != null) { editing = null; anims = UserAnim.loadAll(p); showList(); }
        else super.onBackPressed();
    }

    // ------------------------------------------------------------- list

    private void showList() {
        root.removeAllViews();
        root.addView(title("Your animations"));
        root.addView(text("Make an animation from steps: pick which arms light up, what they do and for how long. "
                + "Saved animations show up in every effect picker (marked ★) and in party mode.", 13));
        if (anims.isEmpty()) root.addView(text("No animations yet.", 14));
        for (final UserAnim u : anims) {
            LinearLayout c = card();
            TextView t = text(u.name + "  ·  " + u.steps.size() + " steps · " + (u.length() / 1000f) + " s", 15);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            c.addView(t);
            LinearLayout row = new LinearLayout(this);
            btn(row, "Edit", v -> edit(u));
            btn(row, "▶ Play", v -> preview(u));
            btn(row, "Copy", v -> export(u));
            btn(row, "Delete", v -> new AlertDialog.Builder(this).setMessage("Delete \"" + u.name + "\"?")
                    .setPositiveButton("Delete", (d, w) -> { anims.remove(u); UserAnim.saveAll(p, anims); showList(); })
                    .setNegativeButton("Cancel", null).show());
            c.addView(row);
        }
        LinearLayout row = new LinearLayout(this);
        root.addView(row);
        btn(row, "+ New animation", v -> {
            UserAnim u = new UserAnim();
            u.id = UserAnim.newId(anims);
            u.name = "My animation " + u.id;
            UserAnim.Step a = new UserAnim.Step(); a.target = 1; a.action = 3; a.dur = 400;
            UserAnim.Step b2 = new UserAnim.Step(); b2.target = 2; b2.action = 3; b2.dur = 400;
            UserAnim.Step c = new UserAnim.Step(); c.target = 3; c.action = 3; c.dur = 400;
            UserAnim.Step d = new UserAnim.Step(); d.target = 0; d.action = 2; d.dur = 600;
            u.steps.add(a); u.steps.add(b2); u.steps.add(c); u.steps.add(d);
            anims.add(u);
            edit(u);
        });
        btn(row, "Paste / import", v -> importClip());
    }

    // ------------------------------------------------------------- editor

    private void edit(UserAnim u) {
        editing = u;
        root.removeAllViews();
        root.addView(title("Edit animation"));
        LedPreviewView pv = new LedPreviewView(this);
        pv.setSource((t, out) -> u.render(t, out));
        pv.setCaption("Preview of this animation (updates as you edit)");
        root.addView(pv, new LinearLayout.LayoutParams(-1, -2));
        EditText name = new EditText(this);
        name.setText(u.name);
        name.setSingleLine();
        name.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { u.name = s.toString().trim().isEmpty() ? "Untitled" : s.toString().trim(); }
        });
        root.addView(name);
        final TextView len = text("", 13);
        root.addView(len);
        Runnable updLen = () -> len.setText("Loop length: " + (u.length() / 1000f) + " s");
        updLen.run();

        for (int i = 0; i < u.steps.size(); i++) stepCard(u, i, updLen);

        LinearLayout row = new LinearLayout(this);
        root.addView(row);
        btn(row, "+ Add step", v -> { u.steps.add(new UserAnim.Step()); edit(u); });

        row = new LinearLayout(this);
        root.addView(row);
        btn(row, "Save", v -> { save(u); Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show(); });
        btn(row, "▶ Save & play", v -> { save(u); preview(u); });
        btn(row, "Done", v -> { save(u); editing = null; showList(); });
    }

    private void stepCard(UserAnim u, int i, Runnable updLen) {
        UserAnim.Step s = u.steps.get(i);
        LinearLayout c = card();
        TextView h = text("Step " + (i + 1), 14);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        h.setTextColor(accent);
        c.addView(h);
        if (i > 0) {
            CheckBox cb = new CheckBox(this);
            cb.setText("Play at the same time as the step above");
            cb.setChecked(s.withPrev);
            cb.setOnCheckedChangeListener((v, on) -> { s.withPrev = on; updLen.run(); });
            c.addView(cb);
        }
        c.addView(spinner(Geo.TARGETS, s.target, pos -> s.target = pos));
        c.addView(spinner(UserAnim.ACTIONS, s.action, pos -> s.action = pos));
        slider(c, "Duration", 1, 100, s.dur / 50, v -> { s.dur = v * 50; updLen.run(); }, v -> (v * 50) + " ms");
        slider(c, "Brightness", 5, 100, s.level, v -> s.level = v, v -> v + " %");
        LinearLayout row = new LinearLayout(this);
        btn(row, "↑", v -> { if (i > 0) { u.steps.add(i - 1, u.steps.remove(i)); edit(u); } });
        btn(row, "↓", v -> { if (i < u.steps.size() - 1) { u.steps.add(i + 1, u.steps.remove(i)); edit(u); } });
        btn(row, "Copy", v -> {
            u.steps.add(i + 1, stepCopy(s));
            edit(u);
        });
        btn(row, "✕", v -> { u.steps.remove(i); edit(u); });
        c.addView(row);
    }

    private static UserAnim.Step stepCopy(UserAnim.Step s) {
        UserAnim.Step n = new UserAnim.Step();
        n.target = s.target; n.action = s.action; n.dur = s.dur; n.level = s.level; n.withPrev = s.withPrev;
        return n;
    }

    private void save(UserAnim u) {
        boolean found = false;
        for (int i = 0; i < anims.size(); i++) if (anims.get(i).id == u.id) { anims.set(i, u); found = true; }
        if (!found) anims.add(u);
        UserAnim.saveAll(p, anims);
    }

    private void preview(UserAnim u) {
        p.edit().putBoolean("enabled", true).apply();
        int dur = Math.min(20000, Math.max(4000, u.length() * 2));
        startForegroundService(new Intent(this, LedService.class).setAction(LedService.ACTION_PREVIEW)
                .putExtra("fx", "u:" + u.id).putExtra("dur", dur));
    }

    private void export(UserAnim u) {
        try {
            JSONObject o = u.json();
            o.remove("id");
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("animation", "ODONG:" + o));
            Toast.makeText(this, "Copied. Share it, then use Paste / import.", Toast.LENGTH_LONG).show();
        } catch (Exception ignored) {}
    }

    private void importClip() {
        try {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            String s = cm.getPrimaryClip().getItemAt(0).coerceToText(this).toString().trim();
            if (s.startsWith("ODONG:")) s = s.substring(6);
            UserAnim u = UserAnim.from(new JSONObject(s));
            if (u.steps.isEmpty()) throw new Exception();
            u.id = UserAnim.newId(anims);
            anims.add(u);
            UserAnim.saveAll(p, anims);
            showList();
            Toast.makeText(this, "Imported \"" + u.name + "\"", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Clipboard doesn't contain an animation.", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------- widgets

    interface IntCb { void on(int v); }
    interface Fmt { String f(int v); }

    private Spinner spinner(String[] items, int sel, IntCb cb) {
        Spinner sp = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(a);
        sp.setSelection(Math.max(0, Math.min(items.length - 1, sel)));
        sp.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> av, View v, int pos, long id) { cb.on(pos); }
            @Override public void onNothingSelected(AdapterView<?> av) {}
        });
        return sp;
    }

    private void slider(LinearLayout c, String label, int min, int max, int val, IntCb cb, Fmt fmt) {
        TextView l = text("", 13);
        c.addView(l);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, val - min)));
        l.setText(label + ": " + fmt.f(sb.getProgress() + min));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int prog, boolean u) {
                l.setText(label + ": " + fmt.f(prog + min));
                cb.on(prog + min);
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        });
        c.addView(sb);
    }

    private void btn(LinearLayout row, String t, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        row.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(28, 255, 255, 255));
        bg.setCornerRadius(dp(14));
        c.setBackground(bg);
        c.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        root.addView(c, lp);
        return c;
    }

    private TextView title(String s) {
        TextView t = text(s, 22);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(accent);
        return t;
    }

    private TextView text(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}

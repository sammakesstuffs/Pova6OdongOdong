package com.povalights;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings (control centre) tiles. */
public final class Tiles {
    public static final String[] MODES = {"Events only", "Custom animation", "Party mode", "Visualizer"};

    private Tiles() {}

    public static void refresh(Context c) {
        try {
            TileService.requestListeningState(c, new ComponentName(c, Power.class));
            TileService.requestListeningState(c, new ComponentName(c, Mode.class));
        } catch (Exception ignored) {}
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("p", Context.MODE_PRIVATE); }

    /** Start the LED service; if Android blocks it from a tile, open the app instead. */
    static void startLeds(TileService t) {
        try {
            LedService.start(t, LedService.ACTION_RELOAD);
        } catch (Exception e) {
            openApp(t);
        }
    }

    @SuppressWarnings("deprecation")
    static void openApp(TileService t) {
        Intent i = new Intent(t, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            t.startActivityAndCollapse(PendingIntent.getActivity(t, 0, i, PendingIntent.FLAG_IMMUTABLE));
        } else {
            t.startActivityAndCollapse(i);
        }
    }

    static void style(TileService t, Tile tile, String label, String sub, boolean active) {
        if (tile == null) return;
        tile.setIcon(Icon.createWithResource(t, R.drawable.ic_tile));
        tile.setLabel(label);
        tile.setSubtitle(sub);
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.updateTile();
    }

    /** On/off tile: shows what the LEDs are doing. */
    public static class Power extends TileService {
        @Override public void onStartListening() { update(); }

        private void update() {
            SharedPreferences p = prefs(this);
            boolean on = p.getBoolean("enabled", false);
            style(this, getQsTile(), "Odong Odong", on ? MODES[Math.max(0, Math.min(3, p.getInt("base", 0)))] : "Off", on);
        }

        @Override public void onClick() {
            SharedPreferences p = prefs(this);
            boolean on = !p.getBoolean("enabled", false);
            p.edit().putBoolean("enabled", on).apply();
            if (on) startLeds(this);
            else stopService(new Intent(this, LedService.class));
            update();
            refresh(this);
        }
    }

    /** Mode tile: tap to cycle Events only -> Custom animation -> Party -> Visualizer. */
    public static class Mode extends TileService {
        @Override public void onStartListening() { update(); }

        private void update() {
            SharedPreferences p = prefs(this);
            int b = Math.max(0, Math.min(3, p.getInt("base", 0)));
            style(this, getQsTile(), "LED mode", MODES[b], p.getBoolean("enabled", false) && b != 0);
        }

        @Override public void onClick() {
            SharedPreferences p = prefs(this);
            int b = (p.getInt("base", 0) + 1) % 4;
            p.edit().putInt("base", b).putBoolean("enabled", true).apply();
            startLeds(this);
            update();
            refresh(this);
        }
    }
}

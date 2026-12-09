package com.povalights;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * An effect choice. kind: 'n' none, 's' stock vendor effect, 'c' built-in custom
 * pattern, 'u' user-made animation, 'a' arm highlight, 'l' single LED (tools).
 */
public final class Fx {
    public static final int[] STOCK = {1,2,3,4,5,6,7,8,9,10,11,12,21,22,23,24,25,26,41,42,43,44,45,46,47,48,49,50};

    public final char kind;
    public final int id;
    public String name;

    public Fx(char kind, int id) { this.kind = kind; this.id = id; }

    public static Fx parse(String s) {
        if (s == null || s.length() < 3) return new Fx('n', 0);
        try { return new Fx(s.charAt(0), Integer.parseInt(s.substring(2))); }
        catch (Exception e) { return new Fx('n', 0); }
    }

    public String key() { return kind + ":" + id; }

    public String label() {
        switch (kind) {
            case 's': return id == 12 ? "Stock 12 (all on)" : String.format(java.util.Locale.US, "Stock %02d", id);
            case 'c': return Patterns.NAMES[Math.max(0, Math.min(Patterns.NAMES.length - 1, id))];
            case 'u': return "★ " + (name != null ? name : "My animation " + id);
            default: return "None";
        }
    }

    public static List<Fx> all(SharedPreferences p) {
        List<Fx> l = new ArrayList<>();
        for (UserAnim u : UserAnim.loadAll(p)) { Fx f = new Fx('u', u.id); f.name = u.name; l.add(f); }
        for (int i = 0; i < Patterns.NAMES.length; i++) l.add(new Fx('c', i));
        for (int s : STOCK) l.add(new Fx('s', s));
        return l;
    }
}

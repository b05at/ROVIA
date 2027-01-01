package com.stradaos.launcher;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/**
 * Radarwarner: feste Blitzer, Rotlichtblitzer und Abschnittskontrollen aus OpenStreetMap, ganz ohne Internet und ohne Route.
 * Reine Ortsdaten wie Sonderziele im Navi; es wird nichts gemessen, empfangen oder gestört. Die Daten baut
 * .github/scripts/blitzer.py. Hier steht nur die Rechnung (ohne Android), der Dienst ist {@link RadarService}.
 */
final class Radar {
    static final char CAM = 'C', RED = 'R', SECTION = 'S';
    static final int NONE = 0, NEW = 1, FAST = 2, IN = 4, OUT = 8, AVG = 16;

    static final class Spot {
        char art;
        double la, lo, ela, elo;
        int kmh, dir, axis;          // dir −1 = beide Richtungen; axis −1 = unbekannt
        String road, land;
        long hush;                   // bis dahin still (schon vorbei)
        long told;                   // zuletzt angesagt
        boolean fast;
    }

    static final class Data {
        String date = "";
        int count;
        final HashMap<Integer, ArrayList<Spot>> grid = new HashMap<Integer, ArrayList<Spot>>();
    }

    private static final double CELL = 0.05;
    private static int key(int y, int x) { return y * 10000 + x; }
    private static int cy(double la) { return (int) Math.floor((la + 90) / CELL); }
    private static int cx(double lo) { return (int) Math.floor((lo + 180) / CELL); }

    static String dateOf(String head) {
        String[] f = head == null ? new String[0] : head.split("\t");
        return f.length > 1 && f[0].startsWith("#ROVIA-Blitzer 1") ? f[1] : null;
    }

    static Data read(InputStream in) throws Exception {
        BufferedReader r = new BufferedReader(new InputStreamReader(in, "UTF-8"), 32768);
        try {
            Data d = new Data();
            d.date = dateOf(r.readLine());
            if (d.date == null) throw new Exception("keine Blitzer-Datei");
            String l;
            while ((l = r.readLine()) != null) {
                String[] f = l.split("\t", -1);
                if (f.length < 8) continue;
                try {
                    Spot s = new Spot();
                    s.art = f[0].charAt(0);
                    s.la = Double.parseDouble(f[1]); s.lo = Double.parseDouble(f[2]);
                    s.kmh = Integer.parseInt(f[3]); s.dir = Integer.parseInt(f[4]); s.axis = Integer.parseInt(f[5]);
                    s.road = f[6].intern(); s.land = f[7].intern();
                    if (s.art == SECTION) { s.ela = Double.parseDouble(f[8]); s.elo = Double.parseDouble(f[9]); }
                    int k = key(cy(s.la), cx(s.lo));
                    ArrayList<Spot> c = d.grid.get(k);
                    if (c == null) d.grid.put(k, c = new ArrayList<Spot>(4));
                    c.add(s); d.count++;
                } catch (RuntimeException ignored) { }   // eine kaputte Zeile verdirbt nicht den Rest
            }
            return d;
        } finally { r.close(); }
    }

    // ── Zustand ──
    volatile Data data;
    boolean reds = true, early;
    /** Was gerade angezeigt wird: voraus liegender Blitzer oder laufende Abschnittskontrolle. */
    Spot ahead, section;
    double dist, full;               // Meter bis dorthin, Meter bei der ersten Warnung
    double avg, left;                // Abschnitt: Durchschnitt km/h, Meter Luftlinie bis zum Ende
    float kmh;
    double heading = Double.NaN;
    private double track = Double.NaN, driven, pla = Double.NaN, plo, hla = Double.NaN, hlo;
    private long began, pt, avgAt;

    boolean tooFast() {
        if (section != null) return section.kmh > 0 && avg > section.kmh + 0.5;
        return ahead != null && ahead.kmh > 0 && kmh > ahead.kmh + 2;
    }

    void reset() { ahead = section = null; pla = hla = track = heading = Double.NaN; }

    /** Ein neuer Ort. t in ms (läuft nur vorwärts), bearing NaN = unbekannt. Antwort: was sich zu melden lohnt. */
    int step(double la, double lo, float v, float bearing, long t) {
        Data d = data;
        double moved = Double.isNaN(pla) ? 0 : dist(pla, plo, la, lo);
        long dt = pt == 0 ? 0 : t - pt;
        if (dt > 0 && moved > 300 && moved / dt * 1000 > 120) { reset(); moved = 0; dt = 0; }   // Sprung: neu anfangen
        pla = la; plo = lo; pt = t;
        kmh = v;
        // Fahrtrichtung: vom GPS, sonst aus der Bewegung
        if (Double.isNaN(hla)) { hla = la; hlo = lo; }
        else if (dist(hla, hlo, la, lo) > 12) { track = brg(hla, hlo, la, lo); hla = la; hlo = lo; }
        // manche Radios melden immer Norden: passt der GPS-Kurs nicht zur Bewegung, zählt die Bewegung
        if (!Float.isNaN(bearing) && v > 6 && (Double.isNaN(track) ? bearing != 0 : diff(bearing, track) < 50)) heading = bearing;
        else if (!Double.isNaN(track)) heading = track;
        if (d == null) return NONE;
        int ev = NONE;
        if (section != null) ev |= inside(la, lo, v, moved, dt, t);
        if (Double.isNaN(heading)) return ev;
        if (ahead != null) {
            double m = dist(la, lo, ahead.la, ahead.lo), a = diff(brg(la, lo, ahead.la, ahead.lo), heading);
            if (ahead.art == SECTION && m < 70 && fits(ahead, heading, 55)) {
                section = ahead; ahead = null; section.hush = t + 120000;
                driven = 0; began = t; avg = v; avgAt = 0; left = dist(la, lo, section.ela, section.elo);
                ev |= IN;
            } else if (m < 22 || a > 82 && m < 150) { ahead.hush = t + 180000; ahead = null; }   // vorbei
            else if (a > 75 || m * Math.sin(Math.toRadians(a)) > 60 + m * 0.35 || m > full + 250) ahead = null;   // abgebogen
            else dist = m;
        }
        Spot n = section != null ? null : find(d, la, lo, v, t);
        if (n != null && n != ahead && (ahead == null || dist(la, lo, n.la, n.lo) < dist - 30)) {
            ahead = n; dist = full = dist(la, lo, n.la, n.lo); n.fast = false;
            if (t - n.told > 90000 || n.told == 0) { n.told = t; ev |= NEW; }
        }
        if (ahead != null && !ahead.fast && ahead.art != RED && tooFast() && (ev & NEW) == 0 && dist < Math.max(130, v / 3.6 * 8)) { ahead.fast = true; ev |= FAST; }
        return ev;
    }

    private int inside(double la, double lo, float v, double moved, long dt, long t) {
        Spot s = section;
        driven += dt > 0 && dt < 5000 ? v / 3.6 * dt / 1000 : moved;   // im Tunnel ohne GPS: Luftlinie nachholen
        double straight = dist(s.la, s.lo, s.ela, s.elo);
        left = dist(la, lo, s.ela, s.elo);
        if (t - began > 3000) avg = driven / (t - began) * 3600;
        if (left < 60 && driven > straight * 0.5) { section = null; s.hush = t + 60000; return OUT; }
        if (driven > straight * 1.8 + 600 || t - began > 3600000) { section = null; return NONE; }   // vorher abgefahren
        if (s.kmh > 0 && avg > s.kmh + 1 && t - began > 8000 && t - avgAt > 30000) { avgAt = t; return AVG; }
        return NONE;
    }

    /** Vorwarnstrecke in Metern. */
    double reach(float v) { return Math.max(early ? 400 : 250, Math.min(early ? 1500 : 1000, v / 3.6 * (early ? 28 : 18))); }

    private boolean fits(Spot s, double hd, double tol) {
        if (s.dir >= 0) return diff(s.dir, hd) <= tol;
        if (s.axis < 0) return true;
        double a = diff(s.axis, hd);
        return Math.min(a, 180 - a) <= tol;
    }

    private Spot find(Data d, double la, double lo, float v, long t) {
        if (v < 10) return null;
        double r = reach(v), bestD = r;
        Spot best = null;
        int y = cy(la), x = cx(lo);
        for (int i = -1; i <= 1; i++) for (int j = -1; j <= 1; j++) {
            ArrayList<Spot> c = d.grid.get(key(y + i, x + j));
            if (c == null) continue;
            for (int q = 0; q < c.size(); q++) {
                Spot s = c.get(q);
                if (s.hush > t || s.art == RED && !reds) continue;
                double m = dist(la, lo, s.la, s.lo);
                if (m >= bestD || m < 25) continue;
                double a = diff(brg(la, lo, s.la, s.lo), heading);
                // weit weg darf die Straße noch eine Kurve machen, nah muss der Blitzer wirklich an unserer Straße stehen
                if (a > (m > 400 ? 32 : 60) || m * Math.sin(Math.toRadians(a)) > 26 + m * 0.2) continue;
                if (!fits(s, heading, m > 350 ? 65 : 45)) continue;
                best = s; bestD = m;
            }
        }
        return best;
    }

    /** Die nächsten Standorte für die Liste in der App: [Spot, Meter]. */
    static List<Object[]> nearest(Data d, double la, double lo, int max) {
        ArrayList<Object[]> out = new ArrayList<Object[]>();
        if (d == null) return out;
        int y = cy(la), x = cx(lo);
        for (int i = -9; i <= 9; i++) for (int j = -13; j <= 13; j++) {
            ArrayList<Spot> c = d.grid.get(key(y + i, x + j));
            if (c != null) for (Spot s : c) out.add(new Object[]{s, dist(la, lo, s.la, s.lo)});
        }
        java.util.Collections.sort(out, new java.util.Comparator<Object[]>() { public int compare(Object[] a, Object[] b) { return Double.compare((Double) a[1], (Double) b[1]); } });
        return new ArrayList<Object[]>(out.subList(0, Math.min(max, out.size())));
    }

    static double dist(double a, double b, double c, double d) {
        double y = (c - a) * 111320, x = (d - b) * 111320 * Math.cos(Math.toRadians((a + c) / 2));
        return Math.sqrt(x * x + y * y);
    }
    static double brg(double a, double b, double c, double d) { return (Math.toDegrees(Math.atan2((d - b) * Math.cos(Math.toRadians((a + c) / 2)), c - a)) + 360) % 360; }
    static double diff(double a, double b) { double d = Math.abs(a - b) % 360; return d > 180 ? 360 - d : d; }
}

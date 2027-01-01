package com.stradaos.launcher;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.WindowManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;

/**
 * Der Radarwarner läuft immer mit, auch ohne Route und hinter anderen Apps: eigener GPS-Empfang, Ton oder Sprache. Die
 * Anzeige zeichnet der Startbildschirm; ist eine andere App vorn, schwebt sie darüber (wenn Android es erlaubt).
 */
public class RadarService extends Service implements LocationListener {
    private static final int ID = 7313;
    private static final String URL = "https://raw.githubusercontent.com/b05at/ROVIA/daten/blitzer.tsv";
    private static final long WEEK = 7 * 86400000L;

    interface Ui { void onRadar(); }

    static final Radar radar = new Radar();
    static Ui ui, page;              // Startbildschirm und App-Seite
    static boolean front;            // der Startbildschirm ist vorn und zeigt selbst an
    static volatile boolean loading, updating;
    static boolean running, demo;
    static long fixAt;
    static double la = Double.NaN, lo;
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private LocationManager lm;
    private WindowManager wm;
    private RadarView over;
    private boolean slow;
    private long movedAt;
    private final Runnable watch = new Runnable() { public void run() {
        if (radar.section == null && radar.ahead != null && SystemClock.elapsedRealtime() - fixAt > 15000 && !demo) { radar.ahead = null; changed(); }   // GPS weg: nichts Altes stehen lassen
        if (!slow && !front && SystemClock.elapsedRealtime() - movedAt > 300000) gps(true);   // steht seit 5 Minuten
        UI.postDelayed(this, 5000);
    } };

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("launcher", 0); }
    static boolean on(Context c) { return prefs(c).getBoolean("radar_on", true); }

    /** Starten oder beenden, je nach Einstellung und Standort-Erlaubnis. */
    static void sync(Context c) {
        Context a = c.getApplicationContext();
        boolean want = on(a) && a.checkPermission(android.Manifest.permission.ACCESS_FINE_LOCATION, android.os.Process.myPid(), android.os.Process.myUid()) == 0;
        if (want == running) { if (want) load(a); return; }
        Intent i = new Intent(a, RadarService.class);
        try {
            if (!want) a.stopService(i);
            else if (Build.VERSION.SDK_INT >= 26) a.startForegroundService(i);
            else a.startService(i);
        } catch (Throwable e) { Guard.log("Radarwarner: " + e); }
    }

    static void changed() {
        if (ui != null) ui.onRadar();
        if (page != null) page.onRadar();
        if (self != null) self.paint();
    }
    private static RadarService self;

    // ── Daten ──

    private static File file(Context c) { return new File(c.getFilesDir(), "blitzer.tsv"); }

    private static String head(InputStream in) {
        try { return Radar.dateOf(new BufferedReader(new InputStreamReader(in, "UTF-8"), 256).readLine()); }
        catch (Throwable e) { return null; }
        finally { try { in.close(); } catch (Throwable ignored) { } }
    }

    /** Die neuere aus Paket und Download laden; einmal pro Woche leise nachsehen, ob es eine neue gibt. */
    static void load(final Context c) {
        final Context a = c.getApplicationContext();
        if (loading) return;
        if (radar.data != null) { if (System.currentTimeMillis() - prefs(a).getLong("radar_checked", 0) > WEEK) update(a, null); return; }
        loading = true;
        new Thread(new Runnable() { public void run() {
            try {
                File f = file(a);
                String own = head(a.getAssets().open("blitzer.tsv")), got = f.exists() ? head(new FileInputStream(f)) : null;
                Radar.Data d = null;
                if (got != null && (own == null || got.compareTo(own) > 0)) try { d = Radar.read(new FileInputStream(f)); } catch (Throwable e) { f.delete(); }
                if (d == null) d = Radar.read(a.getAssets().open("blitzer.tsv"));
                radar.data = d;
            } catch (Throwable e) { Guard.log("Blitzer-Daten: " + e); }
            loading = false;
            UI.post(new Runnable() { public void run() { changed(); if (radar.data != null && System.currentTimeMillis() - prefs(a).getLong("radar_checked", 0) > WEEK) update(a, null); } });
        } }, "blitzer").start();
    }

    interface Done { void on(boolean ok); }
    private static long triedAt;

    static void update(final Context c, final Done done) {
        final Context a = c.getApplicationContext();
        if (updating || done == null && triedAt != 0 && SystemClock.elapsedRealtime() - triedAt < 1800000) return;
        updating = true; triedAt = SystemClock.elapsedRealtime();
        new Thread(new Runnable() { public void run() {
            boolean ok = false;
            File t = new File(a.getFilesDir(), "blitzer.neu");
            try {
                HttpURLConnection h = Net.open(URL, 15000);
                if (h.getResponseCode() != 200) throw new Exception("HTTP " + h.getResponseCode());
                InputStream in = h.getInputStream();
                FileOutputStream o = new FileOutputStream(t);
                try { byte[] b = new byte[16384]; int n, all = 0; while ((n = in.read(b)) > 0) { all += n; if (all > 20000000) throw new Exception("zu groß"); o.write(b, 0, n); } } finally { o.close(); in.close(); }
                Radar.Data d = Radar.read(new FileInputStream(t));
                if (d.count < 1000) throw new Exception("unvollständig");
                File f = file(a);
                if (radar.data == null || d.date.compareTo(radar.data.date) >= 0) { f.delete(); if (!t.renameTo(f)) throw new Exception("speichern"); radar.data = d; }
                prefs(a).edit().putLong("radar_checked", System.currentTimeMillis()).apply();
                ok = true;
            } catch (Throwable e) { Guard.log("Blitzer-Update: " + e); }
            t.delete();
            updating = false;
            final boolean k = ok;
            UI.post(new Runnable() { public void run() { if (done != null) done.on(k); changed(); } });
        } }, "blitzer-neu").start();
    }

    // ── Dienst ──

    @Override public int onStartCommand(Intent i, int flags, int id) {
        I18n.init(this, prefs(this));
        if (Build.VERSION.SDK_INT >= 26) startForeground(ID, FgNote.build(this, Rovia.t("Radarwarner", "Speed camera alert"), Rovia.t("Läuft mit, auch ohne Route", "Running, even without a route")));
        if (!on(this)) { stopSelf(); return START_NOT_STICKY; }
        if (self == null) {
            self = this; running = true;
            lm = (LocationManager) getSystemService(LOCATION_SERVICE);
            movedAt = SystemClock.elapsedRealtime();
            slow = true; gps(false);
            UI.postDelayed(watch, 5000);
            load(this);
        }
        return START_STICKY;
    }

    /** Im Stand, und nur hinter anderen Apps, seltener nachsehen. */
    private void gps(boolean lazy) {
        if (lazy == slow) return;
        slow = lazy;
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, lazy ? 10000 : 1000, 0, this); }   // derselbe Empfänger: ersetzt die alte Bitte
        catch (Throwable e) { Guard.log("Radarwarner GPS: " + e); }
    }

    @Override public void onDestroy() {
        UI.removeCallbacks(watch);
        try { lm.removeUpdates(this); } catch (Throwable ignored) { }
        hide();
        self = null; running = false;
        radar.reset();
        changed();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }
    public void onProviderEnabled(String p) { }
    public void onProviderDisabled(String p) { }
    public void onStatusChanged(String p, int s, Bundle b) { }

    @Override public void onLocationChanged(Location l) {
        if (l == null || demo || l.hasAccuracy() && l.getAccuracy() > 80) return;
        SharedPreferences sp = prefs(this);
        long now = SystemClock.elapsedRealtime();
        la = l.getLatitude(); lo = l.getLongitude(); fixAt = now;
        float v = l.hasSpeed() ? l.getSpeed() * 3.6f : 0;
        if (v > 5) { movedAt = now; gps(false); }
        radar.reds = sp.getBoolean("radar_red", true);
        radar.early = sp.getBoolean("radar_early", false);
        boolean was = radar.ahead != null || radar.section != null;
        int ev = radar.step(la, lo, v, l.hasBearing() ? l.getBearing() : Float.NaN, now);
        if (ev != 0) tell(this, ev);
        if (was || ev != 0 || radar.ahead != null || page != null) changed();
    }

    static String name(char art) {
        return art == Radar.SECTION ? Rovia.t("Abschnittskontrolle", "Average speed check") : art == Radar.RED ? Rovia.t("Rotlichtblitzer", "Red light camera") : Rovia.t("Blitzer", "Speed camera");
    }

    /** km/h oder mph, wie im Launcher eingestellt. */
    static boolean miles;            // vom Startbildschirm, der auch die Ländereinstellung kennt
    static boolean mph(Context c) { return miles || "mph".equals(prefs(c).getString("speed_unit", "kmh")); }
    static int speed(float kmh, boolean mph) { return Math.round(mph ? kmh * 0.621371f : kmh); }

    private static void tell(Context c, int ev) {
        int how = prefs(c).getInt("radar_how", 1);   // 0 nur Anzeige, 1 Ton, 2 Sprache
        if (how == 0) return;
        boolean mph = mph(c);
        String say = null;
        if ((ev & Radar.NEW) != 0 && radar.ahead != null) {
            Radar.Spot s = radar.ahead;
            long m = Math.max(50, Math.round(radar.dist / 50) * 50);
            say = name(s.art) + (mph ? " ahead" : Rovia.t(" in " + m + " Metern", " in " + m + " metres")) + "."
                + (s.kmh > 0 && s.art != Radar.RED ? " " + speed(s.kmh, mph) + Rovia.t(" erlaubt.", " allowed.") : "");
            if (how == 1) Beep.play(c, Beep.UP, 300);
        } else if ((ev & (Radar.FAST | Radar.AVG)) != 0) {
            say = (ev & Radar.AVG) != 0 ? Rovia.t("Durchschnitt zu hoch.", "Average too high.") : Rovia.t("Zu schnell.", "Too fast.");
            if (how == 1) Beep.play(c, Beep.TWO, 260);
        } else if ((ev & Radar.IN) != 0) {
            say = Rovia.t("Abschnittskontrolle beginnt.", "Average speed check starts.");
            if (how == 1) Beep.play(c, Beep.ONE, 220);
        } else if ((ev & Radar.OUT) != 0) {
            say = Rovia.t("Abschnittskontrolle zu Ende.", "End of average speed check.");
            if (how == 1) Beep.play(c, Beep.ONE, 220);
        }
        if (how == 2 && say != null) Nav.speakRaw(c, say);
    }

    // ── schwebende Anzeige über anderen Apps ──

    static boolean mayFloat(Context c) { return Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(c); }

    private void paint() {
        if (front || radar.ahead == null && radar.section == null || !mayFloat(this)) { hide(); return; }
        try {
            if (over == null) {
                android.util.DisplayMetrics m = getResources().getDisplayMetrics();
                wm = (WindowManager) getSystemService(WINDOW_SERVICE);
                over = new RadarView(this, Math.min(Math.max(m.widthPixels, m.heightPixels) / 1280f, Math.min(m.widthPixels, m.heightPixels) / 600f));
                over.floating = true;
                WindowManager.LayoutParams p = new WindowManager.LayoutParams(-2, -2, Build.VERSION.SDK_INT >= 26 ? 2038 : 2002,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
                p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                p.y = Math.round(10 * over.s);
                wm.addView(over, p);
            }
            over.show(radar, mph(this));
        } catch (Throwable e) { Guard.log("Radarwarner-Anzeige: " + e); over = null; }
    }

    private void hide() {
        if (over == null) return;
        try { wm.removeView(over); } catch (Throwable ignored) { }
        over = null;
    }

    /** Nur für Testbilder: einen Fall vorgeben, ohne zu fahren. */
    static void demo(char art, int m, int kmh, int v, String road) {
        demo = m >= 0;
        radar.ahead = radar.section = null;
        if (demo) {
            Radar.Spot s = new Radar.Spot();
            s.art = art; s.kmh = kmh; s.road = road; s.land = "AT";
            radar.kmh = v; radar.avg = v; radar.dist = radar.left = m; radar.full = Math.max(m, 500);
            if (art == 'I') { s.art = 'S'; radar.section = s; } else radar.ahead = s;
        }
        changed();
    }
}

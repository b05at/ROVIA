package com.stradaos.launcher;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/** Radarwarner als eigene App: ein und aus, wie gewarnt wird, und die festen Blitzer in der Nähe. */
public class RadarActivity extends Page implements RadarService.Ui {
    private LinearLayout near;
    private TextView state, stand;
    private long drawn;
    private String note;

    @Override protected void onCreate(Bundle b) { super.onCreate(b); RadarService.load(this); }
    @Override protected void onResume() { super.onResume(); RadarService.page = this; RadarService.sync(this); rebuild(); }
    @Override protected void onPause() { super.onPause(); if (RadarService.page == this) RadarService.page = null; }
    @Override public void onRadar() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - drawn < 2000) return;
        fill();
    }

    private boolean on() { return RadarService.on(this); }

    private boolean allowed() { return checkPermission(android.Manifest.permission.ACCESS_FINE_LOCATION, android.os.Process.myPid(), android.os.Process.myUid()) == 0; }

    @Override void build(int w, int hh) {
        LinearLayout pg = col();
        pg.setPadding(dp(16), dp(12), dp(16), 0);
        root.addView(pg, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout hd = head(Rovia.t("Radarwarner", "Speed camera alert"));
        hd.addView(new View(this), grow(true));
        hd.addView(pill(on() ? Rovia.t("Ein", "On") : Rovia.t("Aus", "Off"), on(), new View.OnClickListener() { public void onClick(View v) {
            launcher.edit().putBoolean("radar_on", !on()).apply();
            RadarService.sync(RadarActivity.this);
            rebuild();
        } }), lp(96, 46));
        pg.addView(hd, lp(-1, 52));
        LinearLayout two = wide ? row() : col();
        if (wide) two.setGravity(Gravity.TOP);
        ScrollView l = new ScrollView(this), r = new ScrollView(this);
        near = col(); near.setPadding(0, dp(10), 0, dp(20));
        LinearLayout opt = col(); opt.setPadding(0, dp(10), 0, dp(20));
        if (wide) {
            l.addView(near); r.addView(opt);
            two.addView(l, new LinearLayout.LayoutParams(0, -1, 1.15f));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -1, 1f); p.leftMargin = dp(16);
            two.addView(r, p);
            pg.addView(two, grow(false));
        } else {
            two.addView(near); two.addView(opt);
            l.addView(two);
            pg.addView(l, grow(false));
        }
        options(opt);
        fill();
    }

    private void fill() {
        if (near == null) return;
        drawn = android.os.SystemClock.elapsedRealtime();
        near.removeAllViews();
        Radar.Data d = RadarService.radar.data;
        boolean fix = !Double.isNaN(RadarService.la);
        String t = !on() ? Rovia.t("Ausgeschaltet", "Switched off") : !allowed() ? Rovia.t("Standort-Erlaubnis fehlt", "Location permission missing")
            : d == null ? Rovia.t("Daten werden geladen …", "Loading data …") : !fix ? Rovia.t("Suche GPS …", "Waiting for GPS …") : Rovia.t("Aktiv, auch ohne Route und ohne Internet", "Active, even without route and internet");
        state = label(t, 17, on() ? text : muted, true);
        near.addView(state, mar(0, 2));
        if (stand != null) stand.setText(stand(d));
        if (d == null) return;
        double la = RadarService.la, lo = RadarService.lo;
        if (!fix) { la = launcher.getFloat("sun_lat", Float.NaN); lo = launcher.getFloat("sun_lon", Float.NaN); }
        if (Double.isNaN(la)) return;
        List<Object[]> n = Radar.nearest(d, la, lo, 15);
        near.addView(label(n.isEmpty() ? Rovia.t("Im Umkreis ist nichts eingetragen", "Nothing recorded around here") : Rovia.t("Fest montiert in der Nähe", "Fixed cameras nearby"), 14, muted, false), mar(0, 10));
        boolean mph = RadarService.mph(this);
        for (Object[] o : n) {
            Radar.Spot s = (Radar.Spot) o[0];
            double m = (Double) o[1];
            LinearLayout c = row();
            c.setPadding(dp(12), 0, dp(16), 0);
            c.setBackgroundDrawable(round(card, 14));
            TextView k = label(s.art == Radar.RED ? "A" : s.kmh > 0 ? String.valueOf(RadarService.speed(s.kmh, mph)) : "?", 17, 0xFF17181C, true);
            k.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable g = round(s.art == Radar.RED ? 0xFFFFA51F : 0xFFFDFDFE, 21);
            g.setStroke(dp(3), 0xFF3A3F4A);
            k.setBackgroundDrawable(g);
            c.addView(k, lp(42, 42));
            LinearLayout x = col();
            x.setPadding(dp(14), 0, dp(8), 0);
            x.addView(label(s.road.length() > 0 ? s.road : RadarService.name(s.art), 18, text, true));
            TextView sub = label((s.road.length() > 0 ? RadarService.name(s.art) + " · " : "") + side(Radar.brg(la, lo, s.la, s.lo)) + ("AT".equals(s.land) ? "" : " · " + s.land), 14, muted, false);
            sub.setPadding(0, dp(3), 0, 0);
            x.addView(sub);
            c.addView(x, new LinearLayout.LayoutParams(0, -2, 1f));
            c.addView(label(Nav.fmtStepDist(m, mph), 17, text, true));
            LinearLayout.LayoutParams p = lp(-1, 62);
            p.bottomMargin = dp(8);
            near.addView(c, p);
        }
    }

    private static String side(double b) {
        String[] de = {"im Norden", "im Nordosten", "im Osten", "im Südosten", "im Süden", "im Südwesten", "im Westen", "im Nordwesten"}, en = {"north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"};
        int i = (int) Math.round(b / 45) % 8;
        return Rovia.t(de[i], en[i]);
    }

    private String stand(Radar.Data d) {
        if (d == null) return "";
        String[] x = d.date.split("-");
        String day = x.length == 3 ? Rovia.t(x[2] + "." + x[1] + "." + x[0], d.date) : d.date;
        return String.format(I18n.num, "%,d", d.count) + Rovia.t(" Standorte, Stand ", " locations, as of ") + day;
    }

    private void options(LinearLayout o) {
        final int how = launcher.getInt("radar_how", 1);
        head2(o, Rovia.t("Warnen mit", "Alert with"));
        String[] n = {Rovia.t("Anzeige", "Display"), Rovia.t("Ton", "Sound"), Rovia.t("Sprache", "Voice")};
        LinearLayout r = row();
        for (int i = 0; i < 3; i++) {
            final int q = i;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1f);
            if (i > 0) p.leftMargin = dp(8);
            r.addView(pill(n[i], how == i, new View.OnClickListener() { public void onClick(View v) {
                launcher.edit().putInt("radar_how", q).apply();
                if (q == 1) Beep.play(RadarActivity.this, Beep.UP, 300); else if (q == 2) Nav.speakRaw(RadarActivity.this, Rovia.t("Blitzer in 400 Metern.", "Speed camera in 400 metres."));
                rebuild();
            } }), p);
        }
        o.addView(r);
        sw(o, Rovia.t("Früher warnen", "Alert earlier"), Rovia.t("Bei 100 km/h rund 800 m statt 500 m vorher", "At 100 km/h about 800 m ahead instead of 500 m"), "radar_early", false);
        sw(o, Rovia.t("Rotlichtblitzer", "Red light cameras"), null, "radar_red", true);
        sw(o, Rovia.t("Symbol immer zeigen", "Always show the icon"), Rovia.t("Kleine Kamera oben in der Mitte, solange der Warner läuft", "Small camera at the top centre while the alert is running"), "radar_icon", true);
        if (!RadarService.mayFloat(this)) tap(o, Rovia.t("Über anderen Apps anzeigen", "Show over other apps"), Rovia.t("Antippen und ROVIA erlauben. Ohne das hörst du die Warnung dort nur", "Tap and allow ROVIA. Without it you only hear the alert there"), new View.OnClickListener() { public void onClick(View v) {
            try { startActivity(new Intent("android.settings.action.MANAGE_OVERLAY_PERMISSION", Uri.parse("package:" + getPackageName()))); }
            catch (Throwable e) { note = Rovia.t("Diese Seite gibt es auf dem Radio nicht", "This page does not exist on this head unit"); rebuild(); }
        } });
        final TextView u = tap(o, Rovia.t("Daten jetzt aktualisieren", "Update data now"), note != null ? note : stand(RadarService.radar.data), new View.OnClickListener() { public void onClick(View v) {
            if (RadarService.updating) return;
            ((TextView) ((LinearLayout) ((LinearLayout) v).getChildAt(0)).getChildAt(1)).setText(Rovia.t("Wird geladen …", "Loading …"));
            RadarService.update(RadarActivity.this, new RadarService.Done() { public void on(boolean ok) { note = ok ? null : Rovia.t("Keine Verbindung, die vorhandenen Daten gelten weiter", "No connection, the existing data stays in use"); if (!isFinishing()) rebuild(); } });
        } });
        stand = note == null ? u : null;   // eine Meldung bleibt stehen, bis die Seite neu aufgebaut wird
        note = null;
        TextView t = label(Rovia.t("Enthalten: Österreich, Ungarn, Tschechien, Slowenien, Kroatien, Italien. In Deutschland, der Schweiz, der Slowakei, Frankreich und einigen weiteren Ländern sind solche Warnungen verboten; dort bleibt ROVIA still.\n\nMobile Blitzer und ganz neue Standorte kennt die App nicht. Maßgeblich sind immer die Schilder.\n\nDaten © OpenStreetMap-Mitwirkende (ODbL), jede Woche neu, sobald Internet da ist.",
            "Included: Austria, Hungary, Czechia, Slovenia, Croatia, Italy. In Germany, Switzerland, Slovakia, France and some other countries such alerts are prohibited; ROVIA stays silent there.\n\nThe app does not know mobile cameras or brand-new locations. The road signs always apply.\n\nData © OpenStreetMap contributors (ODbL), refreshed weekly when online."), 14, muted, false);
        t.setSingleLine(false);
        t.setLineSpacing(0, 1.15f);
        o.addView(t, mar(4, 14));
    }

    private LinearLayout.LayoutParams mar(int left, int top) { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.leftMargin = dp(left); p.topMargin = dp(top); p.bottomMargin = dp(8); return p; }
    private void head2(LinearLayout o, String t) { o.addView(label(t, 14, muted, false), mar(0, 2)); }

    private void sw(LinearLayout o, String t, String sub, final String key, final boolean def) {
        final boolean v = launcher.getBoolean(key, def);
        LinearLayout c = line(o, t, sub, new View.OnClickListener() { public void onClick(View x) { launcher.edit().putBoolean(key, !v).apply(); rebuild(); } });
        TextView k = label(v ? Rovia.t("Ein", "On") : Rovia.t("Aus", "Off"), 16, v ? accent : muted, true);
        c.addView(k);
    }

    private TextView tap(LinearLayout o, String t, String sub, View.OnClickListener l) { return (TextView) ((LinearLayout) line(o, t, sub, l).getChildAt(0)).getChildAt(1); }

    private LinearLayout line(LinearLayout o, String t, String sub, View.OnClickListener l) {
        LinearLayout c = row(), x = col();
        c.setPadding(dp(16), dp(12), dp(16), dp(12));
        c.setMinimumHeight(dp(58));
        c.setBackgroundDrawable(press(card, 14));
        c.setOnClickListener(l);
        c.setFocusable(true);
        x.addView(label(t, 17, text, true));
        if (sub != null) { TextView s2 = label(sub, 14, muted, false); s2.setSingleLine(false); s2.setPadding(0, dp(4), dp(10), 0); x.addView(s2); }
        c.addView(x, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(8);
        o.addView(c, p);
        return c;
    }

    private TextView pill(String t, boolean on, View.OnClickListener l) {
        TextView v = label(t, 16, on ? 0xFFFFFFFF : text, true);
        v.setGravity(Gravity.CENTER);
        v.setBackgroundDrawable(press(on ? accent : soft, 24));
        v.setFocusable(true);
        v.setOnClickListener(l);
        return v;
    }
}

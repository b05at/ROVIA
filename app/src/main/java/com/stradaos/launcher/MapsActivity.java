package com.stradaos.launcher;

import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Offline-Karten laden und löschen: Land wählen, Bundesländer antippen. */
public class MapsActivity extends Page implements Packs.Listener {
    private final Handler h = new Handler();
    private List<Packs.Country> countries;
    private Packs.Country country;
    private Packs.Index index;
    private String error;
    private boolean choosing;
    private LinearLayout list;
    private ScrollView scroll;
    private TextView status;
    private final ArrayList<TextView> marks = new ArrayList<TextView>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Packs.init(this);
        load();
    }
    @Override protected void onStart() { super.onStart(); Packs.listener = this; }
    @Override protected void onStop() { super.onStop(); if (Packs.listener == this) Packs.listener = null; }
    @Override public void onPacks() { if (index != null && !choosing) marks(); }
    @Override public void onBackPressed() { if (choosing && country != null) { choosing = false; rebuild(); } else super.onBackPressed(); }

    private void load() {
        error = null;
        new Thread(new Runnable() { public void run() {
            try {
                final List<Packs.Country> l = Packs.countries(MapsActivity.this);
                String want = launcher.getString("maps_country", null);
                float la = launcher.getFloat("sun_lat", Float.NaN), lo = launcher.getFloat("sun_lon", Float.NaN);
                Packs.Country c = null;
                for (Packs.Country x : l) if (x.code.equals(want)) c = x;
                String here = java.util.Locale.getDefault().getCountry();
                if (c == null) for (Packs.Country x : l) if (x.code.equalsIgnoreCase(here)) c = x;
                if (c == null && !Float.isNaN(la)) for (Packs.Country x : l) if (lo >= x.bbox[0] && la >= x.bbox[1] && lo <= x.bbox[2] && la <= x.bbox[3]) { c = x; break; }
                final Packs.Country fc = c;
                h.post(new Runnable() { public void run() { countries = l; if (fc == null) { choosing = true; rebuild(); } else pick(fc); } });
            } catch (final Throwable e) { fail(e); }
        }}).start();
    }

    private void fail(final Throwable e) {
        Guard.log("Kartenliste: " + e);
        h.post(new Runnable() { public void run() { error = Rovia.t("Keine Verbindung. Zum Laden der Karten brauchst du einmal Internet.", "No connection. You need internet once to download the maps."); rebuild(); } });
    }

    private void pick(final Packs.Country c) {
        country = c;
        choosing = false;
        index = null;
        launcher.edit().putString("maps_country", c.code).apply();
        rebuild();
        new Thread(new Runnable() { public void run() {
            try {
                final Packs.Index i = Packs.regions(MapsActivity.this, c);
                h.post(new Runnable() { public void run() { if (country == c) { index = i; rebuild(); } } });
            } catch (Throwable e) { fail(e); }
        }}).start();
    }

    @Override void build(int w, int hh) {
        marks.clear();
        status = null;
        LinearLayout page = col();
        page.setPadding(dp(16), dp(12), dp(16), 0);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout hd = head(Rovia.t("Offline-Karten", "Offline maps"));
        hd.addView(new View(this), grow(true));
        if (country != null && !choosing) hd.addView(pill(country.name + "  ▾", soft, text, new View.OnClickListener() { public void onClick(View v) { if (countries != null) { choosing = true; rebuild(); } } }), lp(-2, 44));
        page.addView(hd, lp(-1, 52));
        if (error != null || countries == null || !choosing && index == null) {
            TextView t = label(error != null ? error : Rovia.t("Liste wird geladen …", "Loading the list …"), 18, muted, false);
            t.setSingleLine(false);
            t.setGravity(Gravity.CENTER);
            page.addView(t, grow(false));
            if (error != null) {
                LinearLayout.LayoutParams p = lp(-1, 56);
                p.bottomMargin = dp(20);
                page.addView(pill(Rovia.t("Nochmal versuchen", "Try again"), accent, 0xFFFFFFFF, new View.OnClickListener() { public void onClick(View v) { load(); rebuild(); } }), p);
            }
            return;
        }
        scroll = new ScrollView(this);
        list = col();
        list.setPadding(0, dp(8), 0, dp(20));
        scroll.addView(list);
        if (choosing) {
            page.addView(scroll, grow(false));
            for (final Packs.Country c : countries) add(c.name, mb(c.size), null, new View.OnClickListener() { public void onClick(View v) { pick(c); } });
            return;
        }
        LinearLayout info = row();
        status = label("", 15, muted, false);
        status.setSingleLine(false);
        info.addView(status, new LinearLayout.LayoutParams(0, -2, 1f));
        long rest = 0;
        for (Packs.Region r : index.regions) if (!Packs.has(r)) rest += r.size;
        if (rest > 0) info.addView(pill(Rovia.t("Ganzes Land laden", "Get whole country") + " · " + mb(rest), accent, 0xFFFFFFFF, new View.OnClickListener() { public void onClick(View v) {
            ArrayList<Packs.Region> l = new ArrayList<Packs.Region>();
            for (Packs.Region r : index.regions) if (!Packs.has(r)) l.add(r);
            Packs.download(l, index);
        } }), lp(-2, 46));
        LinearLayout.LayoutParams ip = lp(-1, -2);
        ip.topMargin = dp(8);
        page.addView(info, ip);
        page.addView(scroll, grow(false));
        for (final Packs.Region r : index.regions) marks.add(add(r.name, mb(r.size), "", new View.OnClickListener() { public void onClick(View v) { tap(r); } }));
        TextView src = label(Rovia.t("Karten © OpenStreetMap-Mitwirkende (ODbL) · Pakete von LiteDash", "Maps © OpenStreetMap contributors (ODbL) · packs by LiteDash"), 12, muted, false);
        src.setPadding(dp(14), dp(12), 0, 0);
        list.addView(src);
        marks();
    }

    private TextView add(String name, String size, String mark, View.OnClickListener l) {
        LinearLayout r = row();
        r.setPadding(dp(16), 0, dp(16), 0);
        r.setBackgroundDrawable(press(card, 14));
        r.setOnClickListener(l);
        r.addView(label(name, 18, text, true), new LinearLayout.LayoutParams(0, -2, 1f));
        r.addView(label(size, 15, muted, false));
        TextView m = null;
        if (mark != null) {
            m = label(mark, 15, accent, true);
            m.setGravity(Gravity.RIGHT);
            r.addView(m, lp(150, -2));
        }
        LinearLayout.LayoutParams p = lp(-1, 58);
        p.bottomMargin = dp(8);
        list.addView(r, p);
        return m;
    }

    private void marks() {
        if (index == null || marks.size() != index.regions.size()) return;
        for (int i = 0; i < marks.size(); i++) {
            Packs.Region r = index.regions.get(i);
            boolean now = r.id.equals(Packs.current), has = Packs.has(r);
            marks.get(i).setText(now ? Packs.progress + " %" : Packs.waiting(r) ? Rovia.t("wartet", "queued") : Packs.outdated(r) ? Rovia.t("neue Fassung", "update") : has ? Rovia.t("✓ geladen", "✓ ready") : Rovia.t("laden", "get"));
            marks.get(i).setTextColor(has && !now ? muted : accent);
        }
        status.setText(Packs.error != null ? Packs.error : Rovia.t("Mit Suche und Navigation, ganz ohne Internet.", "With search and navigation, no internet needed."));
    }

    private void tap(final Packs.Region r) {
        if (r.id.equals(Packs.current)) { Packs.cancel(); return; }
        if (!Packs.has(r) || Packs.outdated(r)) { ArrayList<Packs.Region> l = new ArrayList<Packs.Region>(); l.add(r); Packs.download(l, index); return; }
        new android.app.AlertDialog.Builder(this, Main.dlg()).setTitle(r.name)
            .setMessage(Rovia.t("Diese Karte vom Gerät löschen?", "Delete this map from the unit?"))
            .setPositiveButton(Rovia.t("Löschen", "Delete"), new android.content.DialogInterface.OnClickListener() { public void onClick(android.content.DialogInterface d, int w) {
                new Thread(new Runnable() { public void run() { Packs.delete(r.id); h.post(new Runnable() { public void run() { rebuild(); } }); } }).start();
            }})
            .setNegativeButton(Rovia.t("Behalten", "Keep"), null).show();
    }

    private TextView pill(String t, int fill, int color, View.OnClickListener l) {
        TextView v = label(t, 16, color, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(18), 0, dp(18), 0);
        v.setBackgroundDrawable(press(fill, 24));
        v.setOnClickListener(l);
        return v;
    }

    private static String mb(long b) { return b < 10000000 ? String.format(I18n.num, "%.1f MB", b / 1e6) : b < 1000000000 ? Math.round(b / 1e6) + " MB" : String.format(I18n.num, "%.1f GB", b / 1e9); }
}

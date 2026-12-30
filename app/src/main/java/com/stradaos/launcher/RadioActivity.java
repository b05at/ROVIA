package com.stradaos.launcher;

import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * FM-Radio über den eingebauten Tuner und die Antenne des Autoradios. Geht auf Geräten, deren Hersteller-Software sich ansprechen
 * lässt (Hengchen, NWD, TopWay); auf allen anderen führt die Seite zur eingebauten Radio-App.
 */
public class RadioActivity extends Page implements RadioLink.Listener {
    private TextView freq, unit, name, state;
    private ImageView playIc;

    @Override protected void onStart() { super.onStart(); RadioLink.start(this, this); }
    @Override protected void onStop() { super.onStop(); RadioLink.stop(this); }
    @Override public void onRadio() { if (!isFinishing()) rebuild(); }

    @Override void build(int w, int h) {
        LinearLayout page = col();
        page.setPadding(dp(16), dp(12), dp(16), dp(16));
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout hd = head("Radio");
        hd.addView(new View(this), grow(true));
        final Intent own = factory();
        if (own != null) hd.addView(textButton(Rovia.t("Radio-App des Geräts", "Unit's radio app"), soft, text, new View.OnClickListener() { public void onClick(View v) { open(own); } }), lp(-2, 44));
        page.addView(hd, lp(-1, 52));
        if (!RadioLink.available()) { missing(page, own); return; }
        LinearLayout c = col();
        c.setGravity(Gravity.CENTER);
        page.addView(c, grow(false));
        String st = RadioLink.station();
        String[] p = st != null ? st.split(" ") : new String[]{"FM", "--.-"};
        name = label(RadioLink.name(), 26, accent, true);
        name.setGravity(Gravity.CENTER);
        c.addView(name, lp(-1, 38));
        LinearLayout f = row();
        f.setGravity(Gravity.CENTER);
        f.setBaselineAligned(true);
        freq = label(p[1].replace('.', "de".equals(I18n.lang) ? ',' : '.'), wide ? 150 : 128, text, true);
        unit = label("AM".equals(p[0]) ? "  kHz" : "  MHz", 28, muted, false);
        f.addView(freq);
        f.addView(unit);
        c.addView(f, lp(-1, -2));
        state = label(p[0] + " · " + (RadioLink.on() ? Rovia.t("läuft", "playing") : Rovia.t("aus", "off")), 18, muted, false);
        state.setGravity(Gravity.CENTER);
        c.addView(state, lp(-1, 34));
        LinearLayout b = row();
        b.setGravity(Gravity.CENTER);
        View.OnClickListener prev = new View.OnClickListener() { public void onClick(View v) { RadioLink.previous(); } };
        View.OnClickListener next = new View.OnClickListener() { public void onClick(View v) { RadioLink.next(); } };
        View.OnClickListener tog = new View.OnClickListener() { public void onClick(View v) { if (RadioLink.on()) RadioLink.pause(); else RadioLink.play(); } };
        LinearLayout.LayoutParams a = lp(88, 88), m = lp(108, 108), z = lp(88, 88);
        m.leftMargin = m.rightMargin = dp(32);
        b.addView(button(icon("skip_previous", text), 88, 48, card, Rovia.t("Vorheriger Sender", "Previous station"), prev), a);
        b.addView(button(icon(RadioLink.on() ? "pause" : "play_arrow", 0xFFFFFFFF), 108, 60, accent, "Play / Pause", tog), m);
        b.addView(button(icon("skip_next", text), 88, 48, card, Rovia.t("Nächster Sender", "Next station"), next), z);
        LinearLayout.LayoutParams bp = lp(-1, -2);
        bp.topMargin = dp(26);
        c.addView(b, bp);
    }

    private void missing(LinearLayout page, final Intent own) {
        LinearLayout c = col();
        c.setGravity(Gravity.CENTER);
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.addView(c, new FrameLayout.LayoutParams(-1, -1));
        page.addView(sc, grow(false));
        c.addView(icon("radio", muted), lp(72, 72));
        TextView t = label(RadioLink.searched ? Rovia.t("Der Tuner dieses Geräts wird noch nicht unterstützt", "This unit's tuner is not supported yet")
            : Rovia.t("Tuner wird gesucht …", "Looking for the tuner …"), 22, text, true);
        t.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams tp = lp(-1, -2);
        tp.topMargin = dp(18);
        c.addView(t, tp);
        if (!RadioLink.searched) return;
        TextView d = label(Rovia.t("Bisher geht es mit Hengchen, NWD und TopWay. Damit dein Gerät dazukommt, exportiere die Radio-App unter Einstellungen → System und schick sie mit.",
            "So far it works with Hengchen, NWD and TopWay. To get your unit added, export its radio app under Settings → System and send it along."), 16, muted, false);
        d.setSingleLine(false);
        d.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams dp1 = lp(620 < getWindowManager().getDefaultDisplay().getWidth() / s ? 620 : -1, -2);
        dp1.topMargin = dp(10);
        c.addView(d, dp1);
        if (own != null) {
            LinearLayout.LayoutParams p = lp(-2, 56);
            p.topMargin = dp(24);
            c.addView(textButton(Rovia.t("Eingebaute Radio-App öffnen", "Open the built-in radio app"), accent, 0xFFFFFFFF, new View.OnClickListener() { public void onClick(View v) { open(own); } }), p);
        }
    }

    TextView textButton(String t, int fill, int color, View.OnClickListener l) {
        TextView v = label(t, 16, color, true);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(20), 0, dp(20), 0);
        v.setBackgroundDrawable(press(fill, 28));
        v.setOnClickListener(l);
        return v;
    }

    private Intent factory() { return Main.radioApp(this); }
    private void open(Intent i) { try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable e) { Guard.log("Radio-App: " + e); } }
}

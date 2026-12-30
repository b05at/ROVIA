package com.stradaos.launcher;

import android.app.Activity;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.HashMap;

/** Gemeinsames der eigenen Seiten (Musik, Radio, Offline-Karten): Farben des Launchers, Maßstab und Bedienelemente. */
abstract class Page extends Activity {
    SharedPreferences launcher;
    boolean light, wide;
    int accent, bg, card, soft, text, muted, line;
    float s = 1;
    FrameLayout root;
    private int bw, bh;
    private final HashMap<String, Bitmap> icons = new HashMap<String, Bitmap>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Guard.install(this);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        launcher = getSharedPreferences("launcher", MODE_PRIVATE);
        I18n.init(this, launcher);
        accent = launcher.getInt("accent", 0xFF3E6AE1) | 0xFF000000;
        light = isLight();
        bg = light ? 0xFFF4F5F7 : 0xFF0E0F11;
        card = light ? 0xFFFFFFFF : 0xFF1B1C1F;
        soft = light ? 0xFFE9EBEE : 0xFF2A2C30;
        text = light ? 0xFF171A20 : 0xFFF3F4F6;
        muted = light ? 0xFF5C5E62 : 0xFFA2A5AB;
        line = light ? 0xFFDCDEE2 : 0xFF2A2C30;
        root = new FrameLayout(this) {
            @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
                super.onSizeChanged(w, h, ow, oh);
                if (w <= 0 || h <= 0 || w == bw && h == bh) return;
                bw = w; bh = h;
                post(new Runnable() { public void run() { rebuild(); } });
            }
        };
        root.setBackgroundColor(bg);
        setContentView(root);
    }

    /** Läuft der Launcher schon, gilt genau das, was er zeigt (auch nach Uhrzeit oder Sonnenstand); sonst die Einstellung. */
    private boolean isLight() {
        if (Main.themed) return Main.LIGHT;
        String t = launcher.getString("theme", "dark");
        if ("light".equals(t)) return true;
        return "system".equals(t) && (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES;
    }

    void rebuild() {
        if (bw <= 0) return;
        wide = bw > bh * 1.05f;
        s = wide ? Math.min(bw / 1024f, bh / 600f) : bw / 600f;
        root.removeAllViews();
        build(bw, bh);
    }

    abstract void build(int w, int h);

    @Override public void onWindowFocusChanged(boolean on) {
        super.onWindowFocusChanged(on);
        if (on && Build.VERSION.SDK_INT >= 19 && launcher.getBoolean("hide_navbar", false))
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    // ── Bedienelemente ──

    int dp(float v) { return Math.round(v * s); }

    TextView label(String t, float size, int color, boolean strong) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * s);
        v.setTypeface(Typeface.create(strong ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        v.setIncludeFontPadding(false);
        return v;
    }

    GradientDrawable round(int color, float r) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(r * s);
        return d;
    }

    /** Fläche, die beim Drücken aufleuchtet. */
    Drawable press(int color, float r) {
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_pressed}, round(mix(color == 0 ? bg : color, text, 0.14f), r));
        d.addState(new int[]{android.R.attr.state_focused}, round(mix(color == 0 ? bg : color, accent, 0.25f), r));
        d.addState(new int[]{}, round(color, r));
        return d;
    }

    static int mix(int a, int b, float k) {
        return Color.rgb((int) (Color.red(a) + (Color.red(b) - Color.red(a)) * k), (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * k), (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k));
    }

    ImageView icon(String name, int color) {
        ImageView v = new ImageView(this);
        setIcon(v, name);
        v.setColorFilter(color);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return v;
    }

    void setIcon(ImageView v, String name) {
        Bitmap b = icons.get(name);
        if (b == null) try {
            InputStream in = getAssets().open("ic/" + name + ".png");
            b = BitmapFactory.decodeStream(in);
            in.close();
            icons.put(name, b);
        } catch (Throwable ignored) { }
        v.setImageBitmap(b);
    }

    /** Knopf mit Symbol; das Symbol ist das erste Kind. */
    FrameLayout button(View ic, float box, float size, int fill, String name, View.OnClickListener l) {
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundDrawable(press(fill, box / 2));
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(size), dp(size));
        p.gravity = Gravity.CENTER;
        f.addView(ic, p);
        f.setContentDescription(name);
        f.setFocusable(true);
        f.setOnClickListener(l);
        return f;
    }

    LinearLayout.LayoutParams lp(float w, float h) { return new LinearLayout.LayoutParams(w < 0 ? (int) w : dp(w), h < 0 ? (int) h : dp(h)); }
    static LinearLayout.LayoutParams grow(boolean horizontal) { return horizontal ? new LinearLayout.LayoutParams(0, -1, 1f) : new LinearLayout.LayoutParams(-1, 0, 1f); }

    LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }

    /** Kopfzeile mit Zurück-Pfeil und Titel. */
    LinearLayout head(String title) {
        LinearLayout h = row();
        h.addView(button(icon("arrow_back", text), 48, 26, 0, Rovia.t("Zurück", "Back"), new View.OnClickListener() { public void onClick(View v) { onBackPressed(); } }), lp(48, 48));
        TextView t = label(title, 21, text, true);
        t.setPadding(dp(8), 0, dp(12), 0);
        h.addView(t);
        return h;
    }

    static String time(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(java.util.Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(java.util.Locale.US, "%d:%02d", s / 60, s % 60);
    }
}

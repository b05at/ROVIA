package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

/**
 * Anzeige des Radarwarners: ein kleines Kamerasymbol, solange nichts ansteht; kommt ein Blitzer, klappt es auf zu
 * Tempolimit, Art, Straße und Entfernung mit einem Balken, der kürzer wird. Zu schnell = ganze Fläche Orange (kein Rot).
 */
final class RadarView extends View {
    final float s;
    boolean floating;                // über anderen Apps: nie nur das kleine Symbol
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint t = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final Path path = new Path();
    private static final Typeface BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final int AMBER = 0xFFFFA51F, INK = 0xFFFFFFFF, SOFT = 0xFFB9BEC8, DARK = 0xF214161B;

    private boolean big, avg, fast, mph, gps = true;
    private String title = "", sub = "", right = "";
    private int limit;
    private float part, open;
    private long last;

    RadarView(Context c, float scale) { super(c); s = scale; t.setTypeface(BOLD); }

    boolean alert() { return big; }

    void gps(boolean ok) { if (gps != ok) { gps = ok; invalidate(); } }

    void show(Radar d, boolean miles) {
        Radar.Spot a = d.section != null ? d.section : d.ahead;
        boolean was = big;
        big = a != null; mph = miles;
        if (big) {
            avg = d.section != null;
            fast = d.tooFast() && (avg || a.art != Radar.RED);
            limit = a.art == Radar.RED ? 0 : a.kmh > 0 ? RadarService.speed(a.kmh, mph) : -1;
            title = RadarService.name(a.art);
            double m = avg ? d.left : d.dist;
            String far = Nav.fmtStepDist(m, mph);
            if (avg) { right = RadarService.speed((float) d.avg, mph) + (mph ? " mph" : " km/h"); sub = Rovia.t("Durchschnitt · noch ", "Average · ") + far + Rovia.t("", " left"); }
            else { right = far; sub = a.road.length() > 0 ? a.road : limit == 0 ? Rovia.t("Ampel", "Traffic light") : limit < 0 ? Rovia.t("Limit unbekannt", "Limit unknown") : Rovia.t("Fest montiert", "Fixed"); }
            part = (float) Math.max(0, Math.min(1, avg ? 1 : d.dist / Math.max(1, d.full)));
        }
        if (was != big) { last = 0; requestLayout(); }
        setContentDescription(big ? title + " " + right : Rovia.t("Radarwarner", "Speed camera alert"));
        invalidate();
    }

    @Override protected void onMeasure(int w, int h) {
        int room = MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : MeasureSpec.getSize(w);
        boolean wide = big || open > 0;
        setMeasuredDimension(Math.min(room, Math.round((wide ? 430 : 46) * s)), Math.round((wide ? 84 : 46) * s));
    }

    private void text(Canvas c, String x, float size, int color, float px, float base, float max, boolean end) {
        t.setTextSize(size * s); t.setColor(color);
        t.setTextAlign(end ? Paint.Align.RIGHT : Paint.Align.LEFT);
        c.drawText(max > 0 ? TextUtils.ellipsize(x, t, max, TextUtils.TruncateAt.END).toString() : x, px, base, t);
    }

    @Override protected void onDraw(Canvas c) {
        long now = android.os.SystemClock.uptimeMillis();
        float to = big ? 1 : 0;
        if (open != to) {
            float d = last == 0 ? 0.08f : Math.min(0.25f, (now - last) / 260f);
            last = now;
            open = to > open ? Math.min(1, open + d) : Math.max(0, open - d);
            if (open == 0) post(new Runnable() { public void run() { requestLayout(); } });
            postInvalidateDelayed(15);
        }
        float e = open * open * (3 - 2 * open), w = getWidth(), h = getHeight(), b = 40 * s, mid = w / 2;
        float hw = b / 2 + (w / 2 - s - b / 2) * e, top = 2 * s, bot = top + b + (h - 4 * s - b) * e;
        boolean hot = fast && big;
        r.set(mid - hw, top, mid + hw, bot);
        float rad = Math.min(r.height() / 2, 24 * s);
        p.setStyle(Paint.Style.FILL); p.setColor(hot ? AMBER : DARK);
        c.drawRoundRect(r, rad, rad, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.6f * s); p.setColor(big ? AMBER : gps ? 0x80FFFFFF : 0x40FFFFFF);
        c.drawRoundRect(r, rad, rad, p);
        if (e < 0.5f) { camera(c, mid, top + b / 2, 22 * s, gps ? INK : 0x80FFFFFF); return; }
        int k = Math.round(255 * (e - 0.5f) * 2);
        c.saveLayerAlpha(r.left, r.top, r.right, r.bottom, k, Canvas.ALL_SAVE_FLAG);
        int ink = hot ? 0xFF17181C : INK, soft = hot ? 0xFF3B2A08 : SOFT;
        float cy = top + 36 * s, cx = r.left + 41 * s;
        if (limit == 0) {   // Ampel
            p.setStyle(Paint.Style.FILL); p.setColor(0xFF2A2D35); r.set(cx - 12 * s, cy - 26 * s, cx + 12 * s, cy + 26 * s); c.drawRoundRect(r, 7 * s, 7 * s, p);
            p.setColor(AMBER); c.drawCircle(cx, cy - 16 * s, 6.5f * s, p);
            p.setColor(0xFF4A4E58); c.drawCircle(cx, cy, 6.5f * s, p); c.drawCircle(cx, cy + 16 * s, 6.5f * s, p);
        } else {
            p.setStyle(Paint.Style.FILL); p.setColor(0xFFFDFDFE); c.drawCircle(cx, cy, 27 * s, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(4.5f * s); p.setColor(hot ? 0xFF17181C : 0xFF3A3F4A); c.drawCircle(cx, cy, 24.5f * s, p);
            t.setTextAlign(Paint.Align.CENTER); t.setColor(0xFF17181C); t.setTextSize((limit > 99 ? 20 : 25) * s);
            c.drawText(limit < 0 ? "?" : String.valueOf(limit), cx, cy - (t.ascent() + t.descent()) / 2, t);
        }
        float edge = mid + hw - 20 * s;
        t.setTextSize(30 * s);
        float rw = t.measureText(right), lx = cx + 40 * s;
        text(c, right, 30, ink, edge, cy + 10 * s, 0, true);
        text(c, title, 21, ink, lx, cy - 3 * s, edge - rw - 10 * s - lx, false);
        text(c, sub, 15.5f, soft, lx, cy + 19 * s, edge - rw - 10 * s - lx, false);
        // Balken: je näher, desto kürzer; im Abschnitt läuft ein Licht durch
        float bx = mid - hw + 20 * s, by = bot - 9 * s, bw = edge - bx;
        p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(4 * s); p.setColor(hot ? 0x40000000 : 0x30FFFFFF);
        c.drawLine(bx, by, bx + bw, by, p);
        p.setColor(hot ? 0xFF17181C : AMBER);
        if (avg) { float q = (now % 2400) / 2400f, a0 = bx + bw * Math.max(0, q * 1.3f - 0.3f), a1 = bx + bw * Math.min(1, q * 1.3f); c.drawLine(a0, by, a1, by, p); }
        else if (part > 0.01f) c.drawLine(bx, by, bx + bw * part, by, p);
        p.setStrokeCap(Paint.Cap.BUTT);
        c.restore();
        if (avg && isShown()) postInvalidateDelayed(50);
    }

    /** Blitzkasten auf einem Mast mit Linse und Blitz. */
    private void camera(Canvas c, float x, float y, float z, int color) {
        p.setColor(color); p.setStyle(Paint.Style.FILL);
        r.set(x - z * 0.48f, y - z * 0.46f, x + z * 0.30f, y + z * 0.14f); c.drawRoundRect(r, z * 0.12f, z * 0.12f, p);
        r.set(x - z * 0.16f, y + z * 0.14f, x - z * 0.02f, y + z * 0.52f); c.drawRect(r, p);
        p.setColor(DARK); c.drawCircle(x - z * 0.09f, y - z * 0.16f, z * 0.17f, p);
        p.setColor(color); c.drawCircle(x - z * 0.09f, y - z * 0.16f, z * 0.08f, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(z * 0.09f); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(AMBER);
        for (int i = -1; i <= 1; i++) { double a = Math.toRadians(i * 32); float dx = (float) Math.cos(a), dy = (float) Math.sin(a); c.drawLine(x + z * (0.24f + 0.18f * dx), y - z * 0.16f + z * 0.36f * dy, x + z * (0.24f + 0.34f * dx), y - z * 0.16f + z * 0.52f * dy, p); }
        p.setStrokeCap(Paint.Cap.BUTT);
    }
}

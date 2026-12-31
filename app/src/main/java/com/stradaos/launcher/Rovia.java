package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Bausteine des ROVIA-Themes: das Auto von oben (quer, Front zur Karte; im Dunkeln mit etwas Licht dahinter) und die Lautstärke-Symbole. */
final class Rovia {
    private Rovia() { }

    /** Eigene Texte: Deutsch oder Englisch, je nach eingestellter Sprache. */
    static String t(String de, String en) { return "de".equals(I18n.lang) ? de : en; }

    static final class Car extends View {
        private final String color;
        private final boolean light;
        private Bitmap car, photo;
        private boolean cut;
        /** Wird nur bei offenen Türen gezeigt, dann statt dieser Ansicht (z. B. der OBD-Kacheln). */
        View instead;
        /** Lage des Autos: −90 = Front nach rechts, 90 = nach links, 180 = nach oben, 0 = nach unten. */
        float rot = -90;
        /** Platz des ruhenden Autos in dieser Ansicht, wenn ein Theme ihn vorgibt (hochkant stehende Autos). */
        android.graphics.RectF rest;
        // Türen schwingen auf und zu: 0 = zu, 1 = offen
        private final float[] amt = new float[6];
        private long lastAt;
        private int shown;
        private boolean upright() { return rot == 0 || rot == 180; }
        private Bitmap top;
        private final Path path = new Path();
        private final Paint dp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), sh = new Paint(Paint.ANTI_ALIAS_FLAG);

        Car(Context c, String color, boolean light) {
            super(c);
            this.color = color;
            this.light = light;
            try {   // eigenes Autofoto, falls eines gewählt ist
                photo = CarPhoto.load(c);
                cut = photo != null && CarPhoto.hasTransparency(photo);
            } catch (Throwable e) { photo = null; }
        }

        void doors() {
            if (Doors.open != 0) shown = Doors.open;
            if (instead != null) {
                boolean v = Doors.open != 0 || moving();   // beim Schließen erst zuschwingen lassen
                setVisibility(v ? VISIBLE : GONE);
                instead.setVisibility(v ? INVISIBLE : VISIBLE);
            }
            lastAt = 0;
            setContentDescription(Doors.text(Doors.open));
            invalidate();
        }

        private boolean moving() { for (float a : amt) if (a > 0) return true; return false; }

        /** Einen Schritt weiterschwingen; true, solange sich etwas bewegt. */
        private boolean swing() {
            long now = android.os.SystemClock.uptimeMillis();
            float d = lastAt == 0 ? 0.03f : Math.min(0.12f, (now - lastAt) / 480f);
            lastAt = now;
            boolean go = false;
            for (int i = 0; i < 6; i++) {
                float to = (Doors.open & 1 << i) != 0 ? 1 : 0;
                if (amt[i] == to) continue;
                amt[i] = to > amt[i] ? Math.min(1, amt[i] + d) : Math.max(0, amt[i] - d);
                go |= amt[i] != to;
            }
            return go;
        }

        /** Weich anfahren, am Ende leicht federn. */
        private static float ease(float t) { float q = 1 - t; return Math.min(1.06f, 1 - q * q * q + 0.35f * t * q * q * (t > 0.5f ? 1 : 2 * t)); }

        private static int alpha(int c, float a) { return (c & 0xFFFFFF) | Math.round((c >>> 24) * Math.max(0, Math.min(1, a))) << 24; }

        private static final int WARN = 0xFFFFA51F;

        /** Auto von oben mit aufgeklappten Türen (Maße im Bild des Autos: 520 × 1000, Front unten, links vom Fahrer = rechts im Bild). */
        private void drawOpen(Canvas c) {
            float text = Math.max(13, getHeight() * 0.085f), room = getHeight() - text * 1.7f;
            float all = 0;
            for (float a : amt) all = Math.max(all, a);
            all = all * all * (3 - 2 * all);
            boolean up = upright();
            float open = up ? Math.min(room / 1.16f, getWidth() / 0.80f) : Math.min(getWidth() / 1.16f, room / 0.80f);
            // aus der Ruhelage heraus: Größe und Mitte gleiten, während die Türen aufgehen
            float len0 = instead != null || photo != null ? open : restLen(), len = len0 + (open - len0) * all;
            float cx0 = rest != null ? rest.centerX() : getWidth() / 2f, cy0 = rest != null ? rest.centerY() : getHeight() / 2f;
            if (instead != null || photo != null) { cx0 = getWidth() / 2f; cy0 = room / 2f; }
            float k = len / 1000f;
            if (top == null || top.isRecycled()) top = Carbono.carBitmap(getContext(), color, Math.round(0.52f * open), Math.round(open));
            if (top == null) return;
            c.save();
            c.translate(cx0 + (getWidth() / 2f - cx0) * all, cy0 + (room / 2f - cy0) * all);
            c.rotate(rot);
            c.scale(k, k);
            c.translate(-260, -500);
            if (amt[Doors.TRUNK] > 0) lid(c, 104, 416, 60, -62, 122, 398, amt[Doors.TRUNK]);
            full.set(0, 0, 520, 1000);
            c.drawBitmap(top, null, full, p);
            if (amt[Doors.FL] > 0) door(c, 456, 694, 226, 1, amt[Doors.FL]);
            if (amt[Doors.RL] > 0) door(c, 455, 466, 176, 1, amt[Doors.RL]);
            if (amt[Doors.FR] > 0) door(c, 64, 694, 226, -1, amt[Doors.FR]);
            if (amt[Doors.RR] > 0) door(c, 65, 466, 176, -1, amt[Doors.RR]);
            if (amt[Doors.HOOD] > 0) lid(c, 104, 416, 768, 950, 132, 388, amt[Doors.HOOD]);
            c.restore();
            dp.setStyle(Paint.Style.FILL);
            dp.setColor(alpha(light ? 0xFF9A5B00 : WARN, all));
            dp.setTextSize(text);
            dp.setTextAlign(Paint.Align.CENTER);
            dp.setFakeBoldText(true);
            String t = Doors.text(shown);
            float max = getWidth() * 0.96f, tw = dp.measureText(t);
            if (tw > max) dp.setTextSize(text * max / tw);
            c.drawText(t, getWidth() / 2f, getHeight() - text * 0.45f, dp);
        }

        /** Tür: Scharnier vorne bei (x, y), nach außen geschwenkt; side = 1 für die Fahrerseite. */
        private void door(Canvas c, float x, float y, float l, int side, float a) {
            path.reset();   // heller Einstieg
            path.moveTo(x - 4 * side, y); path.lineTo(x - 4 * side, y - l); path.lineTo(x - 40 * side, y - l + 14); path.lineTo(x - 40 * side, y - 14); path.close();
            dp.setStyle(Paint.Style.FILL);
            dp.setColor(alpha(0xB3FFA51F, a));
            c.drawPath(path, dp);
            c.save();
            c.rotate(58 * side * ease(a), x, y);
            path.reset();
            path.moveTo(x - 12 * side, y + 4); path.quadTo(x + 14 * side, y - 6, x + 14 * side, y - 40);
            path.lineTo(x + 12 * side, y - l + 22); path.quadTo(x + 10 * side, y - l, x - 6 * side, y - l); path.lineTo(x - 14 * side, y - l + 6); path.close();
            dp.setColor(alpha(0xFF24272E, a * 4));
            c.drawPath(path, dp);
            dp.setStyle(Paint.Style.STROKE);
            dp.setStrokeWidth(9);
            dp.setStrokeJoin(Paint.Join.ROUND);
            dp.setColor(alpha(WARN, a * 3));
            c.drawPath(path, dp);
            c.restore();
        }

        /** Haube oder Heckklappe als angehobene Fläche. */
        private void lid(Canvas c, float x0, float x1, float y0, float y1, float a, float b, float t) {
            float e = ease(t);
            y1 = y0 + (y1 - y0) * e; a = x0 + (a - x0) * e; b = x1 + (b - x1) * e;
            path.reset();
            path.moveTo(x0, y0); path.lineTo(x1, y0); path.lineTo(b, y1); path.lineTo(a, y1); path.close();
            dp.setStyle(Paint.Style.FILL);
            dp.setColor(alpha(0x73FFA51F, t));
            c.drawPath(path, dp);
            dp.setStyle(Paint.Style.STROKE);
            dp.setStrokeWidth(9);
            dp.setStrokeJoin(Paint.Join.ROUND);
            dp.setColor(alpha(WARN, t * 3));
            c.drawPath(path, dp);
        }
        private final android.graphics.RectF full = new android.graphics.RectF();

        /** Länge des Autos in Ruhe. */
        private float restLen() {
            if (rest != null) return rest.height();
            return upright() ? Math.min(getHeight() * 0.94f, getWidth() * 0.94f / 0.52f) : Math.min(getWidth() * 0.96f, getHeight() * 0.94f / 0.52f);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            car = null;
            top = null;
            if (w < 8 || h < 8) return;
            if (photo != null) {
                float pw = w * 0.98f, k = Math.min(pw / photo.getWidth(), h * 0.92f / photo.getHeight());
                car = cut ? Bitmap.createScaledBitmap(photo, Math.max(1, Math.round(photo.getWidth() * k)), Math.max(1, Math.round(photo.getHeight() * k)), true)
                    : CarPhoto.cardCrop(photo, (int) pw, (int) Math.min(h * 0.92f, pw * 0.62f), w * 0.045f);
                sh.setShader(new RadialGradient(0, 0, car.getWidth() / 2f, new int[]{light ? 0x60000000 : 0x38A9B8D6, light ? 0x38000000 : 0x22A9B8D6, 0},
                    new float[]{0, 0.7f, 1f}, Shader.TileMode.CLAMP));
                return;
            }
            int len = (int) restLen();
            car = Carbono.carBitmap(getContext(), color, Math.round(len * 0.52f), len);
            sh.setShader(new RadialGradient(0, 0, len / 2f, new int[]{light ? 0x55000000 : 0x40A9B8D6, light ? 0x2E000000 : 0x2AA9B8D6, 0},
                new float[]{0, 0.72f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            boolean was = moving();
            if (Doors.open != 0 || was) {
                boolean go = swing();
                if (Doors.open != 0 || moving()) {
                    drawOpen(c);
                    if (go || Doors.open == 0) postInvalidateDelayed(15);
                    return;
                }
                if (instead != null) { post(new Runnable() { public void run() { doors(); } }); return; }
            }
            if (car == null || car.isRecycled()) return;
            if (photo != null) {
                float x = (getWidth() - car.getWidth()) / 2f, y = (getHeight() - car.getHeight()) / 2f;
                if (cut) {   // Schatten bzw. Lichtschein auf dem Boden
                    c.save();
                    c.translate(getWidth() / 2f, y + car.getHeight() * (light ? 0.93f : 0.86f));
                    c.scale(1.04f, light ? 0.13f : 0.3f);
                    c.drawCircle(0, 0, car.getWidth() / 2f, sh);
                    c.restore();
                }
                c.drawBitmap(car, x, y, p);
                return;
            }
            c.save();
            c.translate(rest != null ? rest.centerX() : getWidth() / 2f, rest != null ? rest.centerY() : getHeight() / 2f);
            c.save();
            if (upright()) c.scale(0.56f, 1.05f); else c.scale(1.05f, 0.56f);
            c.drawCircle(0, car.getHeight() * 0.03f, car.getHeight() / 2f, sh);
            c.restore();
            c.rotate(rot);   // im Bild zeigt die Front nach unten: jetzt nach rechts, zur Karte
            c.drawBitmap(car, -car.getWidth() / 2f, -car.getHeight() / 2f, p);
            c.restore();
        }
    }

    /** Lautsprecher mit + oder −. */
    static final class Volume extends View {
        private final boolean plus;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        Volume(Context c, boolean plus, int color) {
            super(c);
            this.plus = plus;
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override protected void onDraw(Canvas c) {
            float u = Math.min(getWidth(), getHeight()) / 24f;
            if (u <= 0) return;
            c.save();
            c.translate((getWidth() - 24 * u) / 2, (getHeight() - 24 * u) / 2);
            path.reset();
            path.moveTo(2.5f * u, 9 * u); path.lineTo(6.5f * u, 9 * u); path.lineTo(11.5f * u, 4.5f * u);
            path.lineTo(11.5f * u, 19.5f * u); path.lineTo(6.5f * u, 15 * u); path.lineTo(2.5f * u, 15 * u); path.close();
            p.setStyle(Paint.Style.FILL);
            c.drawPath(path, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * u);
            c.drawLine(15.5f * u, 12 * u, 21.5f * u, 12 * u, p);
            if (plus) c.drawLine(18.5f * u, 9 * u, 18.5f * u, 15 * u, p);
            c.restore();
        }
    }
}

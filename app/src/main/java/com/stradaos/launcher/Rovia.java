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
        /** Front nach links statt nach rechts (Arco). */
        boolean toLeft;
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
            if (instead != null) {
                setVisibility(Doors.open != 0 ? VISIBLE : GONE);
                instead.setVisibility(Doors.open != 0 ? INVISIBLE : VISIBLE);
            }
            setContentDescription(Doors.text(Doors.open));
            invalidate();
        }

        private static final int WARN = 0xFFFFA51F;

        /** Auto von oben mit aufgeklappten Türen (Maße im Bild des Autos: 520 × 1000, Front unten, links vom Fahrer = rechts im Bild). */
        private void drawOpen(Canvas c) {
            float text = Math.max(13, getHeight() * 0.085f), room = getHeight() - text * 1.7f;
            float len = Math.min(getWidth() / 1.16f, room / 0.80f), k = len / 1000f;
            if (top == null || top.isRecycled()) top = Carbono.carBitmap(getContext(), color, Math.round(520 * k), Math.round(len));
            if (top == null) return;
            c.save();
            c.translate(getWidth() / 2f, room / 2f);
            c.rotate(toLeft ? 90 : -90);
            c.scale(k, k);
            c.translate(-260, -500);
            int m = Doors.open;
            if ((m & 1 << Doors.TRUNK) != 0) lid(c, 104, 416, 60, -62, 122, 398);
            c.save();
            c.scale(1 / k, 1 / k);
            c.drawBitmap(top, 0, 0, p);
            c.restore();
            if ((m & 1 << Doors.FL) != 0) door(c, 456, 694, 226, 1);
            if ((m & 1 << Doors.RL) != 0) door(c, 455, 466, 176, 1);
            if ((m & 1 << Doors.FR) != 0) door(c, 64, 694, 226, -1);
            if ((m & 1 << Doors.RR) != 0) door(c, 65, 466, 176, -1);
            if ((m & 1 << Doors.HOOD) != 0) lid(c, 104, 416, 768, 950, 132, 388);
            c.restore();
            dp.setStyle(Paint.Style.FILL);
            dp.setColor(light ? 0xFF9A5B00 : WARN);
            dp.setTextSize(text);
            dp.setTextAlign(Paint.Align.CENTER);
            dp.setFakeBoldText(true);
            String t = Doors.text(m);
            float max = getWidth() * 0.96f, tw = dp.measureText(t);
            if (tw > max) dp.setTextSize(text * max / tw);
            c.drawText(t, getWidth() / 2f, getHeight() - text * 0.45f, dp);
        }

        /** Tür: Scharnier vorne bei (x, y), nach außen geschwenkt; side = 1 für die Fahrerseite. */
        private void door(Canvas c, float x, float y, float l, int side) {
            path.reset();   // heller Einstieg
            path.moveTo(x - 4 * side, y); path.lineTo(x - 4 * side, y - l); path.lineTo(x - 40 * side, y - l + 14); path.lineTo(x - 40 * side, y - 14); path.close();
            dp.setStyle(Paint.Style.FILL);
            dp.setColor(0xB3FFA51F);
            c.drawPath(path, dp);
            c.save();
            c.rotate(58 * side, x, y);
            path.reset();
            path.moveTo(x - 12 * side, y + 4); path.quadTo(x + 14 * side, y - 6, x + 14 * side, y - 40);
            path.lineTo(x + 12 * side, y - l + 22); path.quadTo(x + 10 * side, y - l, x - 6 * side, y - l); path.lineTo(x - 14 * side, y - l + 6); path.close();
            dp.setColor(0xFF24272E);
            c.drawPath(path, dp);
            dp.setStyle(Paint.Style.STROKE);
            dp.setStrokeWidth(9);
            dp.setStrokeJoin(Paint.Join.ROUND);
            dp.setColor(WARN);
            c.drawPath(path, dp);
            c.restore();
        }

        /** Haube oder Heckklappe als angehobene Fläche. */
        private void lid(Canvas c, float x0, float x1, float y0, float y1, float a, float b) {
            path.reset();
            path.moveTo(x0, y0); path.lineTo(x1, y0); path.lineTo(b, y1); path.lineTo(a, y1); path.close();
            dp.setStyle(Paint.Style.FILL);
            dp.setColor(0x73FFA51F);
            c.drawPath(path, dp);
            dp.setStyle(Paint.Style.STROKE);
            dp.setStrokeWidth(9);
            dp.setStrokeJoin(Paint.Join.ROUND);
            dp.setColor(WARN);
            c.drawPath(path, dp);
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
            int len = (int) Math.min(w * 0.96f, h * 0.94f / 0.52f);
            car = Carbono.carBitmap(getContext(), color, Math.round(len * 0.52f), len);
            sh.setShader(new RadialGradient(0, 0, len / 2f, new int[]{light ? 0x55000000 : 0x40A9B8D6, light ? 0x2E000000 : 0x2AA9B8D6, 0},
                new float[]{0, 0.72f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            if (Doors.open != 0) { drawOpen(c); return; }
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
            c.translate(getWidth() / 2f, getHeight() / 2f);
            c.save();
            c.scale(1.05f, 0.56f);
            c.drawCircle(0, car.getHeight() * 0.03f, car.getHeight() / 2f, sh);
            c.restore();
            c.rotate(-90);   // im Bild zeigt die Front nach unten: jetzt nach rechts, zur Karte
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

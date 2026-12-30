package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** Bausteine des ROVIA-Themes: das Auto von oben (quer, Front zur Karte) und die Lautstärke-Symbole. */
final class Rovia {
    private Rovia() { }

    /** Eigene Texte: Deutsch oder Englisch, je nach eingestellter Sprache. */
    static String t(String de, String en) { return "de".equals(I18n.lang) ? de : en; }

    static final class Car extends View {
        private final String color;
        private final boolean light;
        private Bitmap car;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG), sh = new Paint(Paint.ANTI_ALIAS_FLAG);

        Car(Context c, String color, boolean light) {
            super(c);
            this.color = color;
            this.light = light;
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            car = null;
            if (w < 8 || h < 8) return;
            int len = (int) Math.min(w * 0.96f, h * 0.94f / 0.52f);
            car = Carbono.carBitmap(getContext(), color, Math.round(len * 0.52f), len);
            sh.setShader(new RadialGradient(0, 0, len / 2f, new int[]{light ? 0x55000000 : 0xAA000000, light ? 0x2E000000 : 0x66000000, 0},
                new float[]{0, 0.72f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas c) {
            if (car == null || car.isRecycled()) return;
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

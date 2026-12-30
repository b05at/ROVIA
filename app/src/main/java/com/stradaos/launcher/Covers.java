package com.stradaos.launcher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.util.HashSet;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Cover aus der Datei oder als Bild im Ordner. Lädt im Hintergrund, zuletzt Angefragtes zuerst (flüssig beim Scrollen). */
final class Covers {
    private Covers() { }

    private static final Handler UI = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> CACHE = new LruCache<String, Bitmap>((int) Math.min(24 << 20, Runtime.getRuntime().maxMemory() / 10)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getRowBytes() * b.getHeight(); }
    };
    private static final HashSet<String> NONE = new HashSet<String>();
    private static final ThreadPoolExecutor POOL = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, new LinkedBlockingDeque<Runnable>() {
        @Override public boolean offer(Runnable r) { while (size() > 40) pollLast(); return offerFirst(r); }
    });

    interface Got { void cover(Bitmap b); }

    /** Titel eines Albums teilen sich ein Cover: ein Schlüssel je Ordner und Album. */
    private static String key(Song s, int px) { return s.folder() + "|" + s.album + "|" + px; }

    static void show(final ImageView v, final Song s, final int px, final Bitmap none) {
        final String k = key(s, px);
        v.setTag(k);
        Bitmap b = CACHE.get(k);
        if (b != null) { v.setImageBitmap(b); return; }
        v.setImageBitmap(none);
        synchronized (NONE) { if (NONE.contains(k)) return; }
        POOL.execute(new Runnable() { public void run() {
            if (!k.equals(v.getTag())) return;      // schon weitergescrollt
            final Bitmap b = load(s, px);
            UI.post(new Runnable() { public void run() { if (b != null && k.equals(v.getTag())) v.setImageBitmap(b); } });
        }});
    }

    static void get(final Song s, final int px, final Got g) {
        Bitmap b = CACHE.get(key(s, px));
        if (b != null) { g.cover(b); return; }
        new Thread(new Runnable() { public void run() {
            final Bitmap b = load(s, px);
            UI.post(new Runnable() { public void run() { g.cover(b); } });
        }}, "Cover").start();
    }

    private static Bitmap load(Song s, int px) {
        String k = key(s, px);
        Bitmap b = CACHE.get(k);
        if (b != null) return b;
        synchronized (NONE) { if (NONE.contains(k)) return null; }
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(s.path);
            byte[] d = r.getEmbeddedPicture();
            if (d != null) b = decode(d, null, px);
        } catch (Throwable ignored) {
        } finally { try { r.release(); } catch (Throwable ignored) { } }
        if (b == null) {
            File dir = new File(s.folder());
            for (String n : new String[]{"cover.jpg", "folder.jpg", "Cover.jpg", "Folder.jpg", "front.jpg", "cover.png", "folder.png", "AlbumArt.jpg"}) {
                File f = new File(dir, n);
                if (f.isFile()) { b = decode(null, f.getPath(), px); if (b != null) break; }
            }
        }
        if (b != null) CACHE.put(k, b);
        else if (new File(s.path).canRead()) synchronized (NONE) { if (NONE.size() > 5000) NONE.clear(); NONE.add(k); }
        return b;
    }

    private static Bitmap decode(byte[] d, String path, int px) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            if (d != null) BitmapFactory.decodeByteArray(d, 0, d.length, o); else BitmapFactory.decodeFile(path, o);
            int min = Math.min(o.outWidth, o.outHeight);
            if (min <= 0) return null;
            o.inJustDecodeBounds = false;
            o.inSampleSize = 1;
            while (min / (o.inSampleSize * 2) >= px) o.inSampleSize *= 2;
            o.inPreferredConfig = px < 200 ? Bitmap.Config.RGB_565 : Bitmap.Config.ARGB_8888;
            Bitmap b = d != null ? BitmapFactory.decodeByteArray(d, 0, d.length, o) : BitmapFactory.decodeFile(path, o);
            if (b == null) return null;
            // quadratisch zuschneiden und genau auf die Größe bringen
            int e = Math.min(b.getWidth(), b.getHeight());
            Bitmap q = Bitmap.createBitmap(b, (b.getWidth() - e) / 2, (b.getHeight() - e) / 2, e, e);
            return e > px ? Bitmap.createScaledBitmap(q, px, px, true) : q;
        } catch (Throwable t) { return null; }
    }
}

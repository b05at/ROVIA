package com.stradaos.launcher;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * Die Musik auf USB-Stick, SD-Karte und im Ordner «Music» des Geräts. Erst kommen in einem Rutsch die Dateinamen (die Liste ist
 * sofort bedienbar), dann im Hintergrund die Tags. Gelesene Tags bleiben gespeichert: Beim nächsten Einstecken ist alles gleich da.
 */
final class Library {
    interface Listener { void onLibrary(); }

    private static Library inst;
    static synchronized Library get(Context c) { if (inst == null) inst = new Library(c.getApplicationContext()); return inst; }

    private static final int MAX = 30000, FORMAT = 1;
    private final Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<Listener>();
    private volatile List<Song> songs = Collections.emptyList();
    private volatile boolean scanning, reading, again;
    private volatile int left;
    private boolean loaded;
    private final HashMap<String, Song> known = new HashMap<String, Song>();   // nur im Lesefaden

    private Library(Context c) { ctx = c; }

    static boolean allowed(Context c) {
        return Build.VERSION.SDK_INT < 23 || c.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    List<Song> songs() { return songs; }
    boolean hasSongs() { return !songs.isEmpty(); }
    boolean scanning() { return scanning; }
    /** Dateien, deren Tags noch fehlen. */
    int left() { return reading ? left : 0; }

    void add(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    void remove(Listener l) { listeners.remove(l); }
    private void tell() {
        ui.post(new Runnable() { public void run() { for (Listener l : new ArrayList<Listener>(listeners)) l.onLibrary(); } });
    }

    /** Ein Stick kam oder ging: gleich und noch einmal etwas später nachsehen (manche Geräte brauchen einen Moment). */
    void changed() {
        scan(true);
        ui.postDelayed(new Runnable() { public void run() { scan(true); } }, 3500);
    }

    synchronized void scan(boolean force) {
        if (scanning) { again |= force; return; }
        if (!force && !songs.isEmpty()) return;
        scanning = true;
        again = false;
        Thread t = new Thread(new Runnable() { public void run() { work(); } }, "Musik");
        t.setPriority(Thread.MIN_PRIORITY + 1);
        t.start();
    }

    static List<File> roots(Context c) {
        List<File> out = new ArrayList<File>(Backup.removable(c));
        for (String d : new String[]{"Music", "Musik"}) {
            File m = new File(Backup.primary(), d);
            if (m.isDirectory()) { boolean twice = false; for (File o : out) twice |= o.equals(m); if (!twice) out.add(m); }
        }
        return out;
    }

    static boolean audio(String n) {
        n = n.toLowerCase(Locale.US);
        return n.endsWith(".mp3") || n.endsWith(".m4a") || n.endsWith(".flac") || n.endsWith(".ogg") || n.endsWith(".wav")
            || n.endsWith(".aac") || n.endsWith(".opus") || n.endsWith(".wma");
    }

    private void work() {
        try {
            if (!loaded) { load(); loaded = true; }
            tell();
            List<Song> found = new ArrayList<Song>();
            for (File r : roots(ctx)) walk(r, found, 0);
            sort(found);
            songs = found;
            scanning = false;
            tell();
            // zweiter Durchgang: Tags
            int open = 0;
            for (Song s : found) if (!s.tagged) open++;
            if (open > 0) {
                left = open;
                reading = true;
                long last = android.os.SystemClock.uptimeMillis();
                for (Song s : found) {
                    if (s.tagged) continue;
                    if (again || songs != found) break;
                    Song c = copy(s);
                    Tags.read(c);
                    synchronized (s) { s.title = c.title; s.artist = c.artist; s.album = c.album; s.track = c.track; s.duration = c.duration; s.tagged = true; }
                    known.put(s.path, s);
                    left--;
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - last > 1500) { last = now; tell(); }
                }
                List<Song> sorted = new ArrayList<Song>(found);
                sort(sorted);
                if (songs == found) songs = sorted;
                reading = false;
                save();
                tell();
            }
        } catch (Throwable e) { Guard.log("Musik einlesen: " + e); }
        finally {
            boolean more;
            synchronized (this) { scanning = false; reading = false; more = again; again = false; }
            if (more) scan(true);
        }
    }

    private static Song copy(Song s) {
        Song c = new Song();
        c.path = s.path; c.title = s.title; c.artist = s.artist; c.album = s.album; c.track = s.track; c.duration = s.duration;
        return c;
    }

    private void walk(File d, List<Song> out, int depth) {
        if (depth > 12 || out.size() >= MAX) return;
        File[] fs = d.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".")) continue;
            if (audio(n)) {
                long size = f.length();
                if (size < 1024 || out.size() >= MAX) continue;
                String p = f.getPath();
                long time = f.lastModified();
                Song s = known.get(p);
                if (s == null || s.size != size || s.time != time) {
                    s = new Song();
                    s.path = p; s.size = size; s.time = time;
                    s.fromName();
                }
                out.add(s);
            } else if (n.indexOf('.') < 0 || f.isDirectory()) {
                if (depth == 0 && ("Android".equals(n) || "LOST.DIR".equals(n) || "System Volume Information".equals(n))) continue;
                if (f.isDirectory()) walk(f, out, depth + 1);
            }
        }
    }

    // ── Reihenfolgen ──

    static java.text.Collator col() { java.text.Collator c = java.text.Collator.getInstance(); c.setStrength(java.text.Collator.PRIMARY); return c; }

    private static void sort(List<Song> l) {
        final java.text.Collator c = col();
        final HashMap<Song, java.text.CollationKey> k = new HashMap<Song, java.text.CollationKey>();   // Schlüssel einmal: schnell bei vielen Titeln
        for (Song s : l) k.put(s, c.getCollationKey(s.title));
        Collections.sort(l, new Comparator<Song>() { public int compare(Song a, Song b) {
            int r = k.get(a).compareTo(k.get(b));
            return r != 0 ? r : a.path.compareTo(b.path);
        }});
    }

    static void sortAlbum(List<Song> l) {
        final HashMap<Song, Integer> n = new HashMap<Song, Integer>();
        for (Song s : l) n.put(s, s.track);
        Collections.sort(l, new Comparator<Song>() { public int compare(Song a, Song b) {
            int f = a.folder().compareToIgnoreCase(b.folder());   // CD 1 vor CD 2
            if (f != 0) return f;
            int x = n.get(a), y = n.get(b);
            return x != y ? (x < y ? -1 : 1) : a.path.compareToIgnoreCase(b.path);
        }});
    }

    Song find(String path) {
        if (path != null) for (Song s : songs) if (s.path.equals(path)) return s;
        return null;
    }

    // ── gespeicherte Tags ──

    private File file() { return new File(ctx.getCacheDir(), "musik.idx"); }

    private void load() {
        DataInputStream in = null;
        try {
            File f = file();
            if (!f.isFile()) return;
            in = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 65536));
            if (in.readInt() != FORMAT) return;
            int n = in.readInt();
            for (int i = 0; i < n; i++) {
                Song s = new Song();
                s.path = in.readUTF(); s.title = in.readUTF(); s.artist = in.readUTF(); s.album = in.readUTF();
                s.track = in.readInt(); s.size = in.readLong(); s.time = in.readLong(); s.duration = in.readLong();
                s.tagged = true;
                known.put(s.path, s);
            }
        } catch (Throwable ignored) {
        } finally { try { if (in != null) in.close(); } catch (Throwable ignored) { } }
    }

    private void save() {
        DataOutputStream out = null;
        try {
            if (known.size() > MAX * 2) { known.clear(); for (Song s : songs) if (s.tagged) known.put(s.path, s); }
            File t = new File(file().getPath() + ".neu");
            out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(t), 65536));
            out.writeInt(FORMAT);
            out.writeInt(known.size());
            for (Song s : known.values()) {
                out.writeUTF(cut(s.path)); out.writeUTF(cut(s.title)); out.writeUTF(cut(s.artist)); out.writeUTF(cut(s.album));
                out.writeInt(s.track); out.writeLong(s.size); out.writeLong(s.time); out.writeLong(s.duration);
            }
            out.close();
            out = null;
            if (!t.renameTo(file())) { file().delete(); t.renameTo(file()); }
        } catch (Throwable e) { Guard.log("Musikliste speichern: " + e); }
        finally { try { if (out != null) out.close(); } catch (Throwable ignored) { } }
    }

    private static String cut(String s) { return s.length() > 4000 ? s.substring(0, 4000) : s; }
}

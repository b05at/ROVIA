package com.stradaos.launcher;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.view.KeyEvent;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Spielt die Musik vom Stick, auch wenn eine andere App vorne ist. Der nächste Titel wird schon vorbereitet, solange der jetzige
 * läuft: Es gibt keine Pause dazwischen. Warteschlange, Titel und Stelle bleiben über das Ausschalten der Zündung erhalten.
 */
public class PlayerService extends Service implements MediaPlayer.OnCompletionListener, MediaPlayer.OnErrorListener, AudioManager.OnAudioFocusChangeListener {
    static final String ORIGIN = "rovia";
    static final String TOGGLE = "at.b05.rovia.TOGGLE", NEXT = "at.b05.rovia.NEXT", PREV = "at.b05.rovia.PREV", RESUME = "at.b05.rovia.RESUME",
        PLAY = "at.b05.rovia.PLAY", PAUSE = "at.b05.rovia.PAUSE", STOP = "at.b05.rovia.STOP";
    static final int OFF = 0, ALL = 1, ONE = 2;
    private static final int NOTE = 7301;
    private static final String CHANNEL = "musik";

    interface Watcher { void onPlayer(PlayerService p); }

    private static PlayerService inst;
    private static final List<Watcher> watchers = new ArrayList<Watcher>();
    private static List<Song> askedList;
    private static int askedAt;

    static PlayerService get() { return inst; }
    static boolean isPlaying() { return inst != null && inst.playing(); }
    static void watch(Watcher w) { if (!watchers.contains(w)) watchers.add(w); if (inst != null) w.onPlayer(inst); }
    static void unwatch(Watcher w) { watchers.remove(w); }

    static void send(Context c, String action) {
        Intent i = new Intent(c, PlayerService.class).setAction(action);
        try { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i); }
        catch (Throwable e) { Guard.log("Player starten: " + e); }
    }

    /** Spielt diese Liste ab diesem Titel. */
    static void play(Context c, List<Song> list, int at) {
        askedList = new ArrayList<Song>(list);
        askedAt = at;
        send(c, PLAY);
    }

    static String action(int key) {
        switch (key) {
            case KeyEvent.KEYCODE_MEDIA_NEXT: return NEXT;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: return PREV;
            case KeyEvent.KEYCODE_MEDIA_PLAY: return RESUME;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: case KeyEvent.KEYCODE_MEDIA_STOP: return PAUSE;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_HEADSETHOOK: return TOGGLE;
            default: return null;
        }
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private AudioManager am;
    private PlayerSession session;
    private MediaPlayer mp, nextMp;
    private int nextAt = -1;
    private List<Song> queue = new ArrayList<Song>();
    private final List<Integer> order = new ArrayList<Integer>();   // Reihenfolge der Titel (gemischt oder nicht)
    private int at = -1;                                            // Stelle in order
    private boolean ready, wantPlay, focus, byFocus, shuffle;
    private int repeat = ALL, errors;
    private long resumeAt;
    private Bitmap cover;
    private Song coverOf;

    // ── Zustand ──

    Song current() { return at >= 0 && at < order.size() ? queue.get(order.get(at)) : null; }
    boolean playing() { try { return mp != null && (ready ? mp.isPlaying() : wantPlay); } catch (Throwable e) { return false; } }
    long duration() { try { if (mp != null && ready) return Math.max(0, mp.getDuration()); } catch (Throwable ignored) { } Song s = current(); return s != null ? s.duration : 0; }
    long position() { try { if (mp != null && ready) return mp.getCurrentPosition(); } catch (Throwable ignored) { } return resumeAt; }
    Bitmap cover() { return current() == coverOf ? cover : null; }
    boolean shuffle() { return shuffle; }
    int repeat() { return repeat; }

    private void tell() {
        if (session != null) try { session.update(); } catch (Throwable ignored) { }
        for (Watcher w : new ArrayList<Watcher>(watchers)) w.onPlayer(this);
        note();
    }

    // ── Dienst ──

    @Override public IBinder onBind(Intent i) { return null; }

    @SuppressWarnings("deprecation")
    @Override public void onCreate() {
        super.onCreate();
        inst = this;
        prefs = getSharedPreferences("player", MODE_PRIVATE);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        shuffle = prefs.getBoolean("shuffle", false);
        repeat = prefs.getInt("repeat", ALL);
        if (Build.VERSION.SDK_INT >= 26) Modern26.channel(this, CHANNEL, Rovia.t("Musik", "Music"));
        if (Build.VERSION.SDK_INT >= 21) try { session = new PlayerSession(this); } catch (Throwable e) { Guard.log("Mediensitzung: " + e); }
        restore();
    }

    @SuppressWarnings("deprecation")
    @Override public int onStartCommand(Intent i, int flags, int id) {
        try { startForeground(NOTE, build()); } catch (Throwable e) { Guard.log("Player im Vordergrund: " + e); }
        String a = i != null ? i.getAction() : null;
        if (PLAY.equals(a) && askedList != null) { setQueue(askedList, askedAt); askedList = null; }
        else if (TOGGLE.equals(a)) { if (playing()) pause(true); else play(); }
        else if (RESUME.equals(a)) play();
        else if (PAUSE.equals(a)) pause(true);
        else if (NEXT.equals(a)) next(true);
        else if (PREV.equals(a)) prev();
        else if (STOP.equals(a)) { pause(true); stopForeground(true); stopSelf(); return START_NOT_STICKY; }
        if (!playing()) { save(); tell(); quiet(); }
        return START_NOT_STICKY;
    }

    /** Pausiert: Benachrichtigung wegwischbar; nach einer Weile gibt der Dienst den Speicher frei. */
    private void quiet() {
        stopForeground(false);
        h.removeCallbacks(idle);
        h.postDelayed(idle, 15 * 60000);
    }
    private final Runnable idle = new Runnable() { public void run() { if (!playing()) { stopForeground(true); stopSelf(); } } };

    @SuppressWarnings("deprecation")
    @Override public void onDestroy() {
        save();
        h.removeCallbacksAndMessages(null);
        free();
        if (focus) am.abandonAudioFocus(this);
        if (session != null) session.end();
        inst = null;
        super.onDestroy();
    }

    // ── Warteschlange ──

    void setQueue(List<Song> l, int start) {
        if (l.isEmpty()) return;
        queue = l;
        start = Math.max(0, Math.min(l.size() - 1, start));
        reorder(start);
        saveQueue();
        errors = 0;
        open(0, true);
    }

    /** order neu: der Titel `first` (Nummer in queue) bleibt der jetzige. */
    private void reorder(int first) {
        order.clear();
        for (int i = 0; i < queue.size(); i++) order.add(i);
        if (shuffle) {
            Collections.shuffle(order, new Random());
            if (first >= 0) { order.remove((Integer) first); order.add(0, first); }
            at = 0;
        } else at = Math.max(0, first);
    }

    void setShuffle(boolean on) {
        shuffle = on;
        prefs.edit().putBoolean("shuffle", on).apply();
        if (!order.isEmpty()) { reorder(at >= 0 ? order.get(at) : 0); prepareNext(); }
        tell();
    }

    void setRepeat(int r) { repeat = r; prefs.edit().putInt("repeat", r).apply(); prepareNext(); tell(); }

    private int after(boolean user) {
        if (order.isEmpty()) return -1;
        if (repeat == ONE && !user) return at;
        if (at + 1 < order.size()) return at + 1;
        return repeat == OFF && !user ? -1 : 0;
    }

    // ── Steuern ──

    void play() {
        byFocus = false;
        if (RadioLink.on()) RadioLink.pause();
        if (current() == null) {
            // noch nie etwas gespielt: einfach alles vom Stick
            final Library lib = Library.get(this);
            if (lib.hasSongs()) setQueue(new ArrayList<Song>(lib.songs()), shuffle ? new Random().nextInt(lib.songs().size()) : 0);
            return;
        }
        if (mp == null) { open(resumeAt, true); return; }
        wantPlay = true;
        if (ready && ask()) { try { mp.start(); } catch (Throwable e) { open(resumeAt, true); return; } }
        started();
    }

    void pause(boolean user) {
        if (user) byFocus = false;
        wantPlay = false;
        try { if (mp != null && ready && mp.isPlaying()) mp.pause(); } catch (Throwable ignored) { }
        resumeAt = position();
        save();
        tell();
        quiet();
    }

    void next(boolean user) {
        int n = after(user);
        if (n < 0) { pause(true); return; }
        at = n;
        open(0, true);
    }

    void prev() {
        if (position() > 4000) { seek(0); if (!playing()) play(); return; }
        if (order.isEmpty()) return;
        at = at > 0 ? at - 1 : order.size() - 1;
        open(0, true);
    }

    void seek(long ms) {
        resumeAt = ms;
        try { if (mp != null && ready) mp.seekTo((int) ms); } catch (Throwable ignored) { }
        tell();
    }

    @SuppressWarnings("deprecation")
    private boolean ask() {
        if (!focus) focus = am.requestAudioFocus(this, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (focus && Build.VERSION.SDK_INT < 21) am.registerMediaButtonEventReceiver(new ComponentName(this, PlayerButtons.class));
        return focus;
    }

    private void started() {
        h.removeCallbacks(idle);
        try { startForeground(NOTE, build()); } catch (Throwable ignored) { }
        h.removeCallbacks(keep);
        h.postDelayed(keep, 10000);
        tell();
    }

    /** Alle 10 s die Stelle merken: Im Auto geht der Strom ohne Vorwarnung weg. */
    private final Runnable keep = new Runnable() { public void run() { if (playing()) { save(); h.postDelayed(this, 10000); } } };

    // ── MediaPlayer ──

    @SuppressWarnings("deprecation")
    private MediaPlayer fresh(Song s) throws java.io.IOException {
        MediaPlayer m = new MediaPlayer();
        m.setAudioStreamType(AudioManager.STREAM_MUSIC);
        try { m.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK); } catch (Throwable ignored) { }
        try { m.setDataSource(s.path); } catch (java.io.IOException e) { m.release(); throw e; } catch (RuntimeException e) { m.release(); throw e; }
        return m;
    }

    private void free() {
        for (MediaPlayer m : new MediaPlayer[]{mp, nextMp}) if (m != null) try { m.setOnCompletionListener(null); m.setOnErrorListener(null); m.reset(); m.release(); } catch (Throwable ignored) { }
        mp = nextMp = null;
        nextAt = -1;
        ready = false;
    }

    private void open(final long from, final boolean start) {
        free();
        Song s = current();
        if (s == null) return;
        resumeAt = from;
        wantPlay = start;
        try {
            final MediaPlayer m = fresh(s);
            mp = m;
            m.setOnCompletionListener(this);
            m.setOnErrorListener(this);
            m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() { public void onPrepared(MediaPlayer x) {
                if (x != mp) return;
                ready = true;
                errors = 0;
                if (from > 0 && from < x.getDuration() - 3000) x.seekTo((int) from);
                if (wantPlay && ask()) x.start(); else wantPlay = false;
                if (playing()) started(); else tell();
                prepareNext();
            }});
            m.prepareAsync();
            loadCover();
            save();
            tell();
        } catch (Throwable e) { failed("" + e); }
    }

    /** Der nächste Titel wartet fertig vorbereitet: Übergang ohne Lücke. */
    private void prepareNext() {
        if (mp == null || !ready) return;
        if (nextMp != null) { try { mp.setNextMediaPlayer(null); } catch (Throwable ignored) { } try { nextMp.release(); } catch (Throwable ignored) { } nextMp = null; nextAt = -1; }
        final int n = after(false);
        if (n < 0) return;
        try {
            final MediaPlayer m = fresh(queue.get(order.get(n)));
            nextMp = m;
            nextAt = n;
            m.setOnErrorListener(new MediaPlayer.OnErrorListener() { public boolean onError(MediaPlayer x, int a, int b) {
                if (x == nextMp) { try { mp.setNextMediaPlayer(null); } catch (Throwable ignored) { } x.release(); nextMp = null; nextAt = -1; }
                return true;
            }});
            m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() { public void onPrepared(MediaPlayer x) {
                if (x != nextMp || mp == null) return;
                try { mp.setNextMediaPlayer(x); } catch (Throwable e) { x.release(); nextMp = null; nextAt = -1; }
            }});
            m.prepareAsync();
        } catch (Throwable e) { nextMp = null; nextAt = -1; }
    }

    @Override public void onCompletion(MediaPlayer m) {
        if (m != mp) return;
        boolean gapless = false;
        try { gapless = nextMp != null && nextMp.isPlaying(); } catch (Throwable ignored) { }
        if (gapless) {
            at = nextAt;
            mp = nextMp;
            nextMp = null;
            nextAt = -1;
            ready = true;
            resumeAt = 0;
            mp.setOnCompletionListener(this);
            mp.setOnErrorListener(this);
            try { m.release(); } catch (Throwable ignored) { }
            loadCover();
            save();
            tell();
            prepareNext();
        } else next(false);
    }

    @Override public boolean onError(MediaPlayer m, int what, int extra) {
        if (m == mp) failed(what + "/" + extra);
        return true;
    }

    /** Kaputte Datei: weiter zur nächsten. Ist der Stick weg, anhalten und die Stelle behalten. */
    private void failed(String why) {
        Song s = current();
        Guard.log("Player: " + (s != null ? s.file() : "?") + ": " + why);
        boolean gone = s != null && !new File(s.path).exists();
        long keepAt = resumeAt;
        free();
        wantPlay = false;
        resumeAt = keepAt;
        if (!gone && ++errors < 8 && order.size() > 1) { h.post(new Runnable() { public void run() { next(true); } }); return; }
        tell();
        quiet();
    }

    private void loadCover() {
        final Song s = current();
        if (s == null || s == coverOf) return;
        cover = null;
        coverOf = s;
        Covers.get(s, 480, new Covers.Got() { public void cover(Bitmap b) {
            if (coverOf != s || inst == null || b == null) return;
            cover = b;
            tell();
        }});
    }

    @Override public void onAudioFocusChange(int c) {
        if (c == AudioManager.AUDIOFOCUS_LOSS) { focus = false; if (playing()) pause(false); byFocus = false; }
        else if (c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) { if (playing()) { pause(false); byFocus = true; } }
        else if (c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) vol(0.3f);   // Ansage der Navigation
        else if (c == AudioManager.AUDIOFOCUS_GAIN) { focus = true; vol(1f); if (byFocus) play(); }
    }

    private void vol(float v) { try { if (mp != null) mp.setVolume(v, v); } catch (Throwable ignored) { } }

    // ── merken ──

    private void save() {
        Song s = current();
        if (s == null) return;
        prefs.edit().putString("path", s.path).putLong("pos", position()).apply();
    }

    private void saveQueue() {
        StringBuilder b = new StringBuilder();
        for (Song s : queue) { if (b.length() > 1500000) break; b.append(s.path).append('\n'); }
        final String t = b.toString();
        final File f = new File(getFilesDir(), "warteschlange.txt");
        new Thread(new Runnable() { public void run() {
            try { java.io.FileOutputStream o = new java.io.FileOutputStream(f); o.write(t.getBytes("UTF-8")); o.close(); } catch (Throwable ignored) { }
        }}, "Warteschlange").start();
    }

    private void restore() {
        String path = prefs.getString("path", null);
        if (path == null) return;
        try {
            java.util.HashMap<String, Song> have = new java.util.HashMap<String, Song>();
            for (Song s : Library.get(this).songs()) have.put(s.path, s);
            List<Song> l = new ArrayList<Song>();
            int cur = -1;
            for (String p : new String(Backup.readAll(new java.io.FileInputStream(new File(getFilesDir(), "warteschlange.txt"))), "UTF-8").split("\n")) {
                if (p.length() == 0) continue;
                Song s = have.get(p);
                if (s == null) { s = new Song(); s.path = p; s.fromName(); }
                if (p.equals(path)) { cur = l.size(); if (!s.tagged && new File(p).canRead()) Tags.read(s); }
                l.add(s);
            }
            if (cur < 0) return;
            queue = l;
            reorder(cur);
            resumeAt = prefs.getLong("pos", 0);
            loadCover();
        } catch (Throwable ignored) { }
    }

    // ── Benachrichtigung ──

    private void note() {
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTE, build()); } catch (Throwable ignored) { }
    }

    private PendingIntent cmd(String a, int n) {
        Intent i = new Intent(this, PlayerService.class).setAction(a);
        int f = Build.VERSION.SDK_INT >= 23 ? 0x04000000 : 0;   // FLAG_IMMUTABLE
        return Build.VERSION.SDK_INT >= 26 ? Modern26.service(this, n, i, f) : PendingIntent.getService(this, n, i, f);
    }

    @SuppressWarnings("deprecation")
    private Notification build() {
        Song s = current();
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? Modern26.builder(this, CHANNEL) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(s != null ? s.title : "ROVIA")
            .setContentText(s != null ? s.artist : "")
            .setWhen(0)
            .setOngoing(playing())
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, PlayerActivity.class), Build.VERSION.SDK_INT >= 23 ? 0x04000000 : 0));
        if (cover() != null) b.setLargeIcon(cover());
        b.addAction(android.R.drawable.ic_media_previous, Rovia.t("Zurück", "Previous"), cmd(PREV, 1));
        b.addAction(playing() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play, playing() ? "Pause" : "Play", cmd(TOGGLE, 2));
        b.addAction(android.R.drawable.ic_media_next, Rovia.t("Weiter", "Next"), cmd(NEXT, 3));
        if (session != null) session.style(b);
        return b.build();
    }

    /** Aufrufe ab Android 8 getrennt, damit ältere Geräte die Klasse nicht prüfen müssen. */
    @android.annotation.TargetApi(26)
    private static final class Modern26 {
        static void channel(Context c, String id, String name) {
            android.app.NotificationChannel ch = new android.app.NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            ((NotificationManager) c.getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
        static Notification.Builder builder(Context c, String id) { return new Notification.Builder(c, id); }
        static PendingIntent service(Context c, int n, Intent i, int f) { return PendingIntent.getForegroundService(c, n, i, f); }
    }
}

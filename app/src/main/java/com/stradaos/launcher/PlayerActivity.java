package com.stradaos.launcher;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;

/** Der MP3-Player: links, was läuft; rechts Titel, Alben, Interpreten und Ordner vom USB-Stick mit Suche. */
public class PlayerActivity extends Page implements Library.Listener, PlayerService.Watcher {
    private static final int SONGS = 0, ALBUMS = 1, ARTISTS = 2, FOLDERS = 3;

    private final Handler h = new Handler();
    private Library lib;
    private int tab;
    private String query = "";
    private Group open;              // geöffnetes Album oder geöffneter Interpret
    private String folder;           // geöffneter Ordner (null = oberste Ebene)
    private List<Object> items = new ArrayList<Object>();
    private boolean grid;

    private BaseAdapter adapter;
    private LinearLayout tabs, crumb;
    private FrameLayout content;
    private AbsListView listView;
    private TextView title, artist, pos, dur, info;
    private ImageView cover, playIc, repIc;
    private Mode shufBtn, repBtn;
    private Seek seek;
    private Bitmap noCover;
    private Song shown;

    /** Album oder Interpret. */
    private static final class Group {
        String name, sub;
        final List<Song> songs = new ArrayList<Song>();
        boolean album;
    }
    private static final class Dir { String path, name; int count; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        lib = Library.get(this);
        tab = getSharedPreferences("player", 0).getInt("tab", SONGS);
        if (!Library.allowed(this) && Build.VERSION.SDK_INT >= 23) requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE}, 1);
    }

    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { if (Library.allowed(this)) lib.scan(true); rebuild(); }

    @Override protected void onStart() {
        super.onStart();
        lib.add(this);
        PlayerService.watch(this);
        if (Library.allowed(this)) lib.scan(true);
        h.post(tick);
    }
    @Override protected void onStop() { super.onStop(); lib.remove(this); PlayerService.unwatch(this); h.removeCallbacks(tick); }

    @Override public void onBackPressed() {
        if (open != null) { open = null; fill(); return; }
        if (tab == FOLDERS && folder != null) { up(); return; }
        if (query.length() > 0) { query = ""; rebuild(); return; }
        super.onBackPressed();
    }

    private final Runnable tick = new Runnable() { public void run() { time(); h.postDelayed(this, 500); } };

    @Override public void onLibrary() { fill(); }

    // ── Aufbau ──

    @Override void build(int w, int hh) {
        noCover = Cristal.sunset(200, accent);
        LinearLayout page = wide ? row() : col();
        page.setGravity(Gravity.TOP);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));
        View now = wide ? nowWide() : null;
        if (now != null) page.addView(now, lp(348, -1));
        LinearLayout right = col();
        right.setPadding(dp(wide ? 8 : 14), dp(12), dp(14), 0);
        page.addView(right, wide ? grow(true) : grow(false));
        if (!wide) right.addView(head(Rovia.t("Musik", "Music")), lp(-1, 52));

        LinearLayout bar = row();
        tabs = row();
        String[] nm = {Rovia.t("Titel", "Songs"), Rovia.t("Alben", "Albums"), Rovia.t("Interpreten", "Artists"), Rovia.t("Ordner", "Folders")};
        for (int i = 0; i < 4; i++) {
            final int k = i;
            TextView t = label(nm[i], 16, text, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(15), 0, dp(15), 0);
            t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { tab = k; open = null; folder = null; getSharedPreferences("player", 0).edit().putInt("tab", k).apply(); fill(); } });
            tabs.addView(t, lp(-2, 44));
        }
        bar.addView(tabs);
        if (wide) { bar.addView(search(), searchLp()); right.addView(bar, lp(-1, 50)); }
        else { right.addView(bar, lp(-1, 50)); LinearLayout.LayoutParams p = lp(-1, 46); p.topMargin = dp(6); right.addView(search(), p); }

        crumb = row();
        right.addView(crumb, lp(-1, -2));
        info = label("", 13, muted, false);
        info.setPadding(dp(8), dp(8), 0, dp(4));
        right.addView(info, lp(-1, -2));
        content = new FrameLayout(this);
        right.addView(content, grow(false));
        if (!wide) page.addView(nowTall(), lp(-1, 210));
        listView = null;
        shown = null;
        fill();
        PlayerService p = PlayerService.get();
        if (p != null) onPlayer(p); else idle();
    }

    private LinearLayout.LayoutParams searchLp() { LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1f); p.leftMargin = dp(8); return p; }

    private View search() {
        final EditText e = new EditText(this);
        e.setText(query);
        e.setHint(Rovia.t("Suchen", "Search"));
        e.setHintTextColor(muted);
        e.setTextColor(text);
        e.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16 * s);
        e.setSingleLine(true);
        e.setBackgroundDrawable(round(soft, 22));
        e.setPadding(dp(18), 0, dp(18), 0);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            public void onTextChanged(CharSequence c, int a, int b, int d) { }
            public void afterTextChanged(Editable t) { String q = t.toString().trim(); if (!q.equals(query)) { query = q; open = null; h.removeCallbacks(filter); h.postDelayed(filter, 120); } }
        });
        root.setFocusableInTouchMode(true);   // die Tastatur soll nicht von selbst aufgehen
        root.requestFocus();
        return e;
    }
    private final Runnable filter = new Runnable() { public void run() { fill(); } };

    private View nowWide() {
        LinearLayout c = col();
        c.setPadding(dp(16), dp(12), dp(16), dp(16));
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(head(Rovia.t("Musik", "Music")), lp(-1, 48));
        cover = new ImageView(this);
        LinearLayout.LayoutParams p = lp(236, 236);
        p.topMargin = dp(10);
        c.addView(cover, p);
        title = label("", 21, text, true);
        title.setGravity(Gravity.CENTER);
        p = lp(-1, 28); p.topMargin = dp(16);
        c.addView(title, p);
        artist = label("", 15, muted, false);
        artist.setGravity(Gravity.CENTER);
        c.addView(artist, lp(-1, 22));
        c.addView(new View(this), grow(false));
        c.addView(seekRow(), lp(-1, 46));
        c.addView(controls(76), lp(-1, 80));
        return c;
    }

    private View nowTall() {
        LinearLayout c = col();
        c.setBackgroundColor(card);
        c.setPadding(dp(16), dp(12), dp(16), dp(10));
        LinearLayout r = row();
        cover = new ImageView(this);
        r.addView(cover, lp(64, 64));
        LinearLayout t = col();
        t.setPadding(dp(14), 0, 0, 0);
        title = label("", 19, text, true);
        artist = label("", 15, muted, false);
        artist.setPadding(0, dp(5), 0, 0);
        t.addView(title); t.addView(artist);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        c.addView(r, lp(-1, 66));
        c.addView(seekRow(), lp(-1, 40));
        c.addView(controls(72), lp(-1, 76));
        return c;
    }

    private View seekRow() {
        LinearLayout r = row();
        pos = label("0:00", 13, muted, false);
        dur = label("", 13, muted, false);
        dur.setGravity(Gravity.RIGHT);
        seek = new Seek();
        r.addView(pos, lp(46, -2));
        r.addView(seek, new LinearLayout.LayoutParams(0, dp(40), 1f));
        r.addView(dur, lp(46, -2));
        return r;
    }

    private View controls(float big) {
        LinearLayout r = row();
        r.setGravity(Gravity.CENTER);
        shufBtn = new Mode(true); repBtn = new Mode(false);
        playIc = icon("play_arrow", 0xFFFFFFFF);
        r.addView(button(shufBtn, 48, 24, 0, Rovia.t("Zufällig", "Shuffle"), new View.OnClickListener() { public void onClick(View v) {
            PlayerService p = PlayerService.get();
            if (p != null) p.setShuffle(!p.shuffle());
            else { android.content.SharedPreferences sp = getSharedPreferences("player", 0); sp.edit().putBoolean("shuffle", !sp.getBoolean("shuffle", false)).apply(); idle(); }
        } }), lp(48, 48));
        r.addView(button(icon("skip_previous", text), 60, 36, 0, Rovia.t("Zurück", "Previous"), cmd(PlayerService.PREV)), lp(60, 60));
        LinearLayout.LayoutParams m = lp(big, big);
        m.leftMargin = m.rightMargin = dp(8);
        r.addView(button(playIc, big, big * 0.56f, accent, "Play / Pause", cmd(PlayerService.TOGGLE)), m);
        r.addView(button(icon("skip_next", text), 60, 36, 0, Rovia.t("Weiter", "Next"), cmd(PlayerService.NEXT)), lp(60, 60));
        r.addView(button(repBtn, 48, 24, 0, Rovia.t("Wiederholen", "Repeat"), new View.OnClickListener() { public void onClick(View v) {
            PlayerService p = PlayerService.get();
            if (p != null) p.setRepeat((p.repeat() + 1) % 3);
        } }), lp(48, 48));
        return r;
    }

    private View.OnClickListener cmd(final String a) { return new View.OnClickListener() { public void onClick(View v) { PlayerService.send(PlayerActivity.this, a); } }; }

    // ── was läuft ──

    private void idle() {
        if (title == null) return;
        title.setText(Rovia.t("Nichts läuft", "Nothing playing"));
        artist.setText(Rovia.t("Tippe auf einen Titel", "Tap a song"));
        cover.setImageBitmap(rounded(noCover, dp(wide ? 236 : 64)));
        android.content.SharedPreferences sp = getSharedPreferences("player", 0);
        shufBtn.set(sp.getBoolean("shuffle", false) ? 1 : 0);
        repBtn.set(sp.getInt("repeat", PlayerService.ALL));
    }

    @Override public void onPlayer(PlayerService p) {
        if (title == null) return;
        Song so = p.current();
        if (so == null) { idle(); return; }
        title.setText(so.title);
        artist.setText(so.artist.length() > 0 && so.album.length() > 0 ? so.artist + " · " + so.album : so.artist + so.album);
        cover.setImageBitmap(rounded(p.cover() != null ? p.cover() : noCover, dp(wide ? 236 : 64)));
        setIcon(playIc, p.playing() ? "pause" : "play_arrow");
        shufBtn.set(p.shuffle() ? 1 : 0);
        repBtn.set(p.repeat());
        if (shown != so) { shown = so; if (adapter != null) adapter.notifyDataSetChanged(); }
        time();
    }

    private void time() {
        PlayerService p = PlayerService.get();
        if (p == null || seek == null || p.current() == null) return;
        long d = p.duration();
        if (!seek.drag) { pos.setText(time(p.position())); seek.set(d > 0 ? p.position() / (float) d : 0); }
        dur.setText(d > 0 ? time(d) : "");
    }

    private Bitmap lastSrc, lastOut;
    private Bitmap rounded(Bitmap b, int px) {
        if (b == lastSrc && lastOut != null && lastOut.getWidth() == px) return lastOut;
        lastSrc = b;
        return lastOut = round(b, px, 18 * s);
    }
    private static Bitmap round(Bitmap b, int px, float r) {
        Bitmap o = Bitmap.createBitmap(Math.max(1, px), Math.max(1, px), Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        android.graphics.BitmapShader sh = new android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP);
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(px / (float) b.getWidth(), px / (float) b.getHeight());
        sh.setLocalMatrix(m);
        p.setShader(sh);
        new Canvas(o).drawRoundRect(new RectF(0, 0, px, px), r, r, p);
        return o;
    }

    // ── Listen ──

    private static String norm(String s) { return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(java.util.Locale.ROOT); }

    private void fill() {
        if (content == null) return;
        for (int i = 0; i < 4; i++) {
            TextView t = (TextView) tabs.getChildAt(i);
            boolean on = i == tab;
            t.setBackgroundDrawable(on ? round(soft, 22) : null);
            t.setTextColor(on ? text : muted);
        }
        List<Song> all = lib.songs();
        if (query.length() > 0) {
            String[] ws = norm(query).split("\\s+");
            List<Song> f = new ArrayList<Song>();
            for (Song x : all) {
                String hay = norm(x.title + " " + x.artist + " " + x.album + " " + x.file());
                boolean ok = true;
                for (String w : ws) if (!hay.contains(w)) { ok = false; break; }
                if (ok) f.add(x);
            }
            all = f;
        }
        List<Object> out = new ArrayList<Object>();
        boolean g = false;
        crumb.removeAllViews();
        if (open != null) {
            // nach dem Einlesen neuer Tags die Gruppe aus der neuen Liste holen
            for (Group x : groups(all, open.album)) if (x.name.equals(open.name)) { open = x; break; }
            crumb(open.name, open.songs);
            out.addAll(open.songs);
        } else if (tab == SONGS) out.addAll(all);
        else if (tab == FOLDERS) folders(all, out);
        else { g = tab == ALBUMS; out.addAll(groups(all, g)); }
        items = out;
        if (listView == null || g != grid) {
            grid = g;
            content.removeAllViews();
            adapter = new Rows();
            if (g) {
                GridView v = new GridView(this);
                v.setNumColumns(wide ? Math.max(3, (int) ((root.getWidth() / s - 380) / 160)) : 3);
                v.setVerticalSpacing(dp(10));
                v.setAdapter(adapter);
                listView = v;
            } else {
                ListView v = new ListView(this);
                v.setDivider(null);
                v.setFastScrollEnabled(true);
                v.setAdapter(adapter);
                listView = v;
            }
            listView.setSelector(new android.graphics.drawable.ColorDrawable(0));
            listView.setClipToPadding(false);
            listView.setPadding(0, 0, 0, dp(12));
            content.addView(listView, new FrameLayout.LayoutParams(-1, -1));
        } else adapter.notifyDataSetChanged();
        int n = lib.songs().size();
        String st = n + Rovia.t(" Titel", " songs");
        if (lib.left() > 0) st += " · " + Rovia.t("lese noch ", "reading ") + lib.left();
        info.setText(!Library.allowed(this) ? Rovia.t("Bitte den Zugriff auf Dateien erlauben", "Please allow file access")
            : n > 0 ? st : lib.scanning() ? Rovia.t("Suche Musik …", "Looking for music …") : Rovia.t("Keine Musik gefunden. Steck einen USB-Stick mit MP3s ein.", "No music found. Plug in a USB stick with MP3s."));
        h.removeCallbacks(later);
        if (n == 0 && lib.scanning()) h.postDelayed(later, 700);
    }
    private final Runnable later = new Runnable() { public void run() { fill(); } };

    private void crumb(String name, final List<Song> songs) {
        crumb.addView(button(icon("arrow_back", text), 44, 24, 0, Rovia.t("Zurück", "Back"), new View.OnClickListener() { public void onClick(View v) { onBackPressed(); } }), lp(44, 48));
        TextView t = label(name, 18, text, true);
        t.setPadding(dp(8), 0, 0, 0);
        crumb.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!songs.isEmpty()) crumb.addView(button(icon("play_arrow", 0xFFFFFFFF), 44, 28, accent, Rovia.t("Alle abspielen", "Play all"), new View.OnClickListener() { public void onClick(View v) {
            PlayerService p = PlayerService.get();
            boolean sh = p != null ? p.shuffle() : getSharedPreferences("player", 0).getBoolean("shuffle", false);
            PlayerService.play(PlayerActivity.this, songs, sh ? new java.util.Random().nextInt(songs.size()) : 0);
        } }), lp(44, 44));
    }

    private static List<Group> groups(List<Song> all, boolean album) {
        LinkedHashMap<String, Group> m = new LinkedHashMap<String, Group>();
        for (Song x : all) {
            String n = album ? x.album : x.artist;
            if (n.length() == 0) n = album ? Rovia.t("Ohne Album", "No album") : Rovia.t("Unbekannt", "Unknown");
            Group g = m.get(n.toLowerCase(java.util.Locale.ROOT));
            if (g == null) { g = new Group(); g.name = n; g.album = album; m.put(n.toLowerCase(java.util.Locale.ROOT), g); }
            g.songs.add(x);
        }
        List<Group> l = new ArrayList<Group>(m.values());
        for (Group g : l) {
            if (album) {
                Library.sortAlbum(g.songs);
                String a = g.songs.get(0).artist;
                for (Song x : g.songs) if (!x.artist.equalsIgnoreCase(a)) { a = Rovia.t("Verschiedene", "Various"); break; }
                g.sub = a;
            } else g.sub = g.songs.size() + Rovia.t(" Titel", " songs");
        }
        final java.text.Collator c = Library.col();
        Collections.sort(l, new Comparator<Group>() { public int compare(Group a, Group b) { return c.compare(a.name, b.name); } });
        return l;
    }

    /** Oberste Ebene: der gemeinsame Anfang aller Pfade, damit man nicht durch leere Ordner tippen muss. */
    private static String top(List<Song> all) {
        String t = null;
        for (Song x : all) {
            String f = x.folder();
            if (t == null) { t = f; continue; }
            while (!(f + "/").startsWith(t + "/")) { int i = t.lastIndexOf('/'); if (i <= 0) return ""; t = t.substring(0, i); }
        }
        return t == null ? "" : t;
    }

    private void folders(List<Song> all, List<Object> out) {
        String base = top(lib.songs());
        String at = folder != null ? folder : base;
        LinkedHashMap<String, Dir> ds = new LinkedHashMap<String, Dir>();
        List<Song> here = new ArrayList<Song>(), below = new ArrayList<Song>();
        for (Song x : all) {
            String f = x.folder();
            if (f.equals(at)) { here.add(x); below.add(x); continue; }
            if (!f.startsWith(at + "/")) continue;
            below.add(x);
            String rest = f.substring(at.length() + 1);
            int i = rest.indexOf('/');
            String n = i > 0 ? rest.substring(0, i) : rest;
            Dir d = ds.get(n);
            if (d == null) { d = new Dir(); d.name = n; d.path = at + "/" + n; ds.put(n, d); }
            d.count++;
        }
        List<Dir> dl = new ArrayList<Dir>(ds.values());
        Collections.sort(dl, new Comparator<Dir>() { public int compare(Dir a, Dir b) { return a.name.compareToIgnoreCase(b.name); } });
        Collections.sort(here, new Comparator<Song>() { public int compare(Song a, Song b) { return a.path.compareToIgnoreCase(b.path); } });
        if (folder != null) { Library.sortAlbum(below); crumb(folder.substring(folder.lastIndexOf('/') + 1), below); }
        out.addAll(dl);
        out.addAll(here);
    }

    private void up() {
        String base = top(lib.songs());
        int i = folder.lastIndexOf('/');
        String p = i > 0 ? folder.substring(0, i) : "";
        folder = p.length() <= base.length() ? null : p;
        fill();
    }

    private void tap(Object o) {
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(root.getWindowToken(), 0);
        if (o instanceof Group) { open = (Group) o; listView = null; fill(); return; }
        if (o instanceof Dir) { folder = ((Dir) o).path; listView = null; fill(); return; }
        List<Song> l = new ArrayList<Song>();
        for (Object x : items) if (x instanceof Song) l.add((Song) x);
        PlayerService.play(this, l, l.indexOf(o));
    }

    private static final class Cell { View box; TextView a, b, c; ImageView im; }

    private final class Rows extends BaseAdapter implements android.widget.SectionIndexer {
        public int getCount() { return items.size(); }
        public Object getItem(int i) { return items.get(i); }
        public long getItemId(int i) { return i; }
        // Buchstabe am Schnellroller
        public Object[] getSections() {
            Object[] o = new Object[26];
            for (int i = 0; i < 26; i++) o[i] = String.valueOf((char) ('A' + i));
            return o;
        }
        private int letter(int i) {
            Object o = items.get(i);
            String n = norm(o instanceof Song ? ((Song) o).title : o instanceof Group ? ((Group) o).name : ((Dir) o).name);
            char c = n.length() > 0 ? n.charAt(0) : 'a';
            return c < 'a' ? 0 : Math.min(25, c - 'a');
        }
        public int getSectionForPosition(int i) { return i >= 0 && i < items.size() ? letter(i) : 0; }
        public int getPositionForSection(int s) { for (int i = 0; i < items.size(); i++) if (letter(i) >= s) return i; return Math.max(0, items.size() - 1); }

        public View getView(int i, View v, ViewGroup parent) {
            final Object o = items.get(i);
            Cell c;
            if (v == null) { c = grid ? tile() : line(); v = c.box; v.setTag(c); } else c = (Cell) v.getTag();
            boolean now = false;
            if (o instanceof Song) {
                Song x = (Song) o;
                now = shown != null && shown.path.equals(x.path);
                c.a.setText(x.title);
                c.b.setText(x.artist.length() > 0 && x.album.length() > 0 && open == null ? x.artist + " · " + x.album : x.artist.length() > 0 ? x.artist : x.album);
                c.c.setText(x.duration > 0 ? time(x.duration) : "");
                c.im.setColorFilter(null);
                Covers.show(c.im, x, dp(48), noCover);
            } else if (o instanceof Group) {
                Group g = (Group) o;
                c.a.setText(g.name); c.b.setText(g.sub); c.c.setText("");
                c.im.setColorFilter(null);
                Covers.show(c.im, g.songs.get(0), dp(grid ? 140 : 48), noCover);
            } else {
                Dir d = (Dir) o;
                c.a.setText(d.name); c.b.setText(d.count + Rovia.t(" Titel", " songs")); c.c.setText("");
                c.im.setTag(null);
                setIcon(c.im, "folder");
                c.im.setColorFilter(muted);
            }
            c.a.setTextColor(now ? accent : text);
            c.box.setOnClickListener(new View.OnClickListener() { public void onClick(View q) { tap(o); } });
            return v;
        }

        private Cell line() {
            Cell c = new Cell();
            LinearLayout r = row();
            r.setPadding(dp(8), 0, dp(26), 0);
            r.setBackgroundDrawable(press(0, 12));
            r.setLayoutParams(new AbsListView.LayoutParams(-1, dp(62)));
            c.im = new ImageView(PlayerActivity.this);
            r.addView(c.im, lp(48, 48));
            LinearLayout t = col();
            t.setPadding(dp(14), 0, dp(10), 0);
            c.a = label("", 17, text, true);
            c.b = label("", 14, muted, false);
            c.b.setPadding(0, dp(4), 0, 0);
            t.addView(c.a); t.addView(c.b);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            c.c = label("", 14, muted, false);
            r.addView(c.c);
            c.box = r;
            return c;
        }

        private Cell tile() {
            Cell c = new Cell();
            LinearLayout r = col();
            r.setGravity(Gravity.CENTER_HORIZONTAL);
            r.setPadding(dp(6), dp(8), dp(6), dp(8));
            r.setBackgroundDrawable(press(0, 14));
            c.im = new ImageView(PlayerActivity.this);
            r.addView(c.im, lp(140, 140));
            c.a = label("", 15, text, true);
            c.b = label("", 13, muted, false);
            c.a.setPadding(dp(2), dp(8), dp(2), 0);
            c.b.setPadding(dp(2), dp(3), dp(2), 0);
            r.addView(c.a, lp(140, -2)); r.addView(c.b, lp(140, -2));
            c.c = label("", 1, muted, false);
            c.box = r;
            return c;
        }
    }

    // ── Zeichnungen ──

    /** Zufällig und Wiederholen: an = Akzentfarbe und ein Punkt darunter (nicht nur Farbe). */
    private final class Mode extends View {
        private final boolean shuffle;
        private int v;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path q = new Path();
        Mode(boolean shuffle) { super(PlayerActivity.this); this.shuffle = shuffle; }
        void set(int x) { v = x; invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float u = getWidth() / 24f;
            p.setColor(v > 0 ? accent : muted);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * u);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            q.reset();
            if (shuffle) {
                q.moveTo(3 * u, 6 * u); q.lineTo(7 * u, 6 * u); q.lineTo(16 * u, 16 * u); q.lineTo(20.5f * u, 16 * u);
                q.moveTo(3 * u, 16 * u); q.lineTo(7 * u, 16 * u); q.lineTo(9.6f * u, 13.1f * u);
                q.moveTo(13.4f * u, 8.9f * u); q.lineTo(16 * u, 6 * u); q.lineTo(20.5f * u, 6 * u);
                q.moveTo(18 * u, 3.4f * u); q.lineTo(20.6f * u, 6 * u); q.lineTo(18 * u, 8.6f * u);
                q.moveTo(18 * u, 13.4f * u); q.lineTo(20.6f * u, 16 * u); q.lineTo(18 * u, 18.6f * u);
            } else {
                q.moveTo(4 * u, 10 * u); q.lineTo(4 * u, 6 * u); q.lineTo(19.5f * u, 6 * u);
                q.moveTo(17 * u, 3.4f * u); q.lineTo(19.8f * u, 6 * u); q.lineTo(17 * u, 8.6f * u);
                q.moveTo(20 * u, 12 * u); q.lineTo(20 * u, 16 * u); q.lineTo(4.5f * u, 16 * u);
                q.moveTo(7 * u, 13.4f * u); q.lineTo(4.2f * u, 16 * u); q.lineTo(7 * u, 18.6f * u);
            }
            c.drawPath(q, p);
            p.setStyle(Paint.Style.FILL);
            if (!shuffle && v == PlayerService.ONE) {
                p.setTextSize(9 * u);
                p.setTextAlign(Paint.Align.CENTER);
                p.setFakeBoldText(true);
                c.drawText("1", 12 * u, 14.2f * u, p);
            }
            if (v > 0) c.drawCircle(12 * u, 22.4f * u, 1.5f * u, p);
        }
    }

    private final class Seek extends View {
        private float v;
        boolean drag;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        Seek() { super(PlayerActivity.this); }
        void set(float x) { v = Math.max(0, Math.min(1, x)); invalidate(); }
        @Override protected void onDraw(Canvas c) {
            float k = 9 * s, y = getHeight() / 2f, x0 = k, x1 = getWidth() - k, x = x0 + (x1 - x0) * v, t = 2.5f * s;
            p.setColor(line);
            r.set(x0, y - t, x1, y + t);
            c.drawRoundRect(r, t, t, p);
            p.setColor(accent);
            r.right = x;
            c.drawRoundRect(r, t, t, p);
            c.drawCircle(x, y, drag ? k : k * 0.8f, p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) {
            PlayerService pl = PlayerService.get();
            if (pl == null || pl.duration() <= 0) return false;
            float k = 9 * s;
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_CANCEL) { drag = false; return true; }
            drag = true;
            set((e.getX() - k) / (getWidth() - 2 * k));
            pos.setText(PlayerActivity.time((long) (v * pl.duration())));
            if (a == MotionEvent.ACTION_UP) { drag = false; pl.seek((long) (v * pl.duration())); invalidate(); }
            return true;
        }
    }
}

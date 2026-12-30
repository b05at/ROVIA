package com.stradaos.launcher;

import java.io.RandomAccessFile;

/**
 * Liest Titel, Interpret, Album und Nummer direkt aus dem ID3-Kopf der MP3. Das braucht nur ein paar Kilobyte je Datei und ist
 * auf langsamen Sticks um ein Vielfaches schneller als der MediaMetadataRetriever, der nur für die übrigen Formate einspringt.
 */
final class Tags {
    private Tags() { }

    private static final int MAX = 256 * 1024;

    static void read(Song s) {
        boolean ok = false;
        String n = s.path.toLowerCase(java.util.Locale.US);
        if (n.endsWith(".mp3")) {
            RandomAccessFile f = null;
            try {
                f = new RandomAccessFile(s.path, "r");
                ok = v2(f, s);
                if (!ok) ok = v1(f, s);
            } catch (Throwable ignored) {
            } finally { try { if (f != null) f.close(); } catch (Throwable ignored) { } }
            s.tagged = true;   // eine MP3 ohne Tags bekommt vom System auch keine
        } else {
            android.media.MediaMetadataRetriever r = new android.media.MediaMetadataRetriever();
            try {
                r.setDataSource(s.path);
                set(s, 0, r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE));
                set(s, 1, r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST));
                set(s, 2, r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM));
                set(s, 3, r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER));
                String d = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (d != null) s.duration = Long.parseLong(d);
            } catch (Throwable ignored) {
            } finally { try { r.release(); } catch (Throwable ignored) { } }
            s.tagged = true;
        }
    }

    private static void set(Song s, int what, String v) {
        if (v == null) return;
        int z = v.indexOf('\0');
        if (z >= 0) v = v.substring(0, z);
        v = v.trim();
        if (v.length() == 0) return;
        if (what == 0) s.title = v;
        else if (what == 1) s.artist = v;
        else if (what == 2) s.album = v;
        else {
            int sl = v.indexOf('/');
            if (sl > 0) v = v.substring(0, sl);
            try { s.track = Integer.parseInt(v.trim()); } catch (Throwable ignored) { }
        }
    }

    private static int syncsafe(byte[] b, int o) { return (b[o] & 127) << 21 | (b[o + 1] & 127) << 14 | (b[o + 2] & 127) << 7 | b[o + 3] & 127; }
    private static int int32(byte[] b, int o) { return (b[o] & 255) << 24 | (b[o + 1] & 255) << 16 | (b[o + 2] & 255) << 8 | b[o + 3] & 255; }

    private static boolean v2(RandomAccessFile f, Song s) throws java.io.IOException {
        byte[] h = new byte[10];
        if (f.length() < 20) return false;
        f.readFully(h);
        if (h[0] != 'I' || h[1] != 'D' || h[2] != '3') return false;
        int ver = h[3], size = syncsafe(h, 6);
        if (ver < 2 || ver > 4 || size <= 0) return false;
        // Bilder können Megabytes groß sein: Rahmen für Rahmen lesen und alles Fremde überspringen
        long at = 10, end = Math.min(f.length(), 10L + size);
        if ((h[5] & 0x40) != 0 && ver > 2) {   // erweiterter Kopf
            byte[] e = new byte[4];
            f.readFully(e);
            at += ver == 4 ? syncsafe(e, 0) : 4L + int32(e, 0);
        }
        int hl = ver == 2 ? 6 : 10, found = 0;
        byte[] fh = new byte[hl];
        boolean any = false;
        while (at + hl < end && found < 4) {
            f.seek(at);
            f.readFully(fh);
            if (fh[0] == 0) break;
            String id = new String(fh, 0, ver == 2 ? 3 : 4, "ISO-8859-1");
            int len = ver == 2 ? (fh[3] & 255) << 16 | (fh[4] & 255) << 8 | fh[5] & 255 : ver == 4 ? syncsafe(fh, 4) : int32(fh, 4);
            if (len <= 0 || at + hl + len > end) break;
            int what = "TIT2".equals(id) || "TT2".equals(id) ? 0 : "TPE1".equals(id) || "TP1".equals(id) ? 1
                : "TALB".equals(id) || "TAL".equals(id) ? 2 : "TRCK".equals(id) || "TRK".equals(id) ? 3 : -1;
            if (what >= 0 && len < MAX) {
                byte[] b = new byte[len];
                f.readFully(b);
                set(s, what, text(b));
                found++;
                any = true;
            }
            at += hl + len;
        }
        return any;
    }

    private static String text(byte[] b) throws java.io.UnsupportedEncodingException {
        if (b.length < 2) return "";
        int enc = b[0];
        String v;
        if (enc == 1) v = new String(b, 1, b.length - 1, "UTF-16");
        else if (enc == 2) v = new String(b, 1, b.length - 1, "UTF-16BE");
        else if (enc == 3) v = new String(b, 1, b.length - 1, "UTF-8");
        else v = new String(b, 1, b.length - 1, "windows-1252");
        return v.replace("\uFEFF", "");
    }

    private static boolean v1(RandomAccessFile f, Song s) throws java.io.IOException {
        if (f.length() < 128) return false;
        byte[] b = new byte[128];
        f.seek(f.length() - 128);
        f.readFully(b);
        if (b[0] != 'T' || b[1] != 'A' || b[2] != 'G') return false;
        set(s, 0, new String(b, 3, 30, "windows-1252"));
        set(s, 1, new String(b, 33, 30, "windows-1252"));
        set(s, 2, new String(b, 63, 30, "windows-1252"));
        if (b[125] == 0 && b[126] != 0) s.track = b[126] & 255;
        return true;
    }
}

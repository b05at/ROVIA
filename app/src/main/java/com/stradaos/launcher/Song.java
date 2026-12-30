package com.stradaos.launcher;

/** Ein Titel auf dem Stick. Ohne Tags stehen hier Dateiname und Ordner. */
final class Song {
    String path, title = "", artist = "", album = "";
    int track;
    long size, time, duration;
    boolean tagged;

    String folder() { int i = path.lastIndexOf('/'); return i > 0 ? path.substring(0, i) : "/"; }
    String file() { return path.substring(path.lastIndexOf('/') + 1); }

    /** «03 - Künstler - Titel.mp3» → Titel, bis die echten Tags gelesen sind. */
    void fromName() {
        String n = file();
        int dot = n.lastIndexOf('.');
        if (dot > 0) n = n.substring(0, dot);
        n = n.replace('_', ' ').trim();
        java.util.regex.Matcher m = NUM.matcher(n);
        if (m.matches()) {
            try { track = Integer.parseInt(m.group(1)); } catch (Throwable ignored) { }
            n = m.group(2);
        }
        int d = n.indexOf(" - ");
        if (d > 0) { artist = n.substring(0, d).trim(); n = n.substring(d + 3).trim(); }
        title = n.length() > 0 ? n : file();
        String f = folder();
        album = f.substring(f.lastIndexOf('/') + 1);
    }

    private static final java.util.regex.Pattern NUM = java.util.regex.Pattern.compile("^(\\d{1,3})[\\s.\\-]+(.+)$");
}

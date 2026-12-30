package com.stradaos.launcher;

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Intent;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;

/** Mediensitzung (Android 5+): Lenkradtasten, Benachrichtigung und andere Launcher. Eigene Klasse, damit Android 4 sie nie lädt. */
@TargetApi(21)
final class PlayerSession {
    private final PlayerService p;
    private final MediaSession ms;

    PlayerSession(PlayerService s) {
        p = s;
        ms = new MediaSession(s, "ROVIA");
        ms.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        ms.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { p.play(); }
            @Override public void onPause() { p.pause(true); }
            @Override public void onStop() { p.pause(true); }
            @Override public void onSkipToNext() { p.next(true); }
            @Override public void onSkipToPrevious() { p.prev(); }
            @Override public void onSeekTo(long pos) { p.seek(pos); }
        });
        Intent b = new Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(new ComponentName(s, PlayerButtons.class));
        ms.setMediaButtonReceiver(PendingIntent.getBroadcast(s, 0, b, immutable()));
        ms.setActive(true);
    }

    static int immutable() { return android.os.Build.VERSION.SDK_INT >= 31 ? 0x02000000 : 0; }   // FLAG_MUTABLE: das System trägt die Taste ein

    void update() {
        Song s = p.current();
        long can = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO;
        ms.setPlaybackState(new PlaybackState.Builder().setActions(can)
            .setState(s == null ? PlaybackState.STATE_NONE : p.playing() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, p.position(), p.playing() ? 1f : 0f).build());
        if (s == null) return;
        MediaMetadata.Builder m = new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, s.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, s.artist)
            .putString(MediaMetadata.METADATA_KEY_ALBUM, s.album)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, p.duration());
        if (p.cover() != null) m.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, p.cover());
        ms.setMetadata(m.build());
    }

    void style(Notification.Builder b) {
        b.setStyle(new Notification.MediaStyle().setMediaSession(ms.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        b.setVisibility(Notification.VISIBILITY_PUBLIC);
    }

    void end() { try { ms.setActive(false); ms.release(); } catch (Throwable ignored) { } }
}

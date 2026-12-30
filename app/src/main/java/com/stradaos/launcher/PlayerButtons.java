package com.stradaos.launcher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.view.KeyEvent;

/** Tasten am Lenkrad und am Gerät, wenn der Player zuletzt gespielt hat. */
public class PlayerButtons extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        KeyEvent e = i == null ? null : (KeyEvent) i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
        if (e == null || e.getAction() != KeyEvent.ACTION_DOWN || e.getRepeatCount() > 0) return;
        String a = PlayerService.action(e.getKeyCode());
        if (a != null) PlayerService.send(c, a);
    }
}

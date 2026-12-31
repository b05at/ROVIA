package com.stradaos.launcher;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;

import java.util.HashMap;

/**
 * Offene Türen, wie sie das Radio über seine CAN-Box meldet. Nur lesen, es wird nichts ans Auto geschickt.
 * FYT: Dienst com.syu.ms, Modul 7, ein Wert je Tür (0 = zu); bei Peugeot mit Raise-Box die Codes 0 bis 5, sonst anlernbar.
 * Hengchen (HCN): Systemwerte persist.vendor.cem.cardoor1..5 (1 = zu, 2 = offen), wie in LiteDash.
 */
final class Doors {
    static final int HOOD = 0, FL = 1, FR = 2, RL = 3, RR = 4, TRUNK = 5;
    private static final int M_CANBUS = 7, LEARN_MAX = 200;
    private static final String CODES = "rv_door_codes", ON = "rv_doors", SWAP = "rv_doors_swap";

    interface Listener { void onDoors(int open); }
    interface Learner { void onCode(int code); }

    /** Ein Bit je Tür, 0 = alles zu. */
    static volatile int open;
    static volatile String state = "";
    static volatile boolean seen;
    /** CAN-Typ, den der FYT-Dienst meldet (Code 1000, untere 16 Bit); −1 = unbekannt. */
    static volatile int canId = -1;
    private static final int M_CAN_ID = 1000;

    static String box() {
        if (canId >= 0) return "FYT · " + canId + (canId == 339 ? " (PSA Raise)" : "");
        Doors d = me;
        return d != null && (d.can != null || d.poll != null) ? state : Rovia.t("Keine Daten", "No data");
    }

    private static Doors me;
    private final Context ctx;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int[] codes;
    private final boolean swap;
    private final HashMap<Integer, Integer> values = new HashMap<Integer, Integer>();
    private Learner learner;
    private IBinder can;
    private ServiceConnection conn;
    private HandlerThread poll;
    private volatile boolean closed;
    private int raw;

    static boolean on(SharedPreferences p) { return p.getBoolean(ON, true); }

    static void start(Context c, SharedPreferences p, Listener l) {
        stop();
        if (!on(p)) { state = Rovia.t("Ausgeschaltet", "Off"); return; }
        me = new Doors(c.getApplicationContext(), p, l);
        if (Fyt.detect(c)) me.bindFyt(); else me.pollHcn();
    }

    static void stop() {
        Doors d = me;
        me = null;
        open = 0;
        seen = false;
        if (d != null) d.close();
    }

    private Doors(Context c, SharedPreferences p, Listener l) {
        ctx = c;
        listener = l;
        swap = p.getBoolean(SWAP, false);
        int[] k = {0, 1, 2, 3, 4, 5};
        try {
            String[] a = p.getString(CODES, "0,1,2,3,4,5").split(",");
            for (int i = 0; i < 6; i++) k[i] = Integer.parseInt(a[i].trim());
        } catch (Throwable ignored) { }
        codes = k;
    }

    // ── FYT ──

    private void bindFyt() {
        state = Rovia.t("FYT: verbinde …", "FYT: connecting …");
        conn = new ServiceConnection() {
            public void onServiceConnected(ComponentName n, IBinder b) {
                if (closed) return;
                can = Fyt.module(b, M_CANBUS);
                if (can == null) { state = Rovia.t("FYT: Der Fahrzeugdienst antwortet nicht", "FYT: the vehicle service does not answer"); return; }
                state = Rovia.t("FYT: verbunden", "FYT: connected");
                for (int c : codes) if (c >= 0) Fyt.register(can, cb, c);
                Fyt.register(can, cb, M_CAN_ID);
            }
            public void onServiceDisconnected(ComponentName n) {
                can = null;
                state = Rovia.t("FYT: getrennt", "FYT: disconnected");
                main.post(new Runnable() { public void run() { if (!closed) set(0); } });
            }
        };
        boolean ok = false;
        try {
            Intent i = new Intent("com.syu.ms.toolkit");
            i.setPackage(Fyt.PKG);
            ok = ctx.bindService(i, conn, Context.BIND_AUTO_CREATE);
        } catch (Throwable ignored) { }
        if (!ok) {
            state = Rovia.t("FYT: Fahrzeugdienst nicht gefunden", "FYT: vehicle service not found");
            try { ctx.unbindService(conn); } catch (Throwable ignored) { }
            conn = null;
        }
    }

    private final Binder cb = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
            if (code != 1) return super.onTransact(code, data, reply, flags);
            try {
                data.enforceInterface("com.syu.ipc.IModuleCallback");
                final int c = data.readInt();
                final int[] v = data.createIntArray();
                if (v != null && v.length > 0) main.post(new Runnable() { public void run() { value(c, v[0]); } });
            } catch (Throwable ignored) { }
            return true;
        }
    };

    private void value(int code, int v) {
        if (closed) return;
        if (code == M_CAN_ID) { canId = v & 0xFFFF; return; }
        Integer old = values.put(code, v);
        if (learner != null) {   // Anlernen: der erste Wert, der von «zu» auf «offen» springt
            if (old != null && old == 0 && v != 0) learner.onCode(code);
            return;
        }
        for (int i = 0; i < 6; i++) if (codes[i] == code) {
            seen = true;
            set(v != 0 ? raw | 1 << i : raw & ~(1 << i));
        }
    }

    // ── Hengchen ──

    private void pollHcn() {
        final int[] map = {FL, FR, RL, RR, TRUNK};
        boolean any = false;
        for (int i = 0; i < 5; i++) { String v = prop(i + 1); any |= "1".equals(v) || "2".equals(v); }
        if (!any) { state = Rovia.t("Dieses Radio liefert keine Türdaten, die ROVIA lesen kann", "This head unit has no door data ROVIA can read"); return; }
        state = Rovia.t("Hengchen: verbunden", "Hengchen: connected");
        seen = true;
        poll = new HandlerThread("Doors");
        poll.start();
        final Handler ph = new Handler(poll.getLooper());
        ph.post(new Runnable() { int last = -1; public void run() {
            if (closed) return;
            int m = 0;
            for (int i = 0; i < 5; i++) if ("2".equals(prop(i + 1))) m |= 1 << map[i];
            final int now = m;
            if (now != last) { last = now; main.post(new Runnable() { public void run() { if (!closed) set(now); } }); }
            ph.postDelayed(this, 1000);
        }});
    }

    private static String prop(int n) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "persist.vendor.cem.cardoor" + n);
        } catch (Throwable e) { return ""; }
    }

    // ── gemeinsam ──

    private void set(int m) {
        raw = m;
        if (swap) m = m & ~(1 << FL | 1 << FR | 1 << RL | 1 << RR)
            | (m >> FL & 1) << FR | (m >> FR & 1) << FL | (m >> RL & 1) << RR | (m >> RR & 1) << RL;
        if (m == open) return;
        open = m;
        try { listener.onDoors(m); } catch (Throwable e) { Guard.log("Türen: " + e); }
    }

    private void close() {
        closed = true;
        IBinder c = can;
        can = null;
        if (c != null) {
            if (learner != null) for (int i = 0; i <= LEARN_MAX; i++) Fyt.unregister(c, cb, i);
            else for (int k : codes) if (k >= 0) Fyt.unregister(c, cb, k);
            Fyt.unregister(c, cb, M_CAN_ID);
        }
        if (conn != null) try { ctx.unbindService(conn); } catch (Throwable ignored) { }
        if (poll != null) poll.quit();
    }

    static boolean canLearn() { return me != null && me.can != null; }

    static void learn(Learner l) {
        Doors d = me;
        if (d == null || d.can == null) return;
        boolean first = d.learner == null;
        d.learner = l;
        if (first) for (int i = 0; i <= LEARN_MAX; i++) Fyt.register(d.can, d.cb, i);
    }

    static void save(SharedPreferences p, int[] c) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 6; i++) b.append(i > 0 ? "," : "").append(c[i]);
        p.edit().putString(CODES, b.toString()).apply();
    }

    static String name(int i) {
        switch (i) {
            case HOOD: return Rovia.t("Motorhaube", "Bonnet");
            case FL: return Rovia.t("Tür vorne links", "Front left door");
            case FR: return Rovia.t("Tür vorne rechts", "Front right door");
            case RL: return Rovia.t("Tür hinten links", "Rear left door");
            case RR: return Rovia.t("Tür hinten rechts", "Rear right door");
            default: return Rovia.t("Kofferraum", "Boot");
        }
    }

    static String text(int m) {
        int n = Integer.bitCount(m);
        if (n == 0) return Rovia.t("Alles geschlossen", "All closed");
        if (n > 1) return n + Rovia.t(" Türen oder Klappen offen", " doors or lids open");
        return name(Integer.numberOfTrailingZeros(m)) + Rovia.t(" offen", " open");
    }
}

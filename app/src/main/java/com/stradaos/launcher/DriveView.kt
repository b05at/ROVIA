package com.stradaos.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** Wo das Auto gerade ist: zwischen den GPS-Werten (einer je Sekunde) weitergerechnet, auf der Route genau entlang der Strecke. */
internal class DriveMotion {
    /** Weltkoordinaten 0..1, Kurs im Bogenmaß ab Norden, Tempo in m/s. */
    @Volatile var x = Double.NaN; @Volatile var y = Double.NaN
    @Volatile var hd = 0f; @Volatile var v = 0f; @Volatile var along = -1.0
    var braking = 0f; private set
    private var fx = Double.NaN; private var fy = 0.0; private var fh = Float.NaN; private var fAt = 0L; private var fs = -1.0
    private var last = 0L; private var vSoft = 0f

    class Line(val route: Nav.Route) {
        val n = route.pts.size / 2
        val x = DoubleArray(n) { LiveMapView.wx(route.pts[2 * it + 1]) }
        val y = DoubleArray(n) { LiveMapView.wy(route.pts[2 * it]) }
        val cum: DoubleArray = route.cumDistM
        fun seg(s: Double): Int { var lo = 0; var hi = n - 2; while (lo < hi) { val m = (lo + hi + 1) / 2; if (cum[m] <= s) lo = m else hi = m - 1 }; return max(0, lo) }
        fun px(s: Double): Double { val i = seg(s); val t = t(i, s); return x[i] + (x[i + 1] - x[i]) * t }
        fun py(s: Double): Double { val i = seg(s); val t = t(i, s); return y[i] + (y[i + 1] - y[i]) * t }
        private fun t(i: Int, s: Double): Double { val l = cum[i + 1] - cum[i]; return if (l <= 0) 0.0 else ((s - cum[i]) / l).coerceIn(0.0, 1.0) }
        val total get() = cum[n - 1]
    }
    private var line: Line? = null
    val route: Line? get() = line

    @Synchronized fun fix(nx: Double, ny: Double, head: Float, speed: Float, now: Long) {
        // steht der Ort still, obwohl das GPS ein Tempo meldet: nicht weiterrechnen
        val m = DriveScene.metres(ny)
        val moved = if (fx.isNaN()) 99.0 else hypot(nx - fx, ny - fy) * m
        v = if (moved < 0.5 && speed > 2) 0f else speed
        fx = nx; fy = ny; fAt = now
        if (!head.isNaN()) fh = head
        if (x.isNaN() || moved > 400) { x = nx; y = ny; if (!fh.isNaN()) hd = fh; along = -1.0 }
        val r = Nav.active
        if (r == null || r.pts == null || r.pts.size < 4 || r.cumDistM == null) { line = null; fs = -1.0; along = -1.0; return }
        if (line?.route !== r) { line = Line(r); along = -1.0 }
        val i = Nav.curPtIdx.coerceIn(0, line!!.n - 2)
        fs = if (Nav.curCrossM < 35 && !Nav.offlineOffRoute) line!!.cum[i] + Nav.curSegT.coerceIn(0.0, 1.0) * (line!!.cum[i + 1] - line!!.cum[i]) else -1.0
        if (fs >= 0 && (along < 0 || abs(along - fs) > 80)) along = fs
        if (fs < 0) along = -1.0
    }

    private fun turn(to: Float, k: Float) { var d = (to - hd) % (2 * PI).toFloat(); if (d > PI) d -= (2 * PI).toFloat(); if (d < -PI) d += (2 * PI).toFloat(); hd += d * k }

    @Synchronized fun step(now: Long) {
        if (x.isNaN()) return
        val dt = if (last == 0L) 0f else min(0.2f, (now - last) / 1000f)
        last = now
        val ahead = min(2.2f, (now - fAt) / 1000f)
        val a = if (dt > 0) (v - vSoft) else 0f
        braking += ((if (a < -0.8f) 1f else 0f) - braking) * min(1f, dt * 4)
        vSoft += (v - vSoft) * min(1f, dt * 1.4f)
        val l = line
        if (l != null && along >= 0) {
            val goal = fs + v * ahead
            along += v * dt * (if (ahead < 2.2f) 1f else 0f)
            along += (goal - along) * (1 - exp(-dt * 1.3f))
            along = along.coerceIn(0.0, l.total)
            x = l.px(along); y = l.py(along)
            val x1 = l.px(max(0.0, along - 2)); val y1 = l.py(max(0.0, along - 2)); val x2 = l.px(along + 9); val y2 = l.py(along + 9)
            if (hypot(x2 - x1, y2 - y1) > 1e-12) turn(atan2(x2 - x1, -(y2 - y1)).toFloat(), 1 - exp(-dt * 3.4f))
        } else {
            val m = DriveScene.metres(fy)
            if (!fh.isNaN()) turn(fh, 1 - exp(-dt * 2.6f))
            // ohne Route höchstens gut eine Sekunde geradeaus weiter: danach käme das Auto von der Straße ab
            val e = if (ahead < 1.6f) ahead else 0f
            val gx = fx + (if (fh.isNaN()) 0.0 else sin(fh) * v * e / m); val gy = fy - (if (fh.isNaN()) 0.0 else cos(fh) * v * e / m)
            if (!fh.isNaN() && ahead < 1.6f) { x += sin(fh) * v * dt / m; y -= cos(fh) * v * dt / m }
            val k = 1 - exp(-dt * 1.6f)
            x += (gx - x) * k; y += (gy - y) * k
        }
    }

    /** Punkte der Route ab dem Auto (Meter, x Osten, z Süden) in out; gibt die Anzahl zurück. */
    @Synchronized fun ahead(out: FloatArray, far: Float): Int {
        val l = line ?: return 0
        if (x.isNaN()) return 0
        val m = DriveScene.metres(y)
        var n = 0
        val s0 = if (along >= 0) along else l.cum[Nav.curPtIdx.coerceIn(0, l.n - 1)]
        if (along >= 0) { out[0] = 0f; out[1] = 0f; n = 1 }
        var i = l.seg(s0) + 1
        while (i < l.n && n < out.size / 2) {
            out[2 * n] = ((l.x[i] - x) * m).toFloat(); out[2 * n + 1] = ((l.y[i] - y) * m).toFloat(); n++
            if (l.cum[i] - s0 > far) break
            i++
        }
        return n
    }
}

/**
 * Die Navigation als Vollbild: Fahransicht in 3D nach Art der Fahrassistenz-Anzeigen, in Sonnenuntergangs- und Neonfarben.
 * Gezeigt wird nur, was die Karte weiß (Straßen, Wasser, Wald, Route); andere Autos kennt ROVIA nicht, Häuser und Palmen sind Kulisse.
 */
@SuppressLint("ViewConstructor")
internal class DriveView(c: Context, private val prefs: SharedPreferences, private val s: Float, night: Boolean, private val host: Host) : FrameLayout(c) {
    interface Host { fun search(); fun menu(); fun stopNav(); fun close(); fun maps(); fun mph(): Boolean }

    private val ui = Handler(Looper.getMainLooper())
    private val work = Executors.newSingleThreadExecutor { r -> Thread(r, "Drive").apply { priority = Thread.MIN_PRIORITY + 1 } }
    private val motion = DriveMotion()
    private val gl = GLSurfaceView(c)
    private val scene = Scene()
    private val dark = when (prefs.getString("drive_look", "auto")) { "dusk" -> false; "night" -> true; else -> night }
    private val pal = if (dark) DriveShaders.NIGHT else DriveShaders.DUSK
    @Volatile private var running = false
    @Volatile private var dead = false

    // Kamera: 0 hinter dem Auto, 1 höher, 2 von oben
    @Volatile private var mode = prefs.getInt("drive_cam", 0).coerceIn(0, 2)
    @Volatile private var topH = 330f
    @Volatile private var panX = 0f; @Volatile private var panZ = 0f
    @Volatile private var panAt = 0L

    // Qualität: 0 voll, 1 gröberes Bild, 2 zusätzlich ohne Kulisse
    @Volatile private var level = if (prefs.getString("drive_quality", "auto") == "low") 2 else 0
    private val auto = prefs.getString("drive_quality", "auto") == "auto"
    private val deco = prefs.getBoolean("drive_deco", true)

    private val ink = 0xFFFFF4EC.toInt(); private val soft = 0xFFCDB9DD.toInt(); private val glass = if (dark) 0xD9120B22.toInt() else 0xD0221338.toInt()
    private val italic: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC)
    private val speed = Speed(c)
    private val turnBox = LinearLayout(c); private val turnIc = Nav.ManeuverView(c); private val turnDist = tv(34f, ink, true); private val turnTo = tv(17f, soft, false)
    private val lanes = Nav.LaneStripView(c)
    private val EXIT = Regex("(?:salida|exit) (\\d+)", RegexOption.IGNORE_CASE)
    private val round = Round(c)
    /** Richtung der Ausfahrt aus dem nächsten Kreisverkehr gegenüber der Einfahrt in Grad (rechts positiv). */
    @Volatile private var roundTurn = Float.NaN
    private val oneWays = HashMap<Int, Boolean>()
    private val bar = LinearLayout(c); private val barMain = tv(17f, ink, true); private val barSub = tv(12.5f, soft, false)
    private val barIc = ic("location_on", ink); private val stop = ic("add_circle", ink)
    private val street = tv(14f, ink, true)
    private val empty = LinearLayout(c)
    private val camBtn: ImageView; private val menuBtn: ImageView

    init {
        setBackgroundColor(0xFF000000.toInt())
        isClickable = true
        gl.setEGLContextClientVersion(2)
        gl.setEGLConfigChooser(Chooser())
        gl.preserveEGLContextOnPause = true
        gl.setRenderer(scene)
        gl.renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        addView(gl, LayoutParams(-1, -1))
        val touch = Touch()
        gl.setOnTouchListener { _, e -> touch.on(e) }

        speed.contentDescription = "Tempo"
        addView(speed, LayoutParams(d(250), d(118), Gravity.BOTTOM or Gravity.LEFT).apply { leftMargin = d(20); bottomMargin = d(14) })

        turnBox.gravity = Gravity.CENTER_VERTICAL; turnBox.background = round(glass, 22f, 0x40FF5CA8); turnBox.setPadding(d(16), d(12), d(22), d(12))
        turnBox.addView(turnIc, LinearLayout.LayoutParams(d(58), d(58)))
        round.visibility = GONE; turnBox.addView(round, LinearLayout.LayoutParams(d(76), d(76)))
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(d(14), 0, 0, 0) }
        turnDist.typeface = italic; turnTo.setSingleLine(false); turnTo.maxLines = 2; turnTo.maxWidth = d(330); turnTo.ellipsize = TextUtils.TruncateAt.END
        col.addView(turnDist, LinearLayout.LayoutParams(-2, -2)); col.addView(turnTo, LinearLayout.LayoutParams(-2, -2))
        lanes.setColors(ink, 0x66CDB9DD, 0x00000000)
        col.addView(lanes, LinearLayout.LayoutParams(-2, d(34)).apply { topMargin = d(6) })
        turnBox.addView(col, LinearLayout.LayoutParams(-2, -2))
        turnBox.setOnClickListener { host.menu() }
        addView(turnBox, LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT).apply { leftMargin = d(18); topMargin = d(16) })

        bar.gravity = Gravity.CENTER_VERTICAL; bar.background = round(glass, 27f, 0x40FF5CA8); bar.setPadding(d(16), d(7), d(10), d(7))
        bar.addView(barIc, LinearLayout.LayoutParams(d(24), d(24)))
        val bc = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(d(12), 0, d(14), 0) }
        bc.addView(barMain); bc.addView(barSub)
        bar.addView(bc, LinearLayout.LayoutParams(-2, -2))
        stop.rotation = 45f; stop.setPadding(d(7), d(7), d(7), d(7)); stop.contentDescription = Rovia.t("Navigation beenden", "End navigation")
        stop.setOnClickListener { host.stopNav(); nav() }
        bar.addView(stop, LinearLayout.LayoutParams(d(40), d(40)))
        bar.setOnClickListener { if (Nav.active != null) host.menu() else host.search() }
        addView(bar, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.RIGHT).apply { rightMargin = d(16); bottomMargin = d(26) })

        street.background = round(glass, 14f, 0); street.setPadding(d(14), d(5), d(14), d(6)); street.visibility = GONE
        addView(street, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = d(10) })

        val side = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        fun btn(icon: String, what: String, on: () -> Unit): ImageView = ic(icon, ink).also { b ->
            b.background = round(glass, 25f, 0x33FF5CA8); b.setPadding(d(13), d(13), d(13), d(13)); b.contentDescription = what; b.setOnClickListener { on() }
            side.addView(b, LinearLayout.LayoutParams(d(50), d(50)).apply { bottomMargin = d(10) })
        }
        btn("arrow_back", Rovia.t("Zurück zum Start", "Back to home")) { host.close() }
        btn("filter_alt", Rovia.t("Ziel suchen", "Search destination")) { host.search() }.setImageDrawable(Glass(ink))
        camBtn = btn("map", Rovia.t("Ansicht wechseln", "Change view")) { panX = 0f; panZ = 0f; mode = (mode + 1) % 3; prefs.edit().putInt("drive_cam", mode).apply(); view() }
        menuBtn = btn("my_location", Rovia.t("Zum Auto", "To the car")) { panX = 0f; panZ = 0f; view() }
        addView(side, LayoutParams(-2, -2, Gravity.TOP or Gravity.RIGHT).apply { rightMargin = d(16); topMargin = d(16) })

        val at = tv(10f, 0x99FFF4EC.toInt(), false); at.text = "© OpenStreetMap · " + Rovia.t("Häuser und Palmen: Kulisse", "Houses and palms: scenery")
        addView(at, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.RIGHT).apply { rightMargin = d(16); bottomMargin = d(8) })

        empty.orientation = LinearLayout.VERTICAL; empty.gravity = Gravity.CENTER; empty.background = round(glass, 22f, 0x40FF5CA8); empty.setPadding(d(24), d(18), d(24), d(18))
        empty.addView(tv(17f, ink, true).apply { text = Rovia.t("Für diese Gegend fehlt die Offline-Karte", "The offline map for this area is missing") })
        empty.addView(tv(13f, soft, false).apply { text = Rovia.t("Zum Laden tippen", "Tap to download"); setPadding(0, d(4), 0, 0) })
        empty.setOnClickListener { host.maps() }; empty.visibility = GONE
        addView(empty, LayoutParams(-2, -2, Gravity.CENTER))
        view(); nav()
    }

    private fun d(v: Int) = (v * s).toInt()
    private fun tv(size: Float, color: Int, bold: Boolean) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, size * s); setTextColor(color); typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT; setSingleLine(true); ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
    }
    private fun ic(name: String, color: Int) = ImageView(context).apply {
        try { context.assets.open("ic/$name.png").use { setImageBitmap(android.graphics.BitmapFactory.decodeStream(it)) } } catch (_: Throwable) { }
        setColorFilter(color, PorterDuff.Mode.SRC_IN); scaleType = ImageView.ScaleType.FIT_CENTER
    }
    private fun round(color: Int, r: Float, stroke: Int) = GradientDrawable().apply { setColor(color); cornerRadius = r * s; if (stroke != 0) setStroke(max(1, s.toInt()), stroke) }

    /** Lupe (liegt nicht als Symbol vor). */
    private class Glass(color: Int) : android.graphics.drawable.Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        override fun draw(c: Canvas) {
            val w = bounds.width().toFloat(); p.strokeWidth = w * .11f
            c.drawCircle(bounds.left + w * .42f, bounds.top + w * .42f, w * .28f, p); c.drawLine(bounds.left + w * .63f, bounds.top + w * .63f, bounds.left + w * .86f, bounds.top + w * .86f, p)
        }
        override fun setAlpha(a: Int) { }
        override fun setColorFilter(f: android.graphics.ColorFilter?) { }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
        override fun getIntrinsicWidth() = 96
        override fun getIntrinsicHeight() = 96
    }

    /** Tempo groß und schräg mit Verlauf, daneben das Limit: hell mit dunklem Rand, bei Überschreitung orange. */
    private inner class Speed(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val q = Paint(Paint.ANTI_ALIAS_FLAG)
        var text = "--"; var unit = "km/h"; var limit = 0; var over = false
        private val r = RectF()
        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            p.typeface = italic; p.textSize = h * .86f
            p.shader = LinearGradient(0f, h * .12f, 0f, h * .80f, if (over) intArrayOf(0xFFFFE08A.toInt(), 0xFFFF9A1F.toInt()) else intArrayOf(0xFFFFF1C9.toInt(), 0xFFFF9FBE.toInt(), 0xFFFF5CA8.toInt()), null, Shader.TileMode.CLAMP)
            p.setShadowLayer(h * .10f, 0f, h * .02f, 0xB0140A28.toInt())
            c.drawText(text, h * .04f, h * .74f, p)
            val w = p.measureText(text) + h * .10f
            q.typeface = italic; q.textAlign = Paint.Align.LEFT; q.textSize = h * .19f; q.color = ink; q.style = Paint.Style.FILL; q.setShadowLayer(h * .05f, 0f, 0f, 0xC0140A28.toInt())
            c.drawText(unit, h * .06f, h * .96f, q)
            q.clearShadowLayer()
            if (limit <= 0) return
            val cr = h * .25f; val cx = w + cr + h * .08f; val cy = h * .46f
            q.color = if (over) 0xFFFFA51F.toInt() else 0xFFFDFDFE.toInt(); c.drawCircle(cx, cy, cr, q)
            q.style = Paint.Style.STROKE; q.strokeWidth = cr * .14f; q.color = if (over) 0xFFC97800.toInt() else 0xFF3A2A55.toInt(); c.drawCircle(cx, cy, cr * .93f, q)
            q.style = Paint.Style.FILL; q.color = 0xFF17101F.toInt(); q.textAlign = Paint.Align.CENTER; q.typeface = Typeface.DEFAULT_BOLD; q.textSize = cr * if (limit > 99) .84f else 1f
            c.drawText(limit.toString(), cx, cy - (q.ascent() + q.descent()) / 2, q)
        }
    }

    /** Kreisverkehr von oben: Einfahrt unten, der Weg bis zur Ausfahrt leuchtet, ein Punkt läuft ihn ab. In der Mitte die Nummer. */
    private inner class Round(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
        private val r = RectF(); private val head = android.graphics.Path()
        var exit = ""
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val x = w / 2; val y = w * .47f; val q = w * .25f; val t = if (roundTurn.isNaN()) 0f else roundTurn
            val left = Packs.leftHand(); val sweep = if (left) 180f + t else 180f - t; val sg = if (left) 1f else -1f
            r.set(x - q, y - q, x + q, y + q)
            p.style = Paint.Style.STROKE; p.strokeWidth = w * .105f; p.color = 0x66CDB9DD
            c.drawCircle(x, y, q, p)
            for (a in 0..3) { val an = Math.toRadians(90.0 * a); c.drawLine(x + q * cos(an).toFloat(), y + q * sin(an).toFloat(), x + w * .39f * cos(an).toFloat(), y + w * .39f * sin(an).toFloat(), p) }
            p.color = 0xFF5CF2FF.toInt(); p.strokeWidth = w * .115f
            c.drawLine(x, w * .97f, x, y + q, p); c.drawArc(r, 90f, sg * sweep, false, p)
            val an = Math.toRadians((90 + sg * sweep).toDouble()); val ca = cos(an).toFloat(); val sa = sin(an).toFloat(); val e = w * .36f
            c.drawLine(x + q * ca, y + q * sa, x + e * ca, y + e * sa, p)
            p.style = Paint.Style.FILL; head.reset(); val h = w * .15f; val tip = w * .50f
            head.moveTo(x + tip * ca, y + tip * sa); head.lineTo(x + e * ca - h * sa, y + e * sa + h * ca); head.lineTo(x + e * ca + h * sa, y + e * sa - h * ca); head.close(); c.drawPath(head, p)
            // laufender Punkt: Einfahrt, Bogen, Ausfahrt
            val f = (SystemClock.uptimeMillis() % 1700L) / 1700f; val k = f * 1.3f - .15f
            val px: Float; val py: Float
            if (k < 0) { px = x; py = y + q + (w * .97f - y - q) * (-k / .15f) } else if (k > 1) { val d = q + (e - q) * ((k - 1) / .15f); px = x + d * ca; py = y + d * sa }
            else { val b = Math.toRadians((90 + sg * sweep * k).toDouble()); px = x + q * cos(b).toFloat(); py = y + q * sin(b).toFloat() }
            p.color = 0xFFFFFFFF.toInt(); c.drawCircle(px, py, w * .062f, p)
            if (exit.isNotEmpty()) { p.color = ink; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD; p.textSize = w * .27f; c.drawText(exit, x, y - (p.ascent() + p.descent()) / 2, p) }
        }
    }

    // ── von außen ──

    fun fix(l: Location) {
        val kmh = if (l.hasSpeed()) l.speed * 3.6f else 0f
        lastLoc = l
        val la = l.latitude; val lo = l.longitude
        val br = if (l.hasBearing() && kmh > 4) l.bearing else Float.NaN
        val v = if (l.hasSpeed() && !br.isNaN()) l.speed else 0f
        val at = SystemClock.elapsedRealtime()
        val h = if (br.isNaN()) Float.NaN else Math.toRadians(br.toDouble()).toFloat()
        try {
            work.execute {
                val sn = try { Packs.onRoad(la, lo, br) } catch (_: Throwable) { null }
                val name = try { Packs.roadName(la, lo, br) } catch (_: Throwable) { null }
                val has = Packs.contains(la, lo)
                if (Nav.active == null) {
                    // ohne Route auf die Straße rücken, damit das Auto nicht daneben fährt
                    if (sn != null && sn[3] < 25) motion.fix(LiveMapView.wx(sn[1]), LiveMapView.wy(sn[0]), if (br.isNaN() && !motion.x.isNaN()) h else Math.toRadians(sn[2]).toFloat(), v, at)
                    else motion.fix(LiveMapView.wx(lo), LiveMapView.wy(la), h, v, at)
                }
                ui.post {
                    if (dead) return@post
                    street.text = name.orEmpty(); street.visibility = if (name.isNullOrEmpty()) GONE else VISIBLE
                    empty.visibility = if (has) GONE else VISIBLE
                }
            }
        } catch (_: Throwable) { }
    }

    /** Mit Route: erst nachdem [Nav] den Ort auf der Strecke bestimmt hat. */
    fun navFix(l: Location) {
        lastLoc = l; seen = Nav.active
        val h = if (l.hasBearing() && l.hasSpeed() && l.speed > 1.1f) Math.toRadians(l.bearing.toDouble()).toFloat() else Float.NaN
        motion.fix(LiveMapView.wx(l.longitude), LiveMapView.wy(l.latitude), h, if (l.hasSpeed()) l.speed else 0f, SystemClock.elapsedRealtime())
    }

    fun speed(shown: Float, ok: Boolean, mph: Boolean, limit: Int, over: Boolean) {
        val t = if (ok) Math.round(shown).toString() else "--"; val u = if (mph) "mph" else "km/h"
        if (t != speed.text || u != speed.unit || limit != speed.limit || over != speed.over) { speed.text = t; speed.unit = u; speed.limit = limit; speed.over = over; speed.invalidate() }
    }

    private var lastLoc: Location? = null
    private var seen: Nav.Route? = null

    fun nav() {
        val r = Nav.active; val mph = host.mph()
        // neue oder beendete Route: sofort zeigen, nicht erst mit dem nächsten GPS-Wert
        if (r !== seen) { seen = r; lastLoc?.let { if (r != null) navFix(it) else fix(it) } }
        turnBox.visibility = if (r != null) VISIBLE else GONE
        stop.visibility = if (r != null) VISIBLE else GONE
        if (r == null) {
            barMain.text = Rovia.t("Wohin?", "Where to?"); barSub.text = Rovia.t("Adresse oder Ort suchen", "Search address or place"); bar.setPadding(d(16), d(9), d(18), d(9))
            return
        }
        val st = Nav.currentStep()
        turnIc.setIcon(st?.icon ?: 0)
        val ring = st?.icon == 8
        turnIc.visibility = if (ring) GONE else VISIBLE; round.visibility = if (ring) VISIBLE else GONE
        if (ring) round.exit = EXIT.find(st?.instruction.orEmpty())?.groupValues?.get(1).orEmpty()
        turnDist.text = if (Nav.rerouting) I18n.t("Recalculando…") else Nav.fmtStepDist(if (Nav.offlineOffRoute) Nav.offRouteM else Nav.distToStepM, mph)
        turnTo.text = if (Nav.offlineOffRoute) I18n.t("Sin conexión · vuelve a la ruta") else st?.instruction?.let { I18n.t(it) } ?: r.destName.orEmpty()
        val ln = st?.lanes
        lanes.visibility = if (ln != null && ln.isNotEmpty() && Nav.distToStepM < 1200) { lanes.setLanes(ln); val lw = d(40) * ln.size; if (lanes.layoutParams.width != lw) lanes.layoutParams = lanes.layoutParams.apply { width = lw }; VISIBLE } else GONE
        bar.setPadding(d(16), d(7), d(8), d(7))
        barMain.text = Nav.fmtEta(context, Nav.remDurS, Nav.remDistM, mph)
        barSub.text = r.destName.orEmpty(); barSub.maxWidth = d(220); barSub.visibility = if (r.destName.isNullOrEmpty()) GONE else VISIBLE
    }

    private fun view() { menuBtn.visibility = if (hypot(panX, panZ) > 1) VISIBLE else GONE; camBtn.alpha = 1f }

    fun resume() { if (dead || running) return; running = true; gl.onResume(); Choreographer.getInstance().postFrameCallback(frame) }
    fun pause() { if (!running) return; running = false; Choreographer.getInstance().removeFrameCallback(frame); gl.onPause() }
    fun destroy() { pause(); dead = true; work.shutdownNow(); ui.removeCallbacksAndMessages(null) }

    private var lastFrame = 0L; private var lastPulse = 0L
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(t: Long) {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            // im Stand reichen wenige Bilder: das Radio bleibt kühl
            if (now - lastFrame >= if (motion.v < 0.5f && !scene.busy) 90 else 30) { lastFrame = now; gl.requestRender() }
            if (Nav.active != null && now - lastPulse > 45) {
                // das Zeichen in der Anzeige lebt, kurz vor dem Manöver pulsiert es
                lastPulse = now
                if (round.visibility == VISIBLE) round.invalidate()
                val k = if (Nav.distToStepM < 220) 1f + .10f * sin(now % 100000L / 170f) else 1f
                turnIc.scaleX = k; turnIc.scaleY = k
            }
            if (panAt != 0L && now - panAt > 12000) { panAt = 0; panX = 0f; panZ = 0f; view() }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun slower() {
        if (!auto || level >= 2 || dead) return
        level++
        val k = if (level == 1) .72f else .58f
        if (width > 0) gl.holder.setFixedSize((width * k).toInt(), (height * k).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (level > 0 && w > 0) { val k = if (level == 1) .72f else .58f; post { gl.holder.setFixedSize((w * k).toInt(), (h * k).toInt()) } }
        val tall = h > w
        (speed.layoutParams as LayoutParams).bottomMargin = if (tall) d(120) else d(14)
        speed.requestLayout()
        // hochkant: Zielleiste mittig unten, darüber der Straßenname
        (bar.layoutParams as LayoutParams).apply { gravity = Gravity.BOTTOM or if (tall) Gravity.CENTER_HORIZONTAL else Gravity.RIGHT; rightMargin = if (tall) 0 else d(16) }
        (street.layoutParams as LayoutParams).bottomMargin = if (tall) d(96) else d(10)
        bar.requestLayout(); street.requestLayout()
    }

    /** Von oben: ziehen verschiebt, zwei Finger ändern die Höhe. Tippen in der Fahransicht wechselt nichts. */
    private inner class Touch {
        private var lx = 0f; private var ly = 0f; private var span = 0f
        fun on(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { lx = e.x; ly = e.y; span = 0f }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> span = 0f
                MotionEvent.ACTION_MOVE -> if (e.pointerCount > 1) {
                    val sp = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
                    if (span > 0 && mode == 2) topH = (topH * span / sp).coerceIn(140f, 620f)
                    span = sp
                } else {
                    if (mode == 2 && span == 0f) {
                        val m = topH * 0.78f / max(1, height); val dx = (lx - e.x) * m; val dy = (ly - e.y) * m; val h = motion.hd
                        panX += dx * cos(h) - dy * sin(h); panZ += dx * sin(h) + dy * cos(h)
                        val l = hypot(panX, panZ); if (l > 5000) { panX *= 5000 / l; panZ *= 5000 / l }
                        panAt = SystemClock.uptimeMillis(); view()
                    }
                    lx = e.x; ly = e.y
                }
            }
            return true
        }
    }

    /** Farbtiefe, Schablone (für Wasser und Wald) und wenn möglich Kantenglättung. */
    private class Chooser : GLSurfaceView.EGLConfigChooser {
        override fun chooseConfig(egl: EGL10, d: EGLDisplay): EGLConfig {
            for (a in arrayOf(intArrayOf(8, 8, 8, 16, 8, 4), intArrayOf(8, 8, 8, 16, 8, 0), intArrayOf(5, 6, 5, 16, 8, 0), intArrayOf(5, 6, 5, 16, 0, 0))) {
                val want = intArrayOf(EGL10.EGL_RED_SIZE, a[0], EGL10.EGL_GREEN_SIZE, a[1], EGL10.EGL_BLUE_SIZE, a[2], EGL10.EGL_DEPTH_SIZE, a[3], EGL10.EGL_STENCIL_SIZE, a[4],
                    EGL10.EGL_SAMPLE_BUFFERS, if (a[5] > 0) 1 else 0, EGL10.EGL_SAMPLES, a[5], EGL10.EGL_RENDERABLE_TYPE, 4, EGL10.EGL_NONE)
                val n = IntArray(1); val c = arrayOfNulls<EGLConfig>(1)
                if (egl.eglChooseConfig(d, want, c, 1, n) && n[0] > 0) c[0]?.let { return it }
            }
            throw IllegalArgumentException("kein OpenGL ES 2")
        }
    }

    // ── zeichnen ──

    private class Prog(v: String, f: String) {
        val id: Int
        private val loc = HashMap<String, Int>()
        init {
            fun sh(type: Int, src: String): Int {
                val s = GLES20.glCreateShader(type); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
                val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
                if (ok[0] == 0) throw RuntimeException("Shader: " + GLES20.glGetShaderInfoLog(s))
                return s
            }
            id = GLES20.glCreateProgram()
            GLES20.glAttachShader(id, sh(GLES20.GL_VERTEX_SHADER, v)); GLES20.glAttachShader(id, sh(GLES20.GL_FRAGMENT_SHADER, f))
            GLES20.glBindAttribLocation(id, 0, "aPos"); GLES20.glBindAttribLocation(id, 1, "aUvk")
            GLES20.glLinkProgram(id)
            val ok = IntArray(1); GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
            if (ok[0] == 0) throw RuntimeException("Programm: " + GLES20.glGetProgramInfoLog(id))
        }
        fun u(n: String) = loc.getOrPut(n) { GLES20.glGetUniformLocation(id, n) }
        var frame = -1L
    }

    private class Loaded(val m: DriveScene.Mesh, val vbo: Int)

    private inner class Scene : GLSurfaceView.Renderer {
        @Volatile var busy = true
        private var ok = false
        private lateinit var sky: Prog; private lateinit var flat: Prog; private lateinit var glow: Prog; private lateinit var edge: Prog; private lateinit var fill: Prog; private lateinit var mark: Prog
        private lateinit var path: Prog; private lateinit var house: Prog; private lateinit var plant: Prog; private lateinit var car: Prog; private lateinit var spot: Prog
        private lateinit var shade: Prog; private lateinit var walk: Prog; private lateinit var ring: Prog; private lateinit var isle: Prog; private lateinit var live: Prog; private lateinit var sign: Prog
        private var gemVbo = 0; private var gemN = 0
        private var quad = 0; private var carVbo = 0; private var carN = 0; private var beam = 0; private var beamN = 0
        private val chunks = LinkedHashMap<Long, Loaded>()
        private val ready = ConcurrentLinkedQueue<DriveScene.Mesh>()
        private val asked = HashSet<Long>()
        private var w = 1; private var h = 1
        private val mvp = FloatArray(16); private val eye = FloatArray(3); private val at = floatArrayOf(0f, 0f, 0f, 0f, 1f, 0f)
        private var frameNo = 0L; private var far = 720f; private var top = 0f
        private var cm = -1f                                   // gleitet zwischen den Ansichten
        private val pts = FloatArray(1200); private val band = DriveScene.Buf(4096); private var bandBuf: FloatBuffer = buf(FloatArray(4096))
        private var slowN = 0; private var lastAt = 0L; private var avg = 30f; private var warm = 0

        private fun buf(a: FloatArray): FloatBuffer = ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }
        private fun vbo(a: FloatArray): Int {
            val i = IntArray(1); GLES20.glGenBuffers(1, i, 0); GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, i[0])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, a.size * 4, buf(a), GLES20.GL_STATIC_DRAW)
            return i[0]
        }

        override fun onSurfaceCreated(g: GL10?, c: EGLConfig?) {
            chunks.clear(); synchronized(asked) { asked.clear() }; ready.clear()
            try {
                val s = DriveShaders
                sky = Prog(s.SKY_V, s.SKY_F); flat = Prog(s.V, s.FLAT_F); glow = Prog(s.V, s.GLOW_F); edge = Prog(s.V, s.EDGE_F); fill = Prog(s.V, s.FILL_F); mark = Prog(s.V, s.MARK_F)
                path = Prog(s.V, s.PATH_F); house = Prog(s.V, s.HOUSE_F); plant = Prog(s.V, s.PLANT_F); car = Prog(s.V, s.CAR_F); spot = Prog(s.V, s.SPOT_F)
                shade = Prog(s.V, s.SHADE_F); walk = Prog(s.V, s.WALK_F); ring = Prog(s.V, s.RING_F); isle = Prog(s.V, s.ISLE_F); live = Prog(s.V, s.LIVE_F); sign = Prog(s.V, s.SIGN_F)
                val gem = DriveTurns.gem(); gemVbo = vbo(gem); gemN = gem.size / DriveScene.STRIDE
                quad = vbo(floatArrayOf(-1f, 0f, -1f, -1f, -1f, 0f, 1f, 0f, -1f, 1f, -1f, 0f, 1f, 0f, 1f, 1f, 1f, 0f, -1f, 0f, -1f, -1f, -1f, 0f, 1f, 0f, 1f, 1f, 1f, 0f, -1f, 0f, 1f, -1f, 1f, 0f,
                    -1f, -1f, 0f, 0f, 0f, 0f, 1f, -1f, 0f, 0f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 0f, -1f, -1f, 0f, 0f, 0f, 0f, 1f, 1f, 0f, 0f, 0f, 0f, -1f, 1f, 0f, 0f, 0f, 0f))
                val cm = DriveScene.car(); carVbo = vbo(cm); carN = cm.size / DriveScene.STRIDE
                val b = DriveScene.Buf(); val n = 20
                for (i in 0 until n) {
                    val a0 = 6.2832f * i / n; val a1 = 6.2832f * (i + 1) / n
                    val x0 = cos(a0); val z0 = sin(a0); val x1 = cos(a1); val z1 = sin(a1)
                    b.v(x0, 0f, z0, 0f, 0f, 0f); b.v(x1, 0f, z1, 0f, 0f, 0f); b.v(x1, 1f, z1, 0f, 1f, 0f); b.v(x0, 0f, z0, 0f, 0f, 0f); b.v(x1, 1f, z1, 0f, 1f, 0f); b.v(x0, 1f, z0, 0f, 1f, 0f)
                }
                beam = vbo(b.a.copyOf(b.n)); beamN = b.count
                GLES20.glDisable(GLES20.GL_CULL_FACE); GLES20.glDepthFunc(GLES20.GL_LEQUAL)
                ok = true
            } catch (e: Throwable) {
                ok = false; Guard.log("3D-Navigation: $e")
                ui.post { if (!dead) { barSub.text = Rovia.t("3D geht auf diesem Gerät nicht", "3D does not work on this device") } }
            }
        }

        override fun onSurfaceChanged(g: GL10?, nw: Int, nh: Int) { w = max(1, nw); h = max(1, nh); GLES20.glViewport(0, 0, w, h); lastAt = 0 }

        private fun use(p: Prog) {
            GLES20.glUseProgram(p.id)
            if (p.frame == frameNo) return
            p.frame = frameNo
            for (i in DriveShaders.NAMES.indices) { val l = p.u(DriveShaders.NAMES[i]); if (l >= 0) GLES20.glUniform3f(l, pal[3 * i], pal[3 * i + 1], pal[3 * i + 2]) }
            GLES20.glUniform1f(p.u("uTime"), (SystemClock.uptimeMillis() % 1800000L) / 1000f); GLES20.glUniform1f(p.u("uFar"), far); GLES20.glUniform1f(p.u("uTop"), top)
            if (p !== sky) {
                GLES20.glUniformMatrix4fv(p.u("uMvp"), 1, false, mvp, 0); GLES20.glUniform3f(p.u("uEye"), eye[0], eye[1], eye[2])
                GLES20.glUniform2f(p.u("uEyeXz"), eye[0], eye[2]); GLES20.glUniform2f(p.u("uBound"), 0f, 0f)
            }
        }

        /** Dreiecke aus einem Puffer; sx/sy/sz strecken geht über eigene Netze, daher nur Verschiebung und Drehung. */
        private fun draw(p: Prog, vbo: Int, first: Int, n: Int, x: Float, y: Float, z: Float, rot: Float) {
            if (n <= 0) return
            GLES20.glUniform3f(p.u("uOff"), x, y, z); GLES20.glUniform1f(p.u("uRot"), rot)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
            GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 24, 0); GLES20.glVertexAttribPointer(1, 3, GLES20.GL_FLOAT, false, 24, 12)
            GLES20.glEnableVertexAttribArray(0); GLES20.glEnableVertexAttribArray(1)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, first, n)
        }

        private val tmp = DriveScene.Buf(256)
        /** Einmalige Fläche oder Säule in Metern (wenige Dreiecke, direkt aus dem Speicher). */
        private fun once(p: Prog, x: Float, y: Float, z: Float, rot: Float, src: DriveScene.Buf) {
            if (src.n == 0) return
            if (bandBuf.capacity() < src.n) bandBuf = buf(FloatArray(src.a.size))
            bandBuf.clear(); bandBuf.put(src.a, 0, src.n)
            GLES20.glUniform3f(p.u("uOff"), x, y, z); GLES20.glUniform1f(p.u("uRot"), rot)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            bandBuf.position(0); GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 24, bandBuf)
            bandBuf.position(3); GLES20.glVertexAttribPointer(1, 3, GLES20.GL_FLOAT, false, 24, bandBuf)
            GLES20.glEnableVertexAttribArray(0); GLES20.glEnableVertexAttribArray(1)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, src.count)
        }
        private fun plate(hx: Float, hz: Float, y: Float): DriveScene.Buf { tmp.n = 0; val b = tmp
            b.v(-hx, y, -hz, -1f, -1f, 0f); b.v(hx, y, -hz, 1f, -1f, 0f); b.v(hx, y, hz, 1f, 1f, 0f); b.v(-hx, y, -hz, -1f, -1f, 0f); b.v(hx, y, hz, 1f, 1f, 0f); b.v(-hx, y, hz, -1f, 1f, 0f); return b }

        private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

        override fun onDrawFrame(g: GL10?) {
            GLES20.glClearColor(pal[0], pal[1], pal[2], 1f); GLES20.glClearStencil(0)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT or GLES20.GL_STENCIL_BUFFER_BIT)
            if (!ok) return
            startAt = SystemClock.uptimeMillis()
            try { paint() } catch (e: Throwable) { ok = false; Guard.log("3D-Navigation: $e") }
        }

        private fun paint() {
            frameNo++
            motion.step(SystemClock.elapsedRealtime())
            val cx = motion.x; val cy = motion.y; val hd = motion.hd
            val have = !cx.isNaN()
            val m = if (have) DriveScene.metres(cy) else 1.0
            turns(cx, cy, m)
            // vor Kreisverkehr und Abzweig steigt die Kamera etwas, damit man alles überblickt
            val busyTurn = mode == 0 && turns.any { it.side != 0 && it.s < 125 && (it.s > 4 || it.round && !it.exit.isNaN() && it.exit > -4) }
            val want = if (busyTurn) .45f else mode.toFloat()
            cm = if (cm < 0) want else if (abs(cm - want) < .01f) want else cm + (want - cm) * if (busyTurn || cm < 1 && mode == 0) .06f else .13f
            val fwx = sin(hd); val fwz = -cos(hd); val rx = cos(hd); val rz = sin(hd)
            val lane = DriveTurns.lane(turns, 0f); val lx = rx * lane; val lz = rz * lane
            // Standpunkt je Ansicht: zurück, hoch, Blick voraus, Blickhöhe, Öffnung
            val tall = h > w; val fast = min(1f, motion.v / 33f)
            val a = min(1f, cm); val b = max(0f, cm - 1)
            val back = mix(mix(10.5f + 3f * fast, 30f, a), 0.18f * topH, b); val up = mix(mix(5.4f + 1.2f * fast, 21f, a), topH, b)
            val look = mix(mix(16f + 6f * fast, 46f, a), 0.27f * topH, b); val fov = (if (tall) 14f else 0f) + mix(50f, 42f, b)
            top = b
            val px = panX * b; val pz = panZ * b
            eye[0] = lx - fwx * back + px; eye[1] = up; eye[2] = lz - fwz * back + pz
            at[0] = lx + fwx * look + px; at[1] = 0.6f * (1 - b); at[2] = lz + fwz * look + pz
            far = mix(720f, 2600f, b)
            val asp = w.toFloat() / h
            DriveScene.camera(mvp, asp, fov, eye, at, mix(1f, 20f, b), 2400f)
            // Bild etwas nach oben schieben: Platz für Straßenname und Leiste unter dem Auto
            val lift = if (tall) .22f else mix(.11f, .16f, a) * (1 - b * .6f)
            for (i in 0..3) mvp[i * 4 + 1] += lift * mvp[i * 4 + 3]

            // Himmel
            GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDepthMask(false)
            val pitch = atan2(eye[1] - at[1], hypot(at[0] - eye[0], at[2] - eye[2]))
            use(sky)
            GLES20.glUniform2f(sky.u("uAsp"), asp, 1f); GLES20.glUniform1f(sky.u("uHor"), (tan(pitch.toDouble()) / tan(Math.toRadians(fov / 2.0))).toFloat() + lift)
            GLES20.glUniform1f(sky.u("uYaw"), min(.25f, asp * .3f) * sin(hd)); GLES20.glUniform1f(sky.u("uNight"), if (dark) 1f else 0f)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quad); GLES20.glVertexAttribPointer(0, 3, GLES20.GL_FLOAT, false, 24, 0); GLES20.glVertexAttribPointer(1, 3, GLES20.GL_FLOAT, false, 24, 12)
            GLES20.glEnableVertexAttribArray(0); GLES20.glEnableVertexAttribArray(1); GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 6, 6)
            use(flat); GLES20.glUniform1f(flat.u("uKind"), 0f); once(flat, eye[0], 0f, eye[2], 0f, plate(2300f, 2300f, 0f))
            if (!have) { pace(); return }

            load(cx, cy, m, px + fwx * (if (b > .5f) 0f else 240f), pz + fwz * (if (b > .5f) 0f else 240f), if (b > .5f) max(520f, topH * 1.45f) else 700f)
            // sichtbare Felder: nicht hinter der Kamera
            val list = ArrayList<Loaded>(chunks.size)
            for (l in chunks.values) {
                val ox = ((l.m.wx - cx) * m).toFloat(); val oz = ((l.m.wy - cy) * m).toFloat()
                if (b < .5f && (ox - eye[0]) * fwx + (oz - eye[2]) * fwz < -l.m.half * 1.45f) continue
                if (hypot(ox - eye[0], oz - eye[2]) < far + l.m.half * 1.5f) list += l
            }
            fun ox(l: Loaded) = ((l.m.wx - cx) * m).toFloat()
            fun oz(l: Loaded) = ((l.m.wy - cy) * m).toFloat()
            fun layer(p: Prog, k: Int) { use(p); for (l in list) draw(p, l.vbo, l.m.from[k], l.m.from[k + 1] - l.m.from[k], ox(l), 0f, oz(l), 0f) }

            // Wald und Wasser über die Schablone
            for (k in 0..1) {
                val kind = if (k == DriveScene.PARK) 2f else 1f
                for (l in list) {
                    val n = l.m.from[k + 1] - l.m.from[k]
                    if (n == 0) continue
                    use(flat); GLES20.glUniform1f(flat.u("uKind"), kind)
                    GLES20.glEnable(GLES20.GL_STENCIL_TEST); GLES20.glColorMask(false, false, false, false); GLES20.glStencilMask(1)
                    GLES20.glStencilFunc(GLES20.GL_ALWAYS, 0, 1); GLES20.glStencilOp(GLES20.GL_KEEP, GLES20.GL_KEEP, GLES20.GL_INVERT)
                    draw(flat, l.vbo, l.m.from[k], n, ox(l), 0f, oz(l), 0f)
                    GLES20.glColorMask(true, true, true, true); GLES20.glStencilFunc(GLES20.GL_EQUAL, 1, 1); GLES20.glStencilOp(GLES20.GL_ZERO, GLES20.GL_ZERO, GLES20.GL_ZERO)
                    once(flat, ox(l), 0f, oz(l), 0f, plate(l.m.half, l.m.half, 0f))
                    GLES20.glDisable(GLES20.GL_STENCIL_TEST)
                }
            }
            use(flat); GLES20.glUniform1f(flat.u("uKind"), 1f); layer(flat, DriveScene.RIVER)
            GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            if (deco && level < 2) { layer(shade, DriveScene.SHADE); GLES20.glDisable(GLES20.GL_BLEND); layer(walk, DriveScene.WALK) }
            GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE); layer(glow, DriveScene.GLOW); GLES20.glDisable(GLES20.GL_BLEND)
            layer(edge, DriveScene.EDGE); layer(fill, DriveScene.FILL); layer(ring, DriveScene.RING)
            GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA); layer(mark, DriveScene.MARK)
            // Abbiegespuren vor dem nächsten Manöver
            DriveTurns.lanes(turns, track, (along % 9000).toFloat(), bRoad, bEdge, bMark, bLive)
            if (bRoad.n > 0) {
                GLES20.glDisable(GLES20.GL_BLEND); use(edge); once(edge, 0f, 0f, 0f, 0f, bEdge); use(fill); once(fill, 0f, 0f, 0f, 0f, bRoad)
                GLES20.glEnable(GLES20.GL_BLEND); use(mark); once(mark, 0f, 0f, 0f, 0f, bMark)
            }

            // Fahrweg
            val n = motion.ahead(pts, if (b > .5f) 2200f else 760f)
            if (n > 1) {
                DriveScene.path(band, pts, n, ((motion.along.coerceAtLeast(0.0)) % 9000).toFloat()) { DriveTurns.lane(turns, it) }
                val wide = if (b > .3f) 1f + b * (topH / 330f) * 1.6f else 1f
                use(path); GLES20.glUniform1f(path.u("uWide"), 0f)
                if (wide > 1.01f) { widen(band, wide) }
                once(path, 0f, 0f, 0f, 0f, band)
            }
            if (bLive.n > 0) { use(live); once(live, 0f, 0f, 0f, 0f, bLive) }
            val r = motion.route
            use(spot)
            if (r != null) {
                val dx = ((r.x[r.n - 1] - cx) * m).toFloat(); val dz = ((r.y[r.n - 1] - cy) * m).toFloat()
                if (hypot(dx, dz) < far) {
                    GLES20.glUniform1f(spot.u("uBeam"), 0f); GLES20.glUniform4f(spot.u("uTint"), 1f, .82f, .42f, .85f); once(spot, dx, 0f, dz, 0f, plate(9f, 9f, 0f))
                }
            }
            // Ausfahrt aus dem Kreisverkehr
            val beat = .5f + .5f * sin((SystemClock.uptimeMillis() % 100000L) / 210f)
            for (t in turns) if (t.round && !t.exit.isNaN() && t.exit > -3 && t.exit < 330) {
                track.at(t.exit + 7, spotAt); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE); val q = 5f + 2.5f * beat
                GLES20.glUniform1f(spot.u("uBeam"), 0f); GLES20.glUniform4f(spot.u("uTint"), 1f, .78f, .35f, .9f); once(spot, spotAt[0], 0f, spotAt[1], 0f, plate(q, q, 0f)); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            }
            // Schatten
            val big = if (b > 0) 1f + b * (topH / 330f) * 4f else 1f
            GLES20.glUniform1f(spot.u("uBeam"), 0f); GLES20.glUniform4f(spot.u("uTint"), 0f, 0f, 0f, .78f); once(spot, lx, 0f, lz, hd, plate(1.75f * big, 3f * big, 0f))
            if (dark || b > .5f) { GLES20.glUniform4f(spot.u("uTint"), pal[24], pal[25], pal[26], if (b > .5f) .55f else .28f); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE); once(spot, lx, 0f, lz, hd, plate(3.4f * big, 4.6f * big, 0f)) }
            GLES20.glDisable(GLES20.GL_BLEND)

            // alles, was steht
            GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(true)
            if (deco && level < 2) { if (b < .6f) {
                layer(house, DriveScene.HOUSE)
                // Balkone, Türen, Lampen nur in der Nähe
                if (level < 1 || !auto) for (l in list) if (hypot(ox(l), oz(l)) < 390) draw(house, l.vbo, l.m.from[DriveScene.FINE], l.m.from[DriveScene.FINE + 1] - l.m.from[DriveScene.FINE], ox(l), 0f, oz(l), 0f)
            }; layer(plant, DriveScene.PLANT) }
            layer(isle, DriveScene.ISLE)
            // Leuchttafeln und Ausfahrtszeichen: immer sichtbar, auch hinter Häusern
            if (b < .5f && turns.isNotEmpty()) {
                GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA); use(sign)
                val nextUp = turns.firstOrNull { it.side != 0 && it.s > 1 }
                if (nextUp != null && nextUp.s < 260 && DriveTurns.sign(nextUp, track, tmp2)) { GLES20.glUniform1f(sign.u("uShow"), ((260 - nextUp.s) / 60f).coerceIn(0f, 1f) * ((nextUp.s - 1) / 9f).coerceIn(0f, 1f)); once(sign, 0f, 0f, 0f, 0f, tmp2) }
                GLES20.glUniform1f(sign.u("uShow"), 1f)
                for (t in turns) if (t.round && !t.exit.isNaN() && t.exit > 3 && t.exit < 260) { track.at(t.exit + 7, spotAt); draw(sign, gemVbo, 0, gemN, spotAt[0], 3f + .7f * beat, spotAt[1], (SystemClock.uptimeMillis() % 6283L) / 1000f * 2f) }
                GLES20.glDisable(GLES20.GL_BLEND); GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            }
            if (b > .3f) GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            use(car); GLES20.glUniform1f(car.u("uBrake"), motion.braking)
            if (big > 1.01f) { grow(big); once(car, lx, 0f, lz, hd, grown) } else draw(car, carVbo, 0, carN, lx, 0f, lz, hd)
            if (r != null) {
                val dx = ((r.x[r.n - 1] - cx) * m).toFloat(); val dz = ((r.y[r.n - 1] - cy) * m).toFloat()
                if (hypot(dx, dz) < far && b < .5f) {
                    // Lichtsäule am Ziel
                    GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE); GLES20.glDepthMask(false)
                    use(spot); GLES20.glUniform1f(spot.u("uBeam"), 1f); GLES20.glUniform4f(spot.u("uTint"), 1f, .74f, .34f, .75f)
                    tmp.n = 0; for (i in 0 until 20) { val a0 = 6.2832f * i / 20; val a1 = 6.2832f * (i + 1) / 20; val R = 4.5f; val H = 34f
                        val x0 = R * cos(a0); val z0 = R * sin(a0); val x1 = R * cos(a1); val z1 = R * sin(a1)
                        tmp.v(x0, 0f, z0, 0f, 0f, 0f); tmp.v(x1, 0f, z1, 0f, 0f, 0f); tmp.v(x1, H, z1, 0f, 1f, 0f); tmp.v(x0, 0f, z0, 0f, 0f, 0f); tmp.v(x1, H, z1, 0f, 1f, 0f); tmp.v(x0, H, z0, 0f, 1f, 0f) }
                    once(spot, dx, 0f, dz, 0f, tmp)
                    GLES20.glDisable(GLES20.GL_BLEND); GLES20.glDepthMask(true)
                }
            }
            GLES20.glDepthMask(true)
            busy = cm != want || ready.isNotEmpty()
            pace()
        }

        // ── Manöver voraus ──
        private var turns: List<DriveTurns.Turn> = emptyList()
        private var along = 0.0
        private val bRoad = DriveScene.Buf(2048); private val bEdge = DriveScene.Buf(2048); private val bMark = DriveScene.Buf(2048); private val bLive = DriveScene.Buf(4096); private val tmp2 = DriveScene.Buf(1024)
        private val spotAt = FloatArray(4)
        private var line: DriveMotion.Line? = null; private var tcx = 0.0; private var tcy = 0.0; private var tm = 1.0
        private val exits = HashMap<Int, Double>()
        private val track = object : DriveTurns.Track {
            override fun at(s: Float, o: FloatArray) {
                val l = line ?: return; val a = along + s
                o[0] = ((l.px(a) - tcx) * tm).toFloat(); o[1] = ((l.py(a) - tcy) * tm).toFloat()
                val dx = l.px(a + 1.2) - l.px(a - 1.2); val dy = l.py(a + 1.2) - l.py(a - 1.2); val q = hypot(dx, dy)
                if (q < 1e-13) { o[2] = 0f; o[3] = -1f } else { o[2] = (dx / q).toFloat(); o[3] = (dy / q).toFloat() }
                // vor dem Anfang der Route geradeaus weiter
                if (a < 1.5) { val u = l.px(6.0) - l.px(0.0); val w = l.py(6.0) - l.py(0.0); val e = hypot(u, w); if (e > 1e-13) { o[2] = (u / e).toFloat(); o[3] = (w / e).toFloat(); if (a < 0) { o[0] += o[2] * a.toFloat(); o[1] += o[3] * a.toFloat() } } }
            }
        }

        private fun turns(cx: Double, cy: Double, m: Double) {
            val l = motion.route
            if (l !== line) { line = l; exits.clear(); synchronized(oneWays) { oneWays.clear() } }
            along = motion.along; tcx = cx; tcy = cy; tm = m
            val idx = l?.route?.stepPtIdx
            if (l == null || along < 0 || idx == null) { turns = emptyList(); roundTurn = Float.NaN; return }
            val out = ArrayList<DriveTurns.Turn>(3)
            for (i in l.route.steps.indices) {
                if (i >= idx.size) break
                val s = (l.cum[idx[i].coerceIn(0, l.n - 1)] - along).toFloat(); val st = l.route.steps[i]
                if (s < -260 || st.icon == 0 && st.lanes == null || st.icon == 9) continue
                if (s > 340 || out.size > 3) break
                val one = synchronized(oneWays) { oneWays[i] }
                if (one == null && st.lanes != null) {
                    synchronized(oneWays) { oneWays[i] = false }
                    val p = l.cum[idx[i].coerceIn(0, l.n - 1)] - 25; val x = l.px(p); val y = l.py(p); val h = Math.toDegrees(atan2(l.px(p + 3) - x, -(l.py(p + 3) - y))).toFloat()
                    try { work.execute { val v = Packs.oneWay(LiveMapView.lat(y), LiveMapView.lon(x), (h + 360) % 360); synchronized(oneWays) { oneWays[i] = v } } } catch (_: Throwable) { }
                }
                val t = DriveTurns.Turn(s, st.icon, st.lanes, one ?: false)
                if (t.round) {
                    val e = exits[i] ?: find(t)?.also { exits[i] = it }
                    if (e != null) t.exit = (e - along).toFloat()
                    if (s < -20 && (e == null || t.exit < -12)) continue
                    if (e != null && s > -5) {
                        // Winkel der Ausfahrt für das Zeichen in der Anzeige
                        val a0 = along + s; val hi = atan2(l.px(a0 - 6) - l.px(a0 - 18), -(l.py(a0 - 6) - l.py(a0 - 18))); val ho = atan2(l.px(e + 18) - l.px(e + 6), -(l.py(e + 18) - l.py(e + 6)))
                        if (out.none { it.round }) roundTurn = (((Math.toDegrees(ho - hi) + 540) % 360) - 180).toFloat()
                    }
                } else if (s < -20) continue
                out += t
            }
            turns = out
        }

        /** Den Ring zur Einfahrt suchen und messen, wo die Route ihn verlässt. */
        private fun find(t: DriveTurns.Turn): Double? {
            track.at(t.s + 3, spotAt); var best: FloatArray? = null; var bd = 16f
            for (c in chunks.values) for (r in c.m.rounds) {
                val x = ((c.m.wx - tcx) * tm).toFloat() + r[0]; val z = ((c.m.wy - tcy) * tm).toFloat() + r[1]; val d = abs(hypot(x - spotAt[0], z - spotAt[1]) - r[2])
                if (d < bd) { bd = d; best = floatArrayOf(x, z, r[2], r[3]) }
            }
            val b = best ?: return null
            val e = DriveTurns.exit(t, track, b[0], b[1], b[2], b[3])
            return if (e.isNaN()) null else along + e
        }

        private val grown = DriveScene.Buf(8192); private var grownK = 0f
        private fun grow(k: Float) {
            if (abs(k - grownK) < .01f) return
            grownK = k; val a = DriveScene.car(); grown.n = 0
            var i = 0
            while (i < a.size) { grown.v(a[i] * k, a[i + 1] * k, a[i + 2] * k, a[i + 3], a[i + 4], a[i + 5]); i += DriveScene.STRIDE }
        }
        /** Von oben wäre der Fahrweg zu dünn: das Band quer verbreitern (links und rechts gehören paarweise zusammen). */
        private fun widen(b: DriveScene.Buf, k: Float) {
            var i = 0
            val s = DriveScene.STRIDE
            while (i + 6 * s <= b.n) {
                // Reihenfolge je Stück: l0 r0 r1 | l0 r1 l1
                val lx0 = b.a[i]; val lz0 = b.a[i + 2]; val rx0 = b.a[i + s]; val rz0 = b.a[i + s + 2]; val rx1 = b.a[i + 2 * s]; val rz1 = b.a[i + 2 * s + 2]; val lx1 = b.a[i + 5 * s]; val lz1 = b.a[i + 5 * s + 2]
                val mx0 = (lx0 + rx0) / 2; val mz0 = (lz0 + rz0) / 2; val mx1 = (lx1 + rx1) / 2; val mz1 = (lz1 + rz1) / 2
                fun put(v: Int, x: Float, z: Float, mx: Float, mz: Float) { b.a[i + v * s] = mx + (x - mx) * k; b.a[i + v * s + 2] = mz + (z - mz) * k }
                put(0, lx0, lz0, mx0, mz0); put(1, rx0, rz0, mx0, mz0); put(2, rx1, rz1, mx1, mz1); put(3, lx0, lz0, mx0, mz0); put(4, rx1, rz1, mx1, mz1); put(5, lx1, lz1, mx1, mz1)
                i += 6 * s
            }
        }

        /** Felder rund um den Blickpunkt anfordern, fertige übernehmen (eines je Bild), weit entfernte freigeben. */
        private fun load(cx: Double, cy: Double, m: Double, ax: Float, az: Float, reach: Float) {
            ready.poll()?.let { me ->
                val k = key(me.x, me.y)
                if (me.data.isNotEmpty()) chunks[k] = Loaded(me, vbo(me.data)).also { me.data = FloatArray(0) } else chunks[k] = Loaded(me, 0)
                synchronized(asked) { asked.remove(k) }
            }
            if (frameNo % 8 != 1L) return
            val n = 1 shl DriveScene.Z; val side = (m / n).toFloat()
            val gx = cx + ax / m; val gy = cy + az / m; val r = (reach / side).toInt() + 1
            val want = ArrayList<IntArray>()
            for (j in -r..r) for (i in -r..r) {
                val x = floor(gx * n).toInt() + i; val y = floor(gy * n).toInt() + j
                val dist = hypot(((x + .5) / n - gx) * m, ((y + .5) / n - gy) * m)
                if (dist < reach + side * .4 && !chunks.containsKey(key(x, y)) && synchronized(asked) { !asked.contains(key(x, y)) }) want += intArrayOf(x, y, hypot(((x + .5) / n - cx) * m, ((y + .5) / n - cy) * m).toInt())
            }
            want.sortBy { it[2] }
            for (q in want.take(4)) {
                if (synchronized(asked) { asked.size } > 6) break
                val k = key(q[0], q[1]); synchronized(asked) { asked.add(k) }
                try { work.execute { try { ready += DriveScene.build(q[0], q[1], Packs.scene(q[0] shr 2, q[1] shr 2), deco) } catch (e: Throwable) { Guard.log("3D-Feld: $e"); synchronized(asked) { asked.remove(k) } } } } catch (_: Throwable) { }
            }
            if (chunks.size > 44) {
                val it = chunks.entries.iterator()
                while (it.hasNext()) { val e = it.next().value; if (hypot((e.m.wx - gx) * m, (e.m.wy - gy) * m) > reach + side * 2.2) { if (e.vbo != 0) GLES20.glDeleteBuffers(1, intArrayOf(e.vbo), 0); it.remove() } }
            }
        }
        private fun key(x: Int, y: Int) = x.toLong() shl 32 or y.toLong()

        /** Zu langsam über längere Zeit: gröberes Bild, danach ohne Häuser und Bäume. */
        private fun pace() {
            val t0 = SystemClock.uptimeMillis()
            if (!auto) return
            GLES20.glFinish()
            val d = (SystemClock.uptimeMillis() - startAt).toFloat()
            if (warm < 60) { warm++; lastAt = t0; return }
            avg += (d - avg) * .05f
            if (avg > 48f) { if (++slowN > 45) { slowN = 0; warm = 0; avg = 30f; ui.post { slower() } } } else slowN = 0
        }
        private var startAt = 0L
    }
}

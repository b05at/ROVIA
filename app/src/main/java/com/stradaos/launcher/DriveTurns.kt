package com.stradaos.launcher

import com.irvingguerra.litedash.feature.map.GraphTiles
import com.irvingguerra.litedash.feature.map.PointList
import com.irvingguerra.litedash.feature.map.RoadGraph
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Abbiegen und Kreisverkehre in der 3D-Navigation: Spuren mit Pfeilen, Leuchttafeln, der eigene Platz auf der Fahrbahn. Ohne Android. */
internal object DriveTurns {
    /** Breite einer Abbiegespur in Metern und Länge, auf der sie gezeigt wird. */
    const val W = 3.1f
    const val LEN = 95f
    const val LANE = 1.6f

    /** Ein Manöver voraus: s und exit in Metern ab dem Auto entlang der Route; exit nur im Kreisverkehr. */
    class Turn(val s: Float, val icon: Int, val lanes: IntArray?, val oneWay: Boolean) {
        var exit = Float.NaN
        val round get() = icon == 8
        /** +1 rechts, −1 links, 0 geradeaus. */
        val side get() = when (icon) { 1, 2, 3, 8 -> 1; 4, 5, 6, 7 -> -1; else -> 0 }
        private val n get() = lanes?.size ?: 0
        fun offset(i: Int) = (if (oneWay) -n * W / 2 else 0.15f) + (i + .5f) * W
        /** Die Spur, in die man gehört: beim Linksabbiegen die linke der passenden, sonst die rechte. */
        val pick: Int get() { val l = lanes ?: return -1; val ok = l.indices.filter { l[it] and Nav.LANE_VALID != 0 }; return if (ok.isEmpty()) -1 else if (side < 0) ok.first() else ok.last() }
        val shows get() = n >= 2 && pick >= 0
    }

    /** Punkt der Route s Meter vor (oder hinter) dem Auto: x, z, Richtung dx, dz. */
    interface Track { fun at(s: Float, o: FloatArray) }

    private fun step(a: Float, b: Float, v: Float): Float { val t = ((v - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    /** Seitlicher Abstand von der Straßenmitte (rechts positiv), s Meter voraus. */
    fun lane(turns: List<Turn>, s: Float): Float {
        var v = LANE
        for (t in turns) {
            if (t.shows) { val k = step(t.s - LEN, t.s - LEN + 32, s) * (1 - step(t.s - 3, t.s + 13, s)); v += (t.offset(t.pick) - v) * k }
            if (t.round && !t.exit.isNaN()) v += (0.2f - v) * step(t.s - 7, t.s + 3, s) * (1 - step(t.exit - 3, t.exit + 9, s))
        }
        return v
    }

    /**
     * Zeichnet die Spuren vor den Manövern: road = Fahrbahn, edge = Rand, mark = Linien, live = Flächen und Pfeile.
     * Ohne Spurangaben kommen die Pfeile auf den eigenen Fahrweg.
     */
    fun lanes(turns: List<Turn>, tr: Track, along: Float, road: DriveScene.Buf, edge: DriveScene.Buf, mark: DriveScene.Buf, live: DriveScene.Buf) {
        road.n = 0; edge.n = 0; mark.n = 0; live.n = 0
        val p = FloatArray(4)
        for (t in turns) {
            if (t.s > 340 || t.s < 0) continue
            val end = t.s - 5
            if (t.shows) {
                val l = t.lanes!!; val from = max(t.s - LEN + 12, -16f)
                if (end - from > 6) {
                    val n = max(2, ((end - from) / 5).toInt() + 1)
                    fun line(off: Float) = FloatArray(n * 2).also { q -> for (i in 0 until n) { tr.at(from + (end - from) * i / (n - 1), p); q[2 * i] = p[0] - p[3] * off; q[2 * i + 1] = p[1] + p[2] * off } }
                    val c = line((t.offset(0) + t.offset(l.size - 1)) / 2); val hw = l.size * W / 2 + .15f
                    DriveScene.ribbon(edge, c, n, hw + .38f, 3f, false); DriveScene.ribbon(road, c, n, hw, 0f, false)
                    for (i in 0..l.size) DriveScene.ribbon(mark, line(t.offset(0) - W / 2 + i * W), n, .09f, 0f, false)
                    for (i in l.indices) if (l[i] and Nav.LANE_VALID != 0) DriveScene.ribbon(live, line(t.offset(i)), n, W / 2 - .2f, 3f, false, 0f, along + from)
                }
                for (d in floatArrayOf(13f, 40f, 67f)) for (i in l.indices) {
                    val s = t.s - d
                    if (s < -8) continue
                    tr.at(s, p); val o = t.offset(i)
                    glyph(live, p[0] - p[3] * o, p[1] + p[2] * o, p[2], p[3], l[i], 1f, if (i == t.pick) 2f else if (l[i] and Nav.LANE_VALID != 0) 1f else 0f, along + s)
                }
            } else if (t.side != 0 && !t.round) for (d in floatArrayOf(13f, 38f, 63f)) {
                val s = t.s - d
                if (s < 2) continue
                tr.at(s, p); val o = lane(turns, s)
                glyph(live, p[0] - p[3] * o, p[1] + p[2] * o, p[2], p[3], bit(t.icon), 1.12f, 2f, along + s)
            }
        }
    }

    private fun bit(icon: Int) = when (icon) { 1 -> Nav.LANE_SLIGHT_RIGHT; 2 -> Nav.LANE_RIGHT; 3 -> Nav.LANE_SHARP_RIGHT; 4 -> Nav.LANE_UTURN; 5 -> Nav.LANE_SHARP_LEFT; 6 -> Nav.LANE_LEFT; 7 -> Nav.LANE_SLIGHT_LEFT; else -> Nav.LANE_STRAIGHT }

    /** Fahrbahnpfeil aus Schaft und einer Spitze je Richtung. (dx, dz) = Fahrtrichtung. */
    private fun glyph(o: DriveScene.Buf, x: Float, z: Float, dx: Float, dz: Float, bits: Int, k: Float, kind: Float, u: Float) {
        fun v(r: Float, f: Float) { val a = r * k; val b = (f - 3f) * k * 1.65f   // wie auf der Straße in die Länge gezogen
            o.v(x - dz * a + dx * b, 0f, z + dx * a + dz * b, u + b, 0f, kind) }
        fun bar(r0: Float, f0: Float, r1: Float, f1: Float) {
            val l = hypot(r1 - r0, f1 - f0); val nr = -(f1 - f0) / l * .21f; val nf = (r1 - r0) / l * .21f
            v(r0 - nr, f0 - nf); v(r0 + nr, f0 + nf); v(r1 + nr, f1 + nf); v(r0 - nr, f0 - nf); v(r1 + nr, f1 + nf); v(r1 - nr, f1 - nf)
        }
        fun head(r: Float, f: Float, dr: Float, df: Float) { v(r + dr * 1.6f, f + df * 1.6f); v(r - df * .72f, f + dr * .72f); v(r + df * .72f, f - dr * .72f) }
        val straight = bits and Nav.LANE_STRAIGHT != 0
        var any = false
        for ((b, s) in arrayOf(Nav.LANE_RIGHT to 1f, Nav.LANE_LEFT to -1f)) if (bits and b != 0) { bar(0f, 2.6f, .72f * s, 3.2f); head(.62f * s, 3.2f, s, 0f); any = true }
        for ((b, s) in arrayOf(Nav.LANE_SLIGHT_RIGHT to 1f, Nav.LANE_SLIGHT_LEFT to -1f)) if (bits and b != 0) { bar(0f, 2.5f, .62f * s, 3.8f); head(.55f * s, 3.65f, .5f * s, .866f); any = true }
        for ((b, s) in arrayOf(Nav.LANE_SHARP_RIGHT to 1f, Nav.LANE_SHARP_LEFT to -1f)) if (bits and b != 0) { bar(0f, 3f, .75f * s, 2.9f); head(.6f * s, 2.95f, .72f * s, -.69f); any = true }
        if (bits and Nav.LANE_UTURN != 0) { bar(0f, 3.4f, -1f, 3.4f); bar(-1f, 3.5f, -1f, 2.4f); head(-1f, 2.5f, 0f, -1f); bar(0f, 2.5f, 0f, 3.5f); any = true }
        if (straight || !any) { bar(0f, 0f, 0f, 4.3f); head(0f, 4.2f, 0f, 1f) } else bar(0f, 0f, 0f, 2.75f)
    }

    /** Leuchttafel hinter dem Abzweig, quer zur Anfahrt. Gibt false zurück, wenn hier keine hingehört. */
    fun sign(t: Turn, tr: Track, o: DriveScene.Buf): Boolean {
        o.n = 0
        if (t.side == 0) return false
        val a = FloatArray(4); val c = FloatArray(4)
        tr.at(t.s - 5, a); tr.at(t.s, c)
        val dx = a[2]; val dz = a[3]; val sd = t.side.toFloat()
        // im Kreisverkehr steht sie auf der Insel, sonst gegenüber der Einmündung
        val ahead = if (t.round) 7.5f else 10f
        // weit weg größer, damit man sie früh erkennt
        val g = (t.s / 42f).coerceIn(1.15f, 2.5f)
        val n = 4; val step = 2.0f * g; val y0 = 1.5f; val h = 1.05f * g
        val bx = c[0] + dx * ahead - dz * 1.2f; val bz = c[1] + dz * ahead + dx * 1.2f
        fun v(r: Float, y: Float, u: Float, vv: Float, k: Float) = o.v(bx - dz * r, y, bz + dx * r, u, vv, k)
        val hw = n * step / 2 + .55f * g; val ym = y0 + h
        for (i in intArrayOf(0, 1, 2, 0, 2, 3)) { val u = if (i == 0 || i == 3) -1f else 1f; val q = if (i < 2) -1f else 1f; v(u * hw, ym + q * (h + .42f * g), u, -1f, q) }
        for (i in 0 until n) {
            val m = (i - (n - 1) / 2f) * step * sd
            fun e(r: Float, y: Float) = v(m + r * sd, ym + y * h, i.toFloat(), 1f, 0f)
            for (q in intArrayOf(1, -1)) { e(-.80f * g, 1f * q); e(-.10f * g, 1f * q); e(.80f * g, 0f); e(-.80f * g, 1f * q); e(.80f * g, 0f); e(.10f * g, 0f) }
        }
        return true
    }

    /** Hängende Spitze über der Ausfahrt (dreht und wippt im Zeichner). */
    fun gem(): FloatArray {
        val o = DriveScene.Buf(512)
        for (i in 0 until 6) {
            val a = 6.2832f * i / 6; val b = 6.2832f * (i + 1) / 6; val r = 1.7f; val k = i * .8f
            o.v(r * cos(a), 3.8f, r * sin(a), k, 1f, 0f); o.v(r * cos(b), 3.8f, r * sin(b), k, 1f, 0f); o.v(0f, 0f, 0f, k, 1f, 0f)
            o.v(r * cos(a), 3.8f, r * sin(a), k, 1f, 0f); o.v(r * cos(b), 3.8f, r * sin(b), k, 1f, 0f); o.v(0f, 4.7f, 0f, k + 1f, 1f, 0f)
        }
        return o.a.copyOf(o.n)
    }

    /** Wo die Route den Ring wieder verlässt: Meter ab dem Auto; ring = x, z, Halbmesser relativ zum Auto. */
    fun exit(t: Turn, tr: Track, x: Float, z: Float, r: Float, hw: Float): Float {
        val p = FloatArray(4); var s = t.s + 3; val stop = t.s + 6.2832f * r + 25
        var inside = false
        while (s < stop) { tr.at(s, p); val d = hypot(p[0] - x, p[1] - z); if (d < r + hw * .6f) inside = true else if (inside) return s; s += 1.5f }
        return Float.NaN
    }

    // ── aus dem Straßennetz ──

    /** Kreisverkehre, deren Mitte in der Kachel (x, y) der Stufe 14 liegt: x, y (Kacheleinheiten), Halbmesser, halbe Breite (m). */
    fun rounds(g: RoadGraph, x: Int, y: Int): List<FloatArray> {
        val n = (1 shl 14).toDouble(); val m = .0016
        fun lat(v: Double) = Math.toDegrees(Math.atan(Math.sinh(PI * (1 - 2 * v / n))))
        fun wx(lo: Double) = (lo + 180) / 360 * n
        fun wy(la: Double): Double { val r = Math.toRadians(la); return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / PI) / 2 * n }
        val west = x / n * 360 - 180; val east = (x + 1) / n * 360 - 180; val north = lat(y.toDouble()); val south = lat(y + 1.0)
        class E(val a: Int, val b: Int, val p: DoubleArray, val half: Float)
        val edges = HashMap<Int, E>(); val pts = PointList()
        GraphTiles.forEachEdge(g, south - m, north + m, west - m, east + m) { h, from ->
            val e = g.halfEdge(h)
            if (!g.roundabout(e) || edges.containsKey(e)) return@forEachEdge
            val to = g.halfTarget(h); pts.clear(); pts.add(g.latE6(from), g.lonE6(from)); g.addShape(e, from, to, g.halfReversed(h), pts)
            edges[e] = E(from, to, DoubleArray(pts.size * 2) { if (it % 2 == 0) wx(pts.lon(it / 2) / 1e6) else wy(pts.lat(it / 2) / 1e6) }, DriveScene.HALF[GraphTiles.tierOf(g.roadClass(e)).ordinal])
        }
        val up = HashMap<Int, Int>()
        fun root(v: Int): Int { var r = v; while (true) { val q = up[r] ?: return r; if (q == r) return r; r = q } }
        for (e in edges.values) { val a = root(e.a); val b = root(e.b); if (a != b) up[a] = b }
        val metre = DriveScene.metres((y + .5) / n) / n
        val out = ArrayList<FloatArray>()
        for (ring in edges.values.groupBy { root(it.a) }.values) {
            // Mitte: nach Länge gewichtetes Mittel, damit dicht gesetzte Punkte nicht ziehen
            var sx = 0.0; var sy = 0.0; var sl = 0.0
            for (e in ring) for (i in 2 until e.p.size step 2) { val l = hypot(e.p[i] - e.p[i - 2], e.p[i + 1] - e.p[i - 1]); sx += l * (e.p[i] + e.p[i - 2]) / 2; sy += l * (e.p[i + 1] + e.p[i - 1]) / 2; sl += l }
            if (sl <= 0) continue
            val cx = sx / sl; val cy = sy / sl; val r = sl * metre / (2 * PI)
            if (cx < x || cx >= x + 1 || cy < y || cy >= y + 1 || r < 4 || r > 70) continue
            // nur runde: der Abstand der Punkte zur Mitte schwankt wenig (sonst ist der Ring unvollständig oder länglich)
            var worst = 0.0
            for (e in ring) for (i in e.p.indices step 2) worst = max(worst, abs(hypot(e.p[i] - cx, e.p[i + 1] - cy) * metre - r) / r)
            if (worst > .22) continue
            out += floatArrayOf(((cx - x) * 4096).toFloat(), ((cy - y) * 4096).toFloat(), r.toFloat(), min(r.toFloat() * .55f, max(3.2f, ring.maxOf { it.half } * .82f)))
        }
        return out
    }
}

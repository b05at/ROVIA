package com.stradaos.launcher

import com.irvingguerra.litedash.feature.map.Shape
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Die Welt der 3D-Navigation als Dreiecke, ohne Android: Straßen, Wasser und Wald aus den Offline-Karten, dazu Häuser, Palmen
 * und Bäume als Kulisse (die Karten enthalten keine Gebäude). Ein Eckpunkt hat 6 Werte: x (Osten), y (oben), z (Süden) in Metern
 * ab der Mitte des Feldes, dann u, v und k; was die drei bedeuten, steht bei der jeweiligen Ebene in [DriveShaders].
 */
internal object DriveScene {
    const val STRIDE = 6
    const val CIRC = 40075016.686
    /** Felder der Stufe 16: in Österreich rund 410 m Seitenlänge. */
    const val Z = 16

    const val PARK = 0; const val WATER = 1; const val RIVER = 2; const val GLOW = 3; const val EDGE = 4; const val FILL = 5; const val MARK = 6
    const val HOUSE = 7; const val PLANT = 8; const val LAYERS = 9

    /** Halbe Breite je Straßenklasse: Autobahn, Bundes-, Landes-, Orts-, Zufahrtsstraße. */
    val HALF = floatArrayOf(5.6f, 4.6f, 4.0f, 3.2f, 1.9f)

    class Tile(val roads: List<List<Shape>>, val oneway: List<BooleanArray>, val water: List<Shape>, val parks: List<Shape>, val rivers: List<Shape>)

    class Mesh(val x: Int, val y: Int, val data: FloatArray, /** Anfang je Ebene, in Eckpunkten; am Ende die Gesamtzahl. */ val from: IntArray, val half: Float) {
        /** Mitte des Feldes in Weltkoordinaten (0..1). */
        val wx = (x + 0.5) / (1 shl Z)
        val wy = (y + 0.5) / (1 shl Z)
    }

    class Buf(n: Int = 4096) {
        var a = FloatArray(n)
        var n = 0
        fun v(x: Float, y: Float, z: Float, u: Float, v: Float, k: Float) {
            if (n + STRIDE > a.size) a = a.copyOf(a.size * 2)
            a[n++] = x; a[n++] = y; a[n++] = z; a[n++] = u; a[n++] = v; a[n++] = k
        }
        val count get() = n / STRIDE
    }

    private class Seg(val ax: Float, val az: Float, val bx: Float, val bz: Float, val half: Float) {
        fun dist(x: Float, z: Float): Float {
            val dx = bx - ax; val dz = bz - az; val l = dx * dx + dz * dz
            val t = if (l == 0f) 0f else (((x - ax) * dx + (z - az) * dz) / l).coerceIn(0f, 1f)
            return hypot(x - ax - t * dx, z - az - t * dz)
        }
    }

    private fun hash(a: Int, b: Int): Float {
        var h = a * 374761393 + b * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0xFFFF) / 65536f
    }

    fun metres(wy: Double): Double = CIRC / Math.cosh(PI * (1 - 2 * wy))

    /** Das Feld (x, y) der Stufe 16 aus seinen Kacheln der Stufe 14. */
    fun build(x: Int, y: Int, tiles: List<Tile>, deco: Boolean): Mesh {
        val m = metres((y + 0.5) / (1 shl Z))
        val side = (m / (1 shl Z)).toFloat(); val half = side / 2
        val unit = (m / (1 shl 14) / 4096).toFloat()
        val ox = ((x and 3) + 0.5f) * 1024f; val oy = ((y and 3) + 0.5f) * 1024f
        fun px(v: Float) = (v - ox) * unit
        val b = Array(LAYERS) { Buf(if (it in GLOW..FILL) 8192 else 1024) }
        val reach = half / unit + 90 / unit
        val near = ArrayList<Seg>()                       // Straßen im Feld und bis 90 m daneben: dort steht kein Haus
        class Line(val p: FloatArray, val tier: Int, val one: Boolean)
        val lines = ArrayList<Line>()
        for (t in tiles) for (tier in 4 downTo 0) for ((si, s) in t.roads[tier].withIndex()) {
            if (!s.touches(ox - reach, oy - reach, ox + reach, oy + reach)) continue
            for (i in s.parts.indices) {
                val a = s.parts[i]; val e = if (i + 1 < s.parts.size) s.parts[i + 1] else s.points.size / 2
                var cur = ArrayList<Float>()
                fun flush() { if (cur.size >= 4) lines += Line(cur.toFloatArray(), tier, t.oneway[tier].getOrElse(si) { false }); cur = ArrayList() }
                for (k in a until e - 1) {
                    val x0 = px(s.points[2 * k]); val z0 = (s.points[2 * k + 1] - oy) * unit
                    val x1 = px(s.points[2 * k + 2]); val z1 = (s.points[2 * k + 3] - oy) * unit
                    if (max(abs(x0 + x1), abs(z0 + z1)) / 2 < half + 90 + hypot(x1 - x0, z1 - z0) / 2) near += Seg(x0, z0, x1, z1, HALF[tier])
                    // was aus dem Feld ragt, übernimmt das Nachbarfeld (nach der Mitte des Stücks)
                    val mx = (x0 + x1) / 2; val mz = (z0 + z1) / 2
                    if (mx >= -half && mx < half && mz >= -half && mz < half) {
                        if (cur.isEmpty()) { cur.add(x0); cur.add(z0) }
                        cur.add(x1); cur.add(z1)
                    } else flush()
                }
                flush()
            }
        }
        for (l in lines) {
            val h = HALF[l.tier]; val k = l.tier.toFloat()
            if (l.tier < 4) ribbon(b[GLOW], l.p, l.p.size / 2, h + if (l.tier < 2) 7f else 4.5f, k, false)
            ribbon(b[EDGE], l.p, l.p.size / 2, h + if (l.tier < 3) 0.42f else 0.26f, k, true)
            ribbon(b[FILL], l.p, l.p.size / 2, h, k, true)
            if (l.tier < 4) marks(b[MARK], l.p, h, l.tier, l.one)
        }
        for (t in tiles) {
            for (s in t.parks) area(b[PARK], s, ox, oy, unit, half)
            for (s in t.water) area(b[WATER], s, ox, oy, unit, half)
            for (s in t.rivers) if (s.touches(ox - 512, oy - 512, ox + 512, oy + 512)) for (i in s.parts.indices) {
                val a = s.parts[i]; val e = if (i + 1 < s.parts.size) s.parts[i + 1] else s.points.size / 2
                for (q in a until e - 1) {
                    val p = floatArrayOf(px(s.points[2 * q]), (s.points[2 * q + 1] - oy) * unit, px(s.points[2 * q + 2]), (s.points[2 * q + 3] - oy) * unit)
                    if (abs(p[0] + p[2]) / 2 <= half && abs(p[1] + p[3]) / 2 <= half) ribbon(b[RIVER], p, 2, 4f, 0f, true)
                }
            }
        }
        if (deco) deco(b, lines.map { Triple(it.p, it.tier, it.one) }, near, tiles, x, y, ox, oy, unit, half)
        val from = IntArray(LAYERS + 1)
        for (i in 0 until LAYERS) from[i + 1] = from[i] + b[i].count
        val all = FloatArray(from[LAYERS] * STRIDE)
        for (i in 0 until LAYERS) System.arraycopy(b[i].a, 0, all, from[i] * STRIDE, b[i].n)
        return Mesh(x, y, all, from, half)
    }

    // ── flach ──

    /** Band entlang der Punkte p (x, z …) mit Gehrung; u = Meter ab dem Anfang, v = −1 … 1 quer. */
    fun ribbon(o: Buf, p: FloatArray, n: Int, w: Float, k: Float, caps: Boolean, y: Float = 0f, u0: Float = 0f) {
        if (n < 2) return
        var u = u0
        var lx = 0f; var lz = 0f; var rx = 0f; var rz = 0f
        for (i in 0 until n) {
            val x = p[2 * i]; val z = p[2 * i + 1]
            var ax = 0f; var az = 0f; var bx = 0f; var bz = 0f
            if (i > 0) { ax = x - p[2 * i - 2]; az = z - p[2 * i - 1]; val l = hypot(ax, az); if (l > 1e-4f) { ax /= l; az /= l }; }
            if (i < n - 1) { bx = p[2 * i + 2] - x; bz = p[2 * i + 3] - z; val l = hypot(bx, bz); if (l > 1e-4f) { bx /= l; bz /= l } }
            if (i == 0) { ax = bx; az = bz }
            if (i == n - 1) { bx = ax; bz = az }
            var tx = ax + bx; var tz = az + bz
            val tl = hypot(tx, tz)
            if (tl < 0.05f) { tx = ax; tz = az } else { tx /= tl; tz /= tl }
            val c = max(0.55f, tx * ax + tz * az)
            val nx = -tz * w / c; val nz = tx * w / c          // rechts der Fahrtrichtung (z zeigt nach Süden)
            val l1 = x - nx; val l2 = z - nz; val r1 = x + nx; val r2 = z + nz
            if (i > 0) {
                val u1 = u + hypot(x - p[2 * i - 2], z - p[2 * i - 1])
                o.v(lx, y, lz, u, -1f, k); o.v(rx, y, rz, u, 1f, k); o.v(r1, y, r2, u1, 1f, k)
                o.v(lx, y, lz, u, -1f, k); o.v(r1, y, r2, u1, 1f, k); o.v(l1, y, l2, u1, -1f, k)
                u = u1
            }
            lx = l1; lz = l2; rx = r1; rz = r2
        }
        if (caps) { cap(o, p[0], p[1], p[2], p[3], w, k, y); cap(o, p[2 * n - 2], p[2 * n - 1], p[2 * n - 4], p[2 * n - 3], w, k, y) }
    }

    /** Runder Abschluss: füllt an Kreuzungen die Lücken zwischen den Straßen. */
    private fun cap(o: Buf, x: Float, z: Float, inX: Float, inZ: Float, w: Float, k: Float, y: Float) {
        val a0 = atan2(z - inZ, x - inX) - (PI / 2).toFloat()
        val n = 6
        for (i in 0 until n) {
            val a = a0 + (PI * i / n).toFloat(); val b = a0 + (PI * (i + 1) / n).toFloat()
            o.v(x, y, z, 0f, 0f, k); o.v(x + w * cos(a), y, z + w * sin(a), 0f, 1f, k); o.v(x + w * cos(b), y, z + w * sin(b), 0f, 1f, k)
        }
    }

    /** Mittellinie gestrichelt (oder Fahrstreifen der Autobahn), an den Enden frei für die Kreuzung. k = 0 weiß, 1 gelb. */
    private fun marks(o: Buf, p: FloatArray, h: Float, tier: Int, one: Boolean) {
        var len = 0f
        for (i in 2 until p.size step 2) len += hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1])
        val free = if (tier < 2) 5f else 9f
        if (one && tier > 1 || len < 2 * free + 4) return
        val on = if (tier == 0) 6f else 3f; val gap = if (tier == 0) 9f else 5f
        val w = if (tier < 2) 0.13f else 0.1f
        var at = 0f; var next = free
        val yellow = if (!one && tier < 3) 1f else 0f
        for (i in 2 until p.size step 2) {
            val l = hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1])
            if (l < 1e-3f) continue
            val dx = (p[i] - p[i - 2]) / l; val dz = (p[i + 1] - p[i - 1]) / l
            while (next < at + l && next < len - free) {
                val s = max(next, at) - at; val e = min(min(next + on, at + l), len - free) - at
                if (e > s) quad(o, p[i - 2] + dx * s, p[i - 1] + dz * s, p[i - 2] + dx * e, p[i - 1] + dz * e, w, yellow)
                if (next + on > at + l) break
                next += on + gap
            }
            at += l
        }
    }

    private fun quad(o: Buf, ax: Float, az: Float, bx: Float, bz: Float, w: Float, k: Float) {
        val l = hypot(bx - ax, bz - az); val nx = -(bz - az) / l * w; val nz = (bx - ax) / l * w
        o.v(ax - nx, 0f, az - nz, 0f, -1f, k); o.v(ax + nx, 0f, az + nz, 0f, 1f, k); o.v(bx + nx, 0f, bz + nz, 1f, 1f, k)
        o.v(ax - nx, 0f, az - nz, 0f, -1f, k); o.v(bx + nx, 0f, bz + nz, 1f, 1f, k); o.v(bx - nx, 0f, bz - nz, 1f, -1f, k)
    }

    /** Fläche als Fächer für das Füllen über den Schablonenspeicher (gerade/ungerade); vorher auf das Feld zugeschnitten. */
    private fun area(o: Buf, s: Shape, ox: Float, oy: Float, unit: Float, half: Float) {
        if (!s.touches(ox - 512, oy - 512, ox + 512, oy + 512)) return
        for (i in s.parts.indices) {
            val a = s.parts[i]; val e = if (i + 1 < s.parts.size) s.parts[i + 1] else s.points.size / 2
            var p = FloatArray((e - a) * 2) { q -> if (q % 2 == 0) (s.points[2 * a + q] - ox) * unit else (s.points[2 * a + q] - oy) * unit }
            for (edge in 0..3) p = clip(p, edge, half)
            for (q in 1 until p.size / 2 - 1) {
                o.v(p[0], 0f, p[1], 0f, 0f, 0f); o.v(p[2 * q], 0f, p[2 * q + 1], 0f, 0f, 0f); o.v(p[2 * q + 2], 0f, p[2 * q + 3], 0f, 0f, 0f)
            }
        }
    }

    private fun clip(p: FloatArray, edge: Int, h: Float): FloatArray {
        if (p.size < 6) return FloatArray(0)
        val ax = edge / 2; val sg = if (edge % 2 == 0) 1f else -1f
        val out = ArrayList<Float>(p.size + 8)
        val n = p.size / 2
        for (i in 0 until n) {
            val j = (i + 1) % n
            val d0 = h - sg * p[2 * i + ax]; val d1 = h - sg * p[2 * j + ax]
            if (d0 >= 0) { out.add(p[2 * i]); out.add(p[2 * i + 1]) }
            if ((d0 >= 0) != (d1 >= 0)) { val t = d0 / (d0 - d1); out.add(p[2 * i] + (p[2 * j] - p[2 * i]) * t); out.add(p[2 * i + 1] + (p[2 * j + 1] - p[2 * i + 1]) * t) }
        }
        return out.toFloatArray()
    }

    // ── Kulisse ──

    private fun inside(l: List<Shape>, ux: Float, uy: Float): Boolean {
        for (s in l) {
            if (ux < s.left || ux > s.right || uy < s.top || uy > s.bottom) continue
            var c = false
            for (i in s.parts.indices) {
                val a = s.parts[i]; val e = if (i + 1 < s.parts.size) s.parts[i + 1] else s.points.size / 2
                var j = e - 1
                for (q in a until e) {
                    val yi = s.points[2 * q + 1]; val yj = s.points[2 * j + 1]
                    if ((yi > uy) != (yj > uy) && ux < (s.points[2 * j] - s.points[2 * q]) * (uy - yi) / (yj - yi) + s.points[2 * q]) c = !c
                    j = q
                }
            }
            if (c) return true
        }
        return false
    }

    private fun deco(b: Array<Buf>, lines: List<Triple<FloatArray, Int, Boolean>>, near: List<Seg>, tiles: List<Tile>, cx: Int, cy: Int, ox: Float, oy: Float, unit: Float, half: Float) {
        // wie dicht ist es hier bebaut? Straßenlänge je Kästchen von 90 m
        val cell = 90f; val n = 8
        val dens = FloatArray(n * n)
        fun ci(v: Float) = floor(v / cell).toInt() + n / 2
        for (s in near) { val i = ci((s.ax + s.bx) / 2); val j = ci((s.az + s.bz) / 2); if (i in 0 until n && j in 0 until n) dens[j * n + i] += hypot(s.bx - s.ax, s.bz - s.az) }
        fun town(x: Float, z: Float): Float {
            var sum = 0f; val i = ci(x); val j = ci(z)
            for (a in -1..1) for (c in -1..1) if (i + a in 0 until n && j + c in 0 until n) sum += dens[(j + c) * n + i + a]
            return sum / 9
        }
        val water = tiles.flatMap { it.water }; val parks = tiles.flatMap { it.parks }
        fun free(x: Float, z: Float, r: Float): Boolean { for (s in near) if (s.dist(x, z) < s.half + r) return false; return true }
        val done = ArrayList<FloatArray>()
        var id = 0
        for ((p, tier, _) in lines) {
            var at = 0f; var nextH = 9f; var nextP = 14f
            for (i in 2 until p.size step 2) {
                val l = hypot(p[i] - p[i - 2], p[i + 1] - p[i - 1])
                if (l < 0.01f) continue
                val dx = (p[i] - p[i - 2]) / l; val dz = (p[i + 1] - p[i - 1]) / l
                while (nextH < at + l) {
                    val s = nextH - at; id++
                    val h0 = hash(cx * 31 + id, cy); val h1 = hash(cx, cy * 17 + id); val h2 = hash(id * 7 + cx, id + cy)
                    nextH += 19f + 9f * h2
                    if (tier == 0) continue
                    for (sd in intArrayOf(-1, 1)) {
                        val w = 5f + 3f * h0; val d = 4.4f + 2f * h1
                        val off = HALF[tier] + 7.5f + 5f * hash(id, sd * 13 + cx) + d
                        val x = p[i - 2] + dx * s - dz * off * sd; val z = p[i - 1] + dz * s + dx * off * sd
                        val t = town(x, z)
                        if (t < 95 || done.any { hypot(it[0] - x, it[1] - z) < it[2] + max(w, d) + 1.5f } || !free(x, z, max(w, d) * 0.95f + 2.6f)) continue
                        if (inside(water, x / unit + ox, z / unit + oy) || inside(parks, x / unit + ox, z / unit + oy)) continue
                        done += floatArrayOf(x, z, max(w, d))
                        val big = t > 210
                        val hgt = if (big) 8f + 11f * h2 * h2 + 3f * h0 else 4.6f + 3.4f * h2
                        house(b[HOUSE], x, z, dx, dz, w, d, hgt, floor(h1 * 5.99f), !big && h0 > 0.25f)
                    }
                }
                while (nextP < at + l) {
                    val s = nextP - at; id++
                    nextP += 30f
                    if (tier > 2 && hash(id, cy) > 0.35f || tier == 0) continue
                    val sd = if (id % 2 == 0) 1 else -1
                    val off = HALF[tier] + 2.2f
                    val x = p[i - 2] + dx * s - dz * off * sd; val z = p[i - 1] + dz * s + dx * off * sd
                    if (town(x, z) < 95 || !free(x, z, 1.4f) || done.any { hypot(it[0] - x, it[1] - z) < it[2] + 1.5f }) continue
                    palm(b[PLANT], x, z, 6.5f + 3f * hash(id, cx), hash(cx, id) * 6.28f)
                }
                at += l
            }
        }
        if (parks.isNotEmpty()) for (i in 0 until 110) {
            val x = (hash(i * 3 + cx, cy) - 0.5f) * 2 * half; val z = (hash(cy + i, cx * 5 + i) - 0.5f) * 2 * half
            if (inside(parks, x / unit + ox, z / unit + oy) && free(x, z, 4.5f)) tree(b[PLANT], x, z, 5f + 5f * hash(i, cx + cy))
        }
    }

    /** Licht von vorne oben links: Wände heller, die nach Westen zeigen. k = Farbton + 0,9 · Helligkeit; Dach: v < 0. */
    private fun house(o: Buf, x: Float, z: Float, dx: Float, dz: Float, w: Float, d: Float, h: Float, tone: Float, gable: Boolean) {
        val nx = -dz; val nz = dx
        val c = floatArrayOf(-w, -d, w, -d, w, d, -w, d)
        fun gx(i: Int) = x + dx * c[2 * (i % 4)] + nx * c[2 * (i % 4) + 1]
        fun gz(i: Int) = z + dz * c[2 * (i % 4)] + nz * c[2 * (i % 4) + 1]
        val seed = floor(hash((x * 10).toInt(), (z * 10).toInt()) * 40) * 8
        for (i in 0..3) {
            val ax = gx(i); val az = gz(i); val bx = gx(i + 1); val bz = gz(i + 1)
            val l = hypot(bx - ax, bz - az)
            val k = tone + 0.45f + 0.42f * ((bz - az) / l * -0.8f + (bx - ax) / l * 0.35f).coerceIn(-1f, 1f)
            o.v(ax, 0f, az, seed, 0f, k); o.v(bx, 0f, bz, seed + l, 0f, k); o.v(bx, h, bz, seed + l, h, k)
            o.v(ax, 0f, az, seed, 0f, k); o.v(bx, h, bz, seed + l, h, k); o.v(ax, h, az, seed, h, k)
        }
        if (!gable) {
            val k = tone + 0.5f
            for (i in intArrayOf(0, 1, 2, 0, 2, 3)) o.v(gx(i), h, gz(i), 0f, -1f, k)
            return
        }
        val r = h + min(w, d) * 0.62f
        val ax = x - dx * w; val az = z - dz * w; val bx = x + dx * w; val bz = z + dz * w
        val kA = tone + 0.62f; val kB = tone + 0.36f
        fun t(a: Int, hx: Float, hz: Float, a2: Int, k: Float) { o.v(gx(a), h, gz(a), 0f, -1f, k); o.v(gx(a2), h, gz(a2), 0f, -1f, k); o.v(hx, r, hz, 0f, -1f, k) }
        t(0, bx, bz, 1, kA); o.v(gx(0), h, gz(0), 0f, -1f, kA); o.v(bx, r, bz, 0f, -1f, kA); o.v(ax, r, az, 0f, -1f, kA)
        t(2, ax, az, 3, kB); o.v(gx(2), h, gz(2), 0f, -1f, kB); o.v(ax, r, az, 0f, -1f, kB); o.v(bx, r, bz, 0f, -1f, kB)
        t(1, bx, bz, 2, tone + 0.5f); t(3, ax, az, 0, tone + 0.42f)
    }

    /** k: 0 Stamm, 1 Palmwedel, 2 Baumkrone (+ Helligkeit 0…0,9). */
    private fun palm(o: Buf, x: Float, z: Float, h: Float, a0: Float) {
        val lean = 0.5f; val lx = cos(a0) * lean; val lz = sin(a0) * lean
        for (r in 0..1) {
            val wx = if (r == 0) 0.17f else 0f; val wz = if (r == 0) 0f else 0.17f
            o.v(x - wx, 0f, z - wz, 0f, 0f, 0.2f); o.v(x + wx, 0f, z + wz, 0f, 0f, 0.2f); o.v(x + lx + wx * .7f, h, z + lz + wz * .7f, 0f, 1f, 0.4f)
            o.v(x - wx, 0f, z - wz, 0f, 0f, 0.2f); o.v(x + lx + wx * .7f, h, z + lz + wz * .7f, 0f, 1f, 0.4f); o.v(x + lx - wx * .7f, h, z + lz - wz * .7f, 0f, 1f, 0.4f)
        }
        val tx = x + lx; val tz = z + lz
        for (i in 0 until 11) {
            val a = a0 + i * 0.571f; val ca = cos(a); val sa = sin(a)
            val up = if (i % 2 == 0) 0.75f else 0.25f; val l = 2.5f
            val mx = tx + ca * l * .55f; val mz = tz + sa * l * .55f; val my = h + up
            val ex = tx + ca * l; val ez = tz + sa * l; val ey = h - 1.1f + up * .9f
            val wx = -sa * 0.5f; val wz = ca * 0.5f
            val k = 1f + 0.35f + 0.4f * (if (i % 2 == 0) 1 else 0)
            o.v(tx, h, tz, 0f, 0f, k); o.v(mx - wx, my - .12f, mz - wz, 0f, .5f, k); o.v(mx + wx, my, mz + wz, 0f, .5f, k)
            o.v(mx - wx, my - .12f, mz - wz, 0f, .5f, k); o.v(ex, ey, ez, 0f, 1f, k); o.v(mx + wx, my, mz + wz, 0f, .5f, k)
        }
    }

    private fun tree(o: Buf, x: Float, z: Float, h: Float) {
        val r = h * 0.34f; val y0 = h * 0.16f; val ym = h * 0.48f; val n = 5
        for (i in 0 until n) {
            val a = 6.2832f * i / n; val b = 6.2832f * (i + 1) / n
            val k = 2f + 0.25f + 0.3f * (0.5f - 0.5f * sin((a + b) / 2)) + 0.1f * (i % 2)
            val ax = x + r * cos(a); val az = z + r * sin(a); val bx = x + r * cos(b); val bz = z + r * sin(b)
            o.v(ax, ym, az, 0f, .5f, k); o.v(bx, ym, bz, 0f, .5f, k); o.v(x, h, z, 0f, 1f, k + .15f)
            o.v(ax, ym, az, 0f, .5f, k); o.v(bx, ym, bz, 0f, .5f, k); o.v(x, y0, z, 0f, 0f, k - .15f)
        }
    }

    // ── Auto ──

    /**
     * Schwarzes Schrägheck (4,3 × 1,8 × 1,5 m), Front nach −z, eigene vereinfachte Form.
     * u: 0 Lack, 1 Glas, 2 Rücklicht, 3 Scheinwerfer, 4 Reifen, 5 Felge; k = Helligkeit (Sonne steht vorne).
     */
    fun car(): FloatArray {
        val o = Buf(8192)
        fun face(p: Array<FloatArray>, mat: Float) {
            val a = p[0]; val b = p[1]; val c = p[2]
            var nx = (b[1] - a[1]) * (c[2] - a[2]) - (b[2] - a[2]) * (c[1] - a[1])
            var ny = (b[2] - a[2]) * (c[0] - a[0]) - (b[0] - a[0]) * (c[2] - a[2])
            var nz = (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0])
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            if (l < 1e-6f) return
            nx /= l; ny /= l; nz /= l
            // immer nach außen: vom Kern des Autos weg
            val mx = p.map { it[0] }.average().toFloat(); val my = p.map { it[1] }.average().toFloat() - 0.7f; val mz = p.map { it[2] }.average().toFloat() * 0.3f
            if (nx * mx + ny * my + nz * mz < 0) { nx = -nx; ny = -ny; nz = -nz }
            val k = (0.10f + 0.62f * max(0f, ny) + 0.30f * max(0f, -nz) + 0.16f * abs(nx) + 0.10f * max(0f, nz)).coerceIn(0f, 1f)
            for (i in 1 until p.size - 1) for (q in arrayOf(p[0], p[i], p[i + 1])) o.v(q[0], q[1], q[2], mat, 0f, k)
        }
        // Querschnitte von hinten nach vorne: z, halbe Breite unten/Schulter/oben, Höhe Schweller/Schulter/oben
        val s = arrayOf(
            floatArrayOf(2.12f, .70f, .74f, .60f, .34f, .72f, .98f), floatArrayOf(2.02f, .82f, .86f, .74f, .26f, .74f, 1.02f),
            floatArrayOf(1.55f, .87f, .91f, .78f, .22f, .74f, 1.03f), floatArrayOf(.60f, .88f, .91f, .78f, .22f, .72f, .99f),
            floatArrayOf(-.45f, .88f, .91f, .77f, .22f, .70f, .95f), floatArrayOf(-1.05f, .88f, .90f, .74f, .22f, .69f, .90f),
            floatArrayOf(-1.65f, .86f, .87f, .66f, .24f, .66f, .80f), floatArrayOf(-2.0f, .76f, .76f, .54f, .28f, .60f, .70f),
            floatArrayOf(-2.16f, .56f, .56f, .42f, .34f, .54f, .60f))
        fun ring(q: FloatArray): Array<FloatArray> = arrayOf(floatArrayOf(-q[1], q[4], q[0]), floatArrayOf(-q[2], q[5], q[0]), floatArrayOf(-q[3], q[6], q[0]),
            floatArrayOf(q[3], q[6], q[0]), floatArrayOf(q[2], q[5], q[0]), floatArrayOf(q[1], q[4], q[0]))
        for (i in 0 until s.size - 1) { val a = ring(s[i]); val b = ring(s[i + 1]); for (j in 0 until 5) face(arrayOf(a[j], a[j + 1], b[j + 1], b[j]), 0f) }
        face(ring(s.first()), 0f); face(ring(s.last()), 0f)
        // Kabine: Glas unten, Dach oben
        val g = arrayOf(floatArrayOf(1.96f, .72f, 1.00f, .60f, 1.12f), floatArrayOf(1.62f, .77f, 1.02f, .58f, 1.42f), floatArrayOf(.9f, .78f, .99f, .59f, 1.50f),
            floatArrayOf(.0f, .77f, .96f, .58f, 1.51f), floatArrayOf(-.45f, .76f, .94f, .55f, 1.43f), floatArrayOf(-1.28f, .70f, .87f, .60f, .90f))
        for (i in 0 until g.size - 1) {
            val a = g[i]; val b = g[i + 1]
            val roof = i in 1..3
            for (sd in intArrayOf(-1, 1)) face(arrayOf(floatArrayOf(a[1] * sd, a[2], a[0]), floatArrayOf(a[3] * sd, a[4], a[0]), floatArrayOf(b[3] * sd, b[4], b[0]), floatArrayOf(b[1] * sd, b[2], b[0])), 1f)
            face(arrayOf(floatArrayOf(-a[3], a[4], a[0]), floatArrayOf(a[3], a[4], a[0]), floatArrayOf(b[3], b[4], b[0]), floatArrayOf(-b[3], b[4], b[0])), if (roof && i != 3 || i == 3) 0f else 1f)
            // B-Säule und Dachkante
            if (i == 1 || i == 2) for (sd in intArrayOf(-1, 1)) {
                val z = if (i == 1) 1.5f else .28f; val zz = if (i == 1) 1.34f else .16f
                face(arrayOf(floatArrayOf(.785f * sd, .97f, z), floatArrayOf(.60f * sd, 1.48f, z - .1f), floatArrayOf(.60f * sd, 1.48f, zz - .1f), floatArrayOf(.785f * sd, .97f, zz)), 0f)
            }
        }
        // Dachspoiler, Rücklichter, Kennzeichenmulde, Scheinwerfer, Spiegel
        face(arrayOf(floatArrayOf(-.56f, 1.46f, 1.5f), floatArrayOf(.56f, 1.46f, 1.5f), floatArrayOf(.52f, 1.42f, 1.86f), floatArrayOf(-.52f, 1.42f, 1.86f)), 0f)
        for (sd in intArrayOf(-1, 1)) {
            face(arrayOf(floatArrayOf(.44f * sd, .80f, 2.135f), floatArrayOf(.70f * sd, .78f, 2.12f), floatArrayOf(.64f * sd, .99f, 2.10f), floatArrayOf(.50f * sd, .97f, 2.125f)), 2f)
            face(arrayOf(floatArrayOf(.72f * sd, .76f, 2.12f), floatArrayOf(.875f * sd, .78f, 1.98f), floatArrayOf(.80f * sd, 1.0f, 1.90f), floatArrayOf(.66f * sd, .99f, 2.09f)), 2f)
            face(arrayOf(floatArrayOf(.50f * sd, .60f, -2.10f), floatArrayOf(.79f * sd, .62f, -1.93f), floatArrayOf(.72f * sd, .79f, -1.62f), floatArrayOf(.52f * sd, .72f, -1.96f)), 3f)
            face(arrayOf(floatArrayOf(.80f * sd, .93f, -.62f), floatArrayOf(1.02f * sd, .95f, -.60f), floatArrayOf(1.02f * sd, 1.08f, -.60f), floatArrayOf(.82f * sd, 1.05f, -.62f)), 0f)
            face(arrayOf(floatArrayOf(1.02f * sd, .95f, -.60f), floatArrayOf(1.02f * sd, 1.08f, -.60f), floatArrayOf(.98f * sd, 1.06f, -.78f), floatArrayOf(.98f * sd, .96f, -.78f)), 0f)
            for (wz in floatArrayOf(1.30f, -1.32f)) {
                val n = 14; val r = .33f; val x1 = .915f * sd; val x0 = .70f * sd
                for (i in 0 until n) {
                    val a = 6.2832f * i / n; val b = 6.2832f * (i + 1) / n
                    val ay = .33f + r * sin(a); val az = wz + r * cos(a); val by = .33f + r * sin(b); val bz = wz + r * cos(b)
                    face(arrayOf(floatArrayOf(x1, ay, az), floatArrayOf(x1, by, bz), floatArrayOf(x0, by, bz), floatArrayOf(x0, ay, az)), 4f)
                    face(arrayOf(floatArrayOf(x1, .33f, wz), floatArrayOf(x1, ay, az), floatArrayOf(x1, by, bz)), 4f)
                    if (i % 3 != 2) face(arrayOf(floatArrayOf(x1 + .006f * sd, .33f, wz), floatArrayOf(x1 + .006f * sd, .33f + .66f * r * sin(a), wz + .66f * r * cos(a)),
                        floatArrayOf(x1 + .006f * sd, .33f + .66f * r * sin(b), wz + .66f * r * cos(b))), 5f)
                }
            }
        }
        face(arrayOf(floatArrayOf(-.27f, .56f, 2.14f), floatArrayOf(.27f, .56f, 2.14f), floatArrayOf(.27f, .69f, 2.145f), floatArrayOf(-.27f, .69f, 2.145f)), 5f)
        return o.a.copyOf(o.n)
    }

    // ── Route ──

    /**
     * Der Fahrweg voraus als Band: Punkte (x, z in Metern relativ zum Auto) ab der Position, Ecken gerundet, auf die rechte
     * Spur versetzt. Gibt die Zahl der Eckpunkte in o zurück.
     */
    fun path(o: Buf, pts: FloatArray, n: Int, along: Float, lane: Float) {
        o.n = 0
        if (n < 2) return
        var p = pts; var c = n
        repeat(2) {
            val q = FloatArray(c * 4); var m = 0
            q[m++] = p[0]; q[m++] = p[1]
            for (i in 0 until c - 1) {
                val ax = p[2 * i]; val az = p[2 * i + 1]; val bx = p[2 * i + 2]; val bz = p[2 * i + 3]
                val l = hypot(bx - ax, bz - az)
                if (l < 0.05f) continue
                val t = min(0.25f, 7f / l)        // Ecken höchstens 7 m weit abschneiden
                if (i > 0) { q[m++] = ax + (bx - ax) * t; q[m++] = az + (bz - az) * t }
                if (i < c - 2) { q[m++] = bx - (bx - ax) * t; q[m++] = bz - (bz - az) * t }
            }
            q[m++] = p[2 * c - 2]; q[m++] = p[2 * c - 1]
            p = q; c = m / 2
        }
        val s = FloatArray(c * 2)
        for (i in 0 until c) {
            val a = max(0, i - 1); val b = min(c - 1, i + 1)
            val dx = p[2 * b] - p[2 * a]; val dz = p[2 * b + 1] - p[2 * a + 1]; val l = max(1e-3f, hypot(dx, dz))
            s[2 * i] = p[2 * i] - dz / l * lane; s[2 * i + 1] = p[2 * i + 1] + dx / l * lane
        }
        ribbon(o, s, c, 1.55f, 0f, false, 0f, along)
    }

    // ── Kamera ──

    /** Bild aus Metern um das Auto: 4×4, spaltenweise wie OpenGL. */
    fun camera(out: FloatArray, aspect: Float, fov: Float, eye: FloatArray, at: FloatArray, near: Float, far: Float) {
        val f = (1 / Math.tan(Math.toRadians(fov / 2.0))).toFloat()
        var fx = at[0] - eye[0]; var fy = at[1] - eye[1]; var fz = at[2] - eye[2]
        var l = sqrt(fx * fx + fy * fy + fz * fz); fx /= l; fy /= l; fz /= l
        // up = (0,1,0), beim Blick von oben die Fahrtrichtung in up[…]
        val ux = at[3]; val uy = at[4]; val uz = at[5]
        var sx = fy * uz - fz * uy; var sy = fz * ux - fx * uz; var sz = fx * uy - fy * ux
        l = sqrt(sx * sx + sy * sy + sz * sz); sx /= l; sy /= l; sz /= l
        val vx = sy * fz - sz * fy; val vy = sz * fx - sx * fz; val vz = sx * fy - sy * fx
        val v = floatArrayOf(sx, vx, -fx, 0f, sy, vy, -fy, 0f, sz, vz, -fz, 0f,
            -(sx * eye[0] + sy * eye[1] + sz * eye[2]), -(vx * eye[0] + vy * eye[1] + vz * eye[2]), fx * eye[0] + fy * eye[1] + fz * eye[2], 1f)
        val p = FloatArray(16)
        p[0] = f / aspect; p[5] = f; p[10] = (far + near) / (near - far); p[11] = -1f; p[14] = 2 * far * near / (near - far)
        for (c in 0..3) for (r in 0..3) { var s = 0f; for (k in 0..3) s += p[k * 4 + r] * v[c * 4 + k]; out[c * 4 + r] = s }
    }
}

package com.stradaos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import com.irvingguerra.litedash.feature.map.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Offline-Karten je Bundesland: Karte, Suche und Straßennetz aus den Paketen von LiteDash
 * (github.com/IrvingGuerra/litedash-maps, Daten © OpenStreetMap-Mitwirkende, ODbL). Gelesen werden sie vom Kartenkern von
 * LiteDash (Paket com.irvingguerra.litedash, GPL-3.0); hier werden sie im Stil des Launchers gezeichnet und in seine Suche und
 * Navigation eingebunden. Alles außer dem Herunterladen läuft ohne Internet.
 */
object Packs {
    private const val DATA = "https://raw.githubusercontent.com/IrvingGuerra/litedash-maps/main/"
    private const val MIRROR = "https://cdn.jsdelivr.net/gh/IrvingGuerra/litedash-maps@main/"
    private val ui = Handler(Looper.getMainLooper())

    class Country(@JvmField val code: String, @JvmField val file: String, @JvmField val size: Long, @JvmField val bbox: DoubleArray) {
        @JvmField val name: String = Locale("", code).getDisplayCountry(if ("de" == I18n.lang) Locale.GERMAN else I18n.loc).ifEmpty { code }
    }

    /** Eine Datei: Adresse, Größe geladen und Prüfsumme. */
    class Part(val url: String, val size: Long, val sha: String)

    class Region(@JvmField val id: String, @JvmField val country: String, @JvmField val name: String, val json: String, val map: Part, val routes: Part, val search: Part) {
        @JvmField val size: Long = map.size + routes.size + search.size
        internal val key get() = map.sha + routes.sha + search.sha
    }

    class Index(@JvmField val regions: List<Region>, internal val roads: Part?)

    private class Pack(val id: String, val country: String, val name: String, val key: String, val shape: List<DoubleArray>, dir: File) {
        val bbox = DoubleArray(4)
        val pm: PmTiles = PmTiles.open(File(dir, "$id.pmtiles")) ?: throw IOException("Karte $id")
        val graph: RoadGraph = RoadGraph.open(File(dir, "$id.ldm")) ?: throw IOException("Straßen $id")
        val index: SearchIndex? = SearchIndex.open(File(dir, "$id.srch"))
        class Town(val kind: Int, val name: String, val x: Double, val y: Double)
        val towns: List<Town> by lazy {
            val l = ArrayList<Town>()
            try { index?.places { k, n, la, lo -> l += Town(k, n, LiveMapView.wx(lo), LiveMapView.wy(la)) } } catch (_: Throwable) { }
            l
        }

        init {
            bbox[0] = 180.0; bbox[1] = 90.0; bbox[2] = -180.0; bbox[3] = -90.0
            for (r in shape) for (i in r.indices step 2) {
                bbox[0] = min(bbox[0], r[i]); bbox[1] = min(bbox[1], r[i + 1]); bbox[2] = max(bbox[2], r[i]); bbox[3] = max(bbox[3], r[i + 1])
            }
        }

        fun contains(lat: Double, lon: Double): Boolean {
            if (lon < bbox[0] || lat < bbox[1] || lon > bbox[2] || lat > bbox[3]) return false
            var inside = false
            for (r in shape) {
                var j = r.size - 2
                for (i in r.indices step 2) {
                    if ((r[i + 1] > lat) != (r[j + 1] > lat) && lon < (r[j] - r[i]) * (lat - r[i + 1]) / (r[j + 1] - r[i + 1]) + r[i]) inside = !inside
                    j = i
                }
            }
            return inside
        }

        fun close() { try { pm.close(); graph.close(); index?.close() } catch (_: Throwable) { } }
    }

    @Volatile private var packs: List<Pack> = emptyList()
    private val roads = HashMap<String, RoadGraph>()
    private var loaded = false
    private lateinit var dir: File
    private lateinit var app: Context

    // ── geladen ──

    @JvmStatic @Synchronized fun init(c: Context) {
        if (loaded || Build.VERSION.SDK_INT < 19) return
        loaded = true
        app = c.applicationContext
        dir = File(app.filesDir, "karten").also { it.mkdirs() }
        reload()
    }

    private fun reload() {
        val l = ArrayList<Pack>()
        for (f in dir.listFiles().orEmpty()) if (f.name.endsWith(".json")) try {
            val o = JSONObject(f.readText())
            l += Pack(o.getString("id"), o.getString("country"), o.getString("title"), o.getString("key"), rings(o.getJSONArray("shape")), dir)
        } catch (e: Throwable) { Guard.log("Offline-Karte ${f.name}: $e") }
        packs = l.sortedBy { it.id }
        coverCache.clear()
        data.evictAll()
        ui.post { LiveMapView.packsChanged(l.isNotEmpty()) }
    }

    private fun rings(a: JSONArray): List<DoubleArray> = List(a.length()) { i ->
        val r = a.getJSONArray(i)
        DoubleArray(r.length() * 2) { k -> r.getJSONArray(k / 2).getDouble(k % 2) }
    }

    @JvmStatic fun any() = packs.isNotEmpty()
    @JvmStatic fun has(r: Region): Boolean = packs.any { it.id == r.id }
    @JvmStatic fun outdated(r: Region): Boolean = packs.any { it.id == r.id && it.key != r.key }
    @JvmStatic fun contains(lat: Double, lon: Double): Boolean = packs.any { it.contains(lat, lon) }
    @JvmStatic fun summary(): String = packs.joinToString(", ") { it.name }

    private val coverCache = ConcurrentHashMap<Long, Boolean>()

    /** Wird die Kachel aus den Paketen gezeichnet? Ihre Mitte liegt in einem geladenen Land; weit herausgezoomt nur ohne Internet. */
    @JvmStatic fun covers(z: Int, x: Int, y: Int): Boolean {
        if (packs.isEmpty() || z < 7 || z > 18 || z < 11 && !LiveMapView.isOffline()) return false
        val k = tileKey(z, x, y)
        coverCache[k]?.let { return it }
        if (coverCache.size > 4000) coverCache.clear()
        val n = (1 shl z).toDouble()
        val v = contains(LiveMapView.lat((y + 0.5) / n), LiveMapView.lon((x + 0.5) / n))
        coverCache[k] = v
        return v
    }

    // ── 3D ──

    /** Straßen, Wasser und Wald einer Kachel der Stufe 14 für die 3D-Navigation. */
    internal fun scene(x: Int, y: Int): List<DriveScene.Tile> {
        val n = (1 shl 14).toDouble()
        val west = LiveMapView.lon(x / n); val east = LiveMapView.lon((x + 1) / n); val north = LiveMapView.lat(y / n); val south = LiveMapView.lat((y + 1) / n)
        return packs.filter { it.bbox[0] <= east && it.bbox[2] >= west && it.bbox[1] <= north && it.bbox[3] >= south }.map { p ->
            val d = dataOf(p, 14, x, y)
            DriveScene.Tile(d.roads.roads, d.roads.oneway, d.tile?.water.orEmpty(), d.tile?.parks.orEmpty(), d.tile?.rivers.orEmpty(), DriveTurns.rounds(p.graph, x, y))
        }
    }

    /** Linksverkehr, wo die geladenen Karten liegen? (für das Zeichen des Kreisverkehrs) */
    @JvmStatic fun leftHand(): Boolean = packs.firstOrNull()?.let { leftHandRegion(it.id) } ?: false

    /** Ist die Straße an dieser Stelle eine Einbahn? Dann beginnen die Spuren am linken Rand statt in der Mitte. */
    internal fun oneWay(lat: Double, lon: Double, heading: Float): Boolean = try { matched(lat, lon, heading)?.let { it.first.graph.oneWay(it.second.half) } ?: false } catch (_: Throwable) { false }

    /** Die Straße am Standort: Breite, Länge, Richtung (in Fahrtrichtung), Abstand in Metern. */
    internal fun onRoad(lat: Double, lon: Double, heading: Float): DoubleArray? = matched(lat, lon, heading)?.second?.let { s ->
        val b = if (!heading.isNaN() && abs(shortTurn(s.bearing, heading)) > 90) s.bearing + 180.0 else s.bearing.toDouble()
        doubleArrayOf(s.lat, s.lon, b, s.offM)
    }

    // ── zeichnen ──

    private class Data(val tile: VectorTile?, val roads: GraphTiles.Roads)
    /** Gelesene Kacheln (Stufe 14 dient auch den vier Stufen darüber). */
    private val data = LruCache<String, Data>(24)

    private fun dataOf(p: Pack, z: Int, x: Int, y: Int): Data {
        val k = "${p.id}/$z/$x/$y"
        data.get(k)?.let { return it }
        val raw = if (z < 12) null else synchronized(p.pm) { p.pm.tile(z, x, y) }
        val vt = raw?.let { parseVectorTile(if (it.size > 1 && it[0] == 0x1f.toByte() && it[1] == 0x8b.toByte()) GZIPInputStream(it.inputStream()).use { g -> g.readBytes() } else it) }
        return Data(vt, GraphTiles.roads(p.graph, tileKey(z, x, y), 4096)).also { data.put(k, it) }
    }

    // Straßenklassen des Launchers (OfflineMap.ROADS) je Stufe: Autobahn, Bundes-, Landes-, Orts- und Zufahrtsstraße
    private val CLS = intArrayOf(10, 8, 7, 3, 1)
    private val WIDTH = floatArrayOf(4.4f, 3.4f, 2.6f, 1.7f, 0.9f)

    @JvmStatic @JvmName("render") internal fun render(z: Int, x: Int, y: Int, size: Int, light: Boolean, bright: Int, style: Int): OfflineMap.RenderResult {
        val pal = OfflineMap.palette(light, bright, style)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        val c = Canvas(bmp)
        c.drawColor(pal.land)
        val dz = min(z, 14)
        val over = z - dz
        val part = 1 shl over
        val scale = size * part / 4096f          // Einheiten der Kachel → Pixel
        val ox = (x and (part - 1)) * size.toFloat()
        val oy = (y and (part - 1)) * size.toFloat()
        val n = (1 shl z).toDouble()
        val west = LiveMapView.lon(x / n); val east = LiveMapView.lon((x + 1) / n)
        val north = LiveMapView.lat(y / n); val south = LiveMapView.lat((y + 1) / n)
        val here = packs.filter { it.bbox[0] <= east && it.bbox[2] >= west && it.bbox[1] <= north && it.bbox[3] >= south }
        val tiles = here.mapNotNull { p -> try { dataOf(p, dz, x shr over, y shr over) } catch (e: Throwable) { Guard.log("Kachel ${p.id}: $e"); null } }
        val m = 40 / scale
        val l = ox / scale - m; val t = oy / scale - m; val r = (ox + size) / scale + m; val b = (oy + size) / scale + m
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val path = Path()
        fun add(s: Shape, close: Boolean) {
            for (i in s.parts.indices) {
                val a = s.parts[i]; val e = if (i + 1 < s.parts.size) s.parts[i + 1] else s.points.size / 2
                for (k in a until e) {
                    val px = s.points[2 * k] * scale - ox; val py = s.points[2 * k + 1] * scale - oy
                    if (k == a) path.moveTo(px, py) else path.lineTo(px, py)
                }
                if (close) path.close()
            }
        }
        fun areas(list: List<Shape>, color: Int) {
            fill.color = color
            for (s in list) if (s.touches(l, t, r, b)) { path.reset(); path.fillType = Path.FillType.EVEN_ODD; add(s, true); c.drawPath(path, fill) }
        }
        val px = size / 256f
        val zoomK = Math.pow(1.5, (z - 14).toDouble()).toFloat().coerceIn(0.42f, 5f) * px * pal.wk
        for (d in tiles) d.tile?.let { areas(it.parks, pal.green) }
        for (d in tiles) d.tile?.let {
            areas(it.water, pal.sea)
            line.color = pal.sea
            line.strokeWidth = max(1f, 3f * zoomK)
            for (s in it.rivers) if (s.touches(l, t, r, b)) { path.reset(); add(s, false); c.drawPath(path, line) }
        }
        for (casing in booleanArrayOf(true, false)) for (tier in 4 downTo 0) {
            val w = max(if (tier < 2) 1.4f * px else 0.8f * px, WIDTH[tier] * zoomK)
            if (casing && w < 3f * px) continue
            line.strokeWidth = if (casing) w + max(1.2f, 0.9f * px) * 2 else w
            line.color = if (casing) pal.casing else if (tier == 3 || tier == 4) pal.minor else pal.road[CLS[tier]]
            path.reset()
            var any = false
            for (d in tiles) for (s in d.roads.roads[tier]) if (s.touches(l, t, r, b)) { add(s, false); any = true }
            if (any) c.drawPath(path, line)
        }
        return OfflineMap.RenderResult(bmp, labels(here, tiles, z, x, y, scale * 1f / size, ox / size, oy / size))
    }

    private fun labels(here: List<Pack>, tiles: List<Data>, z: Int, x: Int, y: Int, k: Float, ox: Float, oy: Float): OfflineMap.TileLabels {
        val roads = ArrayList<OfflineMap.RoadLabel>()
        if (z >= 14) {
            class Cand(val name: String, val cls: Int, val len: Float, val pts: FloatArray)
            val cands = ArrayList<Cand>()
            for (d in tiles) for (nm in d.roads.names) {
                val cls = CLS[nm.tier.ordinal]
                if (z < 15 && cls < 6) continue
                val s = nm.shape
                for (i in s.parts.indices) {
                    val a = s.parts[i]; val e = if (i + 1 < s.parts.size) s.parts[i + 1] else s.points.size / 2
                    if (e - a < 2) continue
                    val pts = FloatArray((e - a) * 2) { q -> val v = s.points[2 * a + q] * k; if (q % 2 == 0) v - ox else v - oy }
                    var len = 0f
                    for (q in 2 until pts.size step 2) {
                        fun inside(j: Int) = pts[j] in -0.15f..1.15f && pts[j + 1] in -0.15f..1.15f
                        if (inside(q) || inside(q - 2)) len += Math.hypot((pts[q] - pts[q - 2]).toDouble(), (pts[q + 1] - pts[q - 1]).toDouble()).toFloat()
                    }
                    if (len >= 0.14f) cands += Cand(nm.name, cls, len, pts)
                }
            }
            val seen = HashMap<String, Int>()
            for (cd in cands.sortedWith(compareByDescending<Cand> { it.cls }.thenByDescending { it.len })) {
                val c = seen[cd.name] ?: 0
                if (c >= 2) continue
                seen[cd.name] = c + 1
                roads += OfflineMap.RoadLabel(cd.name, cd.cls, cd.pts)
            }
        }
        // Orte: je weiter weg, desto nur die größeren (1 Stadt … 5 Ortsteil)
        val most = if (z >= 14) 5 else if (z >= 12) 4 else if (z >= 11) 3 else if (z >= 9) 2 else 1
        val n = (1 shl z).toDouble()
        val places = ArrayList<OfflineMap.PlaceLabel>()
        val names = HashSet<String>()
        for (p in here) for (tw in p.towns) if (tw.kind <= most) {
            val fx = tw.x * n - x; val fy = tw.y * n - y
            if (fx >= 0 && fx < 1 && fy >= 0 && fy < 1 && names.add(tw.name)) places += OfflineMap.PlaceLabel(tw.name.substringBefore('/'), fx.toFloat(), fy.toFloat(), 6 - tw.kind, false)
        }
        places.sortByDescending { it.rank }
        return OfflineMap.TileLabels(roads.toTypedArray(), places.toTypedArray())
    }

    // ── Straße hier ──

    private fun matched(lat: Double, lon: Double, heading: Float): Pair<Pack, Snap>? {
        for (p in packs) if (p.contains(lat, lon)) roadMatch(p.graph, lat, lon, if (heading.isNaN()) null else heading)?.let { return p to it }
        return null
    }
    @JvmStatic fun roadName(lat: Double, lon: Double, heading: Float): String? = matched(lat, lon, heading)?.let { it.first.graph.name(it.second.edge).ifEmpty { null } }
    /** Tempolimit in km/h; 0 = steht nicht in den Daten. */
    @JvmStatic fun limit(lat: Double, lon: Double, heading: Float): Int = try { matched(lat, lon, heading)?.let { it.first.graph.maxKmh(it.second.edge) } ?: 0 } catch (_: Throwable) { 0 }

    // ── Suche ──

    @JvmStatic fun search(q: String, lat: Double, lon: Double, mph: Boolean, limit: Int): List<Nav.Place> {
        val la = if (lat.isNaN()) null else lat; val lo = if (lon.isNaN()) null else lon
        fun hits(s: String, a: Double?, b: Double?, n: Int) = orderHits(packs.flatMap { it.index?.search(s, a, b, n).orEmpty() }, s)
        var found = hits(q, la, lo, limit)
        val words = q.trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        if (found.isEmpty() && words.size > 1) {
            // «Eisenstadt Hauptstraße» oder «Hauptstraße 5, Eisenstadt»: erst den Ort, dann die Straße in seiner Nähe
            val w = words.filterNot { it[0].isDigit() }
            split@ for (cut in 1 until w.size) for (townFirst in booleanArrayOf(false, true)) {
                val town = (if (townFirst) w.take(cut) else w.drop(cut)).joinToString(" ")
                val rest = (if (townFirst) w.drop(cut) else w.take(cut)).joinToString(" ")
                val t = hits(town, la, lo, 8).firstOrNull { it.kind.code in 1..5 && it.name.substringBefore('/').startsWith(town, true) } ?: continue
                found = hits(rest, t.lat, t.lon, 20).filter { distanceKm(t.lat, t.lon, it.lat, it.lon) < 9 }.take(limit)
                if (found.isNotEmpty()) break@split
            }
        }
        return found.take(limit).map { h ->
            Nav.Place().apply {
                name = h.name; this.lat = h.lat; this.lon = h.lon; offline = true
                val km = if (la != null && lo != null) distanceKm(la, lo, h.lat, h.lon) else null
                sub = listOfNotNull(h.address ?: h.locality, km?.let { if (mph) String.format(I18n.num, "%.1f mi", it / 1.609344) else String.format(I18n.num, "%.1f km", it) }, "offline").joinToString(" · ")
            }
        }
    }

    // ── Route ──

    private val routeLock = Any()
    private var router: Pair<String, Router>? = null

    /** Route über alle Ziele nur mit geladenen Karten; null = geht damit nicht. */
    @JvmStatic fun route(fromLat: Double, fromLon: Double, heading: Float, stops: List<Nav.Place>, cameras: Boolean): Nav.Route? {
        if (packs.isEmpty()) return null
        return try {
            synchronized(routeLock) {
                val legs = ArrayList<Route>()
                var la = fromLat; var lo = fromLon
                for ((i, s) in stops.withIndex()) {
                    legs += leg(la, lo, s.lat, s.lon, if (i == 0 && !heading.isNaN()) heading else null) ?: return null
                    la = s.lat; lo = s.lon
                }
                convert(legs, stops.last(), cameras)
            }
        } catch (e: Throwable) { router = null; Guard.log("Offline-Route: $e"); null }
    }

    private fun leg(la: Double, lo: Double, ta: Double, to: Double, heading: Float?): Route? {
        // alle passenden Pakete: der Umriss von Niederösterreich enthält auch Wien
        for (p in packs) if (p.contains(la, lo) && p.contains(ta, to)) {
            val r = router?.takeIf { it.first == p.id }?.second ?: Router(p.graph).also { it.leftHand = leftHandRegion(p.id); router = p.id to it }
            r.route(la, lo, ta, to, heading).getOrNull()?.let { return it }
        }
        for (a in packs) if (a.contains(la, lo)) for (b in packs) if (b !== a && b.country == a.country && b.contains(ta, to)) {
            // Pakete überlappen sich am Rand, und ein Umriss kann ein anderes Land einschließen (Wien in Niederösterreich): alle Paare versuchen
            val g = roads.getOrPut(a.country) { RoadGraph.open(File(dir, "roads-${a.country}.ldm")) ?: return null }
            router = null
            LongRouter(Router(a.graph), Router(g), Router(b.graph)).route(la, lo, ta, to, heading).getOrNull()?.let { return it }
        }
        return null
    }

    private val ICON = mapOf(ManeuverType.DEPART to 0, ManeuverType.STRAIGHT to 0, ManeuverType.SLIGHT_RIGHT to 1, ManeuverType.RIGHT to 2, ManeuverType.SHARP_RIGHT to 3,
        ManeuverType.UTURN to 4, ManeuverType.SHARP_LEFT to 5, ManeuverType.LEFT to 6, ManeuverType.SLIGHT_LEFT to 7, ManeuverType.ROUNDABOUT to 8, ManeuverType.ARRIVE to 9)
    private val LANE = intArrayOf(Nav.LANE_SHARP_LEFT, Nav.LANE_LEFT, Nav.LANE_SLIGHT_LEFT, Nav.LANE_STRAIGHT, Nav.LANE_SLIGHT_RIGHT, Nav.LANE_RIGHT, Nav.LANE_SHARP_RIGHT, Nav.LANE_UTURN)

    private fun convert(legs: List<Route>, dest: Nav.Place, cameras: Boolean): Nav.Route {
        val out = Nav.Route()
        val pts = ArrayList<Double>(); val cum = ArrayList<Double>(); val lim = ArrayList<Short>(); val idx = ArrayList<Int>()
        val secs = ArrayList<Double>()
        var m0 = 0.0; var s0 = 0.0
        for ((li, r) in legs.withIndex()) {
            val base = cum.size
            for (i in 0 until r.pointCount) {
                val at = if (r.atM.size == r.pointCount) r.atM[i] else if (i == 0) 0.0 else cum.last() - m0 + distanceKm(pts[pts.size - 2], pts.last(), r.points[2 * i] / 1e6, r.points[2 * i + 1] / 1e6) * 1000
                if (cum.isNotEmpty()) lim += (if (i == 0) 0 else r.limits.at((at + cum.last() - m0) / 2)).toShort()
                pts += r.points[2 * i] / 1e6; pts += r.points[2 * i + 1] / 1e6
                cum += m0 + at
            }
            for ((k, mv) in r.maneuvers.withIndex()) {
                if (li < legs.size - 1 && k == r.maneuvers.size - 1 || li > 0 && k == 0) continue   // Zwischenziele: ohne «angekommen» und «los»
                val st = Nav.Step()
                st.lat = r.points[2 * mv.point] / 1e6; st.lon = r.points[2 * mv.point + 1] / 1e6
                st.icon = ICON[mv.type] ?: 0
                val sign = mv.sign?.let { listOf(it.ref, it.to).filter { s -> s.isNotEmpty() }.joinToString(" ") }.orEmpty()
                st.street = if (st.icon == 9) dest.name.orEmpty() else sign.ifEmpty { mv.road }
                st.instruction = when {
                    mv.type == ManeuverType.DEPART -> if (st.street.isNotEmpty()) "Sal por ${st.street}" else "Inicia el recorrido"
                    st.icon == 8 && mv.exit > 0 -> if (st.street.isNotEmpty()) "En la rotonda, salida ${mv.exit} hacia ${st.street}" else "En la rotonda, toma la salida ${mv.exit}"
                    else -> Nav.offlineTurnText(st.icon, st.street)
                }
                mv.lanes?.let { g -> st.lanes = IntArray(g.count) { q ->
                    var v = if (g.isGood(q)) Nav.LANE_VALID else 0
                    for (bit in 0..7) if (g.arrows[q] and (1 shl bit) != 0) v = v or LANE[bit]
                    if (g.arrows[q] == 0) v or Nav.LANE_STRAIGHT else v
                } }
                out.steps += st
                idx += base + mv.point
                secs += s0 + (r.atS.getOrNull(mv.point) ?: (r.seconds * mv.atM / max(1.0, r.distanceM)))
            }
            if (cameras) for (a in r.alerts) if (a.kind == AlertKind.CAMERA) {
                var i = 0
                while (i < r.pointCount - 1 && cum[base + i] - m0 < a.atM) i++
                out.cameras += Nav.Camera().apply { lat = r.points[2 * i] / 1e6; lon = r.points[2 * i + 1] / 1e6; alongM = m0 + a.atM; maxSpeedKmh = a.value }
            }
            m0 = cum.last(); s0 += r.seconds
        }
        out.pts = pts.toDoubleArray(); out.cumDistM = cum.toDoubleArray()
        if (lim.any { it > 0 }) out.segMaxSpeedKmh = lim.toShortArray()
        out.stepPtIdx = idx.toIntArray()
        for (i in out.steps.indices) if (i + 1 < out.steps.size) {
            out.steps[i].distM = max(0.0, cum[idx[i + 1]] - cum[idx[i]])
            out.steps[i].durS = max(0.0, secs[i + 1] - secs[i])
        }
        out.totalDistM = m0; out.totalDurS = max(10.0, s0)
        out.destLat = dest.lat; out.destLon = dest.lon; out.destName = dest.name
        out.offline = true; out.source = "map"
        return out
    }

    // ── Verzeichnis ──

    private fun fetch(rel: String): String {
        var err: Throwable? = null
        for (b in arrayOf(DATA, MIRROR)) try { return String(Net.get(b + rel, 15000), Charsets.UTF_8) } catch (e: Throwable) { err = e }
        throw err!!
    }

    @JvmStatic fun countries(c: Context): List<Country> {
        init(c); Net.init(app)
        val a = JSONObject(fetch("countries2.json")).getJSONArray("countries")
        val coll = java.text.Collator.getInstance(I18n.loc)
        return List(a.length()) { a.getJSONObject(it) }.map { o ->
            val b = o.getJSONArray("bbox")
            Country(o.getString("code"), o.getString("file"), o.optLong("total"), DoubleArray(4) { b.getDouble(it) })
        }.sortedWith { x, y -> coll.compare(x.name, y.name) }
    }

    /** Die Karten geben es nur auf Spanisch und Englisch an. */
    private val DE = mapOf("at-karnten" to "Kärnten", "at-niederosterreich" to "Niederösterreich", "at-oberosterreich" to "Oberösterreich", "at-steiermark" to "Steiermark",
        "at-tirol" to "Tirol", "at-wien" to "Wien")

    @JvmStatic fun regions(c: Context, country: Country): Index {
        init(c); Net.init(app)
        val o = JSONObject(fetch(country.file))
        val base = o.getString("base")
        fun part(p: JSONObject) = Part(base + p.getString("name"), p.getLong("size"), p.getString("sha256"))
        val a = o.getJSONArray("regions")
        val coll = java.text.Collator.getInstance(I18n.loc)
        val l = List(a.length()) { a.getJSONObject(it) }.filter { it.optInt("format", 1) == 2 }.map { r ->
            val id = r.getString("id"); val names = r.getJSONObject("name"); val f = r.getJSONObject("files")
            val name = (if ("de" == I18n.lang) DE[id] else null) ?: names.optString(I18n.lang).ifEmpty { names.optString("en", id) }
            val g = Region(id, country.code, name, "", part(f.getJSONObject("map")), part(f.getJSONObject("routes")), part(f.getJSONObject("search")))
            val save = JSONObject().put("id", id).put("country", country.code).put("title", name).put("shape", r.getJSONArray("shape")).put("key", g.key)
            Region(id, country.code, name, save.toString(), g.map, g.routes, g.search)
        }.sortedWith { x, y -> coll.compare(x.name, y.name) }
        return Index(l, o.optJSONObject("roads")?.let(::part))
    }

    /** Das Land, in dem der Standort liegt (nach den Umrissen der Pakete, denn die Rechtecke der Länder überlappen sich). */
    @JvmStatic fun countryAt(c: Context, all: List<Country>, la: Double, lo: Double): Country? {
        val near = all.filter { lo >= it.bbox[0] && la >= it.bbox[1] && lo <= it.bbox[2] && la <= it.bbox[3] }
            .sortedBy { (it.bbox[2] - it.bbox[0]) * (it.bbox[3] - it.bbox[1]) }
        if (near.size < 2) return near.firstOrNull()
        for (k in near.take(5)) for (r in regions(c, k).regions) {
            val shape = JSONObject(r.json).getJSONArray("shape")
            for (n in 0 until shape.length()) {
                val ring = shape.getJSONArray(n); var inside = false; var j = ring.length() - 1
                for (i in 0 until ring.length()) {
                    val a = ring.getJSONArray(i); val b = ring.getJSONArray(j); j = i
                    val ax = a.getDouble(0); val ay = a.getDouble(1); val bx = b.getDouble(0); val by = b.getDouble(1)
                    if ((ay > la) != (by > la) && lo < (bx - ax) * (la - ay) / (by - ay) + ax) inside = !inside
                }
                if (inside) return k
            }
        }
        return near.first()
    }

    // ── herunterladen ──

    interface Listener { fun onPacks() }
    @JvmField var listener: Listener? = null
    @JvmField @Volatile var current: String? = null       // Region, die gerade geladen wird
    @JvmField @Volatile var progress = 0                    // Prozent
    @JvmField @Volatile var error: String? = null
    private val queue = LinkedBlockingQueue<Pair<Region, Part?>>()
    private var thread: Thread? = null
    @Volatile private var stop = false

    private fun tell() { ui.post { listener?.onPacks() } }
    @JvmStatic fun waiting(r: Region) = queue.any { it.first.id == r.id }

    @JvmStatic @Synchronized fun download(l: List<Region>, index: Index) {
        error = null
        for (r in l) if (r.id != current && !waiting(r)) queue.put(r to index.roads)
        if (thread == null) { stop = false; thread = Thread(::work, "Karten").also { it.start() } }
        tell()
    }

    @JvmStatic fun cancel() { stop = true; queue.clear(); tell() }

    private fun work() {
        while (true) {
            val (r, rd) = synchronized(this) { val n = queue.poll(); if (n == null) thread = null; n } ?: break
            current = r.id; progress = 0
            tell()
            try { install(r, rd) } catch (e: Throwable) {
                queue.clear()
                if (!stop) { error = if (e.message == "voll") Rovia.t("Zu wenig Speicherplatz", "Not enough storage") else Rovia.t("Download abgebrochen: ", "Download failed: ") + (e.message ?: e.javaClass.simpleName); Guard.log("Karte ${r.id}: $e") }
            }
            current = null
            stop = false
            tell()
        }
        tell()
    }

    private fun install(r: Region, rd: Part?) {
        val need = r.size * 2 + (rd?.size ?: 0) * 2 + (20L shl 20)
        if (dir.usableSpace < need) throw IOException("voll")
        val hasRoads = rd == null || File(dir, "roads-${r.country}.ldm").isFile
        val total = r.size + if (hasRoads) 0 else rd!!.size
        var done = 0L
        fun part(p: Part, name: String, gz: Boolean): File {
            val out = File(dir, "$name.neu")
            get(p, File(dir, "$name.part"), out, gz) { got -> val v = ((done + got) * 100 / total).toInt(); if (v != progress) { progress = v; tell() } }
            done += p.size
            return out
        }
        // alle drei Dateien erst fertig laden und prüfen, dann gemeinsam tauschen
        val files = listOf(part(r.map, "${r.id}.pmtiles", false), part(r.routes, "${r.id}.ldm", true), part(r.search, "${r.id}.srch", true))
        if (!hasRoads) { val f = part(rd!!, "roads-${r.country}.ldm", true); if (!f.renameTo(File(dir, "roads-${r.country}.ldm"))) throw IOException("umbenennen") }
        synchronized(routeLock) {
            router = null
            packs.firstOrNull { it.id == r.id }?.let { old -> packs = packs - old; old.close() }
            for (f in files) { val to = File(f.path.removeSuffix(".neu")); to.delete(); if (!f.renameTo(to)) throw IOException("umbenennen") }
            File(dir, "${r.id}.json").writeText(r.json)
            swap()
        }
    }

    private fun swap() { val old = packs; reload(); for (p in old) p.close() }

    @JvmStatic fun delete(id: String) {
        synchronized(routeLock) {
            router = null
            File(dir, "$id.json").delete()
            swap()
            for (x in arrayOf("pmtiles", "ldm", "srch")) File(dir, "$id.$x").delete()
            for ((cc, g) in roads.toList()) if (packs.none { it.country == cc }) { g.close(); roads.remove(cc) }
            for (f in dir.listFiles().orEmpty()) if (f.name.startsWith("roads-") && packs.none { f.name == "roads-${it.country}.ldm" }) f.delete()
        }
        tell()
    }

    /** Lädt nach `part` (setzt nach einem Abbruch fort), prüft die Summe und entpackt nach `out`. */
    private fun get(p: Part, part: File, out: File, gz: Boolean, on: (Long) -> Unit) {
        var at = if (part.isFile) part.length() else 0L
        if (at > p.size) { part.delete(); at = 0 }
        var tries = 0
        while (at < p.size) {
            if (stop) throw IOException("angehalten")
            try {
                val c = Net.open(p.url, 20000)
                if (at > 0) c.setRequestProperty("Range", "bytes=$at-")
                val code = c.responseCode
                if (code != 200 && code != 206) throw IOException("HTTP $code")
                if (code == 200) at = 0
                c.inputStream.use { i -> FileOutputStream(part, code == 206).use { o ->
                    val b = ByteArray(65536)
                    while (true) {
                        val k = i.read(b); if (k < 0) break
                        if (stop) throw IOException("angehalten")
                        o.write(b, 0, k); at += k; on(at)
                    }
                } }
                if (at < p.size) throw IOException("unvollständig")
            } catch (e: IOException) {
                if (stop || ++tries > 4) throw e
                Thread.sleep(1500L * tries)
                at = if (part.isFile) part.length() else 0L
            }
        }
        val md = MessageDigest.getInstance("SHA-256")
        part.inputStream().use { i -> val b = ByteArray(65536); while (true) { val k = i.read(b); if (k < 0) break; md.update(b, 0, k) } }
        if (md.digest().joinToString("") { "%02x".format(it) } != p.sha) { part.delete(); throw IOException(Rovia.t("Datei beschädigt", "file damaged")) }
        if (gz) { GZIPInputStream(part.inputStream().buffered(65536)).use { i -> FileOutputStream(out).use { o -> i.copyTo(o, 65536) } }; part.delete() }
        else { out.delete(); if (!part.renameTo(out)) throw IOException("umbenennen") }
    }
}

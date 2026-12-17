package lab.printix.drive

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.*

/**
 * Ограничения скорости из OpenStreetMap (тег maxspeed) через Overpass API.
 * Дороги вокруг машины подгружаются кусками радиусом 1,5 км; когда отъехали на 700 м — подгружаем снова.
 */
object Limits {
    private class Way(val limit: Int, val oneway: Boolean, val lat: DoubleArray, val lon: DoubleArray)

    private val servers = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter",
    )
    private const val RADIUS = 1500
    private const val REFETCH = 700.0

    @Volatile private var ways: List<Way> = emptyList()
    @Volatile private var centerLat = 0.0
    @Volatile private var centerLon = 0.0
    @Volatile private var loading = false
    @Volatile private var lastFail = 0L
    @Volatile var hasData = false; private set
    private val io = Executors.newSingleThreadExecutor()

    fun reset() { ways = emptyList(); hasData = false; centerLat = 0.0; centerLon = 0.0 }

    /** Вызывать на каждой точке: при необходимости подгружает дороги в фоне. */
    fun ensure(lat: Double, lon: Double) {
        if (loading) return
        if (hasData && Geo.dist(lat, lon, centerLat, centerLon) < REFETCH) return
        if (System.currentTimeMillis() - lastFail < 20_000) return
        loading = true
        io.execute {
            try {
                ways = fetch(lat, lon); centerLat = lat; centerLon = lon; hasData = true
            } catch (e: Exception) {
                lastFail = System.currentTimeMillis()
            } finally { loading = false }
        }
    }

    private fun fetch(lat: Double, lon: Double): List<Way> {
        val q = "[out:json][timeout:25];way(around:$RADIUS,$lat,$lon)[highway~\"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link)$\"];out tags geom;"
        var last: Exception? = null
        for (s in servers) {
            try {
                val conn = (URL(s).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true
                    connectTimeout = 15000; readTimeout = 40000
                    setRequestProperty("User-Agent", "DriveLeague/1.0 (Printix Lab)")
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                }
                conn.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
                if (conn.responseCode != 200) throw Exception("HTTP ${conn.responseCode}")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                return parse(body)
            } catch (e: Exception) { last = e }
        }
        throw last ?: Exception("overpass")
    }

    private fun parse(body: String): List<Way> {
        val els = JSONObject(body).getJSONArray("elements")
        val out = ArrayList<Way>(els.length())
        for (i in 0 until els.length()) {
            val e = els.getJSONObject(i)
            val tags = e.optJSONObject("tags") ?: continue
            val geom = e.optJSONArray("geometry") ?: continue
            if (geom.length() < 2) continue
            val limit = parseLimit(tags.optString("maxspeed"), tags.optString("highway"))
            val oneway = tags.optString("oneway") == "yes" || tags.optString("highway").startsWith("motorway")
            val la = DoubleArray(geom.length()); val lo = DoubleArray(geom.length())
            for (k in 0 until geom.length()) { val g = geom.getJSONObject(k); la[k] = g.getDouble("lat"); lo[k] = g.getDouble("lon") }
            out.add(Way(limit, oneway, la, lo))
        }
        return out
    }

    /** "50", "50 mph", "IL:urban"… Если тега нет — только для жилых улиц берём городские 50 км/ч. */
    fun parseLimit(v: String, highway: String): Int {
        val s = v.trim()
        s.toIntOrNull()?.let { return it }
        Regex("^(\\d+)\\s*mph$").find(s)?.let { return (it.groupValues[1].toInt() * 1.609).roundToInt() }
        return when {
            s.equals("IL:urban", true) -> 50
            s.equals("IL:rural", true) -> 80
            s.equals("IL:motorway", true) -> 110
            s.isEmpty() && highway == "residential" -> 50
            else -> 0
        }
    }

    /**
     * Ограничение для точки. bearing — направление движения (градусы) или NaN.
     * Берём ближайший отрезок дороги в пределах 25 м, предпочитая совпадающий по направлению.
     */
    fun at(lat: Double, lon: Double, bearing: Float): Int {
        val list = ways
        if (list.isEmpty()) return 0
        val kx = 111320.0 * cos(Math.toRadians(lat)); val ky = 110540.0
        var best = Double.MAX_VALUE; var bestLimit = 0
        for (w in list) {
            for (k in 0 until w.lat.size - 1) {
                val ax = (w.lon[k] - lon) * kx; val ay = (w.lat[k] - lat) * ky
                val bx = (w.lon[k + 1] - lon) * kx; val by = (w.lat[k + 1] - lat) * ky
                val dx = bx - ax; val dy = by - ay
                val len2 = dx * dx + dy * dy
                val t = if (len2 > 0) ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0) else 0.0
                val px = ax + t * dx; val py = ay + t * dy
                val d = sqrt(px * px + py * py)
                if (d > 25) continue
                var cost = d
                if (!bearing.isNaN() && len2 > 1) {
                    val segB = Math.toDegrees(atan2(dx, dy))
                    var diff = abs(((bearing - segB) % 360 + 540) % 360 - 180)
                    if (!w.oneway) diff = min(diff, 180 - diff)
                    cost += diff * 0.3 // 30° разницы = 9 м
                }
                if (cost < best) { best = cost; bestLimit = w.limit }
            }
        }
        return bestLimit
    }
}

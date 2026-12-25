package lab.printix.drive

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.*

/** Точка трека: раз в секунду. limit = 0 — ограничение неизвестно. */
data class Pt(val t: Long, val lat: Double, val lon: Double, val kmh: Float, val limit: Int)

/** Событие в поездке. value: для превышения — на сколько км/ч, для тормоза/разгона/поворота — ускорение в g. */
data class Ev(val type: String, val t: Long, val lat: Double, val lon: Double, val value: Float)

object EvType {
    const val SPEED = "speed"          // превышение
    const val BRAKE = "brake"          // резкое торможение
    const val ACCEL = "accel"          // резкий разгон
    const val TURN = "turn"            // резкий поворот
    const val PHONE = "phone"          // разблокировал телефон на ходу

    fun title(type: String) = when (type) {
        SPEED -> "Превышение"; BRAKE -> "Резкое торможение"; ACCEL -> "Резкий разгон"
        TURN -> "Резкий поворот"; PHONE -> "Телефон в руках"; else -> type
    }
    fun emoji(type: String) = when (type) {
        SPEED -> "🚀"; BRAKE -> "🛑"; ACCEL -> "💨"; TURN -> "↪️"; PHONE -> "📱"; else -> "•"
    }
}

data class Trip(
    val id: String,
    val start: Long,
    val end: Long,
    val km: Double,
    val maxKmh: Float,
    val movingSec: Int,
    val overSec: Int,
    val knownLimitSec: Int,
    val events: List<Ev>,
    val score: Int,
    val passenger: Boolean = false,
) {
    fun count(type: String) = events.count { it.type == type }
    val minutes get() = ((end - start) / 60000).toInt()
}

/** Как считается балл. Простые правила, чтобы было понятно, за что сняли. */
object Score {
    data class Part(val title: String, val minus: Int)

    fun parts(km: Double, movingSec: Int, overSec: Int, knownLimitSec: Int, events: List<Ev>): List<Part> {
        val per10 = 10.0 / max(km, 3.0) // короткие поездки не наказываем слишком сильно
        val speedShare = if (knownLimitSec > 0) overSec.toDouble() / knownLimitSec else 0.0
        val hard = events.count { it.type == EvType.SPEED && it.value >= 20f }
        fun n(t: String) = events.count { it.type == t }
        return listOf(
            Part("Время с превышением", min(35.0, speedShare * 100).roundToInt()),
            Part("Сильные превышения (+20)", min(20.0, hard * per10 * 6).roundToInt()),
            Part("Резкие торможения", min(20.0, n(EvType.BRAKE) * per10 * 6).roundToInt()),
            Part("Резкие разгоны", min(10.0, n(EvType.ACCEL) * per10 * 4).roundToInt()),
            Part("Резкие повороты", min(10.0, n(EvType.TURN) * per10 * 4).roundToInt()),
            Part("Телефон в руках", min(25.0, n(EvType.PHONE) * per10 * 8).roundToInt()),
        )
    }

    fun of(km: Double, movingSec: Int, overSec: Int, knownLimitSec: Int, events: List<Ev>): Int =
        (100 - parts(km, movingSec, overSec, knownLimitSec, events).sumOf { it.minus }).coerceIn(0, 100)
}

/** Настройки и зоны приватности. */
data class Zone(val name: String, val lat: Double, val lon: Double, val radius: Int)

object Prefs {
    lateinit var p: SharedPreferences
    fun init(c: Context) { p = c.getSharedPreferences("drive", Context.MODE_PRIVATE) }

    var tolerance: Int  // на сколько км/ч можно превысить без писка
        get() = p.getInt("tol", 5); set(v) { p.edit().putInt("tol", v).apply() }
    var sound: Boolean
        get() = p.getBoolean("sound", true); set(v) { p.edit().putBoolean("sound", v).apply() }
    var soundOut: Int   // 0 — как навигатор (через машину), 1 — динамик телефона
        get() = p.getInt("sout", 0); set(v) { p.edit().putInt("sout", v).apply() }
    var auto: Boolean   // ждать поездку в фоне и стартовать самому
        get() = p.getBoolean("auto", false); set(v) { p.edit().putBoolean("auto", v).apply() }
    var name: String
        get() = p.getString("name", "") ?: ""; set(v) { p.edit().putString("name", v).apply() }

    var zones: List<Zone>
        get() {
            val a = JSONArray(p.getString("zones", "[]"))
            return (0 until a.length()).map { a.getJSONObject(it) }
                .map { Zone(it.getString("n"), it.getDouble("la"), it.getDouble("lo"), it.getInt("r")) }
        }
        set(v) {
            val a = JSONArray()
            v.forEach { a.put(JSONObject().put("n", it.name).put("la", it.lat).put("lo", it.lon).put("r", it.radius)) }
            p.edit().putString("zones", a.toString()).apply()
        }

    fun inZone(lat: Double, lon: Double) = zones.any { Geo.dist(lat, lon, it.lat, it.lon) < it.radius }
}

object Geo {
    fun dist(la1: Double, lo1: Double, la2: Double, lo2: Double): Double {
        val r = 6371000.0
        val dLa = Math.toRadians(la2 - la1); val dLo = Math.toRadians(lo2 - lo1)
        val a = sin(dLa / 2).pow(2) + cos(Math.toRadians(la1)) * cos(Math.toRadians(la2)) * sin(dLo / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}

/** Поездки хранятся файлами на телефоне: trips/<id>.json, плюс короткий список index.json. */
object Store {
    private lateinit var dir: File
    val trips = mutableStateOf<List<Trip>>(emptyList())

    fun init(c: Context) {
        dir = File(c.filesDir, "trips").apply { mkdirs() }
        trips.value = loadIndex()
    }

    private fun evJson(e: Ev) = JSONObject().put("y", e.type).put("t", e.t).put("a", e.lat).put("o", e.lon).put("v", e.value.toDouble())
    private fun evOf(o: JSONObject) = Ev(o.getString("y"), o.getLong("t"), o.getDouble("a"), o.getDouble("o"), o.getDouble("v").toFloat())

    private fun tripJson(t: Trip) = JSONObject().put("id", t.id).put("s", t.start).put("e", t.end).put("km", t.km)
        .put("mx", t.maxKmh.toDouble()).put("mv", t.movingSec).put("ov", t.overSec).put("kl", t.knownLimitSec)
        .put("sc", t.score).put("ps", t.passenger)
        .put("ev", JSONArray().also { a -> t.events.forEach { a.put(evJson(it)) } })

    private fun tripOf(o: JSONObject): Trip {
        val ev = o.getJSONArray("ev")
        return Trip(o.getString("id"), o.getLong("s"), o.getLong("e"), o.getDouble("km"), o.getDouble("mx").toFloat(),
            o.getInt("mv"), o.getInt("ov"), o.getInt("kl"), (0 until ev.length()).map { evOf(ev.getJSONObject(it)) },
            o.getInt("sc"), o.optBoolean("ps"))
    }

    private fun loadIndex(): List<Trip> = try {
        val a = JSONArray(File(dir, "index.json").readText())
        (0 until a.length()).map { tripOf(a.getJSONObject(it)) }.sortedByDescending { it.start }
    } catch (e: Exception) { emptyList() }

    private fun saveIndex(list: List<Trip>) {
        val a = JSONArray(); list.forEach { a.put(tripJson(it)) }
        val tmp = File(dir, "index.tmp"); tmp.writeText(a.toString()); tmp.renameTo(File(dir, "index.json"))
        trips.value = list.sortedByDescending { it.start }
    }

    fun save(t: Trip, pts: List<Pt>) {
        // трек: t, lat, lon, kmh, limit — компактно массивами
        val a = JSONArray()
        pts.forEach { a.put(JSONArray().put(it.t).put(it.lat).put(it.lon).put(it.kmh.toDouble()).put(it.limit)) }
        File(dir, "${t.id}.json").writeText(a.toString())
        saveIndex(trips.value.filter { it.id != t.id } + t)
    }

    fun points(id: String): List<Pt> = try {
        val a = JSONArray(File(dir, "$id.json").readText())
        (0 until a.length()).map { a.getJSONArray(it) }
            .map { Pt(it.getLong(0), it.getDouble(1), it.getDouble(2), it.getDouble(3).toFloat(), it.getInt(4)) }
    } catch (e: Exception) { emptyList() }

    fun setPassenger(id: String, v: Boolean) =
        saveIndex(trips.value.map { if (it.id == id) it.copy(passenger = v) else it })

    fun delete(id: String) {
        File(dir, "$id.json").delete()
        saveIndex(trips.value.filter { it.id != id })
    }

    /** Поездки «за рулём» начиная с момента from. */
    fun driving(from: Long) = trips.value.filter { !it.passenger && it.start >= from }

    /** Средний балл, взвешенный по километрам. */
    fun avgScore(list: List<Trip>): Int? {
        val km = list.sumOf { it.km }
        if (km < 0.1) return null
        return (list.sumOf { it.score * it.km } / km).roundToInt()
    }
}

fun weekStart(): Long {
    // неделя с воскресенья, как в Израиле
    val c = java.util.Calendar.getInstance()
    c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0)
    c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
    c.set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.SUNDAY)
    if (c.timeInMillis > System.currentTimeMillis()) c.add(java.util.Calendar.DAY_OF_YEAR, -7)
    return c.timeInMillis
}

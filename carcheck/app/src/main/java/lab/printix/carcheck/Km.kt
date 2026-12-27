package lab.printix.carcheck

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * Пробег, когда его нет в открытой базе Минтранса (машины, вышедшие на дорогу до 2017):
 * пробег на тесте из объявления Yad2 → фото одометра → вручную.
 */
class KmInfo(val km: Int, val src: String, val time: Long)

object KmStore {
    lateinit var app: Context
    fun appOrNull(): Context? = if (::app.isInitialized) app else null
    val version = androidx.compose.runtime.mutableIntStateOf(0)

    fun get(plate: String): KmInfo? = try {
        if (!::app.isInitialized) null else
        Store.cached(app, "km_$plate")?.takeIf { it.isNotBlank() }?.let { JSONObject(it) }
            ?.let { KmInfo(it.optInt("km"), it.optString("src"), it.optLong("time")) }?.takeIf { it.km > 0 }
    } catch (e: Exception) { null }

    /** Сохраняет, если новый пробег не меньше сохранённого (или источник надёжнее). */
    fun save(c: Context, plate: String, km: Int, src: String, force: Boolean = false) {
        if (km <= 0) return
        KmHistory.add(c, plate, km, src)
        val old = get(plate)
        if (!force && old != null && old.km > km && old.src != "вручную") return
        Store.putCached(c, "km_$plate", JSONObject().put("km", km).put("src", src).put("time", System.currentTimeMillis()).toString())
        version.intValue++
    }

    fun clear(c: Context, plate: String) { Store.putCached(c, "km_$plate", ""); version.intValue++ }

    /** Claude (Haiku) читает пробег с фото приборной панели. */
    fun fromPhoto(c: Context, uri: Uri): Int {
        val content = JSONArray().put(Ai.image(c, uri)).put(Ai.text("""Это фото приборной панели машины. Найди общий пробег (одометр, ODO, не суточный TRIP).
Верни ТОЛЬКО JSON: {"km": число или 0, "unit": "km" или "mi"}"""))
        val j = Ai.json(Ai.call(c, Ai.FAST, "Ты точно читаешь цифры с фото. Не выдумывай.", content, 100), "{\"km\"")
        var km = j.optInt("km")
        if (j.optString("unit") == "mi") km = (km * 1.609).toInt()
        if (km <= 0) throw AiException("не вижу одометр — сфотографируй приборку ближе, при включённом зажигании")
        return km
    }
}


/** Одна точка пробега: дата (ГГГГММДД), км, откуда. */
class KmPoint(val date: String, val km: Int, val src: String) {
    val isTest get() = src == "тест (Минтранс)"
    val epochDay get() = try { java.time.LocalDate.parse(date, java.time.format.DateTimeFormatter.BASIC_ISO_DATE).toEpochDay() } catch (e: Exception) { 0L }
    val pretty get() = if (date.length == 8) "${date.substring(6)}.${date.substring(4, 6)}.${date.substring(0, 4)}" else date
}

/**
 * История пробега машины. Три источника:
 *  1) архив Минтранса — пробег на каждом техосмотре; копится на нашем сервере раз в месяц с декабря 2026
 *     (файлы km-NNN.csv.gz в релизе market-data, строки «номер,ГГГГММДД,км»);
 *  2) текущий пробег на последнем тесте из базы;
 *  3) всё, что приложение само видело: объявление Yad2, фото одометра, ручной ввод — журнал на телефоне.
 */
object KmHistory {
    private const val BASE = "https://github.com/ShakhovAlexey/Translater/releases/download/market-data/"

    fun add(c: Context, plate: String, km: Int, src: String, date: String = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)) {
        if (km <= 0) return
        val arr = try { JSONArray(Store.cached(c, "kmlog_$plate") ?: "[]") } catch (e: Exception) { JSONArray() }
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { if (it.optInt("km") == km && it.optString("src") == src) return }
        arr.put(JSONObject().put("d", date).put("km", km).put("src", src))
        Store.putCached(c, "kmlog_$plate", arr.toString())
    }

    private fun local(c: Context, plate: String): List<KmPoint> = try {
        val a = JSONArray(Store.cached(c, "kmlog_$plate") ?: "[]")
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { KmPoint(it.optString("d"), it.optInt("km"), it.optString("src")) }
    } catch (e: Exception) { emptyList() }

    /** Архив с сервера: один файл ~250 КБ на 1/64 всех номеров, кэш на сутки. */
    private fun archive(c: Context, plate: String): List<KmPoint> {
        val n = plate.toLongOrNull() ?: return emptyList()
        val name = "kmh-%02d.csv.gz".format(n % 64)
        val f = java.io.File(c.cacheDir, name)
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > 24L * 3600 * 1000) try {
            val conn = (java.net.URL(BASE + name).openConnection() as java.net.HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 30000; instanceFollowRedirects = true }
            if (conn.responseCode == 200) { val tmp = java.io.File(c.cacheDir, "$name.tmp"); conn.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }; tmp.renameTo(f) }
            conn.disconnect()
        } catch (_: Exception) {}
        if (!f.exists()) return emptyList()
        val key = "$n,"
        return try {
            java.util.zip.GZIPInputStream(f.inputStream()).bufferedReader().useLines { lines ->
                lines.filter { it.startsWith(key) }.map { it.split(',') }.map { KmPoint(it[1], it[2].toInt(), "тест (Минтранс)") }.toList()
            }
        } catch (e: Exception) { emptyList() }
    }

    /** Все точки по дате, без повторов. Сеть — вызывать не из главного потока. */
    fun all(c: Context, r: Gov.Report): List<KmPoint> {
        val pts = mutableListOf<KmPoint>()
        pts += archive(c, r.plate)
        val testKm = r.history?.optInt("kilometer_test_aharon") ?: 0
        val testDate = Facts.s(r.car, "mivchan_acharon_dt").take(10).replace("-", "")
        if (testKm > 0 && testDate.length == 8) pts += KmPoint(testDate, testKm, "тест (Минтранс)")
        pts += local(c, r.plate)
        return pts.distinctBy { if (it.isTest) "t${it.date}" else "${it.src}${it.km}" }
            .distinctBy { "${it.date}${it.km}" }
            .sortedWith(compareBy({ it.date }, { it.km }))
    }

    /** Предупреждения: пробег уменьшился, в объявлении меньше, чем на тесте. */
    fun warnings(pts: List<KmPoint>): List<String> {
        val out = mutableListOf<String>()
        val tests = pts.filter { it.isTest }
        tests.zipWithNext().forEach { (a, b) ->
            if (b.km < a.km - 500) out += "На тесте ${b.pretty} пробег ${b.km.sp()} км — меньше, чем на тесте ${a.pretty} (${a.km.sp()} км). Возможно, пробег скручен."
        }
        val maxTest = tests.maxByOrNull { it.km }
        pts.filter { !it.isTest && maxTest != null && it.km < maxTest.km - 500 }.forEach {
            out += "${it.src.replaceFirstChar { c -> c.uppercase() }}: ${it.km.sp()} км — меньше, чем было на тесте ${maxTest!!.pretty} (${maxTest.km.sp()} км)."
        }
        return out.distinct()
    }
}

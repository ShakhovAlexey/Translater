package lab.printix.carcheck

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

/**
 * Спрос на модель по открытому реестру Минтранса: сколько таких на дорогах, сколько по годам выпуска,
 * кто владеет (частные / прокат / лизинг / компании), сколько снято с дороги навсегда.
 */
class DemandInfo(
    val model: String, val onRoad: Int, val byYear: List<Pair<Int, Int>>,
    val owners: Map<String, Int>, val scrapped: Int, val time: Long,
) {
    val fleetShare get() = if (onRoad > 0) ((owners["השכרה"] ?: 0) + (owners["ליסינג"] ?: 0) + (owners["החכר"] ?: 0) + (owners["חברה"] ?: 0)) * 100.0 / onRoad else 0.0
    val survival get() = if (onRoad + scrapped > 0) onRoad * 100.0 / (onRoad + scrapped) else 0.0

    fun popularity() = when {
        onRoad > 30_000 -> "очень популярная — продать будет легко"
        onRoad > 10_000 -> "популярная"
        onRoad > 2_000 -> "средняя популярность"
        else -> "редкая — покупателя придётся поискать, запчасти могут быть дороже"
    }

    /** Тренд по году выпуска: 2–3 года назад против 5–6 лет назад. */
    fun trend(): Pair<Int, String>? {
        val now = LocalDate.now().year
        val m = byYear.toMap()
        // прошлый год ещё «добирается» (машины этого года выпуска продолжают регистрировать), поэтому берём 2–3 года назад
        val recent = listOf(now - 2, now - 3).mapNotNull { m[it] }
        val before = listOf(now - 5, now - 6).mapNotNull { m[it] }
        if (recent.size < 2 || before.size < 2 || before.sum() == 0) return null
        val pct = ((recent.sum() - before.sum()) * 100 / before.sum())
        val txt = when {
            pct > 15 -> "продажи новых растут"
            pct < -30 -> "продажи новых сильно падают — модель уходит с рынка или её вытесняют"
            pct < -10 -> "продажи новых снижаются"
            else -> "продажи новых стабильны"
        }
        return pct to txt
    }
}

object Demand {
    private const val API = "https://data.gov.il/api/3/action/datastore_search"

    private fun total(resource: String, filters: Map<String, Any>): Int {
        val url = "$API?resource_id=$resource&limit=0&filters=" + URLEncoder.encode(JSONObject(filters).toString(), "UTF-8")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 60000 }
        try { return JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONObject("result").optInt("total") }
        finally { conn.disconnect() }
    }

    private fun key(r: Gov.Report): Map<String, Any>? {
        val car = r.car ?: return null
        val name = Facts.s(car, "kinuy_mishari").ifEmpty { return null }
        // уникальное имя модели (SPORTAGE) — все заводы сразу; короткое (3, X1) — только этот производитель
        return if (name.length >= 4 && name.any(Char::isLetter)) mapOf("kinuy_mishari" to name)
        else mapOf("kinuy_mishari" to name, "tozeret_cd" to car.optLong("tozeret_cd"))
    }

    fun cached(c: Context, r: Gov.Report): DemandInfo? = try {
        val k = key(r) ?: return null
        Store.cached(c, "dem_" + k.values.joinToString("_"))?.takeIf { it.isNotBlank() }?.let { parse(JSONObject(it)) }
            ?.takeIf { System.currentTimeMillis() - it.time < 14L * 24 * 3600 * 1000 }
    } catch (e: Exception) { null }

    suspend fun load(c: Context, r: Gov.Report): DemandInfo = withContext(Dispatchers.IO) {
        val k = key(r) ?: throw Exception("нет названия модели")
        val now = LocalDate.now().year
        coroutineScope {
            val all = async { total(Gov.ACTIVE, k) }
            val years = (now - 9..now).map { y -> async { y to total(Gov.ACTIVE, k + ("shnat_yitzur" to y)) } }
            val own = listOf("פרטי", "השכרה", "ליסינג", "החכר", "חברה", "סוחר").map { t -> async { t to total(Gov.ACTIVE, k + ("baalut" to t)) } }
            val scr = async { try { total(Gov.CANCELLED, k) } catch (e: Exception) { 0 } }
            val info = DemandInfo(k["kinuy_mishari"].toString(), all.await(), years.awaitAll(), own.awaitAll().toMap(), scr.await(), System.currentTimeMillis())
            val j = JSONObject().put("model", info.model).put("onRoad", info.onRoad).put("scrapped", info.scrapped).put("time", info.time)
                .put("years", JSONObject(info.byYear.associate { it.first.toString() to it.second }))
                .put("owners", JSONObject(info.owners))
            Store.putCached(c, "dem_" + k.values.joinToString("_"), j.toString())
            info
        }
    }

    private fun parse(j: JSONObject): DemandInfo {
        val y = j.getJSONObject("years"); val o = j.getJSONObject("owners")
        return DemandInfo(j.optString("model"), j.optInt("onRoad"),
            y.keys().asSequence().map { it.toInt() to y.getInt(it) }.sortedBy { it.first }.toList(),
            o.keys().asSequence().associateWith { o.getInt(it) }, j.optInt("scrapped"), j.optLong("time"))
    }
}

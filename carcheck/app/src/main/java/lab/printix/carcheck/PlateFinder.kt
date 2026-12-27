package lab.printix.carcheck

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Что известно из объявления. digits — номер, где «?» — не видно; может быть прочитан с ошибкой. */
data class FindQuery(val model: String = "", val year: Int = 0, val digits: String = "", val color: String = "", val fuel: String = "",
                     val km: Int = 0, val hand: Int = 0, val trim: String = "", val origin: String = "")

class Found(val plate: String, val car: JSONObject, val km: Int, val hands: Int, val score: Double, val yes: List<String>, val no: List<String>)

/**
 * «Найти номер»: по модели, году, приметам и части цифр ищет машину в реестре Минтранса.
 * Цифры не отсекают, а дают баллы: на размытом фото легко принять 740 за 704.
 */
object PlateFinder {
    val COLORS = linkedMapOf("белый" to listOf("לבן", "שנהב", "שן פיל", "פנינה"), "чёрный" to listOf("שחור"), "серый" to listOf("אפור", "כסוף כהה", "פחם", "כסף כהה"),
        "серебристый" to listOf("כסף", "כסוף"), "синий" to listOf("כחול", "תכלת", "טורקיז"), "красный" to listOf("אדום", "בורדו", "יין"),
        "зелёный" to listOf("ירוק"), "коричневый" to listOf("חום", "ברונזה", "קפה"), "бежевый" to listOf("בז", "זהב", "זהוב", "קרם"), "оранжевый" to listOf("כתום"), "жёлтый" to listOf("צהוב"))
    val FUELS = linkedMapOf("бензин" to listOf("בנזין"), "дизель" to listOf("דיזל", "סולר"), "гибрид" to listOf("חשמל/בנזין", "חשמל/דיזל", "היברידי"), "электро" to listOf("חשמל"))
    private val ALIKE = setOf("08", "06", "09", "68", "38", "56", "58", "89", "17", "14", "35", "27", "03", "23", "39", "69")

    fun pattern(s: String) = s.replace('*', '?').replace('_', '?').replace('х', '?').replace('x', '?').filter { it.isDigit() || it == '?' }.take(8)

    fun isColor(name: String, heb: String): Boolean = COLORS[name]?.any { heb.trim().startsWith(it) } == true

    /** Баллы за цифры и сколько совпало из видимых. Номер другой длины не подходит. */
    fun digits(pat: String, plate: String): Pair<Double, Int>? {
        if (pat.length != plate.length) return null
        var v = 0.0; var ok = 0
        pat.zip(plate).forEach { (a, b) -> when {
            a == '?' -> {}
            a == b -> { v += 3; ok++ }
            (if (a < b) "$a$b" else "$b$a") in ALIKE -> v -= 1.5
            else -> v -= 3
        } }
        return v to ok
    }

    fun rate(q: FindQuery, car: JSONObject, km: Int, owners: List<Pair<Int, String>>?, today: LocalDate = LocalDate.now()): Found {
        val plate = car.optString("mispar_rechev"); val yes = mutableListOf<String>(); val no = mutableListOf<String>(); var v = 0.0
        val seen = q.digits.count { it != '?' }
        if (seen > 0) digits(q.digits, plate).let { d ->
            if (d == null) { v -= 12; no += "другая длина номера" }
            else { v += d.first; if (d.second == seen) yes += "все видимые цифры" else if (d.second > 0) (if (d.second * 2 >= seen) yes else no).add("цифр совпало ${d.second} из $seen") else no += "цифры" }
        }
        if (q.color.isNotEmpty()) if (isColor(q.color, Facts.s(car, "tzeva_rechev"))) { v += 3; yes += "цвет" } else { v -= 4; no += "цвет" }
        if (q.fuel.isNotEmpty()) if (Facts.s(car, "sug_delek_nm") in FUELS[q.fuel].orEmpty()) { v += 2; yes += "топливо" } else { v -= 5; no += "топливо" }
        if (q.trim.isNotBlank()) Facts.s(car, "ramat_gimur").uppercase().let { t ->
            if (t == q.trim.trim().uppercase()) { v += 2.5; yes += "комплектация" } else if (t.contains(q.trim.trim().uppercase())) v += 1 else { v -= 2; no += "комплектация" } }
        if (q.km > 0 && km > 0) {
            val days = MyCar.date(Facts.s(car, "mivchan_acharon_dt"))?.let { ChronoUnit.DAYS.between(it, today).coerceAtLeast(0) } ?: 365
            val d = q.km - km; val room = days * 70 + 1500 // сколько могли проехать после теста
            when {
                d in -600..room.toInt() -> { val near = 1 - kotlin.math.abs(d).toDouble() / 15000; v += 3 + 3 * near.coerceIn(0.0, 1.0) - days / 365.0; yes += "пробег" }
                d < -600 -> { v -= 6; no += "на тесте пробег больше" }
                else -> { v -= if (d > room * 3) 5 else 2; no += "пробег" }
            }
        }
        val hands = owners?.count { it.second != "סוחר" } ?: 0
        if (owners != null && hands > 0) {
            if (q.hand > 0) if (hands == q.hand) { v += 2.5; yes += "рука" } else { v -= 2.5 * kotlin.math.abs(hands - q.hand).coerceAtMost(2); no += "рука" }
            val first = owners.first().second
            if (q.origin == "leasing") if (first == "החכר" || first == "ליסינג") { v += 1.5; yes += "лизинг" } else v -= 1.5
            if (q.origin == "rental") if (owners.any { it.second == "השכרה" }) { v += 1.5; yes += "прокат" } else v -= 1.5
        }
        return Found(plate, car, km, hands, v, yes, no)
    }

    private fun query(res: String, filters: JSONObject, fields: String, limit: Int = 32000, offset: Int = 0): List<JSONObject> {
        var last: Exception? = null
        repeat(3) {
            try {
                val u = "https://data.gov.il/api/3/action/datastore_search?resource_id=$res&limit=$limit&offset=$offset&fields=$fields&filters=" + URLEncoder.encode(filters.toString(), "UTF-8")
                val conn = (URL(u).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 60000 }
                try {
                    if (conn.responseCode != 200) throw Exception("data.gov.il ответил ${conn.responseCode}")
                    val a = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONObject("result").getJSONArray("records")
                    return (0 until a.length()).map { a.getJSONObject(it) }
                } finally { conn.disconnect() }
            } catch (e: Exception) { last = e }
        }
        throw last!!
    }

    /** Названия модели в реестре: «sportage» → все модели сводки, где оно есть. */
    fun models(d: IsraelData, text: String): List<ModelStat> {
        val w = text.trim().uppercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (w.isEmpty()) return emptyList()
        val hit = d.models.filter { m -> w.all { it in (m.title + " " + m.brand + " " + m.key).uppercase() } }.sortedByDescending { it.onRoad }
        val exact = hit.filter { it.title.uppercase() == w.joinToString(" ") || it.name.uppercase() == w.joinToString(" ") }
        return exact + (hit - exact.toSet())
    }

    /** Возвращает (сколько машин просмотрено, лучшие). */
    suspend fun search(q: FindQuery, m: ModelStat, today: LocalDate = LocalDate.now()): Pair<Int, List<Found>> = withContext(Dispatchers.IO) {
        val f = JSONObject().put("kinuy_mishari", JSONArray(m.raw.ifEmpty { listOf(m.name) })).put("tozeret_cd", JSONArray(m.cds.toList()))
        if (q.year > 0) f.put("shnat_yitzur", q.year)
        val fields = "mispar_rechev,shnat_yitzur,ramat_gimur,tzeva_rechev,sug_delek_nm,mivchan_acharon_dt,baalut,kinuy_mishari"
        val rows = mutableListOf<JSONObject>()
        while (rows.size < 96000) { val p = query(Gov.ACTIVE, f, fields, offset = rows.size); rows += p; if (p.size < 32000) break }
        val first = rows.map { rate(q, it, 0, null, today) }.sortedByDescending { it.score }
        // пробег и руки качаем только для лучших; при совпадении баллов на границе берём с запасом
        val top = first.take(900)
        coroutineScope {
            val parts = top.chunked(100)
            val details = mutableListOf<Pair<Map<String, Int>, Map<String, List<Pair<Int, String>>>>>()
            parts.chunked(3).forEach { g -> details += g.map { part -> async {
                val ids = JSONObject().put("mispar_rechev", JSONArray(part.map { it.plate.toLong() }))
                query(Gov.HISTORY, ids, "mispar_rechev,kilometer_test_aharon").associate { it.optString("mispar_rechev") to it.optInt("kilometer_test_aharon") } to
                    query(Gov.OWNERS, ids, "mispar_rechev,baalut_dt,baalut").groupBy({ it.optString("mispar_rechev") }, { it.optInt("baalut_dt") to it.optString("baalut").trim() })
            } }.awaitAll() }
            val km = details.fold(HashMap<String, Int>()) { a, x -> a.putAll(x.first); a }
            val own = details.fold(HashMap<String, List<Pair<Int, String>>>()) { a, x -> a.putAll(x.second); a }
            rows.size to top.map { rate(q, it.car, km[it.plate] ?: 0, own[it.plate]?.sortedBy { o -> o.first } ?: emptyList(), today) }.sortedByDescending { it.score }.take(10)
        }
    }

    /** Уверенность: 2 — почти точно, 1 — вероятно, 0 — похожих много. */
    fun sure(l: List<Found>, q: FindQuery): Int {
        if (l.isEmpty()) return 0
        val gap = l[0].score - (l.getOrNull(1)?.score ?: -99.0); val seen = q.digits.count { it != '?' }
        return when { gap >= 5 && seen >= 4 -> 2; gap >= 2 -> 1; else -> 0 }
    }

    /** Claude читает скриншоты объявления: приметы и видимые цифры номера. */
    fun read(c: Context, images: List<Uri>): FindQuery {
        val content = JSONArray(); images.take(5).forEach { content.put(Ai.image(c, it)) }
        content.put(Ai.text("""Это скриншоты объявления о продаже машины в Израиле. Вытащи приметы из текста и посмотри на номерной знак на фото.
Израильский номер: 8 цифр NNN-NN-NNN (новые машины) или 7 цифр NN-NNN-NN. Вместо цифры, которую не видно, ставь «?». Не угадывай.
Рука: «יד שנייה (יד ראשונה מליסינג)» = 2.
Верни ТОЛЬКО JSON: {"plate":"8 или 7 знаков, цифры и ?, или пусто","model":"марка и модель латиницей, как Kia Sportage","year":число или 0,"km":число или 0,"hand":число или 0,
"color":"одно из: ${COLORS.keys.joinToString("|")}, или пусто","fuel":"одно из: ${FUELS.keys.joinToString("|")}, или пусто","trim":"комплектация латиницей или пусто","origin":"leasing|rental|private|unknown"}"""))
        val j = Ai.json(Ai.call(c, Ai.SMART, "Ты аккуратно читаешь объявления и номерные знаки. Не выдумывай: чего нет — пусто или 0.", content, 600), "{\"plate\"")
        return FindQuery(j.optString("model"), j.optInt("year"), pattern(j.optString("plate")).takeIf { it.length in 7..8 } ?: "", j.optString("color").takeIf { it in COLORS } ?: "",
            j.optString("fuel").takeIf { it in FUELS } ?: "", j.optInt("km"), j.optInt("hand"), j.optString("trim"), j.optString("origin"))
    }
}

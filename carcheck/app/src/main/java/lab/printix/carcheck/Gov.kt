package lab.printix.carcheck

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Открытые базы Минтранса на data.gov.il (CKAN datastore_search, без ключа).
 * Всё ищется по номеру; модельные базы — по коду производителя + коду модели + году.
 */
object Gov {
    private const val API = "https://data.gov.il/api/3/action/datastore_search"

    const val ACTIVE = "053cea08-09bc-40ec-8f7a-156f0677aff3"      // активные частные и коммерческие
    const val ACTIVE_EXTRA = "0866573c-40cd-4ca8-91d2-9dd2d7a492e5" // продолжение: фаркоп и др.
    const val INACTIVE = "f6efe89a-fb3d-43a4-bb61-9bf12a9b9099"     // неактивные с кодом модели
    const val INACTIVE_NOCODE = "6f6acd03-f351-4a8f-8ecf-df792f4f573a"
    const val CANCELLED = "851ecab1-0622-4dbe-a6c7-f950cf82abf9"    // снятые с дороги окончательно
    const val PERSONAL_IMPORT = "03adc637-b6fe-402b-9937-7c3d3afc9140"
    const val HISTORY = "56063a99-8a3e-4ff4-912e-5966c0279bad"      // пробег на тесте, переделки
    const val OWNERS = "bb2355dc-9ec7-4f06-9c3f-3344672171da"       // владения по кварталам
    const val MODELS = "142afde2-6228-49f9-8a29-9b6c3a0cbe40"       // техданные и оснащение модели
    const val PRICES = "39f455bf-6db0-4926-859d-017f34eacbcb"       // прайс импортёров на новую машину
    const val RECALLS = "36bf1404-0be4-49d2-82dc-2f1ead4a8b93"      // невыполненные отзывные кампании

    class Report(
        val plate: String,
        val car: JSONObject?,          // запись реестра (активного или нет)
        val status: String,            // active / inactive / cancelled / import / notfound
        val extra: JSONObject?,
        val history: JSONObject?,
        val owners: List<Pair<Int, String>>, // (ГГГГММ, тип владения)
        val model: JSONObject?,
        val prices: List<JSONObject>,
        val recalls: List<JSONObject>,
        val failed: List<String> = emptyList(), // базы, которые не ответили: «нет данных» ≠ «чисто»
    )

    private val recent = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Report>>()
    /** Отчёт, загруженный меньше 10 минут назад, — чтобы «назад» открывался сразу. */
    fun recent(plate: String): Report? = recent[plate]?.takeIf { System.currentTimeMillis() - it.first < 600_000 }?.second

    fun search(resource: String, filters: Map<String, Any>, limit: Int = 50): List<JSONObject> {
        val f = JSONObject(filters).toString()
        val url = "$API?resource_id=$resource&limit=$limit&filters=" + URLEncoder.encode(f, "UTF-8")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 30000
            setRequestProperty("User-Agent", "CarCheck/1.0 (Android)")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw Exception("data.gov.il ответил $code")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            val arr: JSONArray = JSONObject(body).getJSONObject("result").getJSONArray("records")
            return (0 until arr.length()).map { arr.getJSONObject(it) }
        } finally { conn.disconnect() }
    }

    suspend fun lookup(plate: String, fresh: Boolean = false): Report = (if (fresh) null else recent(plate)) ?: withContext(Dispatchers.IO) {
        val num = plate.toLong()
        val failed = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        fun safe(resource: String, filters: Map<String, Any>, limit: Int, what: String): List<JSONObject> {
            repeat(2) { try { return search(resource, filters, limit) } catch (_: Exception) {} }
            failed += what; return emptyList()
        }
        coroutineScope {
            val active = async { search(ACTIVE, mapOf("mispar_rechev" to num), 1) } // эта база обязательна: ошибка = нет связи
            val history = async { safe(HISTORY, mapOf("mispar_rechev" to num), 1, "пробег и переделки") }
            val owners = async { safe(OWNERS, mapOf("mispar_rechev" to num), 100, "владельцы") }
            val recalls = async { safe(RECALLS, mapOf("MISPAR_RECHEV" to num), 50, "отзывные кампании") }
            val extra = async { safe(ACTIVE_EXTRA, mapOf("mispar_rechev" to num), 1, "фаркоп") }

            var car = active.await().firstOrNull()
            var status = "active"
            if (car == null) {
                val alt = listOf(
                    async { "inactive" to safe(INACTIVE, mapOf("mispar_rechev" to num), 1, "реестр") },
                    async { "cancelled" to safe(CANCELLED, mapOf("mispar_rechev" to num), 1, "реестр") },
                    async { "import" to safe(PERSONAL_IMPORT, mapOf("mispar_rechev" to num), 1, "реестр") },
                    async { "inactive" to safe(INACTIVE_NOCODE, mapOf("mispar_rechev" to num), 1, "реестр") },
                ).map { it.await() }
                val hit = alt.firstOrNull { it.second.isNotEmpty() }
                if (hit == null && "реестр" in failed) throw Exception("реестр не ответил") // это не «номер не найден»
                car = hit?.second?.first(); status = hit?.first ?: "notfound"
            }

            var model: JSONObject? = null
            var prices: List<JSONObject> = emptyList()
            if (car != null && car.has("degem_cd") && !car.isNull("degem_cd")) {
                val key = mapOf("tozeret_cd" to car.optLong("tozeret_cd"), "degem_cd" to car.optLong("degem_cd"),
                    "shnat_yitzur" to car.optInt("shnat_yitzur"))
                val m = async { safe(MODELS, key, 20, "оснащение") }
                val p = async { safe(PRICES, key, 20, "цена новой") }
                val trim = car.optString("ramat_gimur").trim()
                val ms = m.await()
                model = ms.firstOrNull { it.optString("ramat_gimur").trim().equals(trim, true) } ?: ms.firstOrNull()
                prices = p.await().filter { it.optLong("mehir") > 0 }
            }

            val own = owners.await().map { it.optInt("baalut_dt") to it.optString("baalut").trim() }.sortedBy { it.first }
            Report(plate, car, status, extra.await().firstOrNull(), history.await().firstOrNull(), own, model, prices, recalls.await(), failed.toList())
                .also { if (failed.isEmpty()) recent[plate] = System.currentTimeMillis() to it }
        }
    }
}

/** Номер: только цифры, 7 или 8. */
object Plate {
    fun clean(s: String) = s.filter { it.isDigit() }
    fun valid(s: String) = clean(s).length in 5..8
    fun pretty(s: String): String {
        val d = clean(s)
        return when (d.length) {
            7 -> "${d.substring(0, 2)}-${d.substring(2, 5)}-${d.substring(5)}"
            8 -> "${d.substring(0, 3)}-${d.substring(3, 5)}-${d.substring(5)}"
            else -> d
        }
    }

    /** Ищет в распознанном тексте группы цифр, похожие на номер (7–8 цифр с разделителями или без). */
    fun candidates(lines: List<String>): List<String> {
        val re = Regex("""\d[\d\s\-.·•:]{5,12}\d""")
        val out = LinkedHashSet<String>()
        for (line in lines) for (m in re.findAll(line)) {
            val d = clean(m.value)
            if (d.length == 7 || d.length == 8) out += d
        }
        return out.toList()
    }
}

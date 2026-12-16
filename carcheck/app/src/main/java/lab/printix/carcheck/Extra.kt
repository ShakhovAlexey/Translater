package lab.printix.carcheck

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow

// ======================= 1. Проверка объявления =======================

class Listing(
    val plate: String, val make: String, val model: String, val year: Int, val km: Int, val hand: Int,
    val origin: String,   // private / leasing / rental / company / unknown
    val color: String, val price: Long, val gearbox: String, val engine: String, val claims: String,
    val photo: String = "",
    val kmTest: Int = 0,
)

class Mismatch(val level: Int, val text: String)

object ListingCheck {
    /** Claude (Haiku) читает скриншоты и/или текст объявления. */
    /** Ссылка на объявление → данные страницы (Yad2 отдаёт их в __NEXT_DATA__) и до 4 фото. */
    class Page(val text: String, val photos: List<String>)

    fun fetchPage(url: String): Page? = try {
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 25000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36")
            setRequestProperty("Accept-Language", "he-IL,he;q=0.9")
        }
        val html = conn.inputStream.bufferedReader().use { it.readText() }; conn.disconnect()
        val next = Regex("""<script id="__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL).find(html)?.groupValues?.get(1)
        val ad = next?.let { findAd(JSONObject(it)) }
        if (ad != null) {
            val photos = ad.optJSONObject("metaData")?.optJSONArray("images")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            val keep = JSONObject()
            listOf("price", "manufacturer", "model", "subModel", "km", "hand", "owner", "originalOwner", "color", "vehicleDates",
                "engineVolume", "horsePower", "gearBox", "engineType", "kmInLastTest", "lastTestDate", "isVerifiedByMt",
                "hasChangesFromOriginalModel", "carTag").forEach { k -> if (ad.has(k)) keep.put(k, ad.get(k)) }
            ad.optJSONObject("metaData")?.optString("description")?.let { keep.put("description", it.take(1500)) }
            Page("Данные объявления (JSON с сайта):\n$keep", photos.take(4))
        } else {
            val plain = html.replace(Regex("<script.*?</script>|<style.*?</style>", RegexOption.DOT_MATCHES_ALL), " ")
                .replace(Regex("<[^>]+>"), " ").replace(Regex("\\s+"), " ").trim()
            if (plain.length > 200) Page("Текст страницы объявления:\n${plain.take(6000)}", emptyList()) else null
        }
    } catch (e: Exception) { null }

    private fun findAd(o: Any?): JSONObject? {
        when (o) {
            is JSONObject -> {
                if (o.has("manufacturer") && o.has("price") && o.has("token")) return o
                for (k in o.keys()) findAd(o.opt(k))?.let { return it }
            }
            is JSONArray -> for (i in 0 until o.length()) findAd(o.opt(i))?.let { return it }
        }
        return null
    }

    fun extract(c: Context, images: List<Uri>, text: String): Listing {
        val url0 = Regex("""https?://\S+""").find(text)?.value
        val page0 = url0?.let { fetchPage(it) }
        return try { extractWith(c, images, text, url0, page0, true) }
        catch (e: AiException) {
            // фото с сайта не загрузились у Anthropic — пробуем без них
            if (e.message?.startsWith("ошибка 400") == true && !page0?.photos.isNullOrEmpty()) extractWith(c, images, text, url0, page0, false) else throw e
        }
    }

    private fun extractWith(c: Context, images: List<Uri>, text: String, url: String?, page: Page?, withPhotos: Boolean): Listing {
        val content = JSONArray()
        images.take(5).forEach { content.put(Ai.image(c, it)) }
        if (url != null && page == null && images.isEmpty())
            throw AiException("Сайт не отдал страницу объявления — сделай скриншоты и выбери их")
        if (withPhotos) page?.photos?.forEach { content.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "url").put("url", it))) }
        content.put(Ai.text(buildString {
            if (page != null) appendLine(page.text + "\n")
            if (text.isNotBlank()) appendLine("Текст объявления:\n${text.take(4000)}\n")
            append("""Это объявление о продаже машины в Израиле (Yad2, Facebook и т. п., обычно на иврите).
Вытащи данные. Номер (מספר רישוי, 7–8 цифр) может быть в тексте или виден на фото машины — внимательно посмотри на номерные знаки на фото.
В JSON с Yad2: owner — текущий тип владения, originalOwner — первоначальный (מקורית), kmInLastTest — пробег на тесте.
«יד» = какая рука (יד ראשונה = 1). «בעלות קודמת / מקורית»: פרטית=private, ליסינג/החכר=leasing, השכרה=rental, חברה=company.
Верни ТОЛЬКО JSON:
{"plate":"цифры или пусто","make":"марка латиницей","model":"модель","year":число или 0,"km":число или 0,"hand":число или 0,
"origin":"private|leasing|rental|company|unknown","color":"цвет по-русски","price":число в шекелях или 0,"gearbox":"автомат/механика/пусто","engine":"объём или пусто",
"km_test":пробег на последнем тесте (kmInLastTest в JSON Yad2) или 0,
"claims":"важные обещания продавца коротко по-русски (например «без аварий, обслуживание у дилера»), или пусто"}""")
        }))
        val j = Ai.json(Ai.call(c, Ai.FAST, "Ты аккуратно извлекаешь данные из автообъявлений. Не выдумывай: чего нет — пусто или 0.", content, 700))
        return Listing(Plate.clean(j.optString("plate")), j.optString("make"), j.optString("model"), j.optInt("year"),
            j.optInt("km"), j.optInt("hand"), j.optString("origin", "unknown"), j.optString("color"), j.optLong("price"),
            j.optString("gearbox"), j.optString("engine"), j.optString("claims"), page?.photos?.firstOrNull() ?: "", j.optInt("km_test"))
    }

    fun compare(c: Context, l: Listing, r: Gov.Report): List<Mismatch> {
        val out = mutableListOf<Mismatch>()
        val car = r.car ?: return listOf(Mismatch(2, "Номера ${Plate.pretty(l.plate)} нет в базе Минтранса"))
        val s = { k: String -> Facts.s(car, k) }

        // пробег
        // только «настоящий» пробег на тесте: из базы Минтранса или проверенный Yad2, не со слов продавца
        val testKm = r.history?.optInt("kilometer_test_aharon")?.takeIf { it > 0 } ?: l.kmTest.takeIf { it > 0 }
        val testDate = s("mivchan_acharon_dt").takeIf { it.length >= 10 }?.let { LocalDate.parse(it.take(10)) }
        if (l.km > 0 && testKm != null) {
            if (l.km < testKm - 500)
                out += Mismatch(2, "Пробег занижен: в объявлении ${l.km.sp()} км, а на тесте ${testDate?.dmy() ?: ""} уже было ${testKm.sp()} км")
            else if (testDate != null) {
                val days = ChronoUnit.DAYS.between(testDate, LocalDate.now()).coerceAtLeast(0)
                val perDay = Facts.yearsOnRoad(r)?.takeIf { it > 0.5 }?.let { testKm / (it * 365.25) } ?: 40.0
                val expected = perDay * days
                val driven = l.km - testKm
                if (days > 150 && expected > 3000 && driven < expected * 0.3)
                    out += Mismatch(1, "С теста машина «прошла» всего ${driven.sp()} км за $days дн. (обычно для неё ~${expected.toInt().sp()}) — уточни пробег")
                else out += Mismatch(0, "Пробег сходится: на тесте ${testKm.sp()} км, сейчас ${l.km.sp()} км")
            }
        } else if (l.km > 0) out += Mismatch(0, "Пробег проверить не по чему: в базе нет данных теста")

        // руки
        if (l.hand > 0 && r.owners.isNotEmpty()) {
            val n = r.owners.size
            if (n > l.hand) out += Mismatch(2, "Рук больше, чем написано: в объявлении «יד ${l.hand}», в базе $n владения")
            else if (n < l.hand) out += Mismatch(0, "В объявлении «יד ${l.hand}», в базе $n — продавец считает иначе, не страшно")
            else out += Mismatch(0, "Число рук сходится: ${l.hand}")
        }

        // происхождение
        val types = r.owners.map { it.second }.toSet() + Facts.s(r.history, "mkoriut_nm")
        val wasLease = "החכר" in types; val wasRent = "השכרה" in types
        if (l.origin == "private" && (wasLease || wasRent))
            out += Mismatch(2, "Скрыто прошлое: в объявлении «частная», а в базе была в ${if (wasRent) "прокате" else "лизинге"}")
        else if (l.origin == "unknown" && (wasLease || wasRent))
            out += Mismatch(1, "В объявлении не сказано, но машина была в ${if (wasRent) "прокате" else "лизинге"}")

        // год и модель
        val dbYear = car.optInt("shnat_yitzur")
        if (l.year > 0 && dbYear > 0 && l.year != dbYear)
            out += Mismatch(1, "Год не совпадает: в объявлении ${l.year}, в базе $dbYear")
        val dbModel = (s("kinuy_mishari") + " " + s("degem_nm")).lowercase()
        val lm = l.model.lowercase().split(' ', '-').firstOrNull { it.length >= 2 }
        if (lm != null && dbModel.isNotBlank() && !dbModel.contains(lm) && !Ru.tr(c, s("kinuy_mishari")).lowercase().contains(lm))
            out += Mismatch(1, "Модель может не совпадать: в объявлении «${l.model}», в базе «${s("kinuy_mishari")}» — проверь, что номер от этой машины")

        // цена против оценки
        val ref = Levi.reference(c, l.plate, null)
        if (l.price > 0 && ref != null) {
            val (rv, src) = ref
            when {
                l.price < rv * 0.8 -> out += Mismatch(1, "Подозрительно дёшево: ${l.price.sp()} ₪ при $src ${rv.sp()} ₪ — ищи подвох")
                l.price > rv * 1.05 -> out += Mismatch(0, "Дороже, чем $src (${rv.sp()} ₪), на ~${(l.price - rv).sp()} ₪ — есть что торговать")
                else -> out += Mismatch(0, "Цена в рынке ($src ${rv.sp()} ₪)")
            }
        }

        // общие флаги из баз (просрочка, снята, отзывные, перекраска)
        Facts.flags(c, r).filter { it.level > 0 && !it.text.contains("лизинг") && !it.text.contains("прокат") }
            .forEach { out += Mismatch(it.level, it.text) }
        return out.sortedByDescending { it.level }
    }
}

// ======================= 2. Болячки и чек-лист =======================

class Issue(val title: String, val detail: String, val severity: Int, val check: String)
class Issues(val issues: List<Issue>, val checklist: List<String>, val summary: String)

object ModelIssues {
    fun key(r: Gov.Report): String {
        val car = r.car!!
        return "iss_${car.optLong("tozeret_cd")}_${car.optLong("degem_cd")}_${car.optInt("shnat_yitzur")}_${Facts.s(car, "degem_manoa")}"
    }

    fun cached(c: Context, r: Gov.Report): Issues? = try { Store.cached(c, key(r))?.takeIf { it.isNotBlank() }?.let { parse(JSONObject(it)) } } catch (e: Exception) { null }

    fun load(c: Context, r: Gov.Report): Issues {
        val car = r.car ?: throw AiException("нет данных о машине")
        val s = { k: String -> Facts.s(car, k) }
        val m = { k: String -> Facts.s(r.model, k) }
        val info = """Машина: ${Facts.make(c, r)} ${s("kinuy_mishari")} (код модели ${s("degem_nm")}), ${s("shnat_yitzur")} г., комплектация ${s("ramat_gimur")}
Двигатель: ${s("degem_manoa")}, ${m("nefah_manoa")} см³, ${m("koah_sus")} л.с., топливо ${s("sug_delek_nm")}, автомат: ${m("automatic_ind")}, привод ${m("hanaa_nm")}
Пробег: ${Facts.km(r) ?: "неизвестно"} км. Израиль: жара, пыль, много коротких поездок по городу."""
        val sys = """Ты — опытный автомеханик и гарантийный инженер. Покупатель сам бывший гарантийный инженер Hyundai/KIA, пиши по делу, без воды.
Назови типичные проблемы именно этой модели, поколения, года и двигателя (коробка, двигатель, цепь/ремень ГРМ, турбина, подвеска, электрика, кондиционер, ржавчина, известные отзывные).
Если есть веб-поиск — проверь известные проблемы (форумы, TSB, recall), не больше 3 запросов. Учти пробег: что уже пора делать.
Верни ТОЛЬКО JSON:
{"summary":"1–2 предложения: насколько модель надёжна и главное, чего бояться",
"issues":[{"title":"кратко","detail":"1–2 предложения: признаки и цена ремонта в Израиле примерно","severity":2 серьёзно / 1 средне / 0 мелочь,"check":"как проверить на осмотре"}],
"checklist":["пункт осмотра", ...]}
issues — 4–8 штук, от серьёзных к мелким. checklist — 10–15 коротких пунктов под эту машину (включая общие: VIN совпадает, следы покраски, тест-драйв на холодную)."""
        val j = Ai.json(Ai.smartWithSearch(c, sys, JSONArray().put(Ai.text(info)), 8000), "{\"summary\"")
        Store.putCached(c, key(r), j.toString())
        return parse(j)
    }

    private fun parse(j: JSONObject): Issues {
        val iss = j.optJSONArray("issues") ?: JSONArray()
        val chk = j.optJSONArray("checklist") ?: JSONArray()
        return Issues(
            (0 until iss.length()).map { iss.getJSONObject(it) }.map {
                Issue(it.optString("title"), it.optString("detail"), it.optInt("severity"), it.optString("check"))
            },
            (0 until chk.length()).map { chk.getString(it) },
            j.optString("summary"))
    }
}

// ======================= 3. Стоимость владения и кредит =======================

class CostLine(val name: String, val perMonth: Long, val note: String)
class Costs(val lines: List<CostLine>, val total: Long, val note: String)

object OwnCost {
    fun key(c: Context, r: Gov.Report) = "cost2_${r.plate}_${Store.kmPerYear(c)}_${Store.driverAge(c)}_${Store.experience(c)}"

    fun cached(c: Context, r: Gov.Report): Costs? = try { Store.cached(c, key(c, r))?.takeIf { it.isNotBlank() }?.let { parse(JSONObject(it)) } } catch (e: Exception) { null }

    fun load(c: Context, r: Gov.Report, carPrice: Long): Costs {
        val car = r.car ?: throw AiException("нет данных о машине")
        val s = { k: String -> Facts.s(car, k) }
        val m = { k: String -> Facts.s(r.model, k) }
        val info = """Машина: ${Facts.make(c, r)} ${s("kinuy_mishari")} ${s("shnat_yitzur")} г., ${s("ramat_gimur")}, топливо ${s("sug_delek_nm")}
Двигатель ${m("nefah_manoa")} см³, ${m("koah_sus")} л.с., CO2 WLTP: ${m("CO2_WLTP")} г/км, группа налога (קבוצת אגרה): ${m("kvuzat_agra_cd").ifEmpty { "неизвестна" }}, группа загрязнения: ${s("kvutzat_zihum")}
Пробег сейчас ~${Facts.km(r) ?: "?"} км. Цена машины ~${if (carPrice > 0) carPrice.sp() else "?"} ₪.
Водитель: ${Store.driverAge(c)} лет, стаж ${Store.experience(c)} лет, без аварий. Пробег в год: ${Store.kmPerYear(c).sp()} км. Живёт на севере (Ноф-ха-Галиль)."""
        val fee = Fees.of(r)
        val feeRule = if (fee != null) "Ежегодную лицензию (אגרת רישוי) НЕ считай и не включай в lines — она уже посчитана точно по таблице Минтранса."
            else "Включи ежегодную лицензию (אגרת רישוי) по группе и году выпуска."
        val sys = """Ты считаешь стоимость владения машиной в Израиле на ${LocalDate.now().year} год. Сегодня ${LocalDate.now()}.
$feeRule
Посчитай средние расходы В МЕСЯЦ в шекелях: обязательная страховка (ביטוח חובה), каско (מקיף) при такой цене,
топливо или зарядка (расход из CO2 или по модели, текущая цена бензина/дизеля/электричества в Израиле), плановое ТО, шины, тест (טסט).
Если есть веб-поиск — уточни текущую цену топлива, не больше 3 запросов.
Верни ТОЛЬКО JSON:
{"lines":[{"name":"по-русски","per_month":число,"note":"как посчитал, коротко"}],"note":"1 предложение: что сильнее всего влияет и где можно сэкономить"}"""
        val j = Ai.json(Ai.smartWithSearch(c, sys, JSONArray().put(Ai.text(info)), 6000), "{\"lines\"")
        if (fee != null) {
            // на всякий случай убираем строку лицензии, если ИИ всё же её добавил, и ставим точную
            val a = j.optJSONArray("lines") ?: JSONArray()
            val keep = JSONArray()
            for (i in 0 until a.length()) {
                val n = a.getJSONObject(i).optString("name").lowercase()
                if (!(n.contains("лиценз") || n.contains("агра") || n.contains("налог") || n.contains("אגר"))) keep.put(a.getJSONObject(i))
            }
            val line = JSONObject().put("name", "Лицензия (אגרה) + радио").put("per_month", Math.round(fee.total / 12.0))
                .put("note", "${fee.annual} ₪ + ${Fees.RADIO} ₪ в год — группа ${fee.group}, выпуск ${fee.year}, ${Fees.SOURCE}" +
                    if (fee.outdated) " (таблица могла обновиться 1 апреля)" else "")
            val out = JSONArray().put(line); for (i in 0 until keep.length()) out.put(keep.get(i))
            j.put("lines", out)
        }
        Store.putCached(c, key(c, r), j.toString())
        return parse(j)
    }

    private fun parse(j: JSONObject): Costs {
        val a = j.optJSONArray("lines") ?: JSONArray()
        val lines = (0 until a.length()).map { a.getJSONObject(it) }.map { CostLine(it.optString("name"), it.optLong("per_month"), it.optString("note")) }
        return Costs(lines, lines.sumOf { it.perMonth }, j.optString("note"))
    }
}

object Loan {
    /** Ежемесячный платёж с «шариком» (בלון) — суммой, которую платишь в конце. */
    fun monthly(price: Double, down: Double, ratePct: Double, months: Int, balloon: Double): Double {
        val p = (price - down).coerceAtLeast(0.0)
        if (months <= 0) return 0.0
        val r = ratePct / 100 / 12
        if (r == 0.0) return (p - balloon) / months
        val f = (1 + r).pow(months)
        return (p - balloon / f) * r / (1 - 1 / f)
    }
}

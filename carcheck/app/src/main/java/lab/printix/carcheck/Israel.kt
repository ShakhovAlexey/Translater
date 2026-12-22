package lab.printix.carcheck

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Сводка по всему рынку Израиля (реестр Минтранса), собирается раз в месяц на GitHub. */
class IsraelData(val generated: String, val total: Int, val brands: Map<String, Map<Int, Int>>,
                 val scrap: Map<String, Map<Int, Int>>, val fuel: Map<Int, Map<String, Int>>,
                 val models: List<ModelStat> = emptyList(), val kmAll: List<Int> = emptyList(), val survYears: IntRange = 0..0,
                 val newPrice: Map<Int, Int> = emptyMap(), val top: Map<Int, List<Pair<String, Int>>> = emptyMap(),
                 val raw: JSONObject = JSONObject()) {
    val byKey by lazy { models.associateBy { it.brand + "|" + it.key } }
    fun title(key: String) = byKey[key]?.title ?: key.replace("|", " ")
}

/** Невыполненная отзывная кампания: тип, узел, описание (иврит), дата открытия, у скольких машин модели. */
class Recall(val kind: String, val part: String, val text: String, val date: String, val cars: Int)

/** Модель по всему реестру: пробег в год (10/25/50/75/90-й перцентили) и сколько машин 12–18 лет ещё на дорогах. */
class ModelStat(val brand: String, val key: String, val name: String, val cds: Set<Int>, val onRoad: Int,
                val km: List<Int>?, val kmN: Int, val alive: Int, val dead: Int,
                val leased: Int = 0, val owned: Int = 0, val price: Map<Int, Pair<Int, Int>> = emptyMap(),
                val years: Map<Int, Int> = emptyMap(), val raw: List<String> = emptyList(),
                val recallCars: Int = 0, val recalls: List<Recall> = emptyList(), val json: JSONObject = JSONObject()) {
    val fullKey get() = "$brand|$key"
    val leaseShare get() = if (owned > 0) leased * 100.0 / owned else null
    val title get() = if (name.uppercase().startsWith(brand.uppercase())) name else "$brand $name"
    val survival get() = if (alive + dead > 0) alive * 100.0 / (alive + dead) else null
    /** Какой доле таких машин пробег меньше, чем [perYear] (0..100). */
    fun kmPercent(perYear: Int): Int? {
        val k = km ?: return null
        val q = listOf(10, 25, 50, 75, 90)
        if (perYear <= k[0]) return (perYear * 10 / k[0].coerceAtLeast(1)).coerceIn(1, 10)
        if (perYear >= k[4]) return 95
        for (i in 0 until 4) if (perYear <= k[i + 1]) return q[i] + (q[i + 1] - q[i]) * (perYear - k[i]) / (k[i + 1] - k[i]).coerceAtLeast(1)
        return 95
    }
}

object Israel {
    const val NEED_V = 5   // сводка старше — перекачать (там нет новых блоков)
    const val URL_JSON = "https://github.com/ShakhovAlexey/Translater/releases/download/market-data/market.json"

    val ORIGIN = mapOf(
        "Япония" to setOf("Toyota", "Mazda", "Mitsubishi", "Nissan", "Suzuki", "Honda", "Subaru", "Lexus", "Daihatsu", "Isuzu", "Infiniti"),
        "Корея" to setOf("Hyundai", "Kia", "Genesis", "SsangYong", "KGM"),
        "Китай" to setOf("Chery", "BYD", "Geely", "MG", "Jaecoo", "Omoda", "Zeekr", "Xpeng", "Leapmotor", "Seres", "Skywell", "IM", "Wey",
            "Great Wall", "ORA", "GAC", "Aion", "JAC", "Maxus", "Deepal", "Avatr", "NIO", "Voyah", "Lynk & Co", "Polestar", "Changan",
            "Dongfeng", "Foton", "Forthing", "Aiways", "SWM"),
        "США" to setOf("Ford", "Chevrolet", "Tesla", "Jeep", "Chrysler", "Dodge", "Buick", "GMC", "Cadillac"),
    )
    fun origin(brand: String) = ORIGIN.entries.firstOrNull { brand in it.value }?.key ?: "Европа"
    val ORIGIN_COLOR = mapOf("Япония" to Color(0xFFE5484D), "Корея" to Color(0xFF5AA9FF), "Китай" to Color(0xFFFFC400),
        "Европа" to Color(0xFF4CD27A), "США" to Color(0xFFB07CFF))
    val FUEL_NAME = linkedMapOf("ev" to "электро", "hybrid" to "гибрид", "petrol" to "бензин", "diesel" to "дизель", "lpg" to "газ", "other" to "другое")
    val FUEL_COLOR = mapOf("ev" to Color(0xFF4CD27A), "hybrid" to Color(0xFF5AA9FF), "petrol" to Color(0xFFFFC400),
        "diesel" to Color(0xFF8A9BAD), "lpg" to Color(0xFFB07CFF), "other" to Color(0xFF444C55))

    /** То же правило, что norm_model() в carcheck/market/build_market.py — менять вместе. */
    fun norm(brand: String, kinuy: String): String {
        val alnum = { t: String -> t.filter { it in 'A'..'Z' || it in '0'..'9' } }
        val toks = Regex("[A-Z0-9.]+").findAll(kinuy.uppercase()).map { it.value }.toList()
        val bw = alnum(brand.uppercase())
        val out = mutableListOf<String>()
        toks.forEachIndexed { i, t ->
            if (i == 0 && toks.size > 1 && alnum(t) == bw) return@forEachIndexed
            if (t == "FL" || Regex("""\d\.\d+""").matches(t)) return@forEachIndexed
            out += t
        }
        if (out.isNotEmpty() && alnum(out[0]).startsWith(bw) && alnum(out[0]).length > bw.length) out[0] = alnum(out[0]).drop(bw.length)
        return alnum(out.joinToString(""))
    }

    /** Модель этой машины в сводке: по коду производителя и названию. */
    fun model(d: IsraelData, r: Gov.Report): ModelStat? {
        val car = r.car ?: return null
        val cd = car.optInt("tozeret_cd"); val kinuy = Facts.s(car, "kinuy_mishari").ifEmpty { return null }
        val cands = d.models.filter { cd in it.cds }.ifEmpty { return null }
        return cands.firstOrNull { it.key == norm(it.brand, kinuy) }
    }

    private fun file(c: Context) = File(c.filesDir, "market4.json") // меняй имя, когда в сводке появляются новые блоки

    fun cached(c: Context): IsraelData? = try { file(c).takeIf { it.exists() }?.let { parse(JSONObject(it.readText())) } } catch (e: Exception) { null }

    suspend fun load(c: Context, force: Boolean = false): IsraelData = withContext(Dispatchers.IO) {
        val f = file(c)
        val okVer = try { f.exists() && JSONObject(f.readText()).optInt("v") >= NEED_V } catch (e: Exception) { false }
        val fresh = okVer && System.currentTimeMillis() - f.lastModified() < 24L * 3600 * 1000
        if (!fresh || force) try {
            val conn = (URL(URL_JSON).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 60000; instanceFollowRedirects = true }
            val text = conn.inputStream.bufferedReader().use { it.readText() }; conn.disconnect()
            parse(JSONObject(text)); f.writeText(text)
        } catch (e: Exception) { if (!f.exists()) throw e }
        parse(JSONObject(f.readText()))
    }

    private fun yearMap(o: JSONObject) = o.keys().asSequence().associate { it.toInt() to o.getInt(it) }
    private fun parse(j: JSONObject): IsraelData {
        val b = j.getJSONObject("brands"); val s = j.optJSONObject("scrap") ?: JSONObject(); val f = j.getJSONObject("fuel")
        val mo = j.optJSONObject("models") ?: JSONObject()
        val models = mo.keys().asSequence().map { k ->
            val m = mo.getJSONObject(k); val km = m.optJSONArray("km"); val sv = m.optJSONArray("surv"); val cd = m.optJSONArray("cd")
            ModelStat(k.substringBefore('|'), k.substringAfter('|'), m.optString("name", k.substringAfter('|')),
                (0 until (cd?.length() ?: 0)).map { cd!!.getInt(it) }.toSet(), m.optInt("n"),
                km?.let { a -> (0 until a.length()).map { a.getInt(it) } }, m.optInt("kn"), sv?.optInt(0) ?: 0, sv?.optInt(1) ?: 0,
                m.optJSONArray("lease")?.optInt(0) ?: 0, m.optJSONArray("lease")?.optInt(1) ?: 0,
                m.optJSONObject("price")?.let { o -> o.keys().asSequence().associate { y -> y.toInt() to o.getJSONArray(y).let { it.getInt(0) to it.getInt(1) } } } ?: emptyMap(),
                m.optJSONObject("y")?.let { o -> o.keys().asSequence().associate { it.toInt() to o.getInt(it) } } ?: emptyMap(),
                m.optJSONArray("raw")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                m.optInt("rc_cars"),
                m.optJSONArray("rc")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).let { e ->
                    Recall(e.optString(0), e.optString(1), e.optString(2), e.optString(3), e.optInt(4)) } } } ?: emptyList(), m)
        }.toList()
        val ka = j.optJSONArray("km_all"); val sy = j.optJSONArray("surv_years")
        return IsraelData(j.optString("generated"), j.optInt("total_active"),
            b.keys().asSequence().filter { k -> k.all { it.code < 128 } }.associateWith { yearMap(b.getJSONObject(it)) },
            s.keys().asSequence().associateWith { yearMap(s.getJSONObject(it)) },
            f.keys().asSequence().associate { y -> y.toInt() to f.getJSONObject(y).let { o -> o.keys().asSequence().associateWith { o.getInt(it) } } },
            models, ka?.let { a -> (0 until a.length()).map { a.getInt(it) } } ?: emptyList(),
            sy?.let { it.getInt(0)..it.getInt(1) } ?: 0..0,
            j.optJSONObject("newprice")?.let { o -> o.keys().asSequence().associate { it.toInt() to o.getInt(it) } } ?: emptyMap(),
            j.optJSONObject("top")?.let { o -> o.keys().asSequence().associate { y -> y.toInt() to o.getJSONArray(y).let { a ->
                (0 until a.length()).map { a.getJSONArray(it).let { e -> e.getString(0) to e.getInt(1) } } } } } ?: emptyMap(), j)
    }
}

@Composable
fun IsraelTab(onModel: (String) -> Unit = {}) {
    val c = LocalContext.current
    var d by remember { mutableStateOf(Israel.cached(c)) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { try { d = Israel.load(c) } catch (e: Exception) { if (d == null) err = "Не удалось скачать сводку рынка. Проверь интернет." } }
    val x = d
    if (x == null) { if (err != null) Text(err!!, color = Pal.Bad) else Busy("Скачиваю сводку рынка Израиля…"); return }
    val now = java.time.LocalDate.now().year
    val last = now - 1           // последний полный год выпуска
    val years = (now - 15..last).toList()

    var sub by rememberSaveable { mutableIntStateOf(0) }
    SubTabs(listOf("Обзор", "Продажи и цены", "Кто живёт дольше", "Пробег и лизинг", "ДТП"), sub) { sub = it }
    if (sub == 0) {
        ModelSearchCard(x, onModel)
        Card {
            Text("${x.total.sp()} машин на дорогах", color = Pal.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Весь реестр Минтранса: частные и коммерческие до 3,5 т. Сводка от ${dmy(x.generated)}, обновляется раз в месяц.",
                color = Pal.Muted, fontSize = 12.sp)
            StaleNote(x.generated, 40)
        }
        // 1. Откуда машины — доли стран марок по году выпуска
        Card {
            SectionTitle("Откуда марки: доля по году выпуска")
            val byYear = years.associateWith { y -> x.brands.entries.groupBy({ Israel.origin(it.key) }, { it.value[y] ?: 0 }).mapValues { it.value.sum() } }
            StackedBars(years, byYear, Israel.ORIGIN_COLOR.keys.toList(), Israel.ORIGIN_COLOR)
            Legend(Israel.ORIGIN_COLOR.map { it.key to it.value })
            fun share(y: Int, o: String) = byYear[y]?.let { m -> (m[o] ?: 0) * 100.0 / m.values.sum().coerceAtLeast(1) } ?: 0.0
            val cn0 = share(now - 6, "Китай"); val cn1 = share(last, "Китай")
            Text("Китайские марки: ${"%.0f".format(cn0)}% машин ${now - 6} года выпуска → ${"%.0f".format(cn1)}% машин $last года. " +
                "Корея: ${"%.0f".format(share(now - 6, "Корея"))}% → ${"%.0f".format(share(last, "Корея"))}%, Япония: ${"%.0f".format(share(now - 6, "Япония"))}% → ${"%.0f".format(share(last, "Япония"))}%.",
                color = Pal.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
        }
        // 2. Кто растёт и кто падает
        Card {
            SectionTitle("Марки: кто растёт, кто падает")
            val tot = { y: Int -> x.brands.values.sumOf { it[y] ?: 0 }.coerceAtLeast(1) }
            val a = now - 6; val b = now - 3
            val rows = x.brands.map { (br, m) -> Triple(br, (m[a] ?: 0) * 100.0 / tot(a), (m[last] ?: 0) * 100.0 / tot(last)) to (m[b] ?: 0) * 100.0 / tot(b) }
                .sortedByDescending { it.first.third }.take(15)
            Row(Modifier.fillMaxWidth()) {
                Text("марка", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                listOf(a, b, last).forEach { Text("$it", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.width(56.dp)) }
            }
            rows.forEach { (t, mid) ->
                val (br, s0, s1) = t
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(br, color = Israel.ORIGIN_COLOR[Israel.origin(br)] ?: Pal.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    listOf(s0, mid, s1).forEach { Text("%.1f%%".format(it), color = Pal.Text, fontSize = 13.sp, modifier = Modifier.width(56.dp)) }
                    // заметное изменение: на 20% от своей доли и хотя бы на 0,5 пункта
                    val up = s1 - s0 >= 0.5 && s1 >= s0 * 1.2; val down = s0 - s1 >= 0.5 && s1 <= s0 * 0.8
                    Text(when { up -> "▲"; down -> "▼"; else -> "•" }, color = when { up -> Pal.Ok; down -> Pal.Bad; else -> Pal.Muted })
                }
            }
            Text("Доля марки среди машин этого года выпуска, которые сейчас на дорогах. Цвет — страна марки.", color = Pal.Muted, fontSize = 12.sp)
        }
        if (x.top.isNotEmpty()) TopModelsCard(x)
    }
    if (sub == 1) {
        if (x.raw.has("sales")) SalesCard(x)
        if (x.newPrice.isNotEmpty()) NewPriceCard(x)
        // 3. Топливо
        Card {
            SectionTitle("Бензин, гибрид, электро — по году выпуска")
            val fy = (now - 15..now).toList()
            StackedBars(fy, fy.associateWith { x.fuel[it] ?: emptyMap() }, Israel.FUEL_NAME.keys.toList(), Israel.FUEL_COLOR)
            Legend(Israel.FUEL_NAME.filterKeys { it != "other" && it != "lpg" }.map { it.value to (Israel.FUEL_COLOR[it.key] ?: Pal.Muted) })
            val ev = x.fuel[last]?.let { m -> (m["ev"] ?: 0) * 100.0 / m.values.sum().coerceAtLeast(1) } ?: 0.0
            Text("Электромобили — ${"%.0f".format(ev)}% машин $last года выпуска. Гибрид здесь — так, как записано в реестре (часть гибридов записана как бензин).",
                color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
        if (x.raw.has("ev_district")) EvDistrictCard(x)
    }
    if (sub == 2) {
        // 4. Кто живёт дольше
        Card {
            SectionTitle("Кто живёт дольше")
            val old = (now - 18..now - 12)
            val surv = x.brands.mapNotNull { (br, m) ->
                val alive = old.sumOf { m[it] ?: 0 }; val dead = old.sumOf { x.scrap[br]?.get(it) ?: 0 }
                if (alive + dead < 3000) null else Triple(br, alive * 100.0 / (alive + dead), alive + dead)
            }.sortedByDescending { it.second }
            Text("Машины ${old.first}–${old.last} годов выпуска (сейчас им 12–18 лет): какая доля ещё на дорогах.", color = Pal.Muted, fontSize = 12.sp)
            surv.forEachIndexed { i, (br, p, n) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}. $br", color = Pal.Text, fontSize = 14.sp, modifier = Modifier.width(130.dp))
                    Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Pal.Card2)) {
                        Box(Modifier.fillMaxWidth((p / 100).toFloat()).fillMaxHeight().clip(RoundedCornerShape(5.dp))
                            .background(if (p >= 80) Pal.Ok else if (p >= 65) Pal.Warn else Pal.Bad))
                    }
                    Text("%.0f%%".format(p), color = Pal.Text, fontSize = 13.sp, modifier = Modifier.width(48.dp).padding(start = 6.dp))
                }
            }
            Text("Снятые с дороги — это и износ, и тяжёлые аварии, и вывоз из страны. Так что это не чистая «надёжность», но хороший признак.",
                color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        }
        if (x.models.isNotEmpty()) ModelSurvivalCard(x)
    }
    if (sub == 3) {
        if (x.models.isNotEmpty()) ModelKmCard(x)
        if (x.models.any { it.owned >= 300 }) LeaseCard(x)
    }
    if (sub == 4 && x.raw.has("accidents")) AccidentsCard(x)
}

@Composable
private fun Chips(items: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, t ->
            Text(t, color = if (sel == i) Color(0xFF1A1400) else Pal.Text, fontSize = 12.sp, maxLines = 1, softWrap = false,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel == i) Pal.Accent else Pal.Card2)
                    .clickable { onSel(i) }.padding(horizontal = 10.dp, vertical = 6.dp))
        }
    }
}

@Composable
private fun TopModelsCard(x: IsraelData) {
    val years = x.top.keys.sortedDescending().drop(1).take(15)   // текущий год ещё не закончился
    var sel by remember { mutableIntStateOf(0) }
    Card {
        SectionTitle("Самые частые модели по году выпуска")
        Chips(years.map { "$it" }, sel) { sel = it }
        val y = years.getOrNull(sel) ?: return@Card
        val list = x.top[y] ?: emptyList()
        val total = x.brands.values.sumOf { it[y] ?: 0 }.coerceAtLeast(1)
        val max = (list.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
        list.forEachIndexed { i, (k, n) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}. ${x.title(k)}", color = Israel.ORIGIN_COLOR[Israel.origin(k.substringBefore('|'))] ?: Pal.Text,
                    fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(160.dp))
                Box(Modifier.weight(1f).height(10.dp)) {
                    Box(Modifier.fillMaxWidth(n.toFloat() / max).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(Pal.Accent.copy(alpha = 0.8f)))
                }
                Text("%.1f%%".format(n * 100.0 / total), color = Pal.Text, fontSize = 13.sp, modifier = Modifier.width(52.dp).padding(start = 6.dp))
            }
        }
        Text("Доля среди всех машин $y года выпуска, которые сейчас на дорогах. Цвет — страна марки.", color = Pal.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun NewPriceCard(x: IsraelData) {
    val years = x.newPrice.keys.sorted()
    Card {
        SectionTitle("Сколько стоит новая машина")
        val max = (x.newPrice.values.maxOrNull() ?: 1).coerceAtLeast(1)
        Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
            years.forEach { y ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height((92f * x.newPrice[y]!! / max).dp).clip(RoundedCornerShape(2.dp)).background(Pal.Accent))
                    Text(if (y % 5 == 0) "${y % 100}".padStart(2, '0') else "", color = Pal.Muted, fontSize = 9.sp)
                }
            }
        }
        fun at(y: Int) = x.newPrice[y]
        val last = years.last(); val y10 = years.firstOrNull { it >= last - 10 } ?: years.first()
        Text("Типичная новая машина (середина по проданным): ${at(years.first())!!.sp()} ₪ в ${years.first()}, " +
            "${at(y10)!!.sp()} ₪ в $y10, ${at(last)!!.sp()} ₪ в $last.", color = Pal.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        Text("Это цены импортёров по прайсу Минтранса, без скидок. Растут и сами цены, и уровень машин: сейчас покупают больше кроссоверов и электро.",
            color = Pal.Muted, fontSize = 12.sp)

        SectionTitle("Базовая комплектация популярных моделей")
        val pop = x.models.filter { it.price.size >= 4 }.sortedByDescending { it.onRoad }.take(12)
        pop.forEach { m ->
            val ys = m.price.keys.sorted(); val a = ys.firstOrNull { it >= ys.last() - 10 } ?: ys.first(); val b = ys.last()
            val pa = m.price[a]!!.first; val pb = m.price[b]!!.first
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.title, color = Pal.Text, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                Text("$a: ${(pa / 1000)}т → $b: ${(pb / 1000)}т", color = Pal.Muted, fontSize = 12.sp)
                Text(" %+.0f%%".format((pb - pa) * 100.0 / pa), color = if (pb > pa) Pal.Warn else Pal.Ok, fontSize = 13.sp,
                    modifier = Modifier.width(52.dp))
            }
        }
        Text("Самая дешёвая комплектация, в тысячах ₪.", color = Pal.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun LeaseCard(x: IsraelData) {
    var mode by remember { mutableIntStateOf(0) }
    Card {
        SectionTitle("Из лизинга и проката")
        val list0 = x.models.filter { it.owned >= 1000 }
        val all = list0.sumOf { it.leased } * 100.0 / list0.sumOf { it.owned }.coerceAtLeast(1)
        Text("Какая доля машин модели начала жизнь в лизинге или прокате (в реестре это одно — החכר). В среднем — ${"%.0f".format(all)}%.",
            color = Pal.Text, fontSize = 14.sp)
        Chips(listOf("Чаще всего", "Реже всего", "Популярные"), mode) { mode = it }
        val list = when (mode) { 0 -> list0.sortedByDescending { it.leaseShare }; 1 -> list0.sortedBy { it.leaseShare }; else -> list0.sortedByDescending { it.onRoad } }.take(15)
        list.forEach { m -> SurvRow(m.title, m.leaseShare ?: 0.0, lease = true) }
        Text("По частным машинам с историей владельцев (с 2017 года). Бывшая лизинговая — не обязательно плохо: обслуживалась у дилера, но часто много ездила.",
            color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun ModelSurvivalCard(x: IsraelData) {
    var all by remember { mutableStateOf(false) }
    Card {
        SectionTitle("Кто живёт дольше — модели")
        val list = x.models.filter { it.alive + it.dead >= 1000 }.sortedByDescending { it.survival }
        Text("Машины ${x.survYears.first}–${x.survYears.last} годов выпуска: какая доля ещё на дорогах. Моделей: ${list.size}.",
            color = Pal.Muted, fontSize = 12.sp)
        val show = if (all) list else list.take(10) + list.takeLast(10)
        show.forEachIndexed { i, m ->
            if (!all && i == 10) Text("…", color = Pal.Muted)
            SurvRow(m.title, m.survival ?: 0.0)
        }
        TextButton(onClick = { all = !all }) { Text(if (all) "Свернуть" else "Показать все ${list.size}", color = Pal.Accent) }
    }
}

@Composable
private fun SurvRow(name: String, p: Double, lease: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Pal.Text, fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(150.dp))
        Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Pal.Card2)) {
            Box(Modifier.fillMaxWidth((p / 100).toFloat()).fillMaxHeight().clip(RoundedCornerShape(5.dp))
                .background(if (lease) Pal.Accent.copy(alpha = 0.8f) else if (p >= 80) Pal.Ok else if (p >= 60) Pal.Warn else Pal.Bad))
        }
        Text("%.0f%%".format(p), color = Pal.Text, fontSize = 13.sp, modifier = Modifier.width(48.dp).padding(start = 6.dp))
    }
}

@Composable
private fun ModelKmCard(x: IsraelData) {
    var mode by remember { mutableIntStateOf(0) }
    Card {
        SectionTitle("Сколько проезжают за год")
        if (x.kmAll.size == 5) Text("Обычная машина в Израиле: ${x.kmAll[2].sp()} км в год. Половина машин — от ${x.kmAll[1].sp()} до ${x.kmAll[3].sp()}.",
            color = Pal.Text, fontSize = 14.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
            listOf("Популярные", "Больше всех", "Меньше всех").forEachIndexed { i, t ->
                Text(t, color = if (mode == i) Color(0xFF1A1400) else Pal.Text, fontSize = 12.sp, maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (mode == i) Pal.Accent else Pal.Card2)
                        .clickable { mode = i }.padding(horizontal = 10.dp, vertical = 6.dp))
            }
        }
        val withKm = x.models.filter { it.km != null && it.kmN >= 500 }
        val list = when (mode) { 0 -> withKm.sortedByDescending { it.onRoad }; 1 -> withKm.sortedByDescending { it.km!![2] }; else -> withKm.sortedBy { it.km!![2] } }.take(15)
        val maxKm = (list.maxOfOrNull { it.km!![3] } ?: 1).coerceAtLeast(1)
        list.forEach { m ->
            val k = m.km!!
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.title, color = Pal.Text, fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(150.dp))
                Box(Modifier.weight(1f).height(10.dp)) {
                    // полоса — «обычный» разброс (25–75%), риска — середина
                    Box(Modifier.fillMaxWidth(k[3].toFloat() / maxKm).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(Pal.Card2))
                    Box(Modifier.fillMaxWidth(k[2].toFloat() / maxKm).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(Pal.Accent.copy(alpha = 0.8f)))
                }
                Text("${(k[2] / 1000.0).let { "%.1f".format(it) }}т", color = Pal.Text, fontSize = 13.sp, modifier = Modifier.width(52.dp).padding(start = 6.dp))
            }
        }
        Text("Середина по последнему техосмотру, в тысячах км за год; светлая часть — до значения, которое не превышают 3/4 машин. " +
            "Данные техосмотров есть для машин, зарегистрированных с 2017 года; такси и прокат проезжают больше.",
            color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Для карточки машины: обычный пробег и «живучесть» этой модели по всему реестру. */
@Composable
fun ModelMarketNote(r: Gov.Report, py: Int?) {
    val c = LocalContext.current
    var d by remember { mutableStateOf(Israel.cached(c)) }
    LaunchedEffect(Unit) { if (d == null) try { d = Israel.load(c) } catch (_: Exception) {} }
    val m = d?.let { Israel.model(it, r) } ?: return
    m.km?.let { k ->
        Text("Обычно у ${m.title}: ${k[2].sp()} км в год (половина — от ${k[1].sp()} до ${k[3].sp()}).",
            color = Pal.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        if (py != null) {
            val p = m.kmPercent(py) ?: return@let
            val (txt, col) = when {
                p <= 10 -> "Очень мало для этой модели: меньше, чем почти у всех таких. Проверь, не скручен ли пробег." to Pal.Warn
                p <= 35 -> "Меньше, чем у ${100 - p}% таких машин." to Pal.Ok
                p < 65 -> "Обычный пробег для этой модели." to Pal.Muted
                p < 90 -> "Больше, чем у $p% таких машин." to Pal.Warn
                else -> "Очень много — больше, чем почти у всех таких (такси, прокат, дальние поездки?)." to Pal.Bad
            }
            Text("У этой — ${py.sp()} км в год. $txt", color = col, fontSize = 13.sp)
        }
    }
}

@Composable
fun ModelSurvivalNote(r: Gov.Report) {
    ModelLeaseNote(r)
    val c = LocalContext.current
    val d = Israel.cached(c) ?: return
    val m = Israel.model(d, r) ?: return
    val p = m.survival?.takeIf { m.alive + m.dead >= 1000 } ?: return
    val rank = d.models.filter { it.alive + it.dead >= 1000 }.sortedByDescending { it.survival }.indexOf(m) + 1
    val total = d.models.count { it.alive + it.dead >= 1000 }
    Text("Живучесть: из ${m.title} ${d.survYears.first}–${d.survYears.last} годов выпуска на дорогах ${"%.0f".format(p)}% " +
        "(место $rank из $total моделей).", color = if (p >= 80) Pal.Ok else if (p >= 60) Pal.Text else Pal.Warn, fontSize = 13.sp,
        modifier = Modifier.padding(top = 6.dp))
}

@Composable
fun ModelLeaseNote(r: Gov.Report) {
    val c = LocalContext.current
    val d = Israel.cached(c) ?: return
    val m = Israel.model(d, r) ?: return
    val p = m.leaseShare?.takeIf { m.owned >= 300 } ?: return
    Text("Из лизинга/проката начали ${"%.0f".format(p)}% таких машин" + when { p >= 40 -> " — много, бывших лизинговых на рынке полно."; p <= 10 -> " — их покупают в основном частники."; else -> "." },
        color = Pal.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
}

/** Столбики по годам, каждый разбит на доли (100%). */
@Composable
fun StackedBars(years: List<Int>, data: Map<Int, Map<String, Int>>, order: List<String>, colors: Map<String, Color>) {
    Row(Modifier.fillMaxWidth().height(130.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.Bottom) {
        years.forEach { y ->
            val m = data[y] ?: emptyMap(); val sum = m.values.sum().coerceAtLeast(1)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.fillMaxWidth().height(112.dp).clip(RoundedCornerShape(3.dp)), verticalArrangement = Arrangement.Bottom) {
                    order.reversed().forEach { k ->
                        val v = m[k] ?: 0
                        if (v > 0) Box(Modifier.fillMaxWidth().weight(v.toFloat() / sum, fill = true).background(colors[k] ?: Pal.Muted))
                    }
                }
                Text("${y % 100}", color = Pal.Muted, fontSize = 9.sp)
            }
        }
    }
}

@Composable
fun Legend(items: List<Pair<String, Color>>) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEach { (n, col) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(col)); Spacer(Modifier.width(4.dp))
                Text(n, color = Pal.Text, fontSize = 12.sp)
            }
        }
    }
}

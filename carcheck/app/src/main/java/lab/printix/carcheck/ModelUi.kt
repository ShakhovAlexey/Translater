package lab.printix.carcheck

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Поиск модели во вкладке «Израиль». */
@Composable
fun ModelSearchCard(x: IsraelData, onModel: (String) -> Unit) {
    var q by remember { mutableStateOf("") }
    Card {
        SectionTitle("Карточка модели")
        OutlinedTextField(q, { q = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Например: Elantra, Sportage, Corolla", color = Pal.Muted) })
        val t = q.trim().uppercase().filter { it.isLetterOrDigit() }
        if (t.length >= 2) {
            val hits = x.models.filter { m ->
                (m.brand + m.key + m.name).uppercase().filter { it.isLetterOrDigit() }.contains(t) ||
                    m.raw.any { r -> r.uppercase().filter { it.isLetterOrDigit() }.contains(t) }
            }.sortedByDescending { it.onRoad }.take(10)
            if (hits.isEmpty()) Text("Не нашёл. Попробуй часть названия латиницей.", color = Pal.Muted, fontSize = 13.sp)
            hits.forEach { m ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onModel(m.fullKey) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(m.title, color = Pal.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text("${m.onRoad.sp()} на дорогах ›", color = Pal.Muted, fontSize = 12.sp)
                }
            }
        } else Text("Всё про модель на одном экране: годы, пробег, живучесть, лизинг, цены, отзывные кампании — и сколько машин под твой запрос есть в Израиле.",
            color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun Pick(items: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, t ->
            Text(t, color = if (sel == i) Color(0xFF1A1400) else Pal.Text, fontSize = 13.sp, maxLines = 1, softWrap = false,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel == i) Pal.Accent else Pal.Card2)
                    .clickable { onSel(i) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

@Composable
fun ModelScreen(key: String, onBack: () -> Unit) {
    val c = LocalContext.current
    var d by remember { mutableStateOf(Israel.cached(c)) }
    LaunchedEffect(Unit) { if (d == null) try { d = Israel.load(c) } catch (_: Exception) {} }
    val m = d?.byKey?.get(key)
    Column(Modifier.fillMaxSize()) {
        Header(m?.title ?: "Модель", onBack)
        if (m == null) { Box(Modifier.padding(16.dp)) { Busy("Загружаю…") }; return@Column }
        val x = d!!
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // главное
            Card {
                Text("${m.onRoad.sp()} на дорогах", color = Pal.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                m.km?.let { Row2("Обычный пробег", "${it[2].sp()} км/год") }
                m.survival?.takeIf { m.alive + m.dead >= 1000 }?.let { p ->
                    val list = x.models.filter { it.alive + it.dead >= 1000 }.sortedByDescending { it.survival }
                    Row2("Живучесть (${x.survYears.first}–${x.survYears.last})", "${"%.0f".format(p)}% — место ${list.indexOf(m) + 1} из ${list.size}")
                }
                m.leaseShare?.takeIf { m.owned >= 300 }?.let { Row2("Начали в лизинге/прокате", "${"%.0f".format(it)}%") }
                if (m.recallCars > 0) Row2("С невыполненным отзывом", "${m.recallCars.sp()} машин (${"%.0f".format(m.recallCars * 100.0 / m.onRoad.coerceAtLeast(1))}%)")
            }

            FinderCard(m)

            // по годам выпуска
            val now = java.time.LocalDate.now().year
            val ys = (now - 19..now).filter { (m.years[it] ?: 0) > 0 }
            if (ys.isNotEmpty()) Card {
                SectionTitle("Сколько на дорогах по году выпуска")
                val max = ys.maxOf { m.years[it]!! }.coerceAtLeast(1)
                Row(Modifier.fillMaxWidth().height(110.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                    (ys.first()..ys.last()).forEach { y ->
                        val n = m.years[y] ?: 0
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().height((90f * n / max).dp).clip(RoundedCornerShape(2.dp)).background(Pal.Accent))
                            Text("${y % 100}".padStart(2, '0'), color = Pal.Muted, fontSize = 8.sp)
                        }
                    }
                }
                val best = ys.maxBy { m.years[it]!! }
                Text("Больше всего — $best года выпуска: ${m.years[best]!!.sp()} машин.", color = Pal.Muted, fontSize = 12.sp)
            }

            // пробег
            m.km?.let { k ->
                Card {
                    SectionTitle("Пробег в год")
                    Row2("Каждая десятая — меньше", "${k[0].sp()} км")
                    Row2("Четверть — меньше", "${k[1].sp()} км")
                    Row2("Середина", "${k[2].sp()} км")
                    Row2("Четверть — больше", "${k[3].sp()} км")
                    Row2("Каждая десятая — больше", "${k[4].sp()} км")
                    if (x.kmAll.size == 5) Text("Для сравнения: обычная машина в Израиле — ${x.kmAll[2].sp()} км/год. По ${m.kmN.sp()} машинам с данными техосмотра.",
                        color = Pal.Muted, fontSize = 12.sp)
                }
            }

            NewPriceNow(m)
            // цены новой
            if (m.price.isNotEmpty()) Card {
                SectionTitle("Цена новой у импортёра")
                m.price.keys.sortedDescending().take(15).forEach { y ->
                    val (lo, mid) = m.price[y]!!
                    Row2("$y", if (lo == mid) "${lo.sp()} ₪" else "от ${lo.sp()} ₪, середина ${mid.sp()} ₪")
                }
                Text("Прайс импортёра без скидок.", color = Pal.Muted, fontSize = 12.sp)
            }

            ModelSalesCard(x, m)
            if (m.recalls.isNotEmpty()) RecallsCard(m)
            AllRecallsCard(m, null)
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun RecallsCard(m: ModelStat) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var tr by remember { mutableStateOf<List<String>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    Card {
        SectionTitle("Невыполненные отзывные кампании")
        Text("У ${m.recallCars.sp()} машин этой модели есть отзыв, который ещё не сделали у дилера. Самые частые:", color = Pal.Muted, fontSize = 12.sp)
        m.recalls.forEachIndexed { i, r ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text("${Ru.tr(c, r.part)} · ${r.cars.sp()} машин · с ${dmy(r.date)}", color = Pal.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(tr?.getOrNull(i) ?: r.text, color = Pal.Muted, fontSize = 13.sp)
            }
        }
        if (tr == null) TextButton(enabled = !busy, onClick = {
            busy = true; err = null
            scope.launch {
                try {
                    tr = withContext(Dispatchers.IO) {
                        val sys = "Переведи описания отзывных кампаний автомобилей с иврита на русский, кратко и простыми словами. Верни ТОЛЬКО JSON-массив строк в том же порядке."
                        val raw = Ai.call(c, Ai.FAST, sys, JSONArray().put(JSONObject().put("type", "text").put("text", JSONArray(m.recalls.map { it.text }).toString())), 2000)
                        val a = JSONArray(raw.substring(raw.indexOf('['), raw.lastIndexOf(']') + 1))
                        (0 until a.length()).map { a.getString(it) }
                    }
                } catch (e: Exception) { err = "Не получилось перевести: ${e.message}" }
                busy = false
            }
        }) { Text(if (busy) "Перевожу…" else "Перевести на русский", color = Pal.Accent) }
        err?.let { Text(it, color = Pal.Bad, fontSize = 12.sp) }
        Text("Если покупаешь такую машину — проверь по номеру, сделан ли отзыв. Его делают бесплатно у официального дилера.", color = Pal.Muted, fontSize = 12.sp)
    }
}

/** Сколько машин этой модели под запрос есть в Израиле — живой запрос в реестр Минтранса. */
class FinderResult(val total: Int, val withKm: Int, val match: Int, val matchHands: Int, val unknownHands: Int, val medianKm: Int?,
                   val buckets: List<Pair<String, Int>>, val owners: List<Pair<String, Int>>)

object Finder {
    private const val PAGE = 32000
    private fun hands(list: List<JSONObject>) = list.count { Facts.s(it, "baalut") != "סוחר" }

    suspend fun run(m: ModelStat, year: Int, maxKm: Int?, maxHands: Int?): FinderResult = withContext(Dispatchers.IO) {
        val filters = mutableMapOf<String, Any>("shnat_yitzur" to year)
        if (m.raw.isNotEmpty()) filters["kinuy_mishari"] = JSONArray(m.raw)
        if (m.cds.isNotEmpty()) filters["tozeret_cd"] = JSONArray(m.cds.toList())
        val cars = Gov.search(Gov.ACTIVE, filters, PAGE)
        val plates = cars.map { it.optLong("mispar_rechev") }.filter { it > 0 }
        val km = HashMap<Long, Int>(); val own = HashMap<Long, MutableList<JSONObject>>()
        coroutineScope {
            plates.chunked(300).map { b ->
                async {
                    val h = Gov.search(Gov.HISTORY, mapOf("mispar_rechev" to JSONArray(b)), PAGE)
                    val o = Gov.search(Gov.OWNERS, mapOf("mispar_rechev" to JSONArray(b)), PAGE)
                    h to o
                }
            }.awaitAll().forEach { (h, o) ->
                synchronized(km) {
                    h.forEach { r -> r.optInt("kilometer_test_aharon").takeIf { it > 0 }?.let { km[r.optLong("mispar_rechev")] = it } }
                    o.forEach { r -> own.getOrPut(r.optLong("mispar_rechev")) { mutableListOf() }.add(r) }
                }
            }
        }
        val withKm = plates.filter { km.containsKey(it) }
        val sel = withKm.filter { maxKm == null || km[it]!! <= maxKm }
        val known = sel.filter { own.containsKey(it) }
        val matchHands = if (maxHands == null) sel.size else known.count { hands(own[it]!!) in 1..maxHands }
        val kms = withKm.map { km[it]!! }.sorted()
        val edges = listOf(0, 10000, 30000, 50000, 80000, 120000, 160000, Int.MAX_VALUE)
        val buckets = (0 until edges.size - 1).map { i ->
            val lo = edges[i]; val hi = edges[i + 1]
            (if (hi == Int.MAX_VALUE) "${lo / 1000}т+" else "${lo / 1000}–${hi / 1000}т") to kms.count { it in lo until hi }
        }
        val owners = cars.groupingBy { Facts.s(it, "baalut") }.eachCount().entries.sortedByDescending { it.value }.map { it.key to it.value }
        FinderResult(plates.size, withKm.size, sel.size, matchHands, if (maxHands == null) 0 else sel.size - known.size,
            kms.getOrNull(kms.size / 2), buckets, owners)
    }
}

@Composable
private fun FinderCard(m: ModelStat) {
    val now = java.time.LocalDate.now().year
    val years = (now downTo now - 15).filter { (m.years[it] ?: 0) > 0 }
    if (years.isEmpty()) return
    val kmOpts = listOf(10000, 20000, 30000, 50000, 80000, 120000, null)
    val handOpts = listOf(1, 2, 3, null)
    var yi by remember { mutableIntStateOf(years.indexOf(now - 6).coerceAtLeast(0)) }
    var ki by remember { mutableIntStateOf(3) }
    var hi by remember { mutableIntStateOf(1) }
    var res by remember { mutableStateOf<FinderResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Card {
        SectionTitle("Сколько таких есть в Израиле")
        Text("Год выпуска", color = Pal.Muted, fontSize = 12.sp)
        Pick(years.map { "$it" }, yi) { yi = it; res = null }
        if (years[yi] < 2017) Text("Для машин, вышедших на дорогу до 2017 года, Минтранс не публикует пробег и руки — будет только общее число.",
            color = Pal.Warn, fontSize = 12.sp)
        Text("Пробег до", color = Pal.Muted, fontSize = 12.sp)
        Pick(kmOpts.map { it?.let { k -> "${k / 1000} т.км" } ?: "любой" }, ki) { ki = it; res = null }
        Text("Рук до", color = Pal.Muted, fontSize = 12.sp)
        Pick(handOpts.map { it?.toString() ?: "любые" }, hi) { hi = it; res = null }
        Button(onClick = {
            busy = true; err = null; res = null
            scope.launch {
                try { res = Finder.run(m, years[yi], kmOpts[ki], handOpts[hi]) } catch (e: Exception) { err = "Нет связи с реестром Минтранса" }
                busy = false
            }
        }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Pal.Accent, contentColor = Color(0xFF1A1400)),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text(if (busy) "Считаю…" else "Посчитать") }
        err?.let { Text(it, color = Pal.Bad, fontSize = 13.sp) }
        res?.let { r ->
          val c = LocalContext.current
          val ownersText = r.owners.joinToString(", ") { (t, n) -> "${Ru.tr(c, t)} ${n.sp()}" }
          if (r.withKm == 0) {
            Text("Нет данных", color = Pal.Warn, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            Text("${m.title} ${years[yi]} года на дорогах: ${r.total.sp()}. Сейчас владельцы: $ownersText.", color = Pal.Text, fontSize = 14.sp)
            Text("Пробега и истории владельцев по этим машинам в открытой базе нет: Минтранс публикует их только для машин, вышедших на дорогу с 2017 года. " +
                "Пробег такой машины узнаешь из объявления или по номеру у Леви Ицхака.", color = Pal.Muted, fontSize = 12.sp)
          } else {
            val big = if (handOpts[hi] == null) r.match else r.matchHands
            Text("${big.sp()} машин", color = Pal.Accent, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
            Text("${m.title} ${years[yi]} года" + (kmOpts[ki]?.let { ", пробег до ${it.sp()} км" } ?: "") +
                (handOpts[hi]?.let { ", до $it рук" } ?: "") + ". Всего этого года на дорогах: ${r.total.sp()}.", color = Pal.Text, fontSize = 14.sp)
            if (r.unknownHands > 0) Text("Ещё ${r.unknownHands.sp()} подходят по пробегу, но число рук неизвестно (сейчас у компании или в лизинге — у таких истории владельцев в базе нет).",
                color = Pal.Muted, fontSize = 12.sp)
            r.medianKm?.let { Text("Обычный пробег у машин этого года: ${it.sp()} км.", color = Pal.Muted, fontSize = 12.sp) }
            if (r.total - r.withKm > 0) Text("У ${(r.total - r.withKm).sp()} машин этого года пробега в базе нет — они не посчитаны.", color = Pal.Muted, fontSize = 12.sp)
            Text("Сейчас владельцы: $ownersText.", color = Pal.Muted, fontSize = 12.sp)
            val max = (r.buckets.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
            r.buckets.forEach { (label, n) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.width(72.dp))
                    Box(Modifier.weight(1f).height(9.dp)) {
                        Box(Modifier.fillMaxWidth(n.toFloat() / max).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Pal.Accent.copy(alpha = 0.8f)))
                    }
                    Text(n.sp(), color = Pal.Text, fontSize = 12.sp, modifier = Modifier.width(52.dp).padding(start = 6.dp))
                }
            }
            Text("Пробег — по последнему техосмотру (есть для машин, зарегистрированных с 2017). Продаётся ли машина, база не знает — ищи на Yad2 и проверяй объявление в приложении.",
                color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
          }
        }
    }
}


/** История пробега в карточке машины. */
@Composable
fun KmHistoryBlock(r: Gov.Report) {
    val c = LocalContext.current
    val ver = KmStore.version.intValue
    var pts by remember(r.plate) { mutableStateOf<List<KmPoint>?>(null) }
    LaunchedEffect(r.plate, ver) { pts = withContext(Dispatchers.IO) { KmHistory.all(c, r) } }
    val list = pts ?: return
    if (list.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(14.dp)).background(Pal.Card2).padding(12.dp)) {
        Text("История пробега", color = Pal.Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        list.forEachIndexed { i, p ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(p.pretty, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(92.dp))
                Text("${p.km.sp()} км", color = Pal.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(96.dp))
                Text(p.src, color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            }
            list.getOrNull(i - 1)?.let { prev ->
                val days = p.epochDay - prev.epochDay
                if (days >= 180 && p.km >= prev.km) Text("   ↳ ${((p.km - prev.km) * 365.0 / days).toInt().sp()} км в год между этими точками",
                    color = Pal.Muted, fontSize = 11.sp)
            }
        }
        KmHistory.warnings(list).forEach { Text("⚠️ $it", color = Pal.Bad, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
        if (list.count { it.isTest } < 2) Text("Минтранс хранит только последний тест, поэтому историю копим сами с декабря 2026. После следующего техосмотра здесь появится сравнение.",
            color = Pal.Muted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

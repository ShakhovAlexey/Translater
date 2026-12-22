package lab.printix.carcheck

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Продажи, электромобили по районам, ДТП, все отзывные кампании, системы безопасности. */

private val MONTHS = listOf("янв", "фев", "мар", "апр", "май", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")
private fun monthName(m: String) = if (m.length == 6) "${MONTHS[(m.substring(4).toIntOrNull() ?: 1) - 1]} ${m.substring(2, 4)}" else m

private fun JSONObject.intMap(): Map<String, Int> = keys().asSequence().associateWith { optInt(it) }

@Composable
private fun Chips2(items: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, t ->
            Text(t, color = if (sel == i) Color(0xFF1A1400) else Pal.Text, fontSize = 12.sp, maxLines = 1, softWrap = false,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel == i) Pal.Accent else Pal.Card2)
                    .clickable { onSel(i) }.padding(horizontal = 10.dp, vertical = 6.dp))
        }
    }
}

@Composable
private fun Bars(values: List<Pair<String, Int>>, height: Int = 100, highlight: Int = -1, labelEvery: Int = 1, color: Color = Pal.Accent) {
    val max = (values.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
    Row(Modifier.fillMaxWidth().height(height.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, (label, v) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(((height - 16) * v.toFloat() / max).dp).clip(RoundedCornerShape(2.dp))
                    .background(if (i == highlight) Pal.Ok else color))
                Text(if (i % labelEvery == 0) label else "", color = Pal.Muted, fontSize = 8.sp, maxLines = 1, softWrap = false, modifier = Modifier.wrapContentWidth(unbounded = true))
            }
        }
    }
}

@Composable
private fun HBar(name: String, v: Int, max: Int, right: String, color: Color = Pal.Accent) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, color = Pal.Text, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.width(150.dp).padding(end = 6.dp))
        Box(Modifier.weight(1f).height(10.dp)) {
            Box(Modifier.fillMaxWidth(v.toFloat() / max.coerceAtLeast(1)).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(color))
        }
        Text(right, color = Pal.Text, fontSize = 13.sp, maxLines = 1, modifier = Modifier.width(64.dp).padding(start = 6.dp))
    }
}

/* ---------------- Продажи новых машин ---------------- */

@Composable
fun SalesCard(x: IsraelData) {
    val sales = x.raw.optJSONObject("sales")?.intMap()?.toSortedMap() ?: return
    val months = sales.keys.toList()
    if (months.size < 13) return
    val last24 = months.takeLast(24)
    val topMonths = x.raw.optJSONObject("sales_top")?.keys()?.asSequence()?.sorted()?.toList()?.reversed() ?: emptyList()
    var sel by remember { mutableIntStateOf(0) }
    Card {
        SectionTitle("Продажи новых машин по месяцам")
        val y12 = months.takeLast(12).sumOf { sales[it]!! }; val p12 = months.dropLast(12).takeLast(12).sumOf { sales[it]!! }
        Text("За последние 12 месяцев на дорогу вышло ${y12.sp()} новых машин" +
            (if (p12 > 0) " — ${"%+.0f".format((y12 - p12) * 100.0 / p12)}% к предыдущим 12." else "."), color = Pal.Text, fontSize = 14.sp)
        Bars(last24.map { monthName(it) to sales[it]!! }, labelEvery = 3)
        // по годам
        val years = sales.entries.groupBy { it.key.take(4) }.mapValues { e -> e.value.sumOf { it.value } }.toSortedMap()
        val full = years.filterKeys { k -> months.count { it.startsWith(k) } == 12 }
        if (full.isNotEmpty()) {
            Text("По годам", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            Bars(full.map { it.key.takeLast(2) to it.value }, height = 80, color = Pal.Accent.copy(alpha = 0.7f))
            val best = full.maxBy { it.value }
            Text("Рекорд — ${best.key} год: ${best.value.sp()} машин.", color = Pal.Muted, fontSize = 12.sp)
        }
        if (topMonths.isNotEmpty()) {
            Text("Самые продаваемые модели месяца", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
            Chips2(topMonths.take(12).map { monthName(it) }, sel) { sel = it }
            val mo = topMonths.getOrNull(sel) ?: return@Card
            val arr = x.raw.optJSONObject("sales_top")?.optJSONArray(mo) ?: return@Card
            val list = (0 until arr.length()).map { arr.getJSONArray(it).let { e -> e.getString(0) to e.getInt(1) } }
            val max = list.maxOfOrNull { it.second } ?: 1
            list.forEachIndexed { i, (k, n) ->
                HBar("${i + 1}. ${x.title(k)}", n, max, n.sp(), Israel.ORIGIN_COLOR[Israel.origin(k.substringBefore('|'))] ?: Pal.Accent)
            }
        }
        Text("Новые частные и коммерческие машины, впервые вышедшие на дорогу. Источник: Минтранс.", color = Pal.Muted, fontSize = 12.sp)
    }
}

@Composable
fun ModelSalesCard(x: IsraelData, m: ModelStat) {
    val s = m.json.optJSONObject("s")?.intMap()?.toSortedMap() ?: return
    if (s.isEmpty()) return
    val all = x.raw.optJSONObject("sales")?.intMap()?.toSortedMap() ?: return
    val months = all.keys.toList().takeLast(24)
    Card {
        SectionTitle("Продажи новых по месяцам")
        Bars(months.map { monthName(it) to (s[it] ?: 0) }, labelEvery = 3)
        val last12 = all.keys.toList().takeLast(12)
        val n12 = last12.sumOf { s[it] ?: 0 }; val tot12 = last12.sumOf { all[it] ?: 0 }.coerceAtLeast(1)
        val prev12 = all.keys.toList().dropLast(12).takeLast(12).sumOf { s[it] ?: 0 }
        Text("За 12 месяцев продано ${n12.sp()} новых (${"%.1f".format(n12 * 100.0 / tot12)}% рынка)" +
            (if (prev12 > 0) ", ${"%+.0f".format((n12 - prev12) * 100.0 / prev12)}% к прошлому году." else "."), color = Pal.Text, fontSize = 13.sp)
    }
}

/* ---------------- Электромобили по районам ---------------- */

private val DISTRICT = mapOf("ירושלים" to "Иерусалим", "צפת" to "Цфат", "כנרת" to "Кинерет", "יזרעאל" to "Изреэль", "עכו" to "Акко",
    "גולן" to "Голаны", "חיפה" to "Хайфа", "חדרה" to "Хадера", "השרון" to "Шарон", "פתח תקווה" to "Петах-Тиква", "רמלה" to "Рамле",
    "רחובות" to "Реховот", "תל אביב" to "Тель-Авив", "אשקלון" to "Ашкелон", "באר שבע" to "Беэр-Шева", "יהודה ושומרון" to "Иудея и Самария",
    "אזור יהודה והשומרון" to "Иудея и Самария", "פתח תקוה" to "Петах-Тиква")

@Composable
fun EvDistrictCard(x: IsraelData) {
    val c = LocalContext.current
    val ev = x.raw.optJSONObject("ev_district") ?: return
    val rows = ev.keys().asSequence().map { k -> k to ev.getJSONObject(k).intMap() }.filter { it.first.isNotBlank() }.toList()
    if (rows.isEmpty()) return
    var priv by remember { mutableStateOf(false) }
    Card {
        SectionTitle("Электромобили по районам")
        Chips2(listOf("Все", "Только частные"), if (priv) 1 else 0) { priv = it == 1 }
        val vals = rows.map { (k, m) -> k to (if (priv) m.filterKeys { it.contains("פרטי") }.values.sum() else m.values.sum()) }.sortedByDescending { it.second }
        val total = vals.sumOf { it.second }; val max = vals.maxOf { it.second }
        Text("Всего электромобилей: ${total.sp()}.", color = Pal.Text, fontSize = 14.sp)
        vals.forEach { (k, n) -> HBar(DISTRICT[k] ?: Ru.tr(c, k), n, max, n.sp(), Pal.Ok) }
        Text("Район (נפה) — как область у нас. Источник: Минтранс.", color = Pal.Muted, fontSize = 12.sp)
    }
}

/* ---------------- ДТП ---------------- */

private val ACC_TYPE = mapOf("1" to "наезд на пешехода", "2" to "удар передом в бок", "3" to "удар в зад попутной", "4" to "боком о бок",
    "5" to "лобовое", "6" to "в остановившуюся машину", "7" to "в припаркованную машину", "8" to "в неподвижный объект",
    "9" to "съезд с дороги / на тротуар", "10" to "опрокидывание", "11" to "занос", "12" to "травма пассажира внутри",
    "13" to "падение из машины", "14" to "пожар", "15" to "другое", "17" to "удар задом в перед", "18" to "удар задом в бок",
    "19" to "столкновение с животным", "20" to "травма от груза")
private val ROAD = mapOf("1" to "город, перекрёсток", "2" to "город, не перекрёсток", "3" to "трасса, перекрёсток", "4" to "трасса, не перекрёсток", "5" to "бездорожье")
private val WEEK = listOf("вс", "пн", "вт", "ср", "чт", "пт", "сб")

@Composable
fun AccidentsCard(x: IsraelData) {
    val a = x.raw.optJSONObject("accidents") ?: return
    val years = a.optJSONObject("years") ?: return
    var tab by remember { mutableIntStateOf(0) }
    Card {
        SectionTitle("ДТП с пострадавшими")
        val ys = years.keys().asSequence().sorted().toList()
        val total = a.optInt("total").coerceAtLeast(1)
        Text("${ys.first()}–${ys.last()}: ${total.sp()} ДТП, где кто-то пострадал (данные Центрального статистического бюро).",
            color = Pal.Text, fontSize = 14.sp)
        ys.forEach { y ->
            val m = years.getJSONObject(y)
            Row2(y, "${m.optInt("1")} смерт. · ${m.optInt("2").sp()} тяж. · ${m.optInt("3").sp()} лёгк.")
        }
        Chips2(listOf("По часам", "По дням", "Какие", "Где"), tab) { tab = it }
        when (tab) {
            0 -> {
                val h = a.optJSONArray("hour"); val f = a.optJSONArray("fatal_hour")
                if (h != null) {
                    Bars((0 until 24).map { "$it" to h.optInt(it) }, labelEvery = 3)
                    val peak = (0 until 24).maxBy { h.optInt(it) }
                    Text("Больше всего ДТП — с $peak до ${peak + 1} часов.", color = Pal.Muted, fontSize = 12.sp)
                }
                if (f != null) {
                    val night = (listOf(22, 23) + (0..5)).sumOf { f.optInt(it) }; val all = (0 until 24).sumOf { f.optInt(it) }.coerceAtLeast(1)
                    Text("Смертельных ДТП ночью (22:00–06:00) — ${"%.0f".format(night * 100.0 / all)}%, хотя машин на дорогах ночью намного меньше.",
                        color = Pal.Muted, fontSize = 12.sp)
                }
            }
            1 -> a.optJSONArray("weekday")?.let { w -> Bars((0 until 7).map { WEEK[it] to w.optInt(it) }, height = 90) }
            2 -> a.optJSONObject("type")?.intMap()?.entries?.sortedByDescending { it.value }?.let { list ->
                val max = list.first().value
                list.forEach { HBar(ACC_TYPE[it.key] ?: "другое", it.value, max, "${"%.0f".format(it.value * 100.0 / total)}%", Pal.Bad) }
            }
            3 -> a.optJSONObject("road")?.intMap()?.entries?.sortedByDescending { it.value }?.let { list ->
                val max = list.first().value
                list.filter { ROAD.containsKey(it.key) }.forEach { HBar(ROAD[it.key]!!, it.value, max, "${"%.0f".format(it.value * 100.0 / total)}%", Pal.Warn) }
                Text("В дождь — ${"%.0f".format(a.optInt("rain") * 100.0 / total)}% всех ДТП.", color = Pal.Muted, fontSize = 12.sp)
            }
        }
        Text("Марки машин в этих данных нет, поэтому по моделям сравнить нельзя.", color = Pal.Muted, fontSize = 12.sp)
    }
}

/* ---------------- Все отзывные кампании модели ---------------- */

private val PART = mapOf("אחר" to "другое", "כריות אוויר" to "подушки безопасности", "בלמים" to "тормоза", "מנוע ומערכותיו" to "двигатель",
    "חשמל אליקטרוניקה ומיזוג" to "электрика, электроника, кондиционер", "מרכב ושילדה" to "кузов и рама", "חגורות בטיחות" to "ремни безопасности",
    "היגוי ומתלים" to "рулевое и подвеска", "מערכת העברת כוח" to "трансмиссия", "מערכת הדלק" to "топливная система", "אביזרים" to "аксессуары",
    "מערכת הפליטה" to "выхлоп", "מערכת הבטיחות" to "системы безопасности", "מערכת יציבות" to "система стабилизации")
private val FIX = mapOf("החלפה" to "замена", "בדיקה" to "проверка", "עדכון תוכנה" to "обновление программы", "טיפול" to "ремонт",
    "התקנת אביזר" to "установка детали", "הידוק" to "подтяжка")

class FactoryRecall(val year: Int, val from: String, val to: String, val part: String, val text: String, val fix: String) {
    /** Попадает ли машина этого года выпуска в период производства из отзыва (с запасом в год). */
    fun covers(y: Int): Boolean {
        val a = from.take(4).toIntOrNull() ?: return true; val b = to.take(4).toIntOrNull() ?: return true
        return y in a..(b + 1)
    }
}

fun ModelStat.factoryRecalls(): List<FactoryRecall> = json.optJSONArray("rca")?.let { arr ->
    (0 until arr.length()).map { arr.getJSONArray(it).let { e -> FactoryRecall(e.optInt(0), e.optString(1), e.optString(2), e.optString(3), e.optString(4), e.optString(5)) } }
} ?: emptyList()

@Composable
fun AllRecallsCard(m: ModelStat, year: Int?) {
    val c = LocalContext.current
    val list = m.factoryRecalls().filter { year == null || it.covers(year) }
    if (list.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    var tr by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val shown = if (all) list else list.take(5)
    Card {
        SectionTitle(if (year == null) "Все отзывные кампании завода" else "Отзывные кампании для $year года выпуска")
        Text("Официальные отзывы (ריקול) по этой модели — от производителя через импортёра.", color = Pal.Muted, fontSize = 12.sp)
        shown.forEach { r ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text("${r.year} · ${PART[r.part] ?: Ru.tr(c, r.part)}", color = Pal.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (r.from.isNotBlank()) Text("машины выпуска ${r.from.replace('-', '.')} – ${r.to.replace('-', '.')}" +
                    (if (r.fix.isNotBlank()) " · что делают: ${FIX[r.fix] ?: Ru.tr(c, r.fix)}" else ""), color = Pal.Muted, fontSize = 12.sp)
                Text(tr[r.text] ?: r.text, color = Pal.Muted, fontSize = 13.sp)
            }
        }
        if (tr.isEmpty()) TextButton(enabled = !busy, onClick = {
            busy = true; err = null
            scope.launch {
                try {
                    val texts = shown.map { it.text }.distinct()
                    val out = withContext(Dispatchers.IO) {
                        val sys = "Переведи описания отзывных кампаний автомобилей с иврита на русский, кратко и простыми словами. Верни ТОЛЬКО JSON-массив строк в том же порядке."
                        val raw = Ai.call(c, Ai.FAST, sys, org.json.JSONArray().put(JSONObject().put("type", "text").put("text", org.json.JSONArray(texts).toString())), 3000)
                        val a = org.json.JSONArray(raw.substring(raw.indexOf('['), raw.lastIndexOf(']') + 1))
                        texts.indices.associate { texts[it] to a.optString(it, texts[it]) }
                    }
                    tr = out
                } catch (e: Exception) { err = "Не получилось перевести: ${e.message}" }
                busy = false
            }
        }) { Text(if (busy) "Перевожу…" else "Перевести на русский", color = Pal.Accent) }
        err?.let { Text(it, color = Pal.Bad, fontSize = 12.sp) }
        if (list.size > 5) TextButton(onClick = { all = !all }) { Text(if (all) "Свернуть" else "Показать все ${list.size}", color = Pal.Accent) }
    }
}

@Composable
fun CarRecallsCard(r: Gov.Report) {
    val c = LocalContext.current
    val d = Israel.cached(c) ?: return
    val m = Israel.model(d, r) ?: return
    val y = r.car?.optInt("shnat_yitzur") ?: return
    AllRecallsCard(m, y)
}

/* ---------------- Системы безопасности ---------------- */

object Safety {
    const val RES = "83bfb278-7be1-4dab-ae2d-40125a923da1"
    /** Есть ли номер в списке машин с установленной системой безопасности (скидка на агру). null — не удалось проверить. */
    suspend fun installed(c: android.content.Context, plate: String): Boolean? = withContext(Dispatchers.IO) {
        Store.cached(c, "safe_$plate")?.let { return@withContext it == "1" }
        try {
            val n = plate.toLongOrNull() ?: return@withContext null
            val hit = Gov.search(RES, mapOf("mispar_rechev" to n), 1).isNotEmpty()
            Store.putCached(c, "safe_$plate", if (hit) "1" else "0"); hit
        } catch (e: Exception) { null }
    }
}

@Composable
fun SafetyNote(r: Gov.Report) {
    val c = LocalContext.current
    var hit by remember(r.plate) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(r.plate) { hit = Safety.installed(c, r.plate) }
    when (hit) {
        true -> Row2("Доп. система безопасности", "установлена ✓")
        else -> {}
    }
    if (hit == true) Text("Машина в списке Минтранса: на неё дополнительно поставили систему безопасности (предупреждение о столкновении и выезде из полосы, типа Mobileye). Положена скидка на агру.",
        color = Pal.Muted, fontSize = 12.sp)
}

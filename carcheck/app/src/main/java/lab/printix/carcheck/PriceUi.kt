package lab.printix.carcheck

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import java.util.zip.GZIPInputStream

/**
 * Прайс новых машин: официальные цены импортёров (Минтранс, «יבואנים ומחירוני רכב חדש»).
 * Сервер собирает его каждый день (carcheck/market/build_prices.py) и кладёт в релиз market-data:
 * pricelist.json.gz — все комплектации, pricehist.json.gz — история изменений цен (копится с 21.12.2026).
 */
class PriceRow(val brand: String, val model: String, val name: String, val year: Int, val price: Int, val importer: String,
               val main: Boolean, val trim: String, val fuel: String, val body: String, val hp: Int, val seats: Int,
               val agra: Int, val tech: String, val key: String, val suspicious: Boolean = false) {
    val groupKey get() = "$brand|$model"
    val title get() = if (name.uppercase().startsWith(brand.uppercase())) name else "$brand $name"
}

class PriceList(val generated: String, val rows: List<PriceRow>, val hist: Map<String, List<Pair<String, Int>>>) {
    val groups by lazy { rows.groupBy { it.groupKey } }
    /** Последнее изменение цены: (дата, было, стало) или null. */
    fun change(key: String): Triple<String, Int, Int>? = hist[key]?.takeIf { it.size >= 2 }?.let { h ->
        Triple(h.last().first, h[h.size - 2].second, h.last().second)
    }
}

object NewPrices {
    private const val BASE = "https://github.com/ShakhovAlexey/Translater/releases/download/market-data/"
    @Volatile private var mem: PriceList? = null

    private fun fetch(c: Context, name: String, force: Boolean): File {
        val f = File(c.filesDir, name)
        if (force || !f.exists() || System.currentTimeMillis() - f.lastModified() > 12L * 3600 * 1000) try {
            val conn = (URL(BASE + name).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 60000; instanceFollowRedirects = true }
            if (conn.responseCode == 200) { val tmp = File(c.filesDir, "$name.tmp"); conn.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }; tmp.renameTo(f) }
            conn.disconnect()
        } catch (_: Exception) {}
        return f
    }

    private fun read(f: File): JSONObject? = try { JSONObject(GZIPInputStream(f.inputStream()).bufferedReader().readText()) } catch (e: Exception) { null }

    /** Уже разобранный прайс в памяти (без чтения файлов — для первого кадра экрана). */
    fun inMemory(): PriceList? = mem

    suspend fun load(c: Context, force: Boolean = false): PriceList? = withContext(Dispatchers.IO) {
        mem?.takeIf { !force && System.currentTimeMillis() - File(c.filesDir, "pricelist.json.gz").lastModified() < 12L * 3600 * 1000 }?.let { return@withContext it }
        val a = fetch(c, "pricelist.json.gz", force); val b = fetch(c, "pricehist.json.gz", force)
        parse(read(a), read(b))?.also { mem = it }
    }

    private fun parse(p: JSONObject?, h: JSONObject?): PriceList? {
        val arr = p?.optJSONArray("rows") ?: return null
        val rows = (0 until arr.length()).map { i ->
            val e = arr.getJSONArray(i)
            PriceRow(e.optString(0), e.optString(1), e.optString(2), e.optInt(3), e.optInt(4), e.optString(5), e.optInt(6) == 1,
                e.optString(7), e.optString(8), e.optString(9), e.optInt(10), e.optInt(11), e.optInt(12), e.optString(13), e.optString(14), e.optInt(16) == 1)
        }.distinctBy { listOf(it.groupKey, it.trim, it.price, it.hp, it.seats, it.year, it.importer, it.fuel, it.tech) } // в прайсе одна комплектация бывает под 2–3 кодами
        val hist = h?.optJSONObject("rows")?.let { o ->
            o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getJSONArray(it).let { x -> x.getString(0) to x.getInt(1) } } } }
        } ?: emptyMap()
        return PriceList(p.optString("generated"), rows, hist)
    }

    private val TECH = mapOf("הנעה רגילה" to "", "היברידי רגיל" to "гибрид", "רכב חשמלי" to "электро", "PLUG IN" to "плагин-гибрид")
    private val BODY = mapOf("פנאי-שטח" to "кроссовер", "סדאן" to "седан", "קופה" to "купе", "הצ'בק" to "хэтчбек", "קבריולט" to "кабриолет",
        "MPV" to "минивэн", "קומבי" to "фургон", "תא כפול" to "пикап", "משא אחוד" to "грузовой", "סטיישן" to "универсал", "תא בודד" to "пикап")
    private val FUEL = mapOf("בנזין" to "бензин", "דיזל" to "дизель", "חשמל" to "электро", "חשמל/בנזין" to "бензин+электро", "חשמל/דיזל" to "дизель+электро")
    fun tech(r: PriceRow) = TECH[r.tech] ?: r.tech
    fun body(c: Context, r: PriceRow) = BODY[r.body] ?: Ru.tr(c, r.body)
    fun fuel(c: Context, r: PriceRow) = FUEL[r.fuel] ?: Ru.tr(c, r.fuel)
}

private fun dmy8(d: String) = if (d.length == 8) "${d.substring(6)}.${d.substring(4, 6)}.${d.substring(0, 4)}" else d

@Composable
private fun PChips(items: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, t ->
            Text(t, color = if (sel == i) Color(0xFF1A1400) else Pal.Text, fontSize = 12.sp, maxLines = 1, softWrap = false,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(if (sel == i) Pal.Accent else Pal.Card2)
                    .clickable { onSel(i) }.padding(horizontal = 10.dp, vertical = 6.dp))
        }
    }
}

/** Одна комплектация: цена, комплектация, кузов/топливо/мощность, импортёр, изменение цены. */
@Composable
fun PriceRowView(p: PriceList, r: PriceRow, showModel: Boolean = false) {
    val c = LocalContext.current
    val ch = p.change(r.key)
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${r.price.sp()} ₪", color = if (r.suspicious) Pal.Muted else Pal.Accent, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(118.dp))
            Text((if (showModel) "${r.title} " else "") + r.trim.ifBlank { "—" }, color = Pal.Text, fontSize = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
            ch?.let { (_, old, new) ->
                val d = (new - old) * 100.0 / old
                Text("${if (d > 0) "▲" else "▼"}${"%.0f".format(kotlin.math.abs(d))}%", color = if (d > 0) Pal.Bad else Pal.Ok, fontSize = 12.sp)
            }
        }
        val spec = listOf(NewPrices.body(c, r), NewPrices.tech(r).ifBlank { NewPrices.fuel(c, r) }, if (r.hp > 0) "${r.hp} л.с." else "",
            if (r.seats > 0) "${r.seats} мест" else "", "${r.year}").filter { it.isNotBlank() }.joinToString(" · ")
        Text(spec, color = Pal.Muted, fontSize = 12.sp)
        if (r.suspicious) Text("⚠️ похоже на опечатку импортёра в прайсе Минтранса — сильно ниже других цен этой модели", color = Pal.Warn, fontSize = 11.sp)
        Text((if (r.main) "официальный импортёр · " else "параллельный импорт · ") + r.importer, color = if (r.main) Pal.Muted else Pal.Warn,
            fontSize = 11.sp, maxLines = 1)
        ch?.let { (d, old, new) -> Text("с ${dmy8(d)}: было ${old.sp()} ₪ → стало ${new.sp()} ₪", color = Pal.Muted, fontSize = 11.sp) }
    }
}

@Composable
fun PriceTab(onModel: (String) -> Unit = {}) {
    val c = LocalContext.current
    var p by remember { mutableStateOf(NewPrices.inMemory()) }
    var err by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { NewPrices.load(c)?.let { p = it } ?: run { if (p == null) err = true } }
    val x = p
    if (x == null) { if (err) Text("Не удалось скачать прайс. Проверь интернет.", color = Pal.Bad) else Busy("Скачиваю прайс новых машин…"); return }
    var q by rememberSaveable { mutableStateOf("") }
    var f by rememberSaveable { mutableIntStateOf(0) }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var imp by rememberSaveable { mutableIntStateOf(0) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var limit by rememberSaveable { mutableIntStateOf(30) }
    var showBad by rememberSaveable { mutableStateOf(false) }

    Card {
        Text("Прайс новых машин", color = Pal.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("${x.rows.size.sp()} комплектаций · прайс от ${dmy(x.generated)} · обновляется каждый день. Это официальные цены импортёров без скидок — в салоне можно торговаться.",
            color = Pal.Muted, fontSize = 12.sp)
        StaleNote(x.generated, 4)
    }

    // изменения цен за 30 дней
    val since = java.time.LocalDate.now().minusDays(30).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
    val changes = x.rows.filter { !it.suspicious }.mapNotNull { r -> x.change(r.key)?.takeIf { it.first >= since }?.let { r to it } }
    Card {
        SectionTitle("Изменения цен за месяц")
        if (changes.isEmpty()) Text("Пока изменений нет. Историю цен приложение копит с 21.12.2026 — как только импортёр поменяет цену, она появится здесь.",
            color = Pal.Muted, fontSize = 12.sp)
        else {
            val up = changes.count { it.second.third > it.second.second }
            Text("Подорожало: $up, подешевело: ${changes.size - up}.", color = Pal.Text, fontSize = 14.sp)
            changes.sortedByDescending { kotlin.math.abs((it.second.third - it.second.second).toDouble() / it.second.second) }.take(10)
                .forEach { (r, _) -> PriceRowView(x, r, showModel = true) }
        }
    }

    Card {
        OutlinedTextField(q, { q = it; limit = 30 }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Модель или марка: Corolla, Kia, BYD…", color = Pal.Muted) })
        PChips(listOf("Все", "Электро", "Гибрид", "Плагин-гибрид", "Бензин", "Дизель", "Кроссовер", "7+ мест"), f) { f = it; limit = 30 }
        PChips(listOf("Сначала дешёвые", "Сначала дорогие", "Больше комплектаций"), sort) { sort = it }
        PChips(listOf("Все импортёры", "Только официальные", "Только параллельный"), imp) { imp = it }
        val nBad = x.rows.count { it.suspicious }
        if (nBad > 0) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text("Скрыто подозрительных цен (опечатки импортёров): $nBad", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.weight(1f))
            Switch(checked = showBad, onCheckedChange = { showBad = it })
        }
    }

    val t = q.trim().uppercase().filter { it.isLetterOrDigit() }
    val rows = x.rows.filter { r ->
        (showBad || !r.suspicious) && (t.isEmpty() || (r.brand + r.model + r.name).uppercase().filter { it.isLetterOrDigit() }.contains(t)) &&
            when (f) {
                1 -> r.tech == "רכב חשמלי"; 2 -> r.tech == "היברידי רגיל"; 3 -> r.tech == "PLUG IN"
                4 -> r.fuel == "בנזין" && r.tech == "הנעה רגילה"; 5 -> r.fuel.contains("דיזל")
                6 -> r.body == "פנאי-שטח"; 7 -> r.seats >= 7; else -> true
            } &&
            when (imp) { 1 -> r.main; 2 -> !r.main; else -> true }
    }
    val groups = rows.groupBy { it.groupKey }.entries.let { g ->
        val minOk = { l: List<PriceRow> -> (l.filter { !it.suspicious }.ifEmpty { l }).minOf { it.price } }
        when (sort) { 1 -> g.sortedByDescending { e -> minOk(e.value) }; 2 -> g.sortedByDescending { it.value.size }; else -> g.sortedBy { e -> minOk(e.value) } }
    }
    Text("Моделей: ${groups.size}, комплектаций: ${rows.size}", color = Pal.Muted, fontSize = 12.sp)
    groups.take(limit).forEach { (k, list) ->
        val good = list.filter { !it.suspicious }.ifEmpty { list }
        val r0 = good.minBy { it.price }
        val mainMin = good.filter { it.main }.minOfOrNull { it.price }; val parMin = good.filter { !it.main }.minOfOrNull { it.price }
        Card {
            Row(Modifier.fillMaxWidth().clickable { open = if (open == k) null else k }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r0.title, color = Pal.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text("от ${r0.price.sp()} ₪ · комплектаций: ${list.size}", color = Pal.Muted, fontSize = 12.sp)
                    if (mainMin != null && parMin != null && parMin < mainMin)
                        Text("параллельный импорт дешевле на ${(mainMin - parMin).sp()} ₪", color = Pal.Warn, fontSize = 12.sp)
                }
                Text(if (open == k) "▲" else "▼", color = Pal.Muted)
            }
            if (open == k) {
                list.sortedBy { it.price }.forEach { PriceRowView(x, it) }
                Israel.cached(c)?.byKey?.get(k)?.let { TextButton(onClick = { onModel(k) }) { Text("Карточка модели ›", color = Pal.Accent) } }
            }
        }
    }
    if (groups.size > limit) TextButton(onClick = { limit += 30 }) { Text("Показать ещё", color = Pal.Accent) }
}

/** В карточке модели: сколько стоит новая сейчас. */
@Composable
fun NewPriceNow(m: ModelStat) {
    val c = LocalContext.current
    var p by remember { mutableStateOf(NewPrices.inMemory()) }
    LaunchedEffect(Unit) { NewPrices.load(c)?.let { p = it } }
    val x = p ?: return
    val list = x.groups[m.fullKey]?.filter { !it.suspicious }?.sortedBy { it.price }?.ifEmpty { null } ?: return
    var all by remember { mutableStateOf(false) }
    Card {
        SectionTitle("Новая сейчас: ${list.first().price.sp()} – ${list.last().price.sp()} ₪")
        Text("Прайс импортёров от ${dmy(x.generated)}, без скидок. Комплектаций: ${list.size}.", color = Pal.Muted, fontSize = 12.sp)
        (if (all) list else list.take(6)).forEach { PriceRowView(x, it) }
        if (list.size > 6) TextButton(onClick = { all = !all }) { Text(if (all) "Свернуть" else "Все ${list.size}", color = Pal.Accent) }
    }
}

package lab.printix.carcheck

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Сводка по всему рынку Израиля (реестр Минтранса), собирается раз в месяц на GitHub. */
class IsraelData(val generated: String, val total: Int, val brands: Map<String, Map<Int, Int>>,
                 val scrap: Map<String, Map<Int, Int>>, val fuel: Map<Int, Map<String, Int>>)

object Israel {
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

    private fun file(c: Context) = File(c.filesDir, "market.json")

    fun cached(c: Context): IsraelData? = try { file(c).takeIf { it.exists() }?.let { parse(JSONObject(it.readText())) } } catch (e: Exception) { null }

    suspend fun load(c: Context, force: Boolean = false): IsraelData = withContext(Dispatchers.IO) {
        val f = file(c)
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 7L * 24 * 3600 * 1000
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
        return IsraelData(j.optString("generated"), j.optInt("total_active"),
            b.keys().asSequence().filter { k -> k.all { it.code < 128 } }.associateWith { yearMap(b.getJSONObject(it)) },
            s.keys().asSequence().associateWith { yearMap(s.getJSONObject(it)) },
            f.keys().asSequence().associate { y -> y.toInt() to f.getJSONObject(y).let { o -> o.keys().asSequence().associateWith { o.getInt(it) } } })
    }
}

@Composable
fun IsraelTab() {
    val c = LocalContext.current
    var d by remember { mutableStateOf(Israel.cached(c)) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { try { d = Israel.load(c) } catch (e: Exception) { if (d == null) err = "Не удалось скачать сводку рынка. Проверь интернет." } }
    val x = d
    if (x == null) { if (err != null) Text(err!!, color = Pal.Bad) else Busy("Скачиваю сводку рынка Израиля…"); return }
    val now = java.time.LocalDate.now().year
    val last = now - 1           // последний полный год выпуска
    val years = (now - 15..last).toList()

    Card {
        Text("${x.total.sp()} машин на дорогах", color = Pal.Accent, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Весь реестр Минтранса: частные и коммерческие до 3,5 т. Сводка от ${dmy(x.generated)}, обновляется раз в месяц.",
            color = Pal.Muted, fontSize = 12.sp)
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

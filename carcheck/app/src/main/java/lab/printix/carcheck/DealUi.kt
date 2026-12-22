package lab.printix.carcheck

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ======================= карточка «Торг» =======================

@Composable
fun NegotiateCard(r: Gov.Report) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember { mutableStateOf(SavedListing.price(c, r.plate).takeIf { it > 0 }?.toString() ?: "") }
    var data by remember { mutableStateOf(Negotiate.cached(c, r)) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var showRu by remember { mutableStateOf(false) }

    fun load() {
        err = null; busy = true
        scope.launch {
            try { data = withContext(Dispatchers.IO) { Negotiate.load(c, r, asking.filter(Char::isDigit).toLongOrNull() ?: 0) } }
            catch (e: Exception) { err = e.message }
            busy = false
        }
    }

    Card {
        SectionTitle("🤝 Торг")
        OutlinedTextField(asking, { asking = it.filter(Char::isDigit).take(8) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text("Сколько просит продавец, ₪") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        if (ModelIssues.cached(c, r) == null)
            Text("Совет: сначала открой «болячки» выше — будет больше аргументов.", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        val d = data
        if (d != null && !busy) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                @Composable fun box(t: String, v: Long, col: androidx.compose.ui.graphics.Color) =
                    Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Pal.Card2).padding(horizontal = 10.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(t, color = Pal.Muted, fontSize = 11.sp)
                        Text(v.sp(), color = col, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                box("начать с", d.offer, Pal.Ok); box("цель", d.target, Pal.Accent); box("уйти, если >", d.walkAway, Pal.Bad)
            }
            Text("Аргументы", color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            d.args.forEach { Text("• $it", color = Pal.Text, fontSize = 14.sp) }
            if (d.tips.isNotBlank()) Text(d.tips, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Text("Сообщение продавцу", color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 10.dp))
            Text(d.messageHe, color = Pal.Text, fontSize = 16.sp, textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pal.Card2).padding(10.dp))
            TextButton(onClick = { showRu = !showRu }) { Text(if (showRu) "Скрыть перевод" else "Перевод на русский", color = Pal.Muted) }
            if (showRu) Text(d.messageRu, color = Pal.Muted, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { Negotiate.toWhatsApp(c, d.messageHe) }) { Text("В WhatsApp") }
                OutlinedButton(onClick = { copy(c, d.messageHe) }) { Text("Копировать", color = Pal.Text) }
            }
        }
        if (busy) Box(Modifier.padding(top = 8.dp)) { Busy("Claude готовит аргументы и сообщение…") }
        err?.let { Text("Не получилось: $it", color = Pal.Bad, fontSize = 13.sp) }
        if (!busy) Button(onClick = { load() }, enabled = Store.apiKey(c).isNotEmpty(), modifier = Modifier.padding(top = 8.dp)) {
            Text(if (d == null) "Подготовить торг" else "Пересчитать")
        }
    }
}

// ======================= экран «Сравнение» =======================

@Composable
fun CompareScreen(plates: List<String>, onOpen: (String) -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var reports by remember { mutableStateOf<List<Gov.Report>?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    var verdict by remember { mutableStateOf<Verdict?>(null) }
    var vBusy by remember { mutableStateOf(false) }
    var vErr by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(plates) {
        reports = try { kotlinx.coroutines.coroutineScope { plates.map { async { Gov.lookup(it) } }.awaitAll() } }
            catch (e: Exception) { err = "Нет связи с data.gov.il"; null }
    }

    Column(Modifier.fillMaxSize()) {
        Header("Сравнение", onBack)
        val rs = reports
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (err != null) { Text(err!!, color = Pal.Bad); return@Column }
            if (rs == null) { Busy("Загружаю машины…"); return@Column }

            // таблица: строки — параметры, столбцы — машины
            fun best(values: List<Long?>, lowIsGood: Boolean): Int? {
                val v = values.withIndex().filter { it.value != null && it.value!! > 0 }
                if (v.size < 2) return null
                return (if (lowIsGood) v.minByOrNull { it.value!! } else v.maxByOrNull { it.value!! })?.index
            }
            val asking = rs.map { SavedListing.price(c, it.plate).takeIf { p -> p > 0 } }
            val est = rs.map { Levi.reference(c, it.plate, null)?.first }
            val km = rs.map { Facts.km(it)?.toLong() }
            val hands = rs.map { Facts.hands(it).toLong().takeIf { n -> n > 0 } }
            val cost = rs.map { OwnCost.cached(c, it)?.total }
            val risk = rs.map { r -> (Facts.flags(c, r).sumOf { it.level } + SavedListing.mismatches(c, r.plate).sumOf { it.level }).toLong() }
            val year = rs.map { it.car?.optInt("shnat_yitzur")?.toLong() }

            Card {
                Row(Modifier.fillMaxWidth()) {
                    Column {
                        @Composable fun label(t: String) = Text(t, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(66.dp).height(40.dp).padding(top = 10.dp))
                        Spacer(Modifier.height(78.dp))
                        listOf("Год", "Просят", "Мехирон", "Пробег", "Рук", "В месяц", "Риск").forEach { label(it) }
                    }
                    rs.forEachIndexed { i, r ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Column(Modifier.height(78.dp).padding(horizontal = 3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(Plate.pretty(r.plate), color = androidx.compose.ui.graphics.Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false,
                                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Pal.Accent).padding(horizontal = 6.dp, vertical = 4.dp))
                                Spacer(Modifier.height(5.dp))
                                Text(Facts.title(c, r).substringBeforeLast(' '), color = Pal.Text, fontSize = 12.sp, maxLines = 2, textAlign = TextAlign.Center)
                            }
                            @Composable fun cell(t: String, good: Boolean) = Text(t, color = if (good) Pal.Ok else Pal.Text, fontSize = 13.sp, maxLines = 1,
                                fontWeight = if (good) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.height(40.dp).padding(top = 10.dp))
                            cell(year[i]?.toString() ?: "—", best(year, false) == i)
                            cell(asking[i]?.let { "${it.sp()} ₪" } ?: "—", best(asking, true) == i)
                            cell(est[i]?.let { "${it.sp()} ₪" } ?: "—", false)
                            cell(km[i]?.let { "${it.sp()} км" } ?: "—", best(km, true) == i)
                            cell(hands[i]?.toString() ?: "—", best(hands, true) == i)
                            cell(cost[i]?.let { "${it.sp()} ₪" } ?: "—", best(cost, true) == i)
                            val rv = risk[i]
                            Text(when { rv >= 4 -> "высокий"; rv >= 2 -> "средний"; Facts.unknown(r).isNotEmpty() -> "мало данных"; else -> "низкий" }, fontSize = 13.sp, maxLines = 1,
                                color = when { rv >= 4 -> Pal.Bad; rv >= 2 || Facts.unknown(r).isNotEmpty() -> Pal.Warn; else -> Pal.Ok }, fontWeight = FontWeight.SemiBold, modifier = Modifier.height(40.dp).padding(top = 10.dp))
                            TextButton(onClick = { onOpen(r.plate) }) { Text("Открыть", color = Pal.Accent) }
                        }
                    }
                }
                Text("Зелёным — лучшее значение. «Просят» и «в месяц» появятся, если проверял объявление и считал расходы.",
                    color = Pal.Muted, fontSize = 12.sp)
            }

            Card {
                SectionTitle("Вывод")
                val v = verdict
                when {
                    v != null -> {
                        rs.firstOrNull { it.plate == v.best }?.let {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Брать: ", color = Pal.Text, fontWeight = FontWeight.SemiBold); PlateBadge(it.plate, big = false)
                            }
                        }
                        Text(v.text, color = Pal.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                        rs.forEach { r -> v.perCar[r.plate]?.let { Text("${Plate.pretty(r.plate)}: $it", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)) } }
                    }
                    vBusy -> Busy("Claude сравнивает…")
                    else -> {
                        vErr?.let { Text("Не получилось: $it", color = Pal.Bad, fontSize = 13.sp) }
                        Button(onClick = {
                            vErr = null; vBusy = true
                            scope.launch {
                                try { verdict = withContext(Dispatchers.IO) { Compare.verdict(c, rs) } } catch (e: Exception) { vErr = e.message }
                                vBusy = false
                            }
                        }, enabled = Store.apiKey(c).isNotEmpty()) { Text("Какую брать?") }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

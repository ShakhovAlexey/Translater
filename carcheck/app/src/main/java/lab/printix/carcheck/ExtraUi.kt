package lab.printix.carcheck

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
        Text(text, color = Pal.Text, fontSize = 14.sp)
    }
}

@Composable
fun LevelRow(level: Int, text: String) {
    val (icon, color) = when (level) { 2 -> "⛔" to Pal.Bad; 1 -> "⚠️" to Pal.Warn; else -> "✅" to Pal.Text }
    Row(Modifier.padding(vertical = 3.dp)) {
        Text(icon, fontSize = 14.sp); Spacer(Modifier.width(8.dp))
        Text(text, color = color, fontSize = 14.sp)
    }
}

// ======================= экран «Проверить объявление» =======================

@Composable
fun ListingScreen(initialImages: List<Uri>, initialText: String, onOpenCar: (String) -> Unit, onFind: () -> Unit = {}, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var images by remember { mutableStateOf(initialImages) }
    var text by remember { mutableStateOf(initialText) }
    var plate by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var listing by remember { mutableStateOf<Listing?>(null) }
    var report by remember { mutableStateOf<Gov.Report?>(null) }
    var result by remember { mutableStateOf<List<Mismatch>?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { if (it.isNotEmpty()) images = it }

    fun runCompare(l: Listing) {
        val p = Plate.clean(plate).ifEmpty { l.plate }
        if (!Plate.valid(p)) { busy = ""; err = "Номер не нашёл в объявлении — спроси у продавца и впиши выше"; return }
        plate = p
        scope.launch {
            busy = "Сверяю с базой Минтранса…"
            try {
                val r = Gov.lookup(p); report = r
                if (r.car != null) Store.save(c, p, Facts.title(c, r))
                val res = ListingCheck.compare(c, Listing(p, l.make, l.model, l.year, l.km, l.hand, l.origin, l.color, l.price, l.gearbox, l.engine, l.claims, l.photo, l.kmTest), r)
                result = res
                SavedListing.save(c, p, l.price, res, l.claims, l.photo)
                if (l.kmTest > 0) KmStore.save(c, p, l.kmTest, "тест (по данным Yad2)")
                else if (l.km > 0) KmStore.save(c, p, l.km, "объявление (со слов продавца)")
            } catch (e: Exception) { err = "Нет связи с data.gov.il" }
            busy = ""
        }
    }

    fun start() {
        err = null; result = null
        if (Store.apiKey(c).isEmpty()) { err = "Нужен ключ Claude API (Настройки)"; return }
        scope.launch {
            busy = "Claude читает объявление…"
            val l = try { withContext(Dispatchers.IO) { ListingCheck.extract(c, images, text) } }
                catch (e: Exception) { err = e.message; busy = ""; return@launch }
            listing = l
            if (plate.isBlank()) plate = l.plate
            runCompare(l)
        }
    }

    LaunchedEffect(Unit) { if (initialImages.isNotEmpty() || initialText.isNotBlank()) start() }

    Column(Modifier.fillMaxSize()) {
        Header("Проверка объявления", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card {
                Text("Скриншоты объявления (до 5) — так надёжнее всего. Или вставь текст.", color = Pal.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(if (images.isEmpty()) "🖼  Выбрать скриншоты" else "🖼  Выбрано: ${images.size} (заменить)", color = Pal.Text)
                }
                OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 80.dp),
                    placeholder = { Text("Текст объявления (необязательно)") }, maxLines = 6)
                OutlinedTextField(plate, { plate = it.filter { ch -> ch.isDigit() || ch == '-' }.take(10) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text("Номер машины (если знаешь)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Button(onClick = { start() }, enabled = busy.isEmpty() && (images.isNotEmpty() || text.isNotBlank()),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Сверить с базой") }
            }
            TextButton(onClick = onFind) { Text("Номер закрыт или размыт? Найти по приметам", color = Pal.Accent) }
            if (busy.isNotEmpty()) Busy(busy)
            err?.let {
                Text(it, color = Pal.Bad)
                val l = listing
                if (l != null && busy.isEmpty()) Button(onClick = { err = null; runCompare(l) }, enabled = Plate.valid(plate)) { Text("Сверить с этим номером") }
            }

            val l = listing; val r = report; val res = result
            if (l != null && r != null && res != null) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { PlateBadge(plate) }
                Card {
                    SectionTitle("Итог")
                    val bad = res.count { it.level == 2 }; val warn = res.count { it.level == 1 }
                    Text(when {
                        bad > 0 -> "⛔ Есть серьёзные расхождения: $bad"
                        warn > 0 -> "⚠️ Есть вопросы к продавцу: $warn"
                        else -> "✅ Объявление сходится с базой"
                    }, color = if (bad > 0) Pal.Bad else if (warn > 0) Pal.Warn else Pal.Ok, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Spacer(Modifier.height(6.dp))
                    res.forEach { LevelRow(it.level, it.text) }
                }
                Card {
                    SectionTitle("Объявление ↔ База")
                    val car = r.car
                    @Composable fun cmp(name: String, ad: String, db: String) {
                        if (ad.isBlank() && db.isBlank()) return
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(name, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.weight(0.3f))
                            Text(ad.ifBlank { "—" }, color = Pal.Text, fontSize = 13.sp, modifier = Modifier.weight(0.35f))
                            Text(db.ifBlank { "—" }, color = Pal.Text, fontSize = 13.sp, modifier = Modifier.weight(0.35f))
                        }
                    }
                    cmp("", "объявление", "база")
                    cmp("Модель", "${l.make} ${l.model}".trim(), if (car != null) "${Facts.make(c, r)} ${Facts.s(car, "kinuy_mishari")}" else "")
                    cmp("Год", l.year.takeIf { it > 0 }?.toString() ?: "", Facts.s(car, "shnat_yitzur"))
                    cmp("Пробег", l.km.takeIf { it > 0 }?.let { "${it.sp()} км" } ?: "", Facts.km(r)?.let { "${it.sp()} км (тест ${dmy(Facts.s(car, "mivchan_acharon_dt"))})" } ?: "")
                    cmp("Рука", l.hand.takeIf { it > 0 }?.toString() ?: "", Facts.hands(r).takeIf { it > 0 }?.toString() ?: "")
                    cmp("Прошлое", mapOf("private" to "частная", "leasing" to "лизинг", "rental" to "прокат", "company" to "компания")[l.origin] ?: "",
                        r.owners.map { Ru.tr(c, it.second) }.distinct().joinToString(", "))
                    cmp("Цвет", l.color, Ru.tr(c, Facts.s(car, "tzeva_rechev")))
                    cmp("Цена", l.price.takeIf { it > 0 }?.let { "${it.sp()} ₪" } ?: "",
                        Store.find(c, plate)?.priceMid?.takeIf { it > 0 }?.let { "оценка ≈ ${it.sp()} ₪" } ?: "")
                    if (l.claims.isNotBlank()) Text("Продавец обещает: ${l.claims}", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                }
                if (r.car != null) Button(onClick = { onOpenCar(plate) }, modifier = Modifier.fillMaxWidth()) { Text("Открыть полную карточку машины") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ======================= карточка «Болячки и чек-лист» =======================

@Composable
fun IssuesCard(r: Gov.Report) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf(ModelIssues.cached(c, r)) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var checks by remember { mutableStateOf(Store.checks(c, r.plate)) }

    Card {
        SectionTitle("🩺 Болячки модели и чек-лист осмотра")
        val d = data
        when {
            d != null -> {
                if (d.summary.isNotBlank()) Text(d.summary, color = Pal.Text, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                d.issues.forEach { i ->
                    val color = when (i.severity) { 2 -> Pal.Bad; 1 -> Pal.Warn; else -> Pal.Muted }
                    Text("● ${i.title}", color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(i.detail, color = Pal.Text, fontSize = 13.sp)
                    if (i.check.isNotBlank()) Text("Проверить: ${i.check}", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 8.dp))
                }
                if (d.checklist.isNotEmpty()) {
                    Text("Чек-лист осмотра (${checks.count { it in d.checklist }}/${d.checklist.size})", color = Pal.Accent,
                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp))
                    d.checklist.forEach { item ->
                        Row(Modifier.fillMaxWidth().clickable { Store.toggleCheck(c, r.plate, item); checks = Store.checks(c, r.plate) },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(item in checks, { Store.toggleCheck(c, r.plate, item); checks = Store.checks(c, r.plate) })
                            Text(item, color = if (item in checks) Pal.Muted else Pal.Text, fontSize = 14.sp)
                        }
                    }
                }
                TextButton(onClick = { data = null; err = null
                    busy = true; scope.launch {
                        try { data = withContext(Dispatchers.IO) { ModelIssues.load(c, r) } } catch (e: Exception) { err = e.message }
                        busy = false }
                }) { Text("Обновить", color = Pal.Muted) }
            }
            busy -> Busy("Claude собирает болячки этой модели…")
            else -> {
                Text("Типичные проблемы именно этой модели, года и мотора + что проверить на осмотре.", color = Pal.Muted, fontSize = 13.sp)
                err?.let { Text("Не получилось: $it", color = Pal.Bad, fontSize = 13.sp) }
                Button(onClick = {
                    err = null; busy = true
                    scope.launch {
                        try { data = withContext(Dispatchers.IO) { ModelIssues.load(c, r) } } catch (e: Exception) { err = e.message }
                        busy = false
                    }
                }, enabled = Store.apiKey(c).isNotEmpty(), modifier = Modifier.padding(top = 8.dp)) { Text("Показать болячки и чек-лист") }
            }
        }
    }
}

// ======================= карточка «Сколько стоит в месяц» =======================

@Composable
fun CostCard(r: Gov.Report, price: Long) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf(OwnCost.cached(c, r)) }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }

    fun load() {
        err = null; busy = true
        scope.launch {
            try { data = withContext(Dispatchers.IO) { OwnCost.load(c, r, price) } } catch (e: Exception) { err = e.message }
            busy = false
        }
    }

    Card {
        SectionTitle("📊 Сколько стоит содержать в месяц")
        val d = data
        when {
            d != null -> {
                Text("≈ ${d.total.sp()} ₪ в месяц", color = Pal.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("≈ ${(d.total * 12).sp()} ₪ в год, без кредита", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
                d.lines.forEach { l ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                        Text(l.name, color = Pal.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text("${l.perMonth.sp()} ₪", color = Pal.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (l.note.isNotBlank()) Text(l.note, color = Pal.Muted, fontSize = 12.sp)
                }
                if (d.note.isNotBlank()) Text(d.note, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                Text("Считал для: ${Store.driverAge(c)} лет, стаж ${Store.experience(c)}, ${Store.kmPerYear(c).sp()} км/год (меняется в настройках). Страховка — примерно.",
                    color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                TextButton(onClick = { load() }, enabled = !busy) { Text("Пересчитать", color = Pal.Muted) }
            }
            busy -> Busy("Claude считает налог, страховку, топливо…")
            else -> {
                Text("Налог (אגרה), страховка, топливо, ТО, шины — в шекелях в месяц.", color = Pal.Muted, fontSize = 13.sp)
                err?.let { Text("Не получилось: $it", color = Pal.Bad, fontSize = 13.sp) }
                Button(onClick = { load() }, enabled = Store.apiKey(c).isNotEmpty(), modifier = Modifier.padding(top = 8.dp)) { Text("Посчитать") }
            }
        }
    }
}

// ======================= калькулятор кредита =======================

@Composable
fun LoanCard(defaultPrice: Long) {
    var price by remember(defaultPrice) { mutableStateOf(if (defaultPrice > 0) defaultPrice.toString() else "") }
    var down by remember { mutableStateOf("") }
    var rate by remember { mutableStateOf("4.9") }
    var months by remember { mutableStateOf("60") }
    var balloon by remember { mutableStateOf("0") }
    val num = { s: String -> s.replace(',', '.').replace(" ", "").toDoubleOrNull() ?: 0.0 }

    Card {
        SectionTitle("🏦 Кредит")
        @Composable fun field(label: String, v: String, set: (String) -> Unit, mod: Modifier) =
            OutlinedTextField(v, { set(it.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(9)) }, label = { Text(label, fontSize = 12.sp) },
                singleLine = true, modifier = mod, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            field("Цена ₪", price, { price = it }, Modifier.weight(1f))
            field("Первый взнос ₪", down, { down = it }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            field("% годовых", rate, { rate = it }, Modifier.weight(1f))
            field("Месяцев", months, { months = it }, Modifier.weight(1f))
            field("Шарик (בלון) ₪", balloon, { balloon = it }, Modifier.weight(1.2f))
        }
        val m = num(months).toInt()
        val pay = Loan.monthly(num(price), num(down), num(rate), m, num(balloon))
        if (pay > 0 && m > 0) {
            val total = pay * m + num(balloon) + num(down)
            Text("${pay.toLong().sp()} ₪ в месяц", color = Pal.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
            Text("Всего заплатишь ${total.toLong().sp()} ₪, переплата ${(total - num(price)).toLong().coerceAtLeast(0).sp()} ₪" +
                if (num(balloon) > 0) ". В конце — шарик ${num(balloon).toLong().sp()} ₪" else "", color = Pal.Muted, fontSize = 13.sp)
        }
        Text("Ставку и шарик бери из предложения импортёра или банка.", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

package lab.printix.carcheck

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Последний результат — чтобы «назад» из карточки не заставлял искать заново. */
private object FinderMemo { var q: FindQuery? = null; var seen = 0; var list: List<Found>? = null }

@Composable
private fun Chips(title: String, all: Collection<String>, sel: String, set: (String) -> Unit) {
    Text(title, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        all.forEach { FilterChip(sel == it, { set(if (sel == it) "" else it) }, { Text(it, fontSize = 14.sp) }) }
    }
}

@Composable
fun FinderScreen(onOpenCar: (String) -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope(); val focus = LocalFocusManager.current
    val memo = remember { FinderMemo.q ?: FindQuery() }
    var model by rememberSaveable { mutableStateOf(memo.model) }
    var year by rememberSaveable { mutableStateOf(if (memo.year > 0) "${memo.year}" else "") }
    var digits by rememberSaveable { mutableStateOf(memo.digits) }
    var km by rememberSaveable { mutableStateOf(if (memo.km > 0) "${memo.km}" else "") }
    var hand by rememberSaveable { mutableStateOf(if (memo.hand > 0) "${memo.hand}" else "") }
    var trim by rememberSaveable { mutableStateOf(memo.trim) }
    var color by rememberSaveable { mutableStateOf(memo.color) }
    var fuel by rememberSaveable { mutableStateOf(memo.fuel) }
    var origin by rememberSaveable { mutableStateOf(memo.origin) }
    var data by remember { mutableStateOf(Israel.cached(c)) }
    var pickKey by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    var list by remember { mutableStateOf(FinderMemo.list) }
    val scroll = rememberScrollState(); var formH by remember { mutableIntStateOf(0) }; var jump by remember { mutableIntStateOf(0) }
    LaunchedEffect(jump) { if (jump > 0) { kotlinx.coroutines.delay(80); scroll.animateScrollTo(formH) } }
    var seen by remember { mutableIntStateOf(FinderMemo.seen) }
    LaunchedEffect(Unit) { try { data = Israel.load(c) } catch (e: Exception) { if (data == null) err = "Не загрузился список моделей. Проверь интернет." } }
    val hits = remember(data, model) { data?.let { PlateFinder.models(it, model) }.orEmpty() }
    val chosen = hits.firstOrNull { it.fullKey == pickKey } ?: hits.firstOrNull()

    fun go() {
        focus.clearFocus(); err = null
        val m = chosen ?: run { err = "Не нашёл такую модель. Напиши латиницей, например Kia Sportage"; return }
        if (year.length != 4) { err = "Впиши год выпуска"; return }
        val p = PlateFinder.pattern(digits)
        if (p.isNotEmpty() && p.length !in 7..8) { err = "В номере 7 или 8 знаков. Вместо невидимых цифр ставь «?»"; return }
        val q = FindQuery(model, year.toInt(), p, color, fuel, km.toIntOrNull() ?: 0, hand.toIntOrNull() ?: 0, trim, origin)
        if (p.count { it != '?' } == 0 && q.km == 0) { err = "Нужны хотя бы несколько цифр номера или пробег"; return }
        busy = "Перебираю ${m.title} $year в базе Минтранса…"; list = null
        scope.launch {
            try { val r = PlateFinder.search(q, m); seen = r.first; list = r.second; FinderMemo.q = q; FinderMemo.seen = r.first; FinderMemo.list = r.second; jump++ }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { err = "База Минтранса не ответила, попробуй ещё раз" }
            busy = ""
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { im: List<Uri> ->
        if (im.isNotEmpty()) {
            if (Store.apiKey(c).isEmpty()) err = "Для чтения скриншотов нужен ключ Claude (Настройки). Можно вписать всё руками."
            else scope.launch {
                err = null; busy = "Claude читает объявление…"
                try {
                    val q = withContext(Dispatchers.IO) { PlateFinder.read(c, im) }
                    model = q.model; year = if (q.year > 0) "${q.year}" else ""; digits = q.digits; km = if (q.km > 0) "${q.km}" else ""; hand = if (q.hand > 0) "${q.hand}" else ""
                    trim = q.trim; color = q.color; fuel = q.fuel; origin = q.origin; pickKey = ""; list = null
                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = e.message }
                busy = ""
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Header("Найти номер", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(Modifier.onSizeChanged { formH = it.height }) {
                Text("Номер в объявлении закрыт или размыт? Найду машину по приметам. Чем больше заполнишь, тем точнее.", color = Pal.Muted, fontSize = 13.sp)
                OutlinedButton(onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = busy.isEmpty(), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("🖼  Заполнить со скриншотов", color = Pal.Text)
                }
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(model, { model = it; pickKey = "" }, label = { Text("Модель") }, placeholder = { Text("Kia Sportage") }, singleLine = true, modifier = Modifier.weight(1.7f))
                    OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, label = { Text("Год") }, singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                if (hits.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    hits.take(8).forEach { FilterChip(chosen?.fullKey == it.fullKey, { pickKey = it.fullKey }, { Text(it.title, fontSize = 13.sp) }) }
                }
                OutlinedTextField(digits, { digits = PlateFinder.pattern(it) }, label = { Text("Номер, вместо невидимых цифр «?»") }, placeholder = { Text("7??18802") }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), trailingIcon = { TextButton(onClick = { if (digits.length < 8) digits += "?" }) { Text("?", fontSize = 20.sp, fontWeight = FontWeight.Bold) } })
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(km, { km = it.filter(Char::isDigit).take(6) }, label = { Text("Пробег, км") }, singleLine = true, modifier = Modifier.weight(1.4f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(hand, { hand = it.filter(Char::isDigit).take(2) }, label = { Text("Рука") }, singleLine = true, modifier = Modifier.weight(0.8f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(trim, { trim = it }, label = { Text("Комплект.") }, singleLine = true, modifier = Modifier.weight(1.3f))
                }
                Chips("Цвет", PlateFinder.COLORS.keys, color) { color = it }
                Chips("Топливо", PlateFinder.FUELS.keys, fuel) { fuel = it }
                Chips("Первый владелец", listOf("лизинг", "прокат"), mapOf("leasing" to "лизинг", "rental" to "прокат")[origin] ?: "") { origin = when (it) { "лизинг" -> "leasing"; "прокат" -> "rental"; else -> "" } }
                Button(onClick = { go() }, enabled = busy.isEmpty(), modifier = Modifier.fillMaxWidth().padding(top = 10.dp).height(52.dp)) { Text("Найти машину", fontSize = 17.sp) }
            }
            if (busy.isNotEmpty()) Busy(busy)
            err?.let { Text(it, color = Pal.Bad) }
            list?.let { l ->
                val sure = FinderMemo.q?.let { PlateFinder.sure(l, it) } ?: 0
                Text(when { l.isEmpty() -> "Ничего не нашёл. Проверь модель и год."; sure == 2 -> "Скорее всего, это первая"; sure == 1 -> "Первая подходит лучше, но проверь"; else -> "Похожих несколько. Добавь пробег, руку или цифры" },
                    color = if (sure == 2) Pal.Ok else Pal.Warn, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("Просмотрено машин: ${seen.sp()}", color = Pal.Muted, fontSize = 13.sp)
                l.forEachIndexed { i, f -> Card(Modifier.clickable { onOpenCar(f.plate) }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        PlateBadge(f.plate, big = false)
                        Text(listOf(Facts.s(f.car, "ramat_gimur"), Ru.tr(c, Facts.s(f.car, "tzeva_rechev"))).filter { it.isNotEmpty() }.joinToString(" · "), color = Pal.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Text("›", color = Pal.Muted, fontSize = 22.sp)
                    }
                    Text((if (f.km > 0) "${f.km.sp()} км на тесте ${dmy(Facts.s(f.car, "mivchan_acharon_dt"))}" else "пробега в базе нет") + (if (f.hands > 0) " · рук ${f.hands}" else ""), color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                    if (f.yes.isNotEmpty()) Text("✓ " + f.yes.joinToString(", "), color = Pal.Ok, fontSize = 13.sp)
                    if (f.no.isNotEmpty()) Text("✗ " + f.no.joinToString(", "), color = Pal.Warn, fontSize = 13.sp)
                } }
                if (l.isNotEmpty()) Text("Это подбор по приметам, а не доказательство. Перед покупкой сверь номер и VIN на самой машине и в документах.", color = Pal.Muted, fontSize = 13.sp)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

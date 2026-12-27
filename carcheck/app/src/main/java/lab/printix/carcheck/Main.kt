package lab.printix.carcheck

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Pal {
    val Bg = Color(0xFF0E1621)
    val Card = Color(0xFF17212B)
    val Card2 = Color(0xFF1E2C3A)
    val Accent = Color(0xFFFFC400)   // жёлтый, как израильский номер
    val Blue = Color(0xFF5AA9FF)
    val Text = Color(0xFFE8EEF4)
    val Muted = Color(0xFF8A9BAD)
    val Line = Color(0xFF2A3A4A)
    val Edge = Color(0xFF4A5E73)     // рамки полей и выключенных переключателей
    val Ok = Color(0xFF4CD27A)
    val Warn = Color(0xFFFFB020)
    val Bad = Color(0xFFF2667A)
}

internal val scheme = darkColorScheme(
    primary = Pal.Accent, onPrimary = Color(0xFF1A1400), background = Pal.Bg, surface = Pal.Card,
    onBackground = Pal.Text, onSurface = Pal.Text, surfaceVariant = Pal.Card2, onSurfaceVariant = Pal.Muted,
    secondaryContainer = Color(0xFF3A3010), onSecondaryContainer = Pal.Accent, outline = Pal.Edge, surfaceContainerHighest = Pal.Card2
)

sealed class Screen {
    object Home : Screen()
    data class Photo(val uri: Uri) : Screen()
    data class Result(val plate: String) : Screen()
    data class Listing(val images: List<Uri>, val text: String) : Screen()
    data class Shared(val uris: List<Uri>) : Screen()
    data class Compare(val plates: List<String>) : Screen()
    data class LeviImport(val uri: Uri) : Screen()
    object Market : Screen()
    data class Model(val key: String) : Screen()
    object Settings : Screen()
    data class Mine(val plate: String) : Screen()
    object Help : Screen()
    object Find : Screen()
}

class MainActivity : ComponentActivity() {
    private val shared = mutableStateOf<Screen?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        KmStore.app = applicationContext
        Updater.check(this, quiet = true)
        MyCarWorker.schedule(this)
        handle(intent)
        setContent { CarTheme { App(shared) } }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handle(intent) }

    private fun handle(i: Intent?) {
        i?.getStringExtra("levi_plate")?.let { shared.value = Screen.Result(it); i.removeExtra("levi_plate"); return }
        i?.getStringExtra("my_car")?.let { shared.value = Screen.Mine(it); i.removeExtra("my_car"); return }
        when (i?.action) {
            Intent.ACTION_SEND -> {
                val uri = if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
                val text = i.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                shared.value = when {
                    uri != null -> Screen.Shared(listOf(uri))
                    text.isNotBlank() -> Screen.Listing(emptyList(), text)  // ссылка/текст из Yad2 → проверка объявления
                    else -> null
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= 33) i.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    else @Suppress("DEPRECATION") i.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                if (!list.isNullOrEmpty()) shared.value = Screen.Listing(list.take(5), "")
            }
        }
    }
}

@Composable
fun App(shared: MutableState<Screen?>) {
    val ctx = LocalContext.current
    // стек экранов: «назад» возвращает туда, откуда пришёл, с той же прокруткой и вкладкой
    val stack = remember { mutableStateListOf<Screen>(Screen.Home) }
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    fun key(i: Int) = "$i-${stack[i]}"
    fun push(s: Screen) { if (stack.last() != s) stack.add(s) }
    fun back() { if (stack.size > 1) { holder.removeState(key(stack.lastIndex)); stack.removeAt(stack.lastIndex) } }
    /** Заменить промежуточный экран (фото, выбор, импорт) результатом: возвращаться в него незачем. */
    fun swap(s: Screen) { back(); push(s) }
    LaunchedEffect(shared.value) { shared.value?.let { push(it); shared.value = null } }
    BackHandler(enabled = stack.size > 1) { back() }
    Surface(Modifier.fillMaxSize(), color = Pal.Bg) {
        Box(Modifier.systemBarsPadding().imePadding()) {
            holder.SaveableStateProvider(key(stack.lastIndex)) {
                when (val s = stack.last()) {
                    Screen.Home -> HomeScreen(onPhoto = { push(Screen.Photo(it)) }, onPlate = { push(Screen.Result(it)) },
                        onSettings = { push(Screen.Settings) }, onListing = { push(Screen.Listing(emptyList(), "")) },
                        onCompare = { push(Screen.Compare(it)) }, onMarket = { push(Screen.Market) }, onMine = { push(Screen.Mine(it)) }, onHelp = { push(Screen.Help) }, onFind = { push(Screen.Find) })
                    is Screen.Compare -> CompareScreen(s.plates, onOpen = { push(Screen.Result(it)) }, onBack = { back() })
                    is Screen.Listing -> ListingScreen(s.images, s.text, onOpenCar = { push(Screen.Result(it)) }, onFind = { push(Screen.Find) }, onBack = { back() })
                    is Screen.Find -> FinderScreen(onOpenCar = { push(Screen.Result(it)) }, onBack = { back() })
                    is Screen.Shared -> SharedChoice(s.uris, onPlate = { swap(Screen.Photo(s.uris[0])) },
                        onListing = { swap(Screen.Listing(s.uris, "")) }, onLevi = { swap(Screen.LeviImport(s.uris[0])) },
                        onBack = { back() })
                    Screen.Market -> MarketScreen(onOpen = { push(Screen.Result(it)) }, onBack = { back() }, onModel = { push(Screen.Model(it)) })
                    is Screen.Model -> ModelScreen(s.key, onBack = { back() })
                    is Screen.LeviImport -> LeviImportScreen(s.uri, onDone = { swap(Screen.Result(it)) }, onBack = { back() })
                    is Screen.Photo -> PhotoScreen(s.uri, onPlate = { Photos.saveOwn(ctx, s.uri, it); swap(Screen.Result(it)) }, onBack = { back() })
                    is Screen.Result -> ResultScreen(s.plate, onBack = { back() }, onMine = { push(Screen.Mine(s.plate)) })
                    is Screen.Help -> HelpScreen { back() }
                    is Screen.Mine -> MyCarScreen(s.plate, onOpen = { push(Screen.Result(s.plate)) }, onBack = { back() })
                    Screen.Settings -> SettingsScreen(onBack = { back() })
                }
            }
        }
    }
}

// ---------- общие элементы ----------

@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pal.Card).padding(16.dp), content = content)
}

@Composable
fun Header(title: String, onBack: (() -> Unit)? = null, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "Назад", tint = Pal.Text) }
        else Spacer(Modifier.width(12.dp))
        Text(title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text, modifier = Modifier.weight(1f))
        action?.invoke()
    }
}

/** Жёлтая табличка как израильский номер. */
@Composable
fun PlateBadge(plate: String, big: Boolean = true) {
    Row(Modifier.clip(RoundedCornerShape(8.dp)).background(Pal.Accent).border(2.dp, Color.Black, RoundedCornerShape(8.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.background(Color(0xFF1F4FA8)).padding(horizontal = 6.dp, vertical = if (big) 8.dp else 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text("IL", color = Color.White, fontSize = if (big) 13.sp else 9.sp, fontWeight = FontWeight.Bold)
        }
        Text(Plate.pretty(plate), color = Color.Black, fontSize = if (big) 30.sp else 17.sp, fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace, modifier = Modifier.padding(horizontal = if (big) 14.dp else 8.dp, vertical = 2.dp))
    }
}

@Composable
fun Row2(label: String, value: String) {
    if (value.isBlank()) return
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, color = Pal.Muted, fontSize = 14.sp, modifier = Modifier.weight(0.45f))
        Text(value, color = Pal.Text, fontSize = 14.sp, modifier = Modifier.weight(0.55f))
    }
}

@Composable
fun SectionTitle(t: String) {
    Text(t, color = Pal.Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp))
}

fun newPhotoUri(c: Context): Uri {
    val dir = File(c.cacheDir, "photos").apply { mkdirs() }
    dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
    val f = File(dir, "plate_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(c, "${c.packageName}.files", f)
}

fun openUrl(c: Context, url: String) {
    try { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    catch (e: Exception) { Toast.makeText(c, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show() }
}

fun copy(c: Context, text: String) {
    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("car", text))
    Toast.makeText(c, "Скопировано", Toast.LENGTH_SHORT).show()
}

// ---------- главный экран ----------

@Composable
fun HomeScreen(onPhoto: (Uri) -> Unit, onPlate: (String) -> Unit, onSettings: () -> Unit, onListing: () -> Unit, onCompare: (List<String>) -> Unit, onMarket: () -> Unit, onMine: (String) -> Unit = {}, onHelp: () -> Unit = {}, onFind: () -> Unit = {}) {
    val c = LocalContext.current
    var pending by remember { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> pending?.let { if (ok) onPhoto(it) } }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let(onPhoto) }
    var manual by rememberSaveable { mutableStateOf("") }
    var removed by remember { mutableStateOf<Pair<Store.Item, Int>?>(null) }
    var history by remember { mutableStateOf(Store.history(c)) }
    var picking by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(listOf<String>()) }

    Column(Modifier.fillMaxSize()) {
        Header("Машина по номеру", action = {
            TextButton(onClick = onMarket) { Text("📊 Рынок", color = Pal.Accent) }
            IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Настройки", tint = Pal.Muted) }
        })
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (Updater.state.value.let { it is Updater.State.Available || it is Updater.State.Downloading || it is Updater.State.Installing }) item { UpdateBanner() }
            items(MyCar.all(c), key = { "my_" + it.plate }) { MyCarHomeCard(it) { onMine(it.plate) } }
            if (Store.apiKey(c).isEmpty()) item {
                Card(Modifier.clickable { onSettings() }) {
                    Text("Нужен ключ Claude API для цены", color = Pal.Warn, fontWeight = FontWeight.SemiBold)
                    Text("Данные из баз работают и без него. Нажми, чтобы вставить ключ (тот же, что в переводчике).", color = Pal.Muted, fontSize = 13.sp)
                }
            }
            item {
                Button(onClick = { val u = newPhotoUri(c); pending = u; camera.launch(u) },
                    modifier = Modifier.fillMaxWidth().height(72.dp), shape = RoundedCornerShape(18.dp)) {
                    Text("📷  Сфотографировать номер", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(8.dp)) {
                        Text("🖼  Из галереи", fontSize = 15.sp, color = Pal.Text, maxLines = 1)
                    }
                    OutlinedButton(onClick = onListing, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(8.dp)) {
                        Text("🔎  Объявление", fontSize = 15.sp, color = Pal.Text, maxLines = 1)
                    }
                }
            }
            item {
                val go = { if (Plate.valid(manual)) onPlate(Plate.clean(manual)) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PlateInput(manual, { manual = it }, go, Modifier.weight(1f))
                    Button(onClick = go, enabled = Plate.valid(manual), shape = RoundedCornerShape(14.dp), modifier = Modifier.height(56.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Найти", fontSize = 16.sp) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onFind, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(8.dp)) {
                        Text("🧩  Найти номер", fontSize = 15.sp, color = Pal.Text, maxLines = 1)
                    }
                    OutlinedButton(onClick = onHelp, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(8.dp)) {
                        Text("🆘  На дороге", fontSize = 15.sp, color = Pal.Text, maxLines = 1)
                    }
                }
            }
            removed?.let { (item, idx) -> item {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Pal.Card2).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Удалено: ${item.title}", color = Pal.Muted, fontSize = 13.sp, maxLines = 1, modifier = Modifier.weight(1f))
                    TextButton(onClick = { Store.restore(c, item, idx); history = Store.history(c); removed = null }) { Text("Вернуть", color = Pal.Accent) }
                }
            } }
            if (history.isNotEmpty()) item {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (picking) "Выбери 2–3 машины" else "Проверенные машины", color = Pal.Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    if (history.size >= 2) TextButton(onClick = { picking = !picking; picked = emptyList() }) {
                        Text(if (picking) "Отмена" else "⚖️ Сравнить", color = Pal.Accent)
                    }
                }
                if (picking && picked.size >= 2) Button(onClick = { onCompare(picked) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Сравнить выбранные (${picked.size})")
                }
            }
            items(history, key = { it.plate }) { h ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (h.plate in picked) Pal.Card2 else Pal.Card)
                    .clickable {
                        if (!picking) onPlate(h.plate)
                        else picked = if (h.plate in picked) picked - h.plate else if (picked.size < 3) picked + h.plate else picked
                    }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (picking) Checkbox(h.plate in picked, null)
                    FileImage(Photos.known(c, h.plate), Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(10.dp)), 200)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(h.title, color = Pal.Text, fontSize = 15.sp, maxLines = 1)
                        Text(Plate.pretty(h.plate), color = Pal.Muted, fontSize = 12.sp)
                        val price = if (h.priceMid > 0) "≈ ${h.priceMid.sp()} ₪" else ""
                        val date = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(h.time))
                        Text(listOf(price, date).filter { it.isNotEmpty() }.joinToString(" · "), color = Pal.Muted, fontSize = 13.sp)
                    }
                    Scoring.cached(c, h.plate)?.let { sc ->
                        Text("$sc", color = Scoring.color(sc), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                    if (picking) Spacer(Modifier.width(4.dp)) else IconButton(onClick = { removed = h to history.indexOf(h); Store.remove(c, h.plate); history = Store.history(c) }) {
                        Icon(Icons.Filled.Delete, "Удалить", tint = Pal.Muted)
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

@Composable
fun UpdateBanner() {
    val c = LocalContext.current
    when (val s = Updater.state.value) {
        is Updater.State.Available -> Card(Modifier.clickable { Updater.install(c, s.info) }) {
            Text("Есть обновление: ${s.info.name}", color = Pal.Accent, fontWeight = FontWeight.SemiBold)
            Text("Нажми, чтобы установить", color = Pal.Muted, fontSize = 13.sp)
        }
        is Updater.State.Downloading -> Card { Text("Скачиваю обновление… ${s.percent}%", color = Pal.Text) }
        is Updater.State.Installing -> Card { Text("Устанавливаю…", color = Pal.Text) }
        else -> {}
    }
}

// ---------- распознавание фото ----------

@Composable
fun PhotoScreen(uri: Uri, onPlate: (String) -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    var status by remember { mutableStateOf("Ищу номер на фото…") }
    var found by remember { mutableStateOf<List<String>?>(null) }
    var manual by remember { mutableStateOf("") }

    LaunchedEffect(uri) {
        var list = Ocr.plates(c, uri)
        if (list.isEmpty() && Store.apiKey(c).isNotEmpty()) {
            status = "На телефоне не нашёл, спрашиваю Claude…"
            list = try { withContext(Dispatchers.IO) { Ai.plateFromPhoto(c, uri) } } catch (e: Exception) { emptyList() }
        }
        if (list.size == 1) onPlate(list[0]) else found = list
    }

    Column(Modifier.fillMaxSize()) {
        Header("Номер с фото", onBack)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val f = found
            if (f == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp))
                    Text(status, color = Pal.Text)
                }
            } else {
                if (f.isEmpty()) Text("Номер не распознан. Попробуй сфотографировать ближе и ровнее, или введи вручную.", color = Pal.Warn)
                else {
                    Text("Нашёл несколько номеров — выбери нужный:", color = Pal.Text)
                    f.forEach { p -> Box(Modifier.clickable { onPlate(p) }) { PlateBadge(p) } }
                }
                Card {
                    Text("Ввести вручную", color = Pal.Muted, fontSize = 13.sp)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(manual, { manual = it.filter { ch -> ch.isDigit() || ch == '-' }.take(10) }, singleLine = true,
                            modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { onPlate(Plate.clean(manual)) }, enabled = Plate.valid(manual)) { Text("Проверить") }
                    }
                }
            }
        }
    }
}

// ---------- карточка машины ----------

@Composable
fun ResultScreen(plate: String, onBack: () -> Unit, onMine: () -> Unit = {}) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf(Gov.recent(plate)) }
    var error by remember { mutableStateOf<String?>(null) }
    var trTick by remember { mutableIntStateOf(0) }
    var price by remember { mutableStateOf<Ai.Price?>(null) }
    var priceBusy by remember { mutableStateOf(false) }
    var priceErr by remember { mutableStateOf<String?>(null) }
    val cached = remember { Store.find(c, plate) }
    var attempt by remember { mutableIntStateOf(0) }

    fun loadPrice(r: Gov.Report) {
        if (priceBusy) return
        priceBusy = true; priceErr = null
        scope.launch {
            try {
                val p = withContext(Dispatchers.IO) { Ai.price(c, r) }
                price = p; Store.save(c, plate, Facts.title(c, r), p)
            } catch (e: Exception) { priceErr = e.message ?: "ошибка" }
            priceBusy = false
        }
    }

    LaunchedEffect(plate, attempt) {
        error = null
        val r = try { Gov.lookup(plate) } catch (e: Exception) { error = "Нет связи с базой Минтранса (data.gov.il). Проверь интернет."; return@LaunchedEffect }
        report = r
        if (r.car != null) Store.save(c, plate, Facts.title(c, r))
        // перевод слов, которых нет в словаре
        if (Store.apiKey(c).isNotEmpty() && r.car != null) {
            val vals = listOf(r.car, r.model).flatMap { j -> j?.keys()?.asSequence()?.map { j.optString(it) }?.toList() ?: emptyList() } +
                r.owners.map { it.second } + listOf(Facts.s(r.history, "mkoriut_nm"))
            val miss = Ru.missing(c, vals.filter { Ru.hasHebrew(it) && it.length < 60 })
            if (miss.isNotEmpty()) try {
                Ru.remember(c, withContext(Dispatchers.IO) { Ai.translate(c, miss) }); trTick++
            } catch (_: Exception) {}
        }
        // оценки до 21.12.2026 считались без цены Леви — пересчитать; и пересчитать, если цена Леви появилась позже оценки
        val leviT = Levi.get(c, plate)?.time ?: 0L
        val fresh = cached != null && cached.priceMid > 0 && System.currentTimeMillis() - cached.priceTime < 7L * 24 * 3600 * 1000 &&
            cached.priceTime > 1797850800000L && cached.priceTime > leviT
        if (fresh) price = Ai.Price(cached!!.priceLow, cached.priceHigh, cached.priceMid, cached.note, emptyList())
        else if (r.car != null && Store.apiKey(c).isNotEmpty() && Store.autoPrice(c)) loadPrice(r)
    }

    Column(Modifier.fillMaxSize()) {
        val mineVer = MyCar.version.intValue
        val mine = remember(mineVer) { MyCar.get(c, plate) != null }
        Header("Проверка", onBack, action = {
            val rr = report
            if (rr?.car != null) TextButton(onClick = { if (!mine) MyCar.add(c, rr); onMine() }) {
                Text(if (mine) "🔔 Моя машина" else "Это моя машина", color = Pal.Accent)
            }
        })
        val r = report
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (error != null || report == null) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { PlateBadge(plate) }
            if (error != null) {
                Text(error!!, color = Pal.Bad)
                Button(onClick = { attempt++ }) { Text("Повторить") }
                return@Column
            }
            if (r == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp))
                    Text("Ищу в базах Минтранса…", color = Pal.Text)
                }
                return@Column
            }
            key(trTick) { CarDetails(r, price, priceBusy, priceErr, onMine = onMine, onPrice = { loadPrice(r) }) }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
fun CarDetails(r: Gov.Report, price: Ai.Price?, busy: Boolean, priceErr: String?, onMine: () -> Unit = {}, onPrice: () -> Unit) {
    val c = LocalContext.current
    val car = r.car
    val s = { k: String -> Facts.s(car, k) }
    val m = { k: String -> Facts.s(r.model, k) }
    val tr = { v: String -> Ru.tr(c, v) }

    val mine = MyCar.get(c, r.plate)
    val score = remember(r, price, Levi.version.intValue, KmStore.version.intValue, MyCar.version.intValue) { Scoring.of(c, r, price) }
    LaunchedEffect(r.plate, price, Levi.version.intValue, KmStore.version.intValue) {
        kotlinx.coroutines.delay(1500) // дать спросу/цене подгрузиться
        Market.record(c, r, price)
    }
    Hero(r, if (mine == null) score else null, price) // своей машине оценка «брать или нет» не нужна
    if (mine != null) MyTodo(r, mine, onMine)

    val fl = Facts.flags(c, r)
    val nBad = fl.count { it.level == 2 }; val nWarn = fl.count { it.level == 1 }
    Section("⚠️", "На что обратить внимание",
        badge = if (nBad + nWarn > 0) "${nBad + nWarn}" else if (Facts.unknown(r).isNotEmpty()) "мало данных" else "чисто",
        badgeColor = if (nBad > 0) Pal.Bad else if (nWarn > 0 || Facts.unknown(r).isNotEmpty()) Pal.Warn else Pal.Ok,
        startOpen = false) {
        // Флаги
        Card {
            Facts.flags(c, r).forEach { f ->
                val (icon, color) = when (f.level) { 2 -> "⛔" to Pal.Bad; 1 -> "⚠️" to Pal.Warn; else -> "ℹ️" to Pal.Muted }
                Row(Modifier.padding(vertical = 3.dp)) {
                    Text(icon, fontSize = 14.sp); Spacer(Modifier.width(8.dp))
                    Text(f.text, color = if (f.level == 0) Pal.Text else color, fontSize = 14.sp)
                }
            }
        }
        // Отзывные кампании
        if (r.recalls.isNotEmpty()) Card {
            SectionTitle("🔧 Не выполненные отзывные кампании")
            r.recalls.forEach { rc ->
                Text("• ${tr(rc.optString("SUG_TAKALA"))} (${dmy(rc.optString("TAARICH_PTICHA"))})", color = Pal.Text, fontSize = 14.sp)
                Text(rc.optString("TEUR_TAKALA"), color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp, bottom = 6.dp))
            }
            Text("Бесплатно чинится у импортёра. Описание на иврите.", color = Pal.Muted, fontSize = 12.sp)
        }

    }
    if (car == null) return

    @Suppress("UNUSED_VARIABLE") val lv = Levi.version.intValue
    Section("💰", if (mine == null) "Цена и торг" else "Цена", badge = Levi.reference(c, r.plate, price)?.let { (v, src) -> (if (src == "Леви Ицхак") "Л.И. " else "≈ ") + "${v.sp()} ₪" } ?: "") {
        PriceScale(r, price)
        LeviCard(r)
        // Цена
        if (car != null) Card {
            when {
                price != null -> {
                    Text("≈ ${price.mid.sp()} ₪", color = Pal.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    Text("вилка ${price.low.sp()} – ${price.high.sp()} ₪", color = Pal.Text, fontSize = 15.sp)
                    Levi.get(c, r.plate)?.takeIf { it.price > 0 }?.let { lv ->
                        val d = (price.mid - lv.price) * 100.0 / lv.price
                        if (kotlin.math.abs(d) > 20) Text("⚠️ Оценка ИИ на ${"%.0f".format(kotlin.math.abs(d))}% ${if (d < 0) "ниже" else "выше"} Леви Ицхака" +
                            (if (lv.base == lv.price) " (базовая цена). Нажми «Обновить» у Леви — он пересчитает с пробегом и руками; на его цену и ориентируйся." else ". Ориентируйся на Леви."),
                            color = Pal.Warn, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (price.note.isNotBlank()) Text(price.note, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
                    if (price.sources.isNotEmpty()) Text("Смотрел: " + price.sources.joinToString(", "), color = Pal.Muted, fontSize = 12.sp)
                    Text("Оценка ИИ, ориентир — проверь в мехироне.", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
                busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp); Spacer(Modifier.width(10.dp))
                    Text("Claude оценивает цену по рынку (до минуты)…", color = Pal.Text, fontSize = 14.sp)
                }
                priceErr != null -> Text("Не получилось: $priceErr", color = Pal.Bad, fontSize = 14.sp)
                Store.apiKey(c).isEmpty() -> Text("Вставь ключ Claude API в настройках, чтобы получить оценку.", color = Pal.Muted, fontSize = 14.sp)
            }
            Facts.newPrice(r)?.let { (lo, hi) ->
                val imp = r.prices.firstOrNull()?.optString("shem_yevuan")?.let { tr(it) } ?: ""
                Row2("Цена новой (${s("shnat_yitzur")})", if (lo == hi) "${lo.sp()} ₪" else "${lo.sp()} – ${hi.sp()} ₪")
                Row2("Импортёр", imp)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!busy && Store.apiKey(c).isNotEmpty())
                    OutlinedButton(onClick = onPrice) { Text(if (price == null) "Оценить" else "Обновить", color = Pal.Text) }
                Button(onClick = {
                    copy(c, listOf(Facts.make(c, r), s("kinuy_mishari"), s("shnat_yitzur"), s("ramat_gimur")).filter { it.isNotEmpty() }.joinToString(" "))
                    openUrl(c, "https://www.yad2.co.il/price-list")
                }) { Text("Мехирон Yad2") }
            }
            Text("Кнопка копирует модель и открывает мехирон — вставь в поиск.", color = Pal.Muted, fontSize = 12.sp)
        }

        if (mine == null) NegotiateCard(r)
    }
    Section("🚗", "Машина и оснащение", badge = Facts.s(car, "ramat_gimur").let { tr(it) }) {
        // Основное
        Card {
            SectionTitle("🚗 Машина")
            Row2("Марка", Facts.make(c, r))
            Row2("Страна сборки", Facts.country(c, r))
            Row2("Модель", listOf(s("kinuy_mishari"), s("degem_nm")).filter { it.isNotEmpty() }.distinct().joinToString(" · "))
            Row2("Комплектация", tr(s("ramat_gimur")))
            Row2("Год выпуска", s("shnat_yitzur"))
            SafetyNote(r)
            Row2("На дороге с", dmy(Facts.s(r.history, "rishum_rishon_dt")).ifEmpty { s("moed_aliya_lakvish") })
            Row2("Цвет", tr(s("tzeva_rechev")))
            Row2("Кузов", tr(m("merkav")))
            Row2("Владение сейчас", tr(s("baalut")))
            Row2("VIN", s("misgeret").ifEmpty { s("shilda") })
        }

        // Двигатель и оснащение
        if (r.model != null || s("sug_delek_nm").isNotEmpty()) Card {
            SectionTitle("⚙️ Двигатель и оснащение")
            Row2("Топливо", tr(s("sug_delek_nm").ifEmpty { m("delek_nm") }))
            Row2("Объём", m("nefah_manoa").ifEmpty { s("nefach_manoa") }.let { if (it.isNotEmpty() && it != "0") "$it см³" else "" })
            Row2("Мощность", m("koah_sus").let { if (it.isNotEmpty() && it != "0") "$it л.с." else "" })
            Row2("Двигатель", s("degem_manoa"))
            Row2("Коробка", when (r.model?.optInt("automatic_ind", -1)) { 1 -> "автомат"; 0 -> "механика"; else -> "" })
            Row2("Привод", tr(m("hanaa_nm")).takeIf { it != "неизвестно" } ?: "")
            Row2("Двери / места", listOf(m("mispar_dlatot"), m("mispar_moshavim")).filter { it.isNotEmpty() && it != "0" }.joinToString(" / "))
            Row2("Подушек безопасности", m("mispar_kariot_avir").takeIf { it != "0" } ?: "")
            Row2("Уровень безопасности", r.model?.optInt("ramat_eivzur_betihuty", -1)?.takeIf { it >= 0 }?.let { "$it из 8" }
                ?: car.optInt("ramat_eivzur_betihuty", -1).takeIf { it > 0 }?.let { "$it из 8" } ?: "")
            Row2("Группа загрязнения", (r.model?.optInt("kvutzat_zihum") ?: car.optInt("kvutzat_zihum")).takeIf { it > 0 }?.let { "$it из 15" } ?: "")
        }

        r.model?.let { EquipmentCard(it) }
        // Владельцы
        Card {
            SectionTitle("👥 История владельцев")
            if (r.owners.isEmpty() && Facts.hands(r) > 0) Row2("Рук (вписал сам)", "${Facts.hands(r)}")
            else if (r.owners.isEmpty()) Text("Нет данных (база есть только для частных машин с 2017 года)", color = Pal.Muted, fontSize = 14.sp)
            else {
                Text("Рук: ${Facts.hands(r)}", color = Pal.Text, fontWeight = FontWeight.SemiBold)
                var n = 0
                Facts.ownerPeriods(r).forEach { (date, type) ->
                    if (type == "סוחר") Row2("    с $date", "перекупщик") else { n++; Row2("$n. с $date", tr(type)) }
                }
                if (Facts.dealers(r) > 0) Text("Перекупщик рукой не считается: машина у него стоит на продаже.", color = Pal.Muted, fontSize = 12.sp)
            }
        }

    }
    Section("🛠", "Пробег, тест, лицензия", badge = Facts.km(r)?.let { "${(it / 1000)} т.км" } ?: "") {
        // Пробег и тест
        Card {
            KmStore.version.intValue
            val fresh = Facts.noTestYet(r)
            Row2("Пробег", Facts.km(r)?.let { "${it.sp()} км" } ?: if (fresh) "техосмотра ещё не было" else "нет данных")
            Facts.kmSource(r)?.let { Text("источник: $it", color = Pal.Muted, fontSize = 12.sp) }
            if (mine != null) OwnData(r.plate, askHands = r.owners.isEmpty())
            else if ((r.history?.optInt("kilometer_test_aharon") ?: 0) <= 0) KmInput(r.plate, fresh)
            Facts.kmPerYear(r)?.let { Row2("В среднем за год", "${it.toInt().sp()} км") }
            ModelMarketNote(r, Facts.kmPerYear(r)?.toInt())
            KmHistoryBlock(r)
            Row2("Последний тест", if (fresh) "ещё не было (регистрация ${dmy(s("mivchan_acharon_dt"))})" else dmy(s("mivchan_acharon_dt")))
            Row2("Лицензия (רישיון) до", dmy(s("tokef_dt")))
            Fees.of(r)?.let { f ->
                Row2("Лицензия в год (אגרה)", "${f.annual.sp()} ₪ + радио ${Fees.RADIO} ₪ = ${f.total.sp()} ₪")
                Text("Группа ${f.group}, выпуск ${f.year} — ${Fees.SOURCE}" + if (f.outdated) ". Таблица могла обновиться 1 апреля." else "",
                    color = Pal.Muted, fontSize = 12.sp)
            }
            Row2("Шины", listOf(s("zmig_kidmi"), s("zmig_ahori")).filter { it.isNotEmpty() }.distinct().joinToString(" / "))
            Row2("Фаркоп", tr(Facts.s(r.extra, "grira_nm")))
        }

    }
    Section("📈", "Спрос на модель", badge = Demand.cached(c, r)?.let { "${it.onRoad.sp()} на дорогах" } ?: "") { DemandCard(r); ModelSurvivalNote(r) }
    Section("🩺", "Болячки и осмотр", badge = ModelIssues.cached(c, r)?.let { "${it.issues.size}" } ?: "") { IssuesCard(r); CarRecallsCard(r) }
    Section("📊", "Расходы и кредит", badge = OwnCost.cached(c, r)?.let { "${it.total.sp()} ₪/мес" } ?: "") {
        CostCard(r, price?.mid ?: 0)
        LoanCard(price?.mid ?: 0)
    }

    Text("Источник: открытые базы Минтранса (data.gov.il). Данных о владельце там нет.", color = Pal.Muted, fontSize = 12.sp,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
}

// ---------- настройки ----------

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(Store.apiKey(c)) }
    var keyStatus by remember { mutableStateOf("") }
    var auto by remember { mutableStateOf(Store.autoPrice(c)) }

    Column(Modifier.fillMaxSize()) {
        Header("Настройки", onBack)
        Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card {
                SectionTitle("Ключ Claude API")
                Text("Нужен для оценки цены и перевода. Тот же ключ, что в переводчике WhatsApp (sk-ant-…).", color = Pal.Muted, fontSize = 13.sp)
                OutlinedTextField(key, { key = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    visualTransformation = PasswordVisualTransformation(), placeholder = { Text("sk-ant-…") })
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = {
                        Store.setApiKey(c, key); keyStatus = "Проверяю…"
                        scope.launch {
                            keyStatus = try { withContext(Dispatchers.IO) { Ai.check(c) }; "✅ Ключ работает" } catch (e: Exception) { "❌ ${e.message}" }
                        }
                    }) { Text("Сохранить и проверить") }
                }
                if (keyStatus.isNotEmpty()) Text(keyStatus, color = Pal.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
            }
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Оценивать цену сразу", color = Pal.Text)
                        Text("Иначе — по кнопке «Оценить». Один запрос стоит несколько центов.", color = Pal.Muted, fontSize = 13.sp)
                    }
                    Switch(auto, { auto = it; Store.setAutoPrice(c, it) })
                }
            }
            Card {
                SectionTitle("Для расчёта стоимости")
                var km by remember { mutableStateOf(Store.kmPerYear(c).toString()) }
                var age by remember { mutableStateOf(Store.driverAge(c).toString()) }
                var exp by remember { mutableStateOf(Store.experience(c).toString()) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(km, { km = it.filter(Char::isDigit).take(6); km.toIntOrNull()?.let { v -> Store.setKmPerYear(c, v) } },
                        label = { Text("Км в год", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.weight(1.2f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(age, { age = it.filter(Char::isDigit).take(2); age.toIntOrNull()?.let { v -> Store.setDriverAge(c, v) } },
                        label = { Text("Возраст", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(exp, { exp = it.filter(Char::isDigit).take(2); exp.toIntOrNull()?.let { v -> Store.setExperience(c, v) } },
                        label = { Text("Стаж", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            }
            Card {
                SectionTitle("Автоматизация Леви Ицхака")
                Text(if (LeviService.enabled(c)) "Включена ✅" else "Выключена — включается в карточке машины", color = Pal.Muted, fontSize = 14.sp)
                val dump = java.io.File(c.filesDir, "levi_dump.txt")
                if (dump.exists()) TextButton(onClick = {
                    val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, "Отчёт автоматизации Леви Ицхака:\n" + dump.readText().takeLast(20_000))
                    c.startActivity(Intent.createChooser(i, "Отправить отчёт").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Text("Отправить отчёт для Claude", color = Pal.Accent) }
            }
            Card {
                SectionTitle("Версия ${Updater.currentName(c)}")
                val st = Updater.state.value
                Text(when (st) {
                    is Updater.State.Checking -> "Проверяю обновления…"
                    is Updater.State.UpToDate -> "Последняя версия ✅"
                    is Updater.State.Available -> "Доступна: ${st.info.name}"
                    is Updater.State.Downloading -> "Скачиваю… ${st.percent}%"
                    is Updater.State.Installing -> "Устанавливаю…"
                    is Updater.State.Error -> "Ошибка: ${st.msg}"
                    else -> ""
                }, color = Pal.Muted, fontSize = 14.sp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { Updater.check(c) }) { Text("Проверить", color = Pal.Text) }
                    if (st is Updater.State.Available) Button(onClick = { Updater.install(c, st.info) }) { Text("Обновить") }
                }
            }
        }
    }
}

// ---------- поделились картинкой: номер или объявление? ----------

@Composable
fun SharedChoice(uris: List<Uri>, onPlate: () -> Unit, onListing: () -> Unit, onLevi: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Header("Что на картинке?", onBack)
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = onPlate, modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(18.dp)) {
                Text("📷  Номер машины", fontSize = 18.sp)
            }
            OutlinedButton(onClick = onListing, modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(18.dp)) {
                Text("🔎  Скриншот объявления", fontSize = 18.sp, color = Pal.Text)
            }
            OutlinedButton(onClick = onLevi, modifier = Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(18.dp)) {
                Text("💰  Цена Леви Ицхака", fontSize = 18.sp, color = Pal.Text)
            }
        }
    }
}

/** Пункты оснащения из базы моделей Минтранса (поле → название). */
private val equipment = listOf(
    "Комфорт" to listOf(
        "mazgan_ind" to "кондиционер", "halon_bagg_ind" to "люк", "galgaley_sagsoget_kala_ind" to "литые диски",
        "hege_koah_ind" to "усилитель руля", "matzlemat_reverse_ind" to "камера заднего вида",
        "teura_automatit_benesiya_kadima_ind" to "автовключение фар", "shlita_automatit_beorot_gvohim_ind" to "авто-дальний свет",
    ),
    "Безопасность" to listOf(
        "abs_ind" to "ABS", "bakarat_yatzivut_ind" to "стабилизация (ESP)", "maarechet_ezer_labalam_ind" to "помощь при торможении",
        "hayshaney_lahatz_avir_batzmigim_ind" to "датчики давления в шинах", "hayshaney_hagorot_ind" to "датчики ремней",
    ),
    "Помощники водителю" to listOf(
        "bakarat_shyut_adaptivit_ind" to "адаптивный круиз", "bakarat_stiya_menativ_ind" to "удержание в полосе",
        "nitur_merhak_milfanim_ind" to "контроль дистанции", "zihuy_matzav_hitkarvut_mesukenet_ind" to "предупреждение о столкновении",
        "zihuy_holchey_regel_ind" to "распознавание пешеходов", "zihuy_beshetah_nistar_ind" to "контроль слепых зон",
        "zihuy_tamrurey_tnua_ind" to "распознавание знаков", "blima_otomatit_nesia_leahor" to "автотормоз задним ходом",
        "blimat_hirum_lifnei_holhei_regel_ofanaim" to "автотормоз перед пешеходом/велосипедом",
        "zihuy_rechev_do_galgali" to "распознавание мотоциклов", "bakarat_mehirut_isa" to "ограничитель скорости (ISA)",
    ),
)

@Composable
fun EquipmentCard(m: org.json.JSONObject) {
    // значение: 1 — есть, 0 — нет, пусто — нет данных
    fun has(k: String): Boolean? {
        if (!m.has(k) || m.isNull(k)) return null
        return when (m.optString(k).trim()) { "1", "1.0", "true" -> true; "0", "0.0", "false" -> false; "" -> null; else -> m.optInt(k, 0) > 0 }
    }
    val all = equipment.flatMap { it.second }
    val yes = all.count { has(it.first) == true }
    val known = all.count { has(it.first) != null }
    if (known == 0) return
    Card {
        SectionTitle("🧰 Оснащение: есть $yes из $known")
        val windows = m.optInt("mispar_halonot_hashmal", 0)
        if (windows > 0) Row2("Электростеклоподъёмники", "$windows")
        equipment.forEach { (group, items) ->
            val known2 = items.filter { has(it.first) != null }
            if (known2.isEmpty()) return@forEach
            Text(group, color = Pal.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
            known2.sortedByDescending { has(it.first) == true }.forEach { (k, name) ->
                val on = has(k) == true
                Row(Modifier.padding(vertical = 2.dp)) {
                    Text(if (on) "✓" else "✗", color = if (on) Pal.Ok else Pal.Bad, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(22.dp))
                    Text(name, color = if (on) Pal.Text else Pal.Muted, fontSize = 14.sp)
                }
            }
        }
        Text("По данным Минтранса для этой комплектации. Допы, поставленные потом, тут не видны.", color = Pal.Muted, fontSize = 12.sp,
            modifier = Modifier.padding(top = 6.dp))
    }
}

// ---------- новые элементы: фото, оценка, сворачиваемые разделы ----------

@Composable
fun FileImage(file: java.io.File?, modifier: Modifier, maxSide: Int = 1000) {
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, file?.path, file?.lastModified()) {
        value = withContext(Dispatchers.IO) { file?.let { Photos.decode(it, maxSide)?.asImageBitmap() } }
    }
    Box(modifier.background(Pal.Card2), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) androidx.compose.foundation.Image(b, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Text("🚗", fontSize = 22.sp)
    }
}

@Composable
fun Hero(r: Gov.Report, score: Score?, price: Ai.Price?) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var photo by remember(r.plate) { mutableStateOf(Photos.known(c, r.plate)) }
    LaunchedEffect(r.plate) { if (photo == null) photo = Photos.get(c, r) }
    val own = photo?.name?.startsWith("own_") == true
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { withContext(Dispatchers.IO) { Photos.saveOwnNow(c, uri, r.plate) }?.let { photo = null; photo = it } }
    }
    Box(Modifier.fillMaxWidth().height(if (photo != null) 210.dp else 116.dp).clip(RoundedCornerShape(20.dp))
        .clickable { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
        FileImage(photo, Modifier.fillMaxSize(), 1200)
        if (photo == null) Text("нажми, чтобы добавить фото", color = Pal.Muted, fontSize = 12.sp,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp))
        Box(Modifier.align(Alignment.BottomStart).padding(10.dp)) { PlateBadge(r.plate, big = false) }
        if (photo != null && !own && photo?.name?.startsWith("mdl") == true)
            Text(if (Photos.isApprox(photo)) "фото модели, поколение может отличаться" else "фото модели ${r.car?.optInt("shnat_yitzur") ?: ""}", color = Color.White, fontSize = 11.sp,
                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(6.dp)).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp))
    }
    val car = r.car
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        if (score != null) {
            ScoreRing(score.value, score.color)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(Facts.title(c, r), color = Pal.Text, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            if (car != null) Text(listOf(Ru.tr(c, Facts.s(car, "ramat_gimur")), Ru.tr(c, Facts.s(car, "tzeva_rechev")), Ru.tr(c, Facts.s(car, "sug_delek_nm")),
                when (r.model?.optInt("automatic_ind", -1)) { 1 -> "автомат"; 0 -> "механика"; else -> "" }).filter { it.isNotBlank() }.joinToString(" · "),
                color = Pal.Muted, fontSize = 13.sp)
            if (score != null) Text(score.verdict, color = score.color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    if (car != null) KeyTiles(r, price)
    if (score != null && (score.pros.isNotEmpty() || score.cons.isNotEmpty() || score.unknown.isNotEmpty())) Card {
        @Composable fun line(sign: String, t: String, col: Color) = Row(Modifier.padding(vertical = 3.dp)) {
            Text(sign, color = col, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(20.dp))
            Text(t, color = col, fontSize = 14.sp)
        }
        score.pros.forEach { line("+", it, Pal.Ok) }
        score.cons.forEach { line("–", it, Pal.Bad) }
        if (score.unknown.isNotEmpty()) line("?", "Неизвестно: ${score.unknown.joinToString(", ")}", Pal.Warn)
    }
}

@Composable
fun ScoreRing(v: Int, color: Color) {
    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val st = androidx.compose.ui.graphics.drawscope.Stroke(width = 7.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            drawArc(Pal.Card2, 0f, 360f, false, style = st)
            drawArc(color, -90f, 360f * v / 100f, false, style = st)
        }
        Text("$v", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Section(icon: String, title: String, badge: String = "", badgeColor: Color = Pal.Muted, startOpen: Boolean = false,
            content: @Composable ColumnScope.() -> Unit) {
    var open by androidx.compose.runtime.saveable.rememberSaveable(title) { mutableStateOf(startOpen) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (open) Pal.Card2 else Pal.Card)
            .clickable { open = !open }.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(icon, fontSize = 18.sp); Spacer(Modifier.width(10.dp))
            Text(title, color = Pal.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (badge.isNotBlank()) Text(badge, color = badgeColor, fontSize = 13.sp, maxLines = 1, modifier = Modifier.padding(end = 8.dp))
            Text(if (open) "▴" else "▾", color = Pal.Muted, fontSize = 16.sp)
        }
        if (open) content()
    }
}

/** Пробега нет в базе Минтранса — фото одометра или ввод вручную. */
@Composable
fun KmInput(plate: String, fresh: Boolean = false) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var manual by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    var pending by remember { mutableStateOf<Uri?>(null) }
    fun read(u: Uri) {
        busy = true; err = null
        scope.launch {
            try { val km = withContext(Dispatchers.IO) { KmStore.fromPhoto(c, u) }; KmStore.save(c, plate, km, "фото одометра", force = true) }
            catch (e: Exception) { err = e.message }
            busy = false
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> pending?.let { if (ok) read(it) } }
    Text(if (fresh) "Машина новая и ещё не проходила техосмотр — пробег в базу Минтранса попадёт только после первого теста. Спроси продавца или сфоткай одометр."
         else "В открытой базе Минтранса пробег есть только у машин, вышедших на дорогу с 2017 года.",
        color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        OutlinedButton(onClick = { val u = newPhotoUri(c); pending = u; camera.launch(u) }, enabled = !busy && Store.apiKey(c).isNotEmpty()) {
            Text("📷 Фото одометра", color = Pal.Text)
        }
        OutlinedTextField(manual, { manual = it.filter(Char::isDigit).take(7) }, singleLine = true, modifier = Modifier.weight(1f),
            label = { Text("км") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        TextButton(onClick = { manual.toIntOrNull()?.let { KmStore.save(c, plate, it, "вручную", force = true); manual = "" } }) { Text("OK") }
    }
    if (busy) Busy("Читаю одометр…")
    err?.let { Text(it, color = Pal.Bad, fontSize = 13.sp) }
}

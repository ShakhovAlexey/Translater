package lab.printix.drive

import android.annotation.SuppressLint
import android.location.LocationManager
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private val dayFmt = SimpleDateFormat("d MMM, HH:mm", Locale("ru"))
private val timeFmt = SimpleDateFormat("HH:mm", Locale("ru"))

// ================= Главная =================

@Composable
fun HomeScreen(go: (Screen) -> Unit) {
    val c = LocalContext.current
    val mode = Live.mode.value
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        TopBar("Лига водителей") {
            TextButton({ go(Screen.Settings) }) { Text("⚙", fontSize = 24.sp, color = Ink) }
        }
        if (mode == Live.Mode.DRIVING) {
            DriveCard()
        } else {
            WeekCard()
            Spacer(Modifier.height(12.dp))
            Card2 {
                Text(if (mode == Live.Mode.WAITING) "🟢 Жду поездку" else "⚪ Запись выключена",
                    fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.height(4.dp))
                Text(if (mode == Live.Mode.WAITING) "Как только поедешь быстрее 15 км/ч, запись начнётся сама."
                     else "Включи автостарт или начни поездку вручную.", color = Muted, fontSize = 14.sp)
                if (!PhoneUse.hasAccess(c)) {
                    Spacer(Modifier.height(6.dp))
                    Text("⚠ Телефон в руках сейчас почти не ловится — дай доступ в ⚙ Настройках.", color = Yellow, fontSize = 13.sp,
                        modifier = Modifier.clickable { go(Screen.Settings) })
                }
                Spacer(Modifier.height(12.dp))
                BigButton("▶ Начать поездку") {
                    if (!hasLocation(c)) Toast.makeText(c, "Нужно разрешение на геолокацию", Toast.LENGTH_LONG).show()
                    else TripService.send(c, TripService.ACT_START)
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Автостарт поездок", color = Ink, modifier = Modifier.weight(1f), fontSize = 16.sp)
                    var auto by remember { mutableStateOf(Prefs.auto) }
                    Switch(auto, {
                        if (it && !hasLocation(c)) {
                            Toast.makeText(c, "Нужно разрешение на геолокацию", Toast.LENGTH_LONG).show(); return@Switch
                        }
                        auto = it; Prefs.auto = it
                        if (it) { Motion.start(c); TripService.send(c, TripService.ACT_AUTO) }
                        else { Motion.stop(c); if (Live.mode.value == Live.Mode.WAITING) TripService.send(c, TripService.ACT_OFF) }
                    })
                }
            }
        }
        Live.lastError.value?.let { err ->
            Spacer(Modifier.height(12.dp))
            Card2(color = Color(0xFF5C1E22)) {
                Text(err, color = Ink, fontSize = 14.sp)
                TextButton({ Live.lastError.value = null }) { Text("Понятно", color = Accent) }
            }
        }
        if (Prefs.auto && mode != Live.Mode.DRIVING) { Spacer(Modifier.height(12.dp)); AutoChecklist(onlyIfMissing = true) }
        Spacer(Modifier.height(16.dp))
        val trips = Store.trips.value
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Последние поездки", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
            if (trips.isNotEmpty()) TextButton({ go(Screen.Trips) }) { Text("Все ›", color = Accent) }
        }
        if (trips.isEmpty()) Text("Пока пусто. Первая поездка появится здесь.", color = Muted, modifier = Modifier.padding(vertical = 8.dp))
        trips.take(4).forEach { TripRow(it) { go(Screen.Detail(it.id)) }; Spacer(Modifier.height(8.dp)) }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun WeekCard() {
    val week = Store.driving(weekStart())
    val avg = Store.avgScore(week)
    Card2 {
        Text("Эта неделя", color = Muted, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreCircle(avg, 84)
            Spacer(Modifier.width(16.dp))
            Column {
                Text("${week.size} ${plural(week.size, "поездка", "поездки", "поездок")}", color = Ink, fontSize = 17.sp)
                Text("${"%.0f".format(week.sumOf { it.km })} км", color = Ink, fontSize = 17.sp)
                val ev = week.sumOf { it.events.size }
                Text(if (week.isEmpty()) "—" else "$ev ${plural(ev, "событие", "события", "событий")}", color = Muted, fontSize = 14.sp)
            }
        }
    }
}

/** Экран во время езды: крупно скорость и знак ограничения. */
@Composable
private fun DriveCard() {
    val c = LocalContext.current
    val kmh = Live.kmh.value.roundToInt()
    val limit = Live.limit.value
    val bg = when {
        limit == 0 -> CardBg
        kmh > limit + 20 -> Red
        kmh > limit + Prefs.tolerance -> Color(0xFFB8860B)
        else -> Color(0xFF1E5C3E)
    }
    Card2(color = bg) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$kmh", fontSize = 96.sp, fontWeight = FontWeight.Black, color = Color.White, lineHeight = 96.sp)
                Text("км/ч", fontSize = 18.sp, color = Color.White)
            }
            LimitSign(limit)
        }
        Spacer(Modifier.height(12.dp))
        Row {
            Stat("${"%.1f".format(Live.km.value)} км", "проехал", Modifier.weight(1f))
            Stat("${Live.events.value}", "событий", Modifier.weight(1f))
            Stat("${Live.score.value}", "балл сейчас", Modifier.weight(1f))
        }
        if (!Live.gpsOk.value) Text("Слабый GPS…", color = Color.White, fontSize = 13.sp)
    }
    val endsAt = Live.endsAt.value
    if (endsAt > 0) {
        var now by remember { mutableStateOf(System.currentTimeMillis()) }
        LaunchedEffect(endsAt) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
        val left = ((endsAt - now) / 1000).coerceAtLeast(0)
        Spacer(Modifier.height(12.dp))
        Card2 {
            Text("Похоже, ты вышел из машины", color = Ink, fontWeight = FontWeight.Bold)
            Text("Поездка сохранится сама через ${left / 60}:${"%02d".format(left % 60)}. Если это пробка и поедешь дальше — запись продолжится.",
                color = Muted, fontSize = 14.sp)
        }
    }
    Spacer(Modifier.height(12.dp))
    BigButton("■ Закончить поездку", color = Line) { TripService.send(c, TripService.ACT_STOP) }
    Spacer(Modifier.height(4.dp))
    Text("Трогать телефон в дороге не нужно: экран просто показывает скорость.", color = Muted, fontSize = 13.sp)
}

@Composable
fun LimitSign(limit: Int, size: Int = 110) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color.White).border((size / 9).dp, Red, CircleShape),
        contentAlignment = Alignment.Center) {
        Text(if (limit > 0) "$limit" else "?", fontSize = (size * 0.36).sp, fontWeight = FontWeight.Black, color = Color.Black)
    }
}

@Composable
private fun Stat(value: String, label: String, m: Modifier) {
    Column(m) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Text(label, fontSize = 12.sp, color = Color.White.copy(alpha = 0.8f))
    }
}

@Composable
fun ScoreCircle(score: Int?, size: Int) {
    val col = if (score == null) Line else scoreColor(score)
    Box(Modifier.size(size.dp).clip(CircleShape).border(5.dp, col, CircleShape), contentAlignment = Alignment.Center) {
        Text(score?.toString() ?: "—", fontSize = (size * 0.38).sp, fontWeight = FontWeight.Black, color = Ink)
    }
}

@Composable
fun TripRow(t: Trip, onClick: () -> Unit) {
    Card2(onClick = onClick, modifier = Modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScoreCircle(if (t.passenger) null else t.score, 52)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(dayFmt.format(Date(t.start)) + "–" + timeFmt.format(Date(t.end)), color = Ink, fontSize = 16.sp)
                Text("${"%.1f".format(t.km)} км · ${t.minutes} мин" + if (t.passenger) " · пассажир" else "",
                    color = Muted, fontSize = 14.sp)
            }
            Text(listOf(EvType.SPEED, EvType.BRAKE, EvType.PHONE).filter { t.count(it) > 0 }
                .joinToString(" ") { EvType.emoji(it) + t.count(it) }, color = Ink, fontSize = 14.sp)
        }
    }
}

fun plural(n: Int, one: String, few: String, many: String): String {
    val a = n % 100; val b = a % 10
    return when { a in 11..14 -> many; b == 1 -> one; b in 2..4 -> few; else -> many }
}

// ================= Все поездки =================

@Composable
fun TripsScreen(back: () -> Unit, open: (String) -> Unit) {
    val trips = Store.trips.value
    Column(Modifier.fillMaxSize()) {
        TopBar("Все поездки", back)
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(trips, key = { it.id }) { TripRow(it) { open(it.id) } }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

// ================= Поездка =================

@Composable
fun DetailScreen(id: String, back: () -> Unit) {
    val t = Store.trips.value.firstOrNull { it.id == id }
    if (t == null) { LaunchedEffect(Unit) { back() }; return }
    val pts = remember(id) { Store.points(id) }
    var ask by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar(dayFmt.format(Date(t.start)), back)
        TripMap(pts, t.events, Modifier.fillMaxWidth().height(320.dp).padding(horizontal = 16.dp).clip(RoundedCornerShape(20.dp)))
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Legend(Green, "в норме"); Legend(Red, "превышение"); Legend(Color(0xFF6B7084), "лимит неизвестен")
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Card2 {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreCircle(if (t.passenger) null else t.score, 72)
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text("${"%.1f".format(t.km)} км · ${t.minutes} мин", color = Ink, fontSize = 17.sp)
                        Text("Макс. скорость ${t.maxKmh.roundToInt()} км/ч", color = Muted, fontSize = 14.sp)
                        if (t.knownLimitSec > 0)
                            Text("С превышением: ${(t.overSec * 100 / t.knownLimitSec)}% времени", color = Muted, fontSize = 14.sp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Score.parts(t.km, t.movingSec, t.overSec, t.knownLimitSec, t.events).filter { it.minus > 0 }.forEach {
                    Row { Text(it.title, color = Ink, modifier = Modifier.weight(1f)); Text("−${it.minus}", color = Red) }
                }
                if (t.score == 100) Text("Идеальная поездка 👌", color = Green)
            }
            Spacer(Modifier.height(12.dp))
            if (t.events.isNotEmpty()) {
                Text("События", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                Spacer(Modifier.height(6.dp))
                t.events.sortedBy { it.t }.forEach { e ->
                    Row(Modifier.padding(vertical = 4.dp)) {
                        Text(timeFmt.format(Date(e.t)), color = Muted, modifier = Modifier.width(56.dp))
                        Text(EvType.emoji(e.type) + " " + EvType.title(e.type), color = Ink, modifier = Modifier.weight(1f))
                        Text(when (e.type) {
                            EvType.SPEED -> "+${e.value.roundToInt()} км/ч"
                            EvType.PHONE -> ""
                            else -> "%.2f g".format(e.value)
                        }, color = Muted)
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Card2 {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Я был пассажиром", color = Ink, fontSize = 16.sp)
                        Text("Поездка не пойдёт в твой балл", color = Muted, fontSize = 13.sp)
                    }
                    Switch(t.passenger, { Store.setPassenger(t.id, it) })
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton({ ask = true }, Modifier.fillMaxWidth()) { Text("Удалить поездку", color = Red) }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (ask) AlertDialog(onDismissRequest = { ask = false },
        title = { Text("Удалить поездку?") }, text = { Text("Трек и балл удалятся с телефона без возврата.") },
        confirmButton = { TextButton({ ask = false; Store.delete(t.id); back() }) { Text("Удалить", color = Red) } },
        dismissButton = { TextButton({ ask = false }) { Text("Отмена") } })
}

@Composable
private fun Legend(c: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(4.dp))
        Text(text, color = Muted, fontSize = 12.sp)
    }
}

// ================= Настройки =================

@SuppressLint("MissingPermission")
@Composable
fun SettingsScreen(back: () -> Unit) {
    val c = LocalContext.current
    var tol by remember { mutableStateOf(Prefs.tolerance) }
    var sound by remember { mutableStateOf(Prefs.sound) }
    var name by remember { mutableStateOf(Prefs.name) }
    var zones by remember { mutableStateOf(Prefs.zones) }
    var radius by remember { mutableStateOf(500) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar("Настройки", back)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card2 {
                Text("Имя в лиге", color = Muted, fontSize = 14.sp)
                OutlinedTextField(name, { name = it; Prefs.name = it }, Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Например, Алексей") })
                Text("Пригодится на втором этапе, когда подключим друзей.", color = Muted, fontSize = 13.sp)
            }
            Card2 {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Звук при превышении", color = Ink, fontSize = 16.sp, modifier = Modifier.weight(1f))
                    Switch(sound, { sound = it; Prefs.sound = it })
                }
                Spacer(Modifier.height(8.dp))
                var out by remember { mutableStateOf(Prefs.soundOut) }
                Text("Куда пищать", color = Ink)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip2("Через машину", out == 0) { out = 0; Prefs.soundOut = 0 }
                    Chip2("Динамик телефона", out == 1) { out = 1; Prefs.soundOut = 1 }
                }
                Text(if (out == 0) "Как подсказки Waze: машина приглушит радио и пискнет в колонках. Если машина не подключена — из телефона или наушников."
                     else "Всегда из самого телефона, даже если подключены машина или наушники. Громкость — как у будильника.",
                    color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ Beeper.beep(c, false) }) { Text("🔊 Проверить", color = Accent) }
                    OutlinedButton({ Beeper.beep(c, true) }) { Text("🔊 Сильное", color = Accent) }
                }
                Spacer(Modifier.height(8.dp))
                Text("Пищать, если выше лимита больше чем на $tol км/ч", color = Ink)
                Slider(tol.toFloat(), { tol = it.roundToInt(); Prefs.tolerance = tol }, valueRange = 0f..15f, steps = 14)
                Text("Это только для писка. Балл у всех считается одинаково: превышение — больше чем на ${TripService.SCORE_TOL} км/ч.",
                    color = Muted, fontSize = 13.sp)
            }
            Card2 {
                Text("Зоны приватности", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Дом, работа. Когда включим лигу, начало и конец маршрута внутри зоны друзья не увидят.",
                    color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                zones.forEach { z ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("📍 ${z.name} · ${z.radius} м", color = Ink, modifier = Modifier.weight(1f))
                        TextButton({ zones = zones - z; Prefs.zones = zones }) { Text("Убрать", color = Red) }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(300, 500, 800).forEach { r -> Chip2("$r м", radius == r) { radius = r } }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Дом", "Работа", "Другое").forEach { label ->
                        OutlinedButton({
                            if (!hasLocation(c)) { Toast.makeText(c, "Нужно разрешение на геолокацию", Toast.LENGTH_LONG).show(); return@OutlinedButton }
                            val lm = c.getSystemService(LocationManager::class.java)
                            val l = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                                .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (e: Exception) { null } }
                                .maxByOrNull { it.time }
                            if (l == null) Toast.makeText(c, "Не знаю, где ты. Открой карты на минуту и попробуй снова.", Toast.LENGTH_LONG).show()
                            else {
                                zones = zones + Zone(label, l.latitude, l.longitude, radius); Prefs.zones = zones
                                Toast.makeText(c, "Зона «$label» добавлена там, где ты сейчас", Toast.LENGTH_SHORT).show()
                            }
                        }) { Text("+ $label", color = Accent) }
                    }
                }
                Text("Нажимай, когда стоишь в этом месте.", color = Muted, fontSize = 13.sp)
            }
            Card2 {
                Text("Телефон в руках", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                var access by remember { mutableStateOf(PhoneUse.hasAccess(c)) }
                LaunchedEffect(Unit) { while (true) { access = PhoneUse.hasAccess(c); kotlinx.coroutines.delay(1500) } }
                Text(if (access) "✅ Включено. Считается, если на ходу больше 4 секунд открыто любое приложение, кроме навигатора (Waze, Google Карты) и звонка."
                     else "Чтобы приложение видело, что ты листаешь телефон в дороге, дай «Доступ к истории использования». Без него считается только разблокировка на ходу.",
                    color = Muted, fontSize = 14.sp)
                if (!access) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton({
                        try { c.startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (_: Exception) {}
                    }, Modifier.fillMaxWidth()) { Text("Дать доступ", color = Accent) }
                    Text("В списке найди «Лига водителей» и включи.", color = Muted, fontSize = 13.sp)
                }
            }
            AutoChecklist(onlyIfMissing = false)
            Card2 {
                Text("Как считается балл", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text("Старт 100. Минус за долю времени с превышением, за сильные превышения (+20), резкие торможения " +
                     "и разгоны, резкие повороты и разблокировку телефона на ходу. Чем длиннее поездка, тем меньше весит одно событие. " +
                     "Лимиты берутся из OpenStreetMap; где лимит неизвестен, превышение не считается.",
                    color = Muted, fontSize = 14.sp)
            }
            Card2 {
                Text("Версия ${Updater.currentName(c)}", color = Muted)
                TextButton({ Updater.check(c) }) { Text("Проверить обновления", color = Accent) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ================= Проверка автостарта =================

private data class Check(val title: String, val hint: String, val ok: Boolean?, val fix: () -> Unit)

/** Что нужно включить, чтобы поездки начинались сами. ok = null — проверить нельзя (Xiaomi), только кнопка. */
@Composable
fun AutoChecklist(onlyIfMissing: Boolean) {
    val c = LocalContext.current
    val act = c as? android.app.Activity
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1500); tick++ } }
    tick // перерисовка раз в 1,5 с — статусы меняются в настройках Android
    val motion = Motion.hasPermission(c)
    LaunchedEffect(motion) { if (motion && Prefs.auto) Motion.start(c) }
    val checks = listOf(
        Check("Геолокация «Разрешить всегда»", "Без этого Android не даёт начать запись, когда приложение закрыто.",
            hasBackgroundLocation(c)) {
            if (act != null && android.os.Build.VERSION.SDK_INT >= 29)
                androidx.core.app.ActivityCompat.requestPermissions(act, arrayOf(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION), 11)
        },
        Check("Распознавание движения", "Android сам скажет приложению «сел в машину».", motion) {
            if (act != null && android.os.Build.VERSION.SDK_INT >= 29)
                androidx.core.app.ActivityCompat.requestPermissions(act, arrayOf(android.Manifest.permission.ACTIVITY_RECOGNITION), 12)
        },
        Check("Батарея без ограничений", "Иначе Xiaomi усыпляет приложение.", batteryFree(c)) { askBattery(c) },
        Check("Автозапуск (Xiaomi)", "Найди «Лига водителей» и включи. Проверить это сам я не могу.", null) { openXiaomiAutostart(c) },
    )
    val missing = checks.any { it.ok == false }
    if (onlyIfMissing && !missing) return
    Card2 {
        Text(if (missing) "⚠ Автостарт может не сработать" else "Автостарт: всё включено",
            color = if (missing) Yellow else Green, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        checks.filter { !onlyIfMissing || it.ok != true }.forEach { ch ->
            Row(Modifier.fillMaxWidth().clickable { ch.fix() }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(when (ch.ok) { true -> "✅"; false -> "❌"; null -> "👉" }, fontSize = 18.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(ch.title, color = Ink, fontSize = 15.sp)
                    Text(ch.hint, color = Muted, fontSize = 13.sp)
                }
                if (ch.ok != true) Text("Открыть ›", color = Accent, fontSize = 14.sp)
            }
        }
    }
}

fun openXiaomiAutostart(c: android.content.Context) {
    val tries = listOf(
        android.content.Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${c.packageName}")),
    )
    for (i in tries) try { c.startActivity(i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {}
}

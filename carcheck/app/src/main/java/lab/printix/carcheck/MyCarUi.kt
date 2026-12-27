package lab.printix.carcheck

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.CalendarContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private fun dueColor(days: Long) = when { days < 0 -> Pal.Bad; days <= 14 -> Pal.Bad; days <= 60 -> Pal.Warn; else -> Pal.Ok }

/** На главном экране: ближайший срок. */
@Composable
fun MyCarHomeCard(m: MyCar, onClick: () -> Unit) {
    val c = LocalContext.current
    val next = m.dues(c).firstOrNull()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Pal.Card).clickable(onClick = onClick).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        FileImage(Photos.known(c, m.plate), Modifier.size(64.dp, 48.dp).clip(RoundedCornerShape(10.dp)), 200)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Моя машина", color = Pal.Accent, fontSize = 12.sp)
            Text(m.title, color = Pal.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (next != null) { val d = next.days(); Text("${next.title}: ${Remind.left(d)}", color = dueColor(d), fontSize = 13.sp) }
            if (m.recalls.isNotEmpty()) Text("Не сделан отзыв завода: ${m.recalls.size}", color = Pal.Warn, fontSize = 13.sp)
        }
        Text("›", color = Pal.Muted, fontSize = 22.sp)
    }
}

/** Событие в календарь телефона: сработает, даже если Xiaomi усыпит приложение. */
private fun toCalendar(c: Context, m: MyCar, d: Due) {
    val day = d.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val i = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.Events.TITLE, "${d.title}: ${m.title}").putExtra(CalendarContract.Events.DESCRIPTION, Remind.text(d, d.days().coerceAtLeast(0)))
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, day).putExtra(CalendarContract.EXTRA_EVENT_END_TIME, day + 86_400_000L).putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try { c.startActivity(i) } catch (e: Exception) { Toast.makeText(c, "Не нашёл календарь на телефоне", Toast.LENGTH_SHORT).show() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DateButton(label: String, value: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, shape = RoundedCornerShape(12.dp)) { Text(if (value.isEmpty()) label else dmy(value), color = Pal.Text) }
    if (open) {
        val st = rememberDatePickerState(initialSelectedDateMillis = (MyCar.date(value) ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { open = false }, confirmButton = {
            TextButton(onClick = { st.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString()) }; open = false }) { Text("Готово") }
        }, dismissButton = { TextButton(onClick = { open = false }) { Text("Отмена") } }) { DatePicker(st) }
    }
}

@Composable
private fun DueHead(m: MyCar, d: Due) {
    val c = LocalContext.current
    val days = d.days()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("до ${d.date.dmy()}", color = Pal.Text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(Remind.left(days), color = dueColor(days), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        TextButton(onClick = { toCalendar(c, m, d) }) { Text("В календарь", color = Pal.Accent) }
    }
}

@Composable
fun MyCarScreen(plate: String, onOpen: () -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val m = MyCar.get(c, plate)
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf(false) }
    var canNotify by remember { mutableStateOf(Notify.allowed(c)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { canNotify = Notify.allowed(c) }
    suspend fun refresh() {
        busy = true; err = false
        try { val r = Gov.lookup(plate, fresh = true); MyCar.update(c, plate) { MyCar.merge(it, c, r) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = true }
        busy = false
    }
    LaunchedEffect(plate) { if (m != null && System.currentTimeMillis() - m.checked > 6 * 3600_000L) refresh() }

    Column(Modifier.fillMaxSize()) {
        Header("Моя машина", onBack, action = { TextButton(onClick = onOpen) { Text("Карточка", color = Pal.Accent) } })
        if (m == null) { Text("Эта машина больше не отмечена как твоя.", color = Pal.Muted, modifier = Modifier.padding(16.dp)); return@Column }
        KmStore.version.intValue
        val dues = m.dues(c).associateBy { it.kind }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PlateBadge(m.plate, big = false); Text(m.title, color = Pal.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            if (!canNotify) Card {
                Text("Уведомления выключены", color = Pal.Warn, fontWeight = FontWeight.SemiBold)
                Text("Без них приложение не сможет напомнить о сроках.", color = Pal.Muted, fontSize = 13.sp)
                Button(onClick = {
                    if (Build.VERSION.SDK_INT >= 33 && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED && !(c.getSharedPreferences("mycar", 0).getBoolean("asked", false))) {
                        c.getSharedPreferences("mycar", 0).edit().putBoolean("asked", true).apply(); ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else c.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, c.packageName))
                }, modifier = Modifier.padding(top = 6.dp)) { Text("Включить") }
            }

            Card {
                SectionTitle("📄 Лицензия и тест")
                val d = dues["license"]
                if (d == null) Text("В реестре нет даты лицензии.", color = Pal.Muted, fontSize = 14.sp)
                else {
                    DueHead(m, d)
                    if (m.fee > 0) Row2("Агра в год", "${m.fee.sp()} ₪")
                    val from = d.date.minusDays(60)
                    Text(if (d.days() < 0) "Не езди, пока не оформишь: штраф, и страховка может не сработать. Оплати агру, потом тест. Чтобы доехать до теста, спроси в Минтрансе продление на 48 часов."
                        else if (LocalDate.now().isBefore(from)) "Платить и делать тест можно с ${from.dmy()} — не раньше чем за 60 дней." else "Уже можно. Сначала оплати агру, потом запишись на тест; нужна действующая страховка.",
                        color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { openUrl(c, "https://www.gov.il/he/service/car_licence_renewal") }) { Text("Оплатить", color = Pal.Text) }
                        OutlinedButton(onClick = { openUrl(c, "https://www.gov.il/he/service/vehicle_authorized_licensing_agency") }) { Text("Где пройти тест", color = Pal.Text) }
                    }
                }
            }

            Card {
                SectionTitle("🏭 Отзывы завода")
                if (m.recalls.isEmpty()) Text(if (m.recallsKnown) "Невыполненных нет ✓" else "База не ответила, проверю позже", color = if (m.recallsKnown) Pal.Ok else Pal.Muted, fontSize = 14.sp)
                else {
                    m.recalls.forEach { Text("• ${Ru.tr(c, it.second)}", color = Pal.Warn, fontSize = 14.sp) }
                    Text("Чинят бесплатно у официального импортёра. Подробности — в карточке машины.", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }

            Card {
                SectionTitle("🛡 Страховка")
                dues["insurance"]?.let { DueHead(m, it) } ?: Text("Минтранс её не публикует — поставь дату окончания из полиса.", color = Pal.Muted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                DateButton("Поставить дату", m.insurance) { v -> MyCar.update(c, plate) { it.copy(insurance = v) } }
            }

            Card { SectionTitle("🏁 Пробег сейчас"); OwnData(m.plate, askHands = false) }

            Card {
                SectionTitle("🔧 ТО")
                dues["service"]?.let { DueHead(m, it); if (it.hint.isNotEmpty()) Text(it.hint, color = Pal.Muted, fontSize = 13.sp) }
                    ?: Text("Впиши последнее ТО — посчитаю следующее: по сроку или по пробегу, что раньше.", color = Pal.Muted, fontSize = 13.sp)
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Последнее", color = Pal.Muted, fontSize = 14.sp)
                    DateButton("Дата", m.serviceDate) { v -> MyCar.update(c, plate) { it.copy(serviceDate = v) } }
                }
                @Composable fun num(label: String, v: Int, w: Modifier, set: (Int) -> Unit) {
                    var t by remember(plate) { mutableStateOf(if (v > 0) "$v" else "") }
                    OutlinedTextField(t, { t = it.filter(Char::isDigit).take(6); set(t.toIntOrNull() ?: 0) }, label = { Text(label, fontSize = 12.sp) }, singleLine = true, modifier = w,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    num("На пробеге", m.serviceKm, Modifier.weight(1.2f)) { v -> MyCar.update(c, plate) { it.copy(serviceKm = v) } }
                    num("Каждые, км", m.everyKm, Modifier.weight(1.1f)) { v -> MyCar.update(c, plate) { it.copy(everyKm = v) } }
                    num("Мес.", m.everyMonths, Modifier.weight(0.8f)) { v -> MyCar.update(c, plate) { it.copy(everyMonths = v.coerceAtMost(120)) } }
                }
                Text("Твой пробег — ${Store.kmPerYear(c).sp()} км в год, меняется в настройках.", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            }

            Card {
                if (busy) Busy("Сверяю с Минтрансом…")
                else Text(if (err) "Минтранс не ответил, данные прежние" else "Сверено с Минтрансом: " + (if (m.checked > 0) java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.US).format(java.util.Date(m.checked)) else "ещё нет"),
                    color = if (err) Pal.Warn else Pal.Muted, fontSize = 13.sp)
                Text("Проверяю сам раз в день. На Xiaomi разреши приложению «Автозапуск», иначе напоминания могут не прийти. Для верности добавь даты в календарь.",
                    color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(vertical = 4.dp))
                Row {
                    TextButton(onClick = { scope.launch { refresh() } }, enabled = !busy) { Text("Сверить сейчас", color = Pal.Accent) }
                    TextButton(onClick = { Notify.show(c, plate, "test", "Проверка напоминаний", "${m.title}: уведомления работают.") }, enabled = canNotify) { Text("Пробное уведомление", color = Pal.Accent) }
                }
                TextButton(onClick = { MyCar.remove(c, plate); MyCarWorker.schedule(c); onBack() }) { Text("Это больше не моя машина", color = Pal.Muted) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Пробег и число рук со слов хозяина: в базе Минтранса их нет для машин до 2017 года. */
@Composable
fun OwnData(plate: String, askHands: Boolean) {
    val c = LocalContext.current
    val m = MyCar.get(c, plate) ?: return
    val saved = KmStore.get(plate).also { KmStore.version.intValue }
    var km by remember(saved?.km) { mutableStateOf(saved?.km?.toString() ?: "") }
    var hands by remember(m.hands) { mutableStateOf(if (m.hands > 0) "${m.hands}" else "") }
    val kmNew = km.toIntOrNull()?.takeIf { it > 0 && it != saved?.km }
    val hNew = hands.toIntOrNull()?.takeIf { askHands && it > 0 && it != m.hands }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(km, { km = it.filter(Char::isDigit).take(6) }, label = { Text("Пробег, км", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.weight(1.3f),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        if (askHands) OutlinedTextField(hands, { hands = it.filter(Char::isDigit).take(2) }, label = { Text("Рук", fontSize = 12.sp) }, singleLine = true, modifier = Modifier.weight(0.7f),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        Button(onClick = {
            kmNew?.let { KmStore.save(c, plate, it, "вручную", force = true) }
            hNew?.let { v -> MyCar.update(c, plate) { it.copy(hands = v) } }
            focus.clearFocus()
        }, enabled = kmNew != null || hNew != null) { Text("Сохранить") }
    }
    if (saved != null) Text("Вписано ${java.text.SimpleDateFormat("dd.MM.yyyy", java.util.Locale.US).format(java.util.Date(saved.time))}. Обновляй иногда — точнее посчитаю ТО и цену.",
        color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
}

/** Вместо советов покупателю: что хозяину пора сделать. */
@Composable
fun MyTodo(r: Gov.Report, m: MyCar, onMine: () -> Unit) {
    val c = LocalContext.current
    KmStore.version.intValue
    val todo = m.todo(m.dues(c)); val urgent = todo.filter { it.level > 0 }
    Card {
        SectionTitle(if (urgent.isEmpty()) "✅ Всё в порядке" else "Пора сделать")
        if (urgent.isEmpty()) m.dues(c).firstOrNull()?.let { Text("Ближайшее: ${it.title.lowercase()}, ${it.date.dmy()} — ${Remind.left(it.days())}", color = Pal.Text, fontSize = 14.sp) }
        todo.forEach { f ->
            Row(Modifier.padding(vertical = 3.dp)) {
                Text(when (f.level) { 2 -> "⛔"; 1 -> "⚠️"; else -> "✏️" }, fontSize = 14.sp); Spacer(Modifier.width(8.dp))
                Text(f.text, color = when (f.level) { 2 -> Pal.Bad; 1 -> Pal.Warn; else -> Pal.Muted }, fontSize = 14.sp)
            }
        }
        Button(onClick = onMine, modifier = Modifier.padding(top = 6.dp)) { Text("Сроки и оплата") }
    }
    if (Facts.km(r) == null || Facts.hands(r) == 0) Card {
        SectionTitle("Впиши свои данные")
        Text("В базе Минтранса этого нет" + if ((r.car?.optInt("shnat_yitzur") ?: 0) in 1..2016) ": машина вышла на дорогу до 2017 года." else ".", color = Pal.Muted, fontSize = 13.sp)
        OwnData(r.plate, askHands = r.owners.isEmpty())
    }
}

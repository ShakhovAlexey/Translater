package lab.printix.carcheck

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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

/** Раздел «ДТП» в карточке машины. */
@Composable
fun AccidentCard(r: Gov.Report) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    Accidents.version.intValue
    val acc = Accidents.get(c, r.plate)
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { busy = true; err = null
            scope.launch {
                try { val (_, rep) = withContext(Dispatchers.IO) { Accidents.read(c, uri) }; Accidents.save(c, r.plate, rep) }
                catch (e: Exception) { err = e.message }
                busy = false
            }
        }
    }

    val signals = Accidents.signals(r)
    Card {
        SectionTitle("Косвенные признаки (базы Минтранса)")
        if (signals.isEmpty()) Text("Перекраски и изменений конструкции в базе нет", color = Pal.Muted, fontSize = 14.sp)
        else signals.forEach { LevelRow(1, it) }
        Text("Мелкие аварии без страховой туда не попадают — на осмотре проверь толщину краски (מד עובי צבע).",
            color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    }

    Card {
        SectionTitle("Отчёт страховых (מרכז הסליקה)")
        if (acc != null) {
            val ser = Accidents.serious(acc)
            if (acc.totalLoss) LevelRow(2, "Полная гибель машины (אובדן גמור / להלכה)")
            if (ser.isEmpty() && !acc.totalLoss) LevelRow(0, "Выплат за аварии нет" + if (acc.period.isNotBlank()) " (${acc.period})" else "")
            acc.claims.forEach { cl ->
                val glass = cl.type.contains("стекл", true)
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(cl.date, color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(72.dp))
                    Column(Modifier.weight(1f)) {
                        Text(cl.type, color = if (glass) Pal.Muted else Pal.Warn, fontSize = 14.sp)
                        if (cl.note.isNotBlank()) Text(cl.note, color = Pal.Muted, fontSize = 12.sp)
                    }
                    if (cl.amount > 0) Text("${cl.amount.sp()} ₪", color = Pal.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (acc.summary.isNotBlank()) Text(acc.summary, color = Pal.Text, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
            Text("Не видны: аварии без страховой и часто машины лизинга/проката (у них нет своего каско).",
                color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
            TextButton(onClick = { Accidents.clear(c, r.plate) }) { Text("Убрать отчёт", color = Pal.Muted) }
        } else {
            Text("Официальная история страховых выплат за 7 лет. Выпустить может только владелец (12 ₪) — попроси продавца прислать PDF.",
                color = Pal.Muted, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                Button(onClick = { Negotiate.toWhatsApp(c, Accidents.requestMessage(r.plate)) }) { Text("Попросить у продавца") }
                OutlinedButton(onClick = { pick.launch(arrayOf("application/pdf", "image/*")) }, enabled = !busy && Store.apiKey(c).isNotEmpty()) {
                    Text("Загрузить отчёт", color = Pal.Text)
                }
            }
            Text("Пришёл PDF в WhatsApp? Можно сразу «Поделиться» → «Машина по номеру».", color = Pal.Muted, fontSize = 12.sp,
                modifier = Modifier.padding(top = 6.dp))
        }
        if (busy) Busy("Claude читает отчёт…")
        err?.let { Text("Не получилось: $it", color = Pal.Bad, fontSize = 13.sp) }
    }
}

/** Поделились PDF/скриншотом отчёта страховых → выбрать машину → сохранить. */
@Composable
fun AccidentImportScreen(uri: Uri, onDone: (String) -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    var res by remember { mutableStateOf<AccidentReport?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val recent = remember { Store.history(c).take(6) }
    var plate by remember { mutableStateOf(recent.firstOrNull()?.plate ?: "") }
    LaunchedEffect(uri) {
        if (Store.apiKey(c).isEmpty()) { err = "Нужен ключ Claude API (Настройки)"; return@LaunchedEffect }
        try {
            val (p, rep) = withContext(Dispatchers.IO) { Accidents.read(c, uri) }
            res = rep; if (Plate.valid(p)) plate = p
        } catch (e: Exception) { err = e.message }
    }
    Column(Modifier.fillMaxSize()) {
        Header("Отчёт о ДТП", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val rep = res
            when {
                err != null -> Text(err!!, color = Pal.Bad)
                rep == null -> Busy("Claude читает отчёт…")
                else -> {
                    Card {
                        val ser = Accidents.serious(rep)
                        Text(when { rep.totalLoss -> "⛔ Полная гибель машины"; ser.isEmpty() -> "✅ Выплат за аварии нет"; else -> "⚠️ Аварий: ${ser.size}, на ${ser.sumOf { it.amount }.sp()} ₪" },
                            color = if (rep.totalLoss) Pal.Bad else if (ser.isEmpty()) Pal.Ok else Pal.Warn, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        if (rep.summary.isNotBlank()) Text(rep.summary, color = Pal.Text, fontSize = 14.sp)
                    }
                    Text("Для какой машины?", color = Pal.Text, fontWeight = FontWeight.SemiBold)
                    recent.forEach { h ->
                        Row(Modifier.fillMaxWidth().clickable { plate = h.plate }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(plate == h.plate, { plate = h.plate })
                            Text(h.title, color = Pal.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            Text(Plate.pretty(h.plate), color = Pal.Muted, fontSize = 13.sp)
                        }
                    }
                    OutlinedTextField(plate, { plate = it.filter { ch -> ch.isDigit() || ch == '-' }.take(10) }, singleLine = true,
                        label = { Text("Номер") }, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Button(onClick = { val p = Plate.clean(plate); Accidents.save(c, p, rep); onDone(p) }, enabled = Plate.valid(plate),
                        modifier = Modifier.fillMaxWidth()) { Text("Сохранить и открыть машину") }
                }
            }
        }
    }
}

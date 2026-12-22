package lab.printix.carcheck

import android.net.Uri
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
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Блок «Мехирон Леви Ицхака» в разделе «Цена и торг». */
@Composable
fun LeviCard(r: Gov.Report) {
    val c = LocalContext.current
    Levi.version.intValue
    val lp = Levi.get(c, r.plate)
    var manual by remember { mutableStateOf("") }
    Card {
        SectionTitle("📘 Мехирон Леви Ицхака")
        if (lp != null) {
            Text("${lp.price.sp()} ₪", color = Pal.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
            if (lp.base > 0 && lp.base != lp.price) {
                val d = lp.price - lp.base
                Text("базовая ${lp.base.sp()} ₪ → с пробегом и владельцами ${lp.price.sp()} ₪", color = Pal.Text, fontSize = 14.sp)
                Text((if (d > 0) "+" else "−") + "${kotlin.math.abs(d).sp()} ₪ (${if (d > 0) "+" else "−"}${kotlin.math.abs(d * 100 / lp.base)}%) — " +
                    (if (d > 0) "машина лучше средней по пробегу/рукам" else "пробег/руки снижают цену"),
                    color = if (d > 0) Pal.Ok else Pal.Warn, fontSize = 13.sp)
            }
            if (lp.note.isNotBlank()) Text(lp.note, color = Pal.Muted, fontSize = 13.sp)
            Text("от " + SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(lp.time)), color = Pal.Muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = { Levi.auto(c, r.plate, Facts.km(r) ?: 0, Facts.hands(r), r.owners.map { it.second })?.let { m -> Toast.makeText(c, m, Toast.LENGTH_LONG).show() } ?: Unit }) { Text("Обновить", color = Pal.Text) }
                TextButton(onClick = { Levi.clear(c, r.plate) }) { Text("Убрать", color = Pal.Muted) }
            }
        } else {
            Text("Главная цена для торга в Израиле. Приложение само спросит её в Леви Ицхаке и вернётся сюда.",
                color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.padding(bottom = 6.dp))
            LeviAutoButton(r.plate, Facts.km(r) ?: 0, Facts.hands(r), r.owners.map { it.second })
            Text("Не сработало? Вручную: «Открыть» → скриншот цены → «Поделиться» → «Машина по номеру».",
                color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            TextButton(onClick = { Levi.open(c, r.plate) }) { Text("Открыть Леви Ицхак вручную", color = Pal.Muted) }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                OutlinedTextField(manual, { manual = it.filter(Char::isDigit).take(7) }, singleLine = true, modifier = Modifier.weight(1f),
                    label = { Text("или впиши цену, ₪") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { manual.toLongOrNull()?.takeIf { it > 1000 }?.let { Levi.save(c, r.plate, it, note = "вписано вручную"); manual = "" } }) {
                    Text("OK", color = Pal.Text)
                }
            }
        }
    }
}

/** Экран: поделились скриншотом мехирона → читаем цену → выбираем машину → сохраняем. */
@Composable
fun LeviImportScreen(uri: Uri, onDone: (String) -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    var res by remember { mutableStateOf<JSONObject?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val recent = remember { Store.history(c).take(6) }
    var plate by remember { mutableStateOf(recent.firstOrNull()?.plate ?: "") }

    LaunchedEffect(uri) {
        if (Store.apiKey(c).isEmpty()) { err = "Нужен ключ Claude API (Настройки)"; return@LaunchedEffect }
        try {
            val j = withContext(Dispatchers.IO) { Levi.read(c, uri) }
            res = j
            Plate.clean(j.optString("plate")).takeIf { Plate.valid(it) }?.let { plate = it }
        } catch (e: Exception) { err = e.message }
    }

    Column(Modifier.fillMaxSize()) {
        Header("Цена Леви Ицхака", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val j = res
            when {
                err != null -> Text(err!!, color = Pal.Bad)
                j == null -> Busy("Читаю скриншот…")
                else -> {
                    Card {
                        Text("${j.optLong("price").sp()} ₪", color = Pal.Accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                        if (j.optLong("base") > 0 && j.optLong("base") != j.optLong("price")) Text("базовая ${j.optLong("base").sp()} ₪", color = Pal.Text)
                        if (j.optString("car").isNotBlank()) Text(j.optString("car"), color = Pal.Text, fontSize = 15.sp)
                        if (j.optString("note").isNotBlank()) Text(j.optString("note"), color = Pal.Muted, fontSize = 13.sp)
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
                    Button(onClick = {
                        val p = Plate.clean(plate)
                        Levi.save(c, p, j.optLong("price"), j.optLong("base"), j.optString("note"))
                        onDone(p)
                    }, enabled = Plate.valid(plate), modifier = Modifier.fillMaxWidth()) { Text("Сохранить и открыть машину") }
                }
            }
        }
    }
}

/** Кнопка автоматизации: включить сервис → узнать цену. Плюс «отчёт для Claude», если не вышло. */
@Composable
fun LeviAutoButton(plate: String, km: Int = 0, hands: Int = 0, types: List<String> = emptyList()) {
    val c = LocalContext.current
    var enabled by remember { mutableStateOf(LeviService.enabled(c)) }
    // после возврата из настроек проверяем снова
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) enabled = LeviService.enabled(c) }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val status = LeviJob.status.value
    if (!enabled) {
        Text("Один раз: Настройки → Специальные возможности → «Машина по номеру» → включить. " +
            "Если Xiaomi не даёт включить: «О приложении» → ⋮ → «Разрешить ограниченные настройки».",
            color = Pal.Text, fontSize = 13.sp)
        Button(onClick = { c.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
            modifier = Modifier.padding(top = 6.dp)) { Text("Включить автоматизацию") }
    } else {
        Button(onClick = { Levi.auto(c, plate, km, hands, types)?.let { Toast.makeText(c, it, Toast.LENGTH_LONG).show() } },
            modifier = Modifier.fillMaxWidth()) { Text("⚡ Узнать цену Леви Ицхака") }
        if (android.os.Build.MANUFACTURER.equals("Xiaomi", true) || android.os.Build.BRAND.lowercase() in listOf("xiaomi", "redmi", "poco")) {
            Text("Xiaomi: включи «Отображать всплывающие окна при работе в фоне» и «Автозапуск». После каждого обновления приложения проверь, что автоматизация включена в «Спец. возможностях».",
                color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            TextButton(onClick = { openMiuiPermissions(c) }) { Text("Открыть разрешения Xiaomi", color = Pal.Accent) }
        }
    }
    if (status.isNotBlank()) Text(status, color = if (status.startsWith("Не получилось")) Pal.Bad else Pal.Muted, fontSize = 13.sp,
        modifier = Modifier.padding(top = 6.dp))
    if (status.isNotBlank()) {
        val dump = java.io.File(c.filesDir, "levi_dump.txt")
        if (dump.exists()) TextButton(onClick = {
            val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "Отчёт автоматизации Леви Ицхака:\n" + dump.readText().takeLast(20_000))
            c.startActivity(Intent.createChooser(i, "Отправить отчёт").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }) { Text("Отправить отчёт для Claude", color = Pal.Accent) }
    }
}

/** Экран «Другие разрешения» Xiaomi (там «всплывающие окна в фоне»); если не открылся — «О приложении». */
fun openMiuiPermissions(c: android.content.Context) {
    val tries = listOf(
        Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
            .putExtra("extra_pkgname", c.packageName),
        Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.AppPermissionsEditorActivity")
            .putExtra("extra_pkgname", c.packageName),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + c.packageName)),
    )
    for (i in tries) { try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Exception) {} }
}

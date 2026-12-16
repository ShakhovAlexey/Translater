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
            if (lp.base > 0 && lp.base != lp.price) Text("базовая ${lp.base.sp()} ₪", color = Pal.Text, fontSize = 14.sp)
            if (lp.note.isNotBlank()) Text(lp.note, color = Pal.Muted, fontSize = 13.sp)
            Text("от " + SimpleDateFormat("dd.MM.yyyy", Locale.getDefault()).format(Date(lp.time)), color = Pal.Muted, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = { Levi.open(c, r.plate) }) { Text("Обновить", color = Pal.Text) }
                TextButton(onClick = { Levi.clear(c, r.plate) }) { Text("Убрать", color = Pal.Muted) }
            }
        } else {
            Text("Главная цена для торга в Израиле. Открытой базы у них нет — берём из их бесплатного приложения:",
                color = Pal.Muted, fontSize = 13.sp)
            Text("1. Нажми кнопку — номер скопируется, откроется Леви Ицхак\n2. Вставь номер, дождись цены\n3. Скриншот → «Поделиться» → «Машина по номеру» → «Цена Леви Ицхака»",
                color = Pal.Text, fontSize = 13.sp, modifier = Modifier.padding(vertical = 6.dp))
            Button(onClick = { Levi.open(c, r.plate) }) { Text("Открыть Леви Ицхак") }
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

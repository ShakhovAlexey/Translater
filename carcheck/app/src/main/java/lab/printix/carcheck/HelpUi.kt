package lab.printix.carcheck

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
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

/** Номера проверены 23.12.2026: 2120* — iroads.co.il, 6116* — kvish6.co.il, 1230 — «Едидим». Работает без интернета. */
object Help {
    const val YEDIDIM_WA = "972772021230"
    private fun sp(c: Context) = c.getSharedPreferences("help", Context.MODE_PRIVATE)
    fun tow(c: Context): String = sp(c).getString("tow", "")!!
    fun setTow(c: Context, v: String) = sp(c).edit().putString("tow", v).apply()

    /** Открывает набор с готовым номером: без лишнего разрешения и без случайного вызова скорой. */
    fun dial(c: Context, number: String) {
        try { c.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { copy(c, number); Toast.makeText(c, "Звонок не открылся, номер скопирован: $number", Toast.LENGTH_LONG).show() }
    }
}

@Composable
private fun HelpRow(icon: String, title: String, sub: String, button: String, color: Color, onColor: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Text(icon, fontSize = 20.sp) }
        Column(Modifier.weight(1f)) {
            Text(title, color = Pal.Text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = Pal.Muted, fontSize = 13.sp)
        }
        Button(onClick = onClick, modifier = Modifier.width(108.dp).height(48.dp), shape = RoundedCornerShape(24.dp), contentPadding = PaddingValues(4.dp),
            colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = onColor)) { Text(button, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
    }
}

@Composable
fun HelpScreen(onBack: () -> Unit) {
    val c = LocalContext.current
    val red = Color(0xFFC93A3A); val dark = Color(0xFF07182B)
    var tow by remember { mutableStateOf(Help.tow(c)) }
    var edit by remember { mutableStateOf(false) }
    @Composable fun sos(i: String, t: String, s: String, n: String) = HelpRow(i, t, s, n, red, Color.White) { Help.dial(c, n) }
    @Composable fun road(i: String, t: String, s: String, n: String) = HelpRow(i, t, s, n, Pal.Blue, dark) { Help.dial(c, n) }

    Column(Modifier.fillMaxSize()) {
        Header("Помощь на дороге", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Сначала безопасность: аварийка, жилет, все выходят за отбойник.", color = Pal.Warn, fontSize = 14.sp)
            Card {
                SectionTitle("Экстренные")
                sos("🚓", "Полиция", "Авария или опасность на дороге", "100")
                sos("🚑", "Скорая (МАДА)", "Есть пострадавшие", "101")
                sos("🚒", "Пожарные", "Огонь или человек зажат в машине", "102")
            }
            Card {
                SectionTitle("Застрял в дороге")
                road("🤝", "Едидим (ידידים)", "Бесплатно: прокол, аккумулятор, топливо, закрытая машина. Не работают в шаббат и праздники", "1230")
                TextButton(onClick = { openUrl(c, "https://wa.me/${Help.YEDIDIM_WA}") }, contentPadding = PaddingValues(start = 56.dp)) { Text("Написать им в WhatsApp", color = Pal.Accent) }
                road("🛣", "Нетивей Исраэль", "Помощь на междугородних дорогах, круглосуточно", "*2120")
                road("6️⃣", "Шоссе 6", "Диспетчерская платного шоссе", "*6116")
            }
            Card {
                SectionTitle("Мой эвакуатор")
                if (tow.isNotEmpty() && !edit) {
                    HelpRow("🚛", "По страховке", "Номер из твоего полиса", "Вызвать", Pal.Blue, dark) { Help.dial(c, tow) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tow, color = Pal.Text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        TextButton(onClick = { edit = true }) { Text("Изменить", color = Pal.Accent) }
                    }
                } else {
                    var t by remember { mutableStateOf(tow) }
                    Text("Впиши телефон эвакуации из полиса (שירותי דרך וגרירה), чтобы не искать его на обочине.", color = Pal.Muted, fontSize = 13.sp)
                    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(t, { v -> t = v.filter { it.isDigit() || it in "*+-" }.take(16) }, label = { Text("Телефон") }, singleLine = true, modifier = Modifier.weight(1f),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
                        Button(onClick = { Help.setTow(c, t); tow = t; edit = false }) { Text("Сохранить") }
                    }
                }
            }
            Card {
                SectionTitle("Рядом")
                HelpRow("🔧", "Автосервис", "Гаражи (מוסך) рядом в Google Maps", "Карта", Pal.Blue, dark) { openUrl(c, "https://www.google.com/maps/search/?api=1&query=" + Uri.encode("מוסך")) }
                HelpRow("🔩", "Шиномонтаж", "Панчерия (פנצ'רייה) рядом", "Карта", Pal.Blue, dark) { openUrl(c, "https://www.google.com/maps/search/?api=1&query=" + Uri.encode("פנצ'ריה")) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

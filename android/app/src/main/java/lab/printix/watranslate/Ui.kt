package lab.printix.watranslate

import android.Manifest
import android.app.TimePickerDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- theme

object Pal {
    val Bg = Color(0xFF0B141A)
    val Surface = Color(0xFF111B21)
    val Card = Color(0xFF1F2C34)
    val Bubble = Color(0xFF202C33)
    val Out = Color(0xFF005C4B)
    val Green = Color(0xFF25D366)
    val Teal = Color(0xFF00A884)
    val Text = Color(0xFFE9EDEF)
    val Muted = Color(0xFF8696A0)
    val Line = Color(0xFF2A3942)
    val Amber = Color(0xFFFFB74D)
    val Red = Color(0xFFF15C6D)
}

private val scheme = darkColorScheme(
    primary = Pal.Green, onPrimary = Color(0xFF052E1B),
    secondary = Pal.Teal, onSecondary = Color.White,
    secondaryContainer = Color(0xFF103529), onSecondaryContainer = Pal.Green,
    background = Pal.Bg, onBackground = Pal.Text,
    surface = Pal.Surface, onSurface = Pal.Text,
    surfaceVariant = Pal.Card, onSurfaceVariant = Pal.Muted,
    surfaceContainer = Pal.Surface, surfaceContainerHigh = Pal.Card, surfaceContainerHighest = Pal.Card,
    surfaceContainerLow = Pal.Surface, surfaceContainerLowest = Pal.Bg,
    outline = Pal.Line, outlineVariant = Pal.Line, error = Pal.Red,
)

@Composable
fun WaTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)

private val main = Handler(Looper.getMainLooper())
private fun toast(c: Context, t: String) = Toast.makeText(c, t, Toast.LENGTH_SHORT).show()

// ---------------------------------------------------------------- setup state

data class Setup(val key: Boolean, val listener: Boolean, val notif: Boolean, val battery: Boolean, val bubble: Boolean) {
    val missing get() = listOf(key, listener, notif).count { !it }
}

fun readSetup(c: Context) = Setup(
    key = Prefs.apiKey(c).isNotEmpty(),
    listener = NotificationManagerCompat.getEnabledListenerPackages(c).contains(c.packageName),
    notif = NotificationManagerCompat.from(c).areNotificationsEnabled(),
    battery = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName),
    bubble = (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
        .contains("${c.packageName}/"),
)

// ---------------------------------------------------------------- app shell

@Composable
fun App(tick: Int, tabState: MutableIntState, bump: () -> Unit) {
    val c = LocalContext.current
    var tab by tabState
    var settings by rememberSaveable { mutableStateOf(false) }
    val setup = remember(tick, settings) { readSetup(c) }

    if (settings) {
        BackHandler { settings = false; bump() }
        SettingsScreen(tick, bump) { settings = false; bump() }
        return
    }

    Scaffold(
        containerColor = Pal.Bg,
        topBar = { TopBar(setup) { settings = true } },
        bottomBar = {
            NavigationBar(containerColor = Pal.Surface) {
                val items = listOf("Чаты", "Выжимки", "Журнал")
                items.forEachIndexed { i, label ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { tab = i },
                        label = { Text(label) },
                        icon = {
                            when (i) {
                                0 -> Icon(painterResource(R.drawable.ic_notif), null, Modifier.size(24.dp))
                                1 -> Icon(Icons.Filled.DateRange, null)
                                else -> Icon(Icons.AutoMirrored.Filled.List, null)
                            }
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Pal.Green, selectedTextColor = Pal.Green,
                            indicatorColor = Color(0xFF103529),
                            unselectedIconColor = Pal.Muted, unselectedTextColor = Pal.Muted,
                        )
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> ChatsScreen(tick, setup, bump) { settings = true }
                1 -> DigestsScreen(tick, bump)
                else -> JournalScreen(tick, bump)
            }
        }
    }
}

@Composable
private fun Logo(size: Int = 42) {
    Box(
        Modifier.size(size.dp).clip(CircleShape)
            .background(Brush.linearGradient(listOf(Pal.Green, Pal.Teal))),
        contentAlignment = Alignment.Center
    ) {
        Image(painterResource(R.drawable.ic_notif), null, Modifier.size((size * 0.55).dp))
    }
}

@Composable
private fun TopBar(setup: Setup, openSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Pal.Surface).statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Logo()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Переводчик WA", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable(enabled = setup.missing > 0) { openSettings() }) {
                val ok = setup.missing == 0
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (ok) Pal.Green else Pal.Amber))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (ok) "Работает · иврит ⇄ русский" else "Нужно настроить: ${setup.missing}",
                    fontSize = 13.sp, color = if (ok) Pal.Muted else Pal.Amber
                )
            }
        }
        IconButton(onClick = openSettings) { Icon(Icons.Filled.Settings, "Настройки", tint = Pal.Muted) }
    }
}

// ---------------------------------------------------------------- shared bits

@Composable
private fun SectionTitle(t: String, trailing: String? = null) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t.uppercase(), fontSize = 12.sp, letterSpacing = 1.sp, color = Pal.Teal, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f))
        if (trailing != null) Text(trailing, fontSize = 12.sp, color = Pal.Muted)
    }
}

@Composable
private fun CardBox(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pal.Card).padding(16.dp),
        content = content
    )
}

@Composable
private fun EmptyState(title: String, text: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp, horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(Pal.Card), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_notif), null, Modifier.size(34.dp), tint = Pal.Muted)
        }
        Spacer(Modifier.height(14.dp))
        Text(title, color = Pal.Text, fontSize = 17.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        Text(text, color = Pal.Muted, fontSize = 14.sp, lineHeight = 20.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

private val avatarColors = listOf(
    Color(0xFF00A884), Color(0xFF53BDEB), Color(0xFFFFB74D), Color(0xFFE26AB6),
    Color(0xFF7F66FF), Color(0xFFF15C6D), Color(0xFF02A698), Color(0xFFA5B337)
)

@Composable
private fun Avatar(name: String, size: Int = 44) {
    val col = avatarColors[(name.hashCode() and 0x7fffffff) % avatarColors.size]
    Box(Modifier.size(size.dp).clip(CircleShape).background(col.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
        Text(name.trim().take(1).uppercase(), color = col, fontSize = (size * 0.42).sp, fontWeight = FontWeight.Bold)
    }
}

private fun timeLabel(min: Int) = "%02d:%02d".format(min / 60, min % 60)

// ---------------------------------------------------------------- Chats tab

@Composable
private fun ChatsScreen(tick: Int, setup: Setup, bump: () -> Unit, openSettings: () -> Unit) {
    val c = LocalContext.current
    var local by remember { mutableIntStateOf(0) }
    val chats = remember(tick, local) { Prefs.chatModes(c) }
    val digestTime = remember(tick, local) { Prefs.digestTime(c) }
    val counts = remember(tick, local) {
        val since = Prefs.lastDigest(c).takeIf { it > 0 } ?: (System.currentTimeMillis() - 24 * 3600_000L)
        Db.get(c).countsSince(since)
    }
    var busy by remember { mutableStateOf(false) }

    val upd by Updater.state
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        if (upd is Updater.State.Available || upd is Updater.State.Downloading || upd is Updater.State.Installing) item {
            UpdateBanner(upd)
            Spacer(Modifier.height(12.dp))
        }
        if (setup.missing > 0) item {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Color(0xFF2B2416))
                    .border(1.dp, Pal.Amber.copy(alpha = 0.4f), RoundedCornerShape(18.dp))
                    .clickable { openSettings() }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Filled.Warning, null, tint = Pal.Amber)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Осталось настроить", color = Pal.Text, fontWeight = FontWeight.Medium)
                    Text("Без этого переводы не придут", color = Pal.Muted, fontSize = 13.sp)
                }
                Icon(Icons.Filled.KeyboardArrowRight, null, tint = Pal.Amber)
            }
            Spacer(Modifier.height(12.dp))
        }

        item {
            // Digest hero card
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF0E4D3A), Color(0xFF103529), Color(0xFF1F2C34))))
                    .padding(18.dp)
            ) {
                Text("Выжимка за день", color = Pal.Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(if (digestTime < 0) "—:—" else timeLabel(digestTime), color = Pal.Text,
                        fontSize = 40.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(10.dp))
                    val total = chats.filterValues { it == Prefs.MODE_DIGEST }.keys.sumOf { counts[it] ?: 0 }
                    Text(
                        if (digestTime < 0) "время не задано" else "накоплено $total сообщ.",
                        color = Pal.Muted, fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row {
                    OutlinedButton(
                        onClick = {
                            val t = digestTime.takeIf { it >= 0 } ?: (21 * 60)
                            TimePickerDialog(c, android.R.style.Theme_Material_Dialog_Alert, { _, h, m ->
                                Prefs.setDigestTime(c, h * 60 + m); DigestMaker.schedule(c); local++
                                toast(c, "Выжимка будет приходить в ${timeLabel(h * 60 + m)}")
                            }, t / 60, t % 60, true).show()
                        },
                        border = androidx.compose.foundation.BorderStroke(1.dp, Pal.Green.copy(alpha = 0.5f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Pal.Green)
                    ) { Text(if (digestTime < 0) "Выбрать время" else "Изменить") }
                    Spacer(Modifier.width(10.dp))
                    Button(
                        onClick = {
                            busy = true
                            DigestMaker.runAsync(c.applicationContext, scheduled = false) { main.post { busy = false; bump() } }
                        },
                        enabled = !busy
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color(0xFF052E1B))
                            Spacer(Modifier.width(8.dp)); Text("Готовлю…")
                        } else Text("Сделать сейчас")
                    }
                }
            }
        }

        item { SectionTitle("Чаты", if (chats.isEmpty()) null else "${chats.size}") }

        if (chats.isEmpty()) item {
            EmptyState("Пока нет чатов",
                "Чат появится здесь после первого сообщения из него — или когда откроешь его в WhatsApp при включённом кружке.")
        }

        items(chats.entries.toList(), key = { it.key }) { (chat, mode) ->
            ChatCard(chat, mode, counts[chat] ?: 0, digestTime,
                onMode = { Prefs.setChatMode(c, chat, it); local++ },
                onRemove = { Prefs.removeChat(c, chat); local++ })
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun ChatCard(chat: String, mode: String, count: Int, digestTime: Int, onMode: (String) -> Unit, onRemove: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(chat)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(chat, color = Pal.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when (mode) {
                        Prefs.MODE_DIGEST -> "$count сообщ. · " +
                            if (digestTime >= 0) "выжимка в ${timeLabel(digestTime)}" else "время не задано"
                        Prefs.MODE_OFF -> "Не переводится"
                        else -> "Сразу на русском"
                    },
                    color = Pal.Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null, tint = Pal.Muted) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Убрать из списка") }, onClick = { menu = false; onRemove() })
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(Pal.Bg).padding(4.dp)
        ) {
            ModePill("Перевод", mode == Prefs.MODE_TRANSLATE, Pal.Green) { onMode(Prefs.MODE_TRANSLATE) }
            ModePill("Выжимка", mode == Prefs.MODE_DIGEST, Pal.Teal) { onMode(Prefs.MODE_DIGEST) }
            ModePill("Выкл", mode == Prefs.MODE_OFF, Pal.Muted) { onMode(Prefs.MODE_OFF) }
        }
    }
}

@Composable
private fun RowScope.ModePill(label: String, selected: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        Modifier.weight(1f).clip(RoundedCornerShape(50))
            .background(if (selected) color.copy(alpha = 0.22f) else Color.Transparent)
            .clickable { onClick() }.padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = if (selected) color else Pal.Muted, fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun UpdateBanner(st: Updater.State) {
    val c = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF0E3B4D), Color(0xFF103529))))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Filled.Refresh, null, tint = Pal.Green)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            when (st) {
                is Updater.State.Available -> {
                    Text("Есть новая версия", color = Pal.Text, fontWeight = FontWeight.Medium)
                    Text(st.info.name, color = Pal.Muted, fontSize = 13.sp)
                }
                is Updater.State.Downloading -> {
                    Text("Скачиваю… ${st.percent}%", color = Pal.Text, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { st.percent / 100f }, modifier = Modifier.fillMaxWidth(),
                        color = Pal.Green, trackColor = Pal.Bg)
                }
                else -> Text("Устанавливаю… подтверди на экране", color = Pal.Text)
            }
        }
        if (st is Updater.State.Available) {
            Spacer(Modifier.width(8.dp))
            Button(onClick = { Updater.install(c, st.info) }) { Text("Обновить") }
        }
    }
}

// ---------------------------------------------------------------- Digests tab

@Composable
private fun DigestsScreen(tick: Int, bump: () -> Unit) {
    val c = LocalContext.current
    val list = remember(tick) { Db.get(c).digests() }
    var busy by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("EEEE, d MMMM · HH:mm", Locale("ru")) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item {
            Button(
                onClick = {
                    busy = true
                    DigestMaker.runAsync(c.applicationContext, scheduled = false) { main.post { busy = false; bump() } }
                },
                enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)
            ) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(0xFF052E1B))
                    Spacer(Modifier.width(10.dp)); Text("Читаю переписку…")
                } else Text("Выжимка за последние 24 часа", fontSize = 15.sp)
            }
        }
        if (list.isEmpty()) item {
            EmptyState("Выжимок пока нет",
                "Отметь чаты режимом «Выжимка» на вкладке «Чаты» и выбери время — или нажми кнопку выше.")
        }
        items(list) { d ->
            Spacer(Modifier.height(14.dp))
            Text(fmt.format(Date(d.ts)).replaceFirstChar { it.uppercase() }, color = Pal.Muted, fontSize = 13.sp,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp))
            CardBox { DigestText(d.text) }
        }
    }
}

@Composable
private fun DigestText(text: String) {
    text.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
        val bullet = line.startsWith("•") || line.startsWith("-") || line.startsWith("*")
        when {
            !bullet && line.endsWith(":") -> {
                val waiting = line.startsWith("Ждут")
                Text(line.removeSuffix(":"), color = if (waiting) Pal.Amber else Pal.Green,
                    fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
            }
            bullet -> Row(Modifier.padding(vertical = 3.dp)) {
                Box(Modifier.padding(top = 8.dp).size(5.dp).clip(CircleShape).background(Pal.Teal))
                Spacer(Modifier.width(10.dp))
                Text(line.trimStart('•', '-', '*', ' '), color = Pal.Text, fontSize = 15.sp, lineHeight = 21.sp)
            }
            line.contains("ничего важного", ignoreCase = true) ->
                Text(line, color = Pal.Muted, fontSize = 14.sp)
            else -> Text(line, color = Pal.Text, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(vertical = 2.dp))
        }
    }
}

// ---------------------------------------------------------------- Journal tab

@Composable
private fun JournalScreen(tick: Int, bump: () -> Unit) {
    val c = LocalContext.current
    val list = remember(tick) { Prefs.entries(c) }
    val fmt = remember { SimpleDateFormat("d MMM, HH:mm", Locale("ru")) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        if (list.isEmpty()) item {
            EmptyState("Журнал пуст", "Здесь будут все переводы и твои ответы.")
        } else item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { Prefs.clearLog(c); bump() }) { Text("Очистить", color = Pal.Muted) }
            }
        }
        items(list) { e ->
            val mine = e.type == "out"
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp),
                horizontalAlignment = if (mine) Alignment.End else Alignment.Start) {
                Text(
                    (if (mine) "Ты → ${e.chat}" else "${e.chat}" + if (e.who.isNotEmpty() && e.who != e.chat) " · ${e.who}" else "") +
                        " · " + fmt.format(Date(e.t)),
                    color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                )
                Column(
                    Modifier.widthIn(max = 320.dp)
                        .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp,
                            bottomStart = if (mine) 16.dp else 4.dp, bottomEnd = if (mine) 4.dp else 16.dp))
                        .background(when (e.type) { "out" -> Pal.Out; "err" -> Color(0xFF3A1D22); else -> Pal.Bubble })
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    if (e.type == "err") {
                        Text("Ошибка перевода", color = Pal.Red, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(e.tr, color = Pal.Text, fontSize = 14.sp)
                    } else {
                        Text(e.orig, color = Pal.Muted, fontSize = 13.sp,
                            style = LocalTextStyle.current.copy(textDirection = TextDirection.Content))
                        Spacer(Modifier.height(4.dp))
                        Text(e.tr, color = Pal.Text, fontSize = 16.sp, lineHeight = 22.sp,
                            style = LocalTextStyle.current.copy(textDirection = TextDirection.Content))
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(tick: Int, bump: () -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current
    val setup = remember(tick) { readSetup(c) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { bump() }
    fun open(i: Intent) = try { c.startActivity(i) } catch (e: Exception) {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${c.packageName}")))
    }

    Scaffold(
        containerColor = Pal.Bg,
        topBar = {
            Row(Modifier.fillMaxWidth().background(Pal.Surface).statusBarsPadding().padding(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Pal.Text) }
                Text("Настройки", fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Pal.Text)
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp)) {

            // --- API key
            SectionTitle("Ключ Claude API")
            CardBox {
                var key by remember { mutableStateOf(Prefs.apiKey(c)) }
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, singleLine = true,
                    placeholder = { Text("sk-ant-…") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { Prefs.setApiKey(c, key); toast(c, "Ключ сохранён"); bump() }) { Text("Сохранить") }
                    Spacer(Modifier.width(12.dp))
                    Text(if (setup.key) "✓ ключ сохранён" else "ключ не задан",
                        color = if (setup.key) Pal.Green else Pal.Amber, fontSize = 13.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text("Хранится только на этом телефоне.", color = Pal.Muted, fontSize = 12.sp)
            }

            // --- permissions
            SectionTitle("Разрешения")
            CardBox {
                CheckRow("Доступ к уведомлениям", "Чтобы видеть новые сообщения WhatsApp", setup.listener) {
                    open(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
                CheckRow("Показ уведомлений", "Чтобы присылать переводы и выжимки", setup.notif) {
                    if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${c.packageName}")))
                }
                CheckRow("Батарея без ограничений", "Иначе Xiaomi усыпляет приложение", setup.battery) {
                    open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).setData(Uri.parse("package:${c.packageName}")))
                }
                CheckRow("Плавающий кружок", "Спецвозможности → Скачанные приложения", setup.bubble) {
                    open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                CheckRow("Автозапуск (Xiaomi)", "Проверь вручную — включить", null) {
                    open(Intent().setComponent(ComponentName("com.miui.securitycenter",
                        "com.miui.permcenter.autostart.AutoStartManagementActivity")))
                }
                Spacer(Modifier.height(8.dp))
                Text("Если Android пишет «Ограниченная настройка»: Настройки → Приложения → Переводчик WA → ⋮ → «Разрешить ограниченные настройки».",
                    color = Pal.Muted, fontSize = 12.sp, lineHeight = 17.sp)
            }

            // --- behaviour
            SectionTitle("Поведение")
            CardBox {
                var auto by remember { mutableStateOf(Prefs.autoMode(c)) }
                SwitchRow("Автоперевод экрана", "Перевод поверх иврита в любом приложении, без кнопки. Быстро: долгое нажатие на кружок", auto) {
                    auto = it; Prefs.setAutoMode(c, it)
                }
                var hide by remember { mutableStateOf(Prefs.hideWa(c)) }
                var onlyWa by remember { mutableStateOf(Prefs.bubbleOnlyWa(c)) }
                SwitchRow("Скрывать уведомления WhatsApp", "Оставлять только перевод", hide) { hide = it; Prefs.setHideWa(c, it) }
                SwitchRow("Кружок только в WhatsApp", "В других приложениях кружка не будет", onlyWa) { onlyWa = it; Prefs.setBubbleOnlyWa(c, it) }
            }

            // --- auto-translate apps
            val seen = remember(tick) { Prefs.autoSeenApps(c).toList() }
            if (seen.isNotEmpty()) {
                SectionTitle("Автоперевод в приложениях")
                CardBox {
                    val off = remember { mutableStateListOf<String>().apply { addAll(Prefs.autoOffApps(c)) } }
                    val pm = c.packageManager
                    seen.map { pkg ->
                        pkg to (try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg })
                    }.sortedBy { it.second.lowercase() }.forEach { (pkg, label) ->
                        SwitchRow(label, if (pkg in off) "не переводится" else "переводится автоматически", pkg !in off) { on ->
                            Prefs.setAutoApp(c, pkg, on); if (on) off.remove(pkg) else off.add(pkg)
                        }
                    }
                    Text("Приложение появляется здесь, когда в нём впервые встретился иврит.", color = Pal.Muted, fontSize = 12.sp)
                }
            }

            // --- updates
            SectionTitle("Обновления")
            CardBox {
                val st by Updater.state
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Версия ${Updater.currentName(c)}", color = Pal.Text, fontSize = 15.sp)
                        Text(
                            when (val x = st) {
                                is Updater.State.Checking -> "Проверяю…"
                                is Updater.State.UpToDate -> "У тебя последняя версия"
                                is Updater.State.Available -> "Доступна: ${x.info.name}"
                                is Updater.State.Downloading -> "Скачиваю… ${x.percent}%"
                                is Updater.State.Installing -> "Устанавливаю…"
                                is Updater.State.Error -> "Ошибка: ${x.msg}"
                                else -> "Обновления приходят с GitHub"
                            },
                            color = if (st is Updater.State.Error) Pal.Red else Pal.Muted, fontSize = 12.sp
                        )
                    }
                    when (val x = st) {
                        is Updater.State.Available -> Button(onClick = { Updater.install(c, x.info) }) { Text("Обновить") }
                        is Updater.State.Downloading, is Updater.State.Installing, is Updater.State.Checking ->
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        else -> OutlinedButton(onClick = { Updater.check(c) }) { Text("Проверить") }
                    }
                }
            }

            // --- test
            SectionTitle("Проверка перевода")
            CardBox {
                var text by remember { mutableStateOf("שלום, מה שלומך? מחר המשמרת מתחילה בשבע") }
                var out by remember { mutableStateOf("") }
                var busy by remember { mutableStateOf(false) }
                OutlinedTextField(value = text, onValueChange = { text = it }, modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content))
                Spacer(Modifier.height(10.dp))
                Button(onClick = {
                    busy = true; out = ""
                    Store.io.execute {
                        val r = try { Claude.auto(c, text) } catch (e: TranslateException) { "Ошибка: ${e.message}" }
                        main.post { out = r; busy = false }
                    }
                }, enabled = !busy) { Text(if (busy) "Перевожу…" else "Перевести") }
                if (out.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Pal.Bubble).padding(12.dp)) {
                        Text(out, color = if (out.startsWith("Ошибка")) Pal.Red else Pal.Text, fontSize = 16.sp,
                            style = LocalTextStyle.current.copy(textDirection = TextDirection.Content))
                    }
                }
            }

            // --- model
            SectionTitle("Модель Claude")
            CardBox {
                var model by remember { mutableStateOf(Prefs.model(c)) }
                OutlinedTextField(value = model, onValueChange = { model = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp))
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = { Prefs.setModel(c, model); toast(c, "Сохранено") }) { Text("Сохранить модель") }
            }

            Spacer(Modifier.height(24.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Logo(24); Spacer(Modifier.width(8.dp))
                val v = remember { c.packageManager.getPackageInfo(c.packageName, 0).versionName }
                Text("Переводчик WA $v · Printix Lab", color = Pal.Muted, fontSize = 12.sp)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun CheckRow(title: String, sub: String, ok: Boolean?, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onFix() }.padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val (icon, tint) = when (ok) {
            true -> Icons.Filled.CheckCircle to Pal.Green
            false -> Icons.Filled.Warning to Pal.Amber
            null -> Icons.Filled.Info to Pal.Muted
        }
        Icon(icon, null, tint = tint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = Pal.Text, fontSize = 15.sp)
            Text(sub, color = Pal.Muted, fontSize = 12.sp)
        }
        if (ok != true) Text("Включить", color = Pal.Green, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun SwitchRow(title: String, sub: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Pal.Text, fontSize = 15.sp)
            Text(sub, color = Pal.Muted, fontSize = 12.sp)
        }
        Switch(checked = value, onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Pal.Teal, checkedThumbColor = Color.White))
    }
}

package lab.printix.drive

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat

val Bg = Color(0xFF12141C)
val CardBg = Color(0xFF1E2230)
val Line = Color(0xFF2C3142)
val Ink = Color(0xFFF2F3F7)
val Muted = Color(0xFF8E93A6)
val Accent = Color(0xFFFF8A3D)
val Green = Color(0xFF2EB872)
val Yellow = Color(0xFFFFC233)
val Red = Color(0xFFE5484D)

sealed class Screen {
    object Home : Screen()
    object Trips : Screen()
    data class Detail(val id: String) : Screen()
    object Settings : Screen()
}

class MainActivity : ComponentActivity() {
    private val askPerms = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(this); Store.init(this)
        val need = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) need += Manifest.permission.POST_NOTIFICATIONS
        if (need.any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED })
            askPerms.launch(need.toTypedArray())
        else if (Prefs.auto) {
            Motion.start(this)
            if (Live.mode.value == Live.Mode.OFF) TripService.send(this, TripService.ACT_AUTO)
        }
        Updater.check(this, quiet = true)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Accent, background = Bg, surface = CardBg,
                onPrimary = Color.White, onSurface = Ink, onBackground = Ink)) {
                Surface(Modifier.fillMaxSize(), color = Bg) { App() }
            }
        }
    }

    override fun onResume() { super.onResume(); Live.uiVisible = true }
    override fun onPause() { super.onPause(); Live.uiVisible = false }

    fun keepScreenOn(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
}

fun hasLocation(c: android.content.Context) =
    ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

fun askBattery(c: android.content.Context) {
    val pm = c.getSystemService(PowerManager::class.java)
    if (pm.isIgnoringBatteryOptimizations(c.packageName)) return
    try {
        c.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${c.packageName}")))
    } catch (_: Exception) {}
}

@Composable
fun App() {
    val c = LocalContext.current
    var screen by remember { mutableStateOf<Screen>(Screen.Home) }
    val driving = Live.mode.value == Live.Mode.DRIVING
    LaunchedEffect(driving, screen) { (c as? MainActivity)?.keepScreenOn(driving && screen == Screen.Home) }
    val back: () -> Unit = {
        screen = when (screen) { is Screen.Detail -> Screen.Trips; else -> Screen.Home }
    }
    BackHandler(enabled = screen != Screen.Home) { back() }
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        UpdateBanner()
        Box(Modifier.weight(1f)) {
            when (val s = screen) {
                Screen.Home -> HomeScreen(go = { screen = it })
                Screen.Trips -> TripsScreen(back, open = { screen = Screen.Detail(it) })
                is Screen.Detail -> DetailScreen(s.id, back)
                Screen.Settings -> SettingsScreen(back)
            }
        }
    }
}

@Composable
fun UpdateBanner() {
    val c = LocalContext.current
    when (val s = Updater.state.value) {
        is Updater.State.Available -> Banner("Есть новая версия: ${s.info.name}", "Обновить") { Updater.install(c, s.info) }
        is Updater.State.Downloading -> Banner("Скачиваю обновление… ${s.percent}%", null) {}
        is Updater.State.Installing -> {
            // если за 20 секунд ничего не произошло — дать нажать ещё раз или скачать вручную
            var now by remember { mutableStateOf(System.currentTimeMillis()) }
            LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1000) } }
            if (now - Updater.installStarted < 20_000) Banner("Устанавливаю…", null) {}
            else Banner("Установка не началась", "Скачать") {
                val url = Updater.lastInfo?.url ?: "https://github.com/ShakhovAlexey/Translater/releases"
                c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                Updater.state.value = Updater.State.Idle
            }
        }
        is Updater.State.NeedConfirm -> Banner("Обновление скачано", "Установить") {
            try { c.startActivity(s.intent) } catch (e: Exception) {
                Updater.state.value = Updater.State.Error("не удалось открыть установщик")
            }
        }
        is Updater.State.UpToDate -> Banner("У тебя последняя версия", "OK") { Updater.state.value = Updater.State.Idle }
        is Updater.State.Error -> Banner("Обновление: ${s.msg}", "OK") { Updater.state.value = Updater.State.Idle }
        else -> {}
    }
}

@Composable
private fun Banner(text: String, button: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Accent).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = Color.White, modifier = Modifier.weight(1f), fontSize = 14.sp)
        if (button != null) TextButton(onClick) { Text(button, color = Color.White, fontWeight = FontWeight.Bold) }
    }
}

// ---------- общие элементы ----------

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) TextButton(onBack) { Text("‹ Назад", fontSize = 16.sp, color = Accent) }
        else Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun Card2(modifier: Modifier = Modifier, color: Color = CardBg, onClick: (() -> Unit)? = null,
          content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(color)
    Column((if (onClick != null) m.clickable(onClick = onClick) else m).padding(16.dp), content = content)
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, color: Color = Accent, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier.fillMaxWidth().height(56.dp), enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White)) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Chip2(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50))
        .background(if (selected) Accent else Line)
        .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(text, color = Ink, fontSize = 15.sp)
    }
}

fun scoreColor(s: Int) = when { s >= 85 -> Green; s >= 70 -> Yellow; else -> Red }

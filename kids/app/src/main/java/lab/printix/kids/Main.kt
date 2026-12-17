package lab.printix.kids

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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

val Purple = Color(0xFF6C4CF1)
val Orange = Color(0xFFFF8A3D)
val Green = Color(0xFF2EB872)
val Red = Color(0xFFE5484D)
val Gold = Color(0xFFFFC233)
val Bg = Color(0xFFF6F3FF)
val Ink = Color(0xFF1E1B2E)
val Muted = Color(0xFF77738A)

sealed class Screen {
    object Entry : Screen()
    object ParentHome : Screen()
    object Confirm : Screen()
    object Tasks : Screen()
    data class EditTask(val task: Task?) : Screen()
    object KidHome : Screen()
}

class MainActivity : ComponentActivity() {
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Repo.init(this)
        if (Build.VERSION.SDK_INT >= 33) askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        Updater.check(this, quiet = true)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Purple, secondary = Orange, background = Bg,
                surface = Color.White, onPrimary = Color.White)) {
                Surface(Modifier.fillMaxSize(), color = Bg) { App() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Repo.start() // после полуночи переподпишется на новый день
    }
}

@Composable
fun App() {
    val c = LocalContext.current
    if (!Repo.configured) { NoBase(); return }
    var screen by remember {
        mutableStateOf<Screen>(when (Repo.role) {
            "parent" -> Screen.ParentHome
            "kid" -> Screen.KidHome
            else -> Screen.Entry
        })
    }
    LaunchedEffect(screen) {
        if (screen != Screen.Entry) { Repo.start(); Notify.schedule(c) }
    }
    // после полуночи — переключиться на новый день, даже если приложение не закрывали
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); Repo.start() } }
    val back: () -> Unit = {
        screen = when (screen) {
            is Screen.EditTask -> Screen.Tasks
            Screen.Confirm, Screen.Tasks -> Screen.ParentHome
            else -> screen
        }
    }
    BackHandler(enabled = screen is Screen.EditTask || screen == Screen.Confirm || screen == Screen.Tasks) { back() }
    Column(Modifier.fillMaxSize().systemBarsPadding()) {
        UpdateBanner()
        Box(Modifier.weight(1f)) {
            when (val s = screen) {
                Screen.Entry -> EntryScreen(onDone = { screen = if (Repo.role == "kid") Screen.KidHome else Screen.ParentHome })
                Screen.ParentHome -> ParentHome(go = { screen = it }, onLogout = { Notify.cancel(c); Repo.logout(); screen = Screen.Entry })
                Screen.Confirm -> ConfirmScreen(back)
                Screen.Tasks -> TasksScreen(back, edit = { screen = Screen.EditTask(it) })
                is Screen.EditTask -> EditTaskScreen(s.task, back)
                Screen.KidHome -> KidHome(onLogout = { Notify.cancel(c); Repo.logout(); screen = Screen.Entry })
            }
        }
    }
}

@Composable
fun NoBase() {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("🔌", fontSize = 64.sp)
        Spacer(Modifier.height(16.dp))
        Text("База ещё не подключена", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
        Spacer(Modifier.height(8.dp))
        Text("В этой версии нет настроек Firebase. Следующее обновление их добавит — оно придёт само.",
            textAlign = TextAlign.Center, color = Muted)
    }
}

@Composable
fun UpdateBanner() {
    val c = LocalContext.current
    when (val s = Updater.state.value) {
        is Updater.State.Available -> Banner("Есть новая версия: ${s.info.name}", "Обновить") { Updater.install(c, s.info) }
        is Updater.State.Downloading -> Banner("Скачиваю обновление… ${s.percent}%", null) {}
        is Updater.State.Installing -> Banner("Устанавливаю…", null) {}
        is Updater.State.UpToDate -> Banner("У тебя последняя версия", "OK") { Updater.state.value = Updater.State.Idle }
        is Updater.State.Error -> Banner("Обновление: ${s.msg}", "OK") { Updater.state.value = Updater.State.Idle }
        else -> {}
    }
}

@Composable
private fun Banner(text: String, button: String?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(Purple).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = Color.White, modifier = Modifier.weight(1f), fontSize = 14.sp)
        if (button != null) TextButton(onClick) { Text(button, color = Gold, fontWeight = FontWeight.Bold) }
    }
}

// ---------- общие элементы ----------

@Composable
fun TopBar(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) TextButton(onBack) { Text("‹ Назад", fontSize = 16.sp) }
        else Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun Card2(modifier: Modifier = Modifier, color: Color = Color.White, onClick: (() -> Unit)? = null,
          content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(color)
    Column((if (onClick != null) m.clickable(onClick = onClick) else m).padding(16.dp), content = content)
}

@Composable
fun Badge2(text: String, color: Color) {
    Box(Modifier.clip(RoundedCornerShape(50)).background(color).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(text, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Avatar(emoji: String, size: Int = 52) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(Color(0xFFEDE7FF)), contentAlignment = Alignment.Center) {
        Text(emoji, fontSize = (size * 0.55).sp)
    }
}

@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, color: Color = Purple, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, modifier.fillMaxWidth().height(56.dp), enabled = enabled, shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color)) {
        Text(text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun Chip2(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(50))
        .background(if (selected) Purple else Color(0xFFEDE7FF))
        .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp)) {
        Text(text, color = if (selected) Color.White else Ink, fontSize = 15.sp)
    }
}

/** Склонение: 1 балл, 2 балла, 5 баллов. */
fun points(n: Long): String {
    val a = kotlin.math.abs(n) % 100; val b = a % 10
    val w = when { a in 11..14 -> "баллов"; b == 1L -> "балл"; b in 2..4 -> "балла"; else -> "баллов" }
    return "$n $w"
}

package lab.printix.kids

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// =============== Экран 8. Мои дела ===============

@Composable
fun KidHome(onLogout: () -> Unit) {
    val c = LocalContext.current
    val me = Repo.kids.value.firstOrNull { it.id == Repo.myKidId }
    val marks = Repo.marks.value
    val tasks = Repo.tasks.value.filter { Rules.visibleToday(it, Repo.myKidId, marks) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(setOf<String>()) }
    var photoTask by remember { mutableStateOf<Task?>(null) }
    var menu by remember { mutableStateOf(false) }
    var askLogout by remember { mutableStateOf(false) }

    val shot = remember { File(c.cacheDir, "photos/shot.jpg").also { it.parentFile?.mkdirs() } }
    val shotUri: Uri = remember { FileProvider.getUriForFile(c, c.packageName + ".files", shot) }

    fun send(t: Task, photo: String?) {
        busy = busy + t.id
        scope.launch {
            try { Repo.markDone(t, Repo.myKidId, photo) }
            catch (e: Exception) { Toast.makeText(c, "Не отправилось. Проверь интернет.", Toast.LENGTH_LONG).show() }
            busy = busy - t.id
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val t = photoTask ?: return@rememberLauncherForActivityResult
        photoTask = null
        if (!ok) return@rememberLauncherForActivityResult
        busy = busy + t.id
        scope.launch {
            val b64 = withContext(Dispatchers.Default) { Photos.compress(c, shotUri) }
            busy = busy - t.id
            if (b64 == null) Toast.makeText(c, "Фото не получилось, попробуй ещё раз", Toast.LENGTH_LONG).show()
            else send(t, b64)
        }
    }

    fun tap(t: Task) {
        val m = marks[Rules.markId(t, Repo.myKidId)]
        if (t.id in busy || m?.status == "pending" || m?.status == "accepted") return
        if (t.photo) {
            photoTask = t
            runCatching { camera.launch(shotUri) }.onFailure {
                photoTask = null; Toast.makeText(c, "Не нашёл камеру", Toast.LENGTH_LONG).show()
            }
        } else send(t, null)
    }

    if (me == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    Column(Modifier.fillMaxSize()) {
        // шапка
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(me.avatar, 56)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Привет, ${me.name}!", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text(if (me.small) "Мои дела на сегодня" else "Мои дела", color = Muted)
            }
            Box {
                TextButton({ menu = true }) { Text("⋮", fontSize = 22.sp) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Проверить обновления") }, { menu = false; Updater.check(c) })
                    DropdownMenuItem({ Text("Выйти") }, { menu = false; askLogout = true })
                }
            }
        }
        if (me.small) SmallKid(me, tasks, marks, busy, ::tap) else Teen(me, tasks, marks, busy, ::tap)
    }

    if (askLogout) AlertDialog({ askLogout = false },
        confirmButton = { TextButton({ askLogout = false; onLogout() }) { Text("Выйти", color = Red) } },
        dismissButton = { TextButton({ askLogout = false }) { Text("Остаться") } },
        title = { Text("Выйти?") }, text = { Text("Чтобы войти снова, понадобится код семьи и твой пароль.") })
}

// ---------- дочке: большие карточки и звёздочки ----------

@Composable
private fun SmallKid(me: Kid, tasks: List<Task>, marks: Map<String, Mark>, busy: Set<String>, tap: (Task) -> Unit) {
    val sorted = tasks.sortedBy { it.bonus }
    val done = tasks.count { marks[Rules.markId(it, me.id)]?.status == "accepted" }
    LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(span = { GridItemSpan(2) }) {
            Card2(color = Color(0xFFFFF1C9)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("⭐", fontSize = 48.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${me.balance}", fontSize = 40.sp, fontWeight = FontWeight.Black, color = Orange)
                        Text("моих звёздочек", color = Ink)
                    }
                    Text("$done / ${tasks.size}\nсделано", textAlign = TextAlign.End, color = Muted)
                }
            }
        }
        if (tasks.isEmpty()) item(span = { GridItemSpan(2) }) { Empty() }
        items(sorted, key = { it.id }) { t ->
            val m = marks[Rules.markId(t, me.id)]
            val (bg, label) = when (m?.status) {
                "pending" -> Color(0xFFFFF4D6) to "⏳ Ждёт проверки"
                "accepted" -> Color(0xFFD9F7E6) to "⭐ Молодец!"
                "returned" -> Color(0xFFFFE1E1) to "↩ Доделай"
                else -> Color.White to (if (t.photo) "📷 Нажми и сфотографируй" else "Нажми, когда сделаешь")
            }
            Column(Modifier.clip(RoundedCornerShape(24.dp)).background(bg).clickable { tap(t) }.padding(14.dp)
                .heightIn(min = 170.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth()) {
                    if (t.bonus) Box(Modifier.align(Alignment.TopEnd)) { Badge2("+${t.points} ⭐", Orange) }
                }
                Text(t.icon, fontSize = 56.sp)
                Text(t.title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ink, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                if (t.id in busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp)
                else Text(label, fontSize = 13.sp, color = Muted, textAlign = TextAlign.Center)
                if (m?.status == "returned" && m.comment.isNotBlank())
                    Text("«${m.comment}»", fontSize = 13.sp, color = Red, textAlign = TextAlign.Center)
            }
        }
    }
}

// ---------- сыну: список с баллами ----------

@Composable
private fun Teen(me: Kid, tasks: List<Task>, marks: Map<String, Mark>, busy: Set<String>, tap: (Task) -> Unit) {
    val week = Repo.weekPoints.value[me.id] ?: 0L
    val normal = tasks.filter { !it.bonus }
    val bonus = tasks.filter { it.bonus }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card2(color = Purple) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text("Баланс", color = Color.White.copy(alpha = 0.8f))
                        Text(points(me.balance), fontSize = 32.sp, fontWeight = FontWeight.Black, color = Color.White)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("за неделю", color = Color.White.copy(alpha = 0.8f))
                        Text("+$week", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Gold)
                    }
                }
            }
        }
        if (tasks.isEmpty()) item { Empty() }
        if (normal.isNotEmpty()) item { SectionTitle("Обязательные", "без баллов") }
        items(normal, key = { it.id }) { t -> TeenRow(t, marks[Rules.markId(t, me.id)], t.id in busy) { tap(t) } }
        if (bonus.isNotEmpty()) item { SectionTitle("Бонусные ⭐", "за баллы") }
        items(bonus, key = { it.id }) { t -> TeenRow(t, marks[Rules.markId(t, me.id)], t.id in busy) { tap(t) } }
    }
}

@Composable
private fun SectionTitle(title: String, sub: String) {
    Row(Modifier.padding(top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.Bottom) {
        Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Ink)
        Spacer(Modifier.width(8.dp)); Text(sub, color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun TeenRow(t: Task, m: Mark?, busy: Boolean, onDone: () -> Unit) {
    Card2 {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t.icon, fontSize = 28.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(t.title, fontWeight = FontWeight.Bold, color = Ink)
                Text(Rules.repeatText(t) + (if (t.photo) " · 📷" else "") + (if (t.bonus) " · +${t.points}" else ""),
                    color = Muted, fontSize = 13.sp)
                if (m?.status == "returned") Text("Доделать: " + m.comment.ifBlank { "посмотри ещё раз" }, color = Red, fontSize = 13.sp)
            }
            when {
                busy -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                m?.status == "pending" -> Badge2("на проверке", Gold)
                m?.status == "accepted" -> Badge2("✓ принято", Green)
                else -> Button(onDone, shape = RoundedCornerShape(12.dp), contentPadding = PaddingValues(horizontal = 14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = if (t.bonus) Orange else Purple)) {
                    Text(if (t.photo) "📷 Сделал" else "Сделал")
                }
            }
        }
    }
}

@Composable
private fun Empty() {
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("🌤️", fontSize = 56.sp)
        Text("На сегодня заданий нет", color = Muted, fontSize = 17.sp)
    }
}

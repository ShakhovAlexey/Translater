package lab.printix.kids

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

// =============== Экран 2. Главная родителя ===============

@Composable
fun ParentHome(go: (Screen) -> Unit, onLogout: () -> Unit) {
    val kids = Repo.kids.value
    val tasks = Repo.tasks.value
    val marks = Repo.marks.value
    val pending = marks.values.filter { it.status == "pending" }
    var showCodes by remember { mutableStateOf(false) }
    var addKid by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var kidMenu by remember { mutableStateOf<Kid?>(null) }
    val ctx = LocalContext.current

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar(Repo.familyName.value.ifEmpty { "Семья" }) {
            TextButton({ showCodes = true }) { Text("Коды") }
            Box {
                TextButton({ menu = true }) { Text("⋮", fontSize = 22.sp) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Проверить обновления") }, { menu = false; Updater.check(ctx) })
                    DropdownMenuItem({ Text("Выйти на этом телефоне") }, { menu = false; onLogout() })
                }
            }
        }
        if (!Repo.online.value) Text("Нет связи с базой — покажу, что успел сохранить", color = Red,
            modifier = Modifier.padding(horizontal = 16.dp), fontSize = 13.sp)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            kids.forEach { k ->
                val today = tasks.filter { Rules.visibleToday(it, k.id, marks) }
                val done = today.count { marks[Rules.markId(it, k.id)]?.status == "accepted" }
                val wait = pending.count { it.kidId == k.id }
                Card2(onClick = { kidMenu = k }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(k.avatar, 56)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(k.name, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Ink)
                            Text("Сегодня сделано: $done из ${today.size}", color = Muted, fontSize = 14.sp)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(if (k.small) "⭐ ${k.balance}" else points(k.balance), fontSize = 20.sp,
                                fontWeight = FontWeight.Black, color = Orange)
                            if (wait > 0) { Spacer(Modifier.height(4.dp)); Badge2("ждут: $wait", Red) }
                        }
                    }
                    if (today.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator({ done.toFloat() / today.size }, Modifier.fillMaxWidth().height(8.dp)
                            .clip(RoundedCornerShape(4.dp)), color = Green, trackColor = Color(0xFFE6E1F5))
                    }
                }
            }
            if (kids.isEmpty()) Card2(color = Color(0xFFFFF4E5)) {
                Text("Начни с того, что добавь детей 👇", fontWeight = FontWeight.Bold, color = Ink)
                Text("Потом введи детский код на их телефонах.", color = Muted)
            }
            OutlinedButton({ addKid = true }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) { Text("+ Добавить ребёнка") }

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("✅", "Подтвердить", if (pending.isNotEmpty()) "${pending.size}" else null, Modifier.weight(1f)) { go(Screen.Confirm) }
                Tile("📋", "Задания", null, Modifier.weight(1f)) { go(Screen.Tasks) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("🎁", "Награды", "скоро", Modifier.weight(1f), dim = true) {}
                Tile("📊", "Итоги", "скоро", Modifier.weight(1f), dim = true) {}
            }
            Spacer(Modifier.height(8.dp))
            Text("Версия ${Updater.currentName(ctx)}", color = Muted, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showCodes) AlertDialog({ showCodes = false }, confirmButton = { TextButton({ showCodes = false }) { Text("Понятно") } },
        title = { Text("Коды семьи") }, text = { CodesCard() })

    if (addKid) AddKidDialog { addKid = false }

    kidMenu?.let { k ->
        AlertDialog({ kidMenu = null }, confirmButton = { TextButton({ kidMenu = null }) { Text("Закрыть") } },
            title = { Text("${k.avatar} ${k.name}") },
            text = {
                Column {
                    Text("Возраст: ${k.age}. Заработано всего: ${points(k.earned)}.", color = Muted)
                    Spacer(Modifier.height(12.dp))
                    OutlinedButton({ Repo.resetSecret(k); kidMenu = null }, Modifier.fillMaxWidth()) {
                        Text("Сбросить пароль (забыл)")
                    }
                    Text("После сброса ${k.name} при входе придумает новый пароль.", color = Muted, fontSize = 12.sp)
                }
            })
    }
}

@Composable
private fun Tile(emoji: String, title: String, badge: String?, modifier: Modifier, dim: Boolean = false, onClick: () -> Unit) {
    Box(modifier.height(104.dp).clip(RoundedCornerShape(20.dp)).background(if (dim) Color(0xFFECE9F3) else Color.White)
        .clickable(enabled = !dim, onClick = onClick).padding(14.dp)) {
        Column(Modifier.align(Alignment.BottomStart)) {
            Text(emoji, fontSize = 30.sp)
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = if (dim) Muted else Ink)
        }
        if (badge != null) Box(Modifier.align(Alignment.TopEnd)) { Badge2(badge, if (dim) Muted else Red) }
    }
}

@Composable
private fun AddKidDialog(close: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var age by remember { mutableStateOf("") }
    AlertDialog(close,
        confirmButton = {
            TextButton({ Repo.addKid(name.trim(), age.toIntOrNull() ?: 7); close() },
                enabled = name.isNotBlank() && age.toIntOrNull() != null) { Text("Добавить") }
        },
        dismissButton = { TextButton(close) { Text("Отмена") } },
        title = { Text("Новый ребёнок") },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, label = { Text("Имя") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(age, { age = it.filter { c -> c.isDigit() }.take(2) }, label = { Text("Возраст") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                Spacer(Modifier.height(8.dp))
                Text("До 10 лет — экран с большими картинками, звёздочки и пароль-картинка. С 10 — список, баллы и пароль из 4 цифр.",
                    color = Muted, fontSize = 13.sp)
            }
        })
}

// =============== Экран 3. Подтверждение ===============

@Composable
fun ConfirmScreen(back: () -> Unit) {
    val kids = Repo.kids.value.associateBy { it.id }
    val pending = Repo.marks.value.values.filter { it.status == "pending" }.sortedBy { it.ts }
    val scope = rememberCoroutineScope()
    var giveBack by remember { mutableStateOf<Mark?>(null) }
    var photoOf by remember { mutableStateOf<Mark?>(null) }
    var busy by remember { mutableStateOf(setOf<String>()) }

    fun accept(m: Mark) {
        busy = busy + m.id
        scope.launch { runCatching { Repo.accept(m) }; busy = busy - m.id }
    }

    Column(Modifier.fillMaxSize()) {
        TopBar("Подтвердить", back) {
            if (pending.size > 1) TextButton({ pending.filter { !it.hasPhoto }.forEach { accept(it) } }) {
                Text("Принять всё без фото")
            }
        }
        if (pending.isEmpty()) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("🎉", fontSize = 64.sp); Text("Всё проверено", fontSize = 20.sp, color = Muted)
            }
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(pending, key = { it.id }) { m ->
                val k = kids[m.kidId]
                Card2 {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(m.icon, fontSize = 36.sp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.title, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Ink)
                            Text("${k?.avatar ?: ""} ${k?.name ?: "?"} · ${Dates.dayTime(m.ts)}", color = Muted, fontSize = 14.sp)
                        }
                        if (m.bonus) Badge2("+${m.points}", Orange) else Badge2("обычное", Muted)
                    }
                    if (m.hasPhoto) {
                        Spacer(Modifier.height(8.dp))
                        TextButton({ photoOf = m }) { Text("📷 Посмотреть фото") }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ accept(m) }, Modifier.weight(1f).height(48.dp), enabled = m.id !in busy,
                            shape = RoundedCornerShape(14.dp), colors = ButtonDefaults.buttonColors(containerColor = Green)) {
                            Text("Принять", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton({ giveBack = m }, Modifier.weight(1f).height(48.dp), enabled = m.id !in busy,
                            shape = RoundedCornerShape(14.dp)) { Text("Вернуть", color = Red) }
                    }
                }
            }
        }
    }

    giveBack?.let { m -> GiveBackDialog(m) { giveBack = null } }
    photoOf?.let { m -> PhotoDialog(m) { photoOf = null } }
}

@Composable
private fun GiveBackDialog(m: Mark, close: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val quick = listOf("Сделай аккуратнее", "Доделай до конца", "На фото не видно", "Давай вместе посмотрим")
    AlertDialog(close,
        confirmButton = { TextButton({ Repo.giveBack(m, text.trim()); close() }) { Text("Вернуть") } },
        dismissButton = { TextButton(close) { Text("Отмена") } },
        title = { Text("Вернуть: ${m.title}") },
        text = {
            Column {
                Text("Баллы не снимаются — просто надо доделать и отметить снова.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it }, label = { Text("Комментарий") }, minLines = 2)
                Spacer(Modifier.height(8.dp))
                quick.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 3.dp)) {
                        row.forEach { q -> Chip2(q, text == q) { text = q } }
                    }
                }
            }
        })
}

@Composable
private fun PhotoDialog(m: Mark, close: () -> Unit) {
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(m.id) {
        val b64 = runCatching { Repo.photo(m.id) }.getOrNull()
        bmp = b64?.let { Photos.decode(it) }; failed = bmp == null
    }
    AlertDialog(close, confirmButton = { TextButton(close) { Text("Закрыть") } }, title = { Text(m.title) }, text = {
        when {
            bmp != null -> Image(bmp!!.asImageBitmap(), null, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.FillWidth)
            failed -> Text("Фото не загрузилось", color = Red)
            else -> CircularProgressIndicator()
        }
    })
}

// =============== Экран 4. Задания ===============

@Composable
fun TasksScreen(back: () -> Unit, edit: (Task?) -> Unit) {
    val kids = Repo.kids.value.associateBy { it.id }
    val tasks = Repo.tasks.value
    var templates by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        TopBar("Задания", back)
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BigButton("+ Задание", Modifier.weight(1f)) { edit(null) }
            BigButton("Шаблоны", Modifier.weight(1f), color = Orange, enabled = kids.isNotEmpty()) { templates = true }
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(false to "Обычные дела (без баллов)", true to "Бонусные (за баллы)").forEach { (bonus, title) ->
                val list = tasks.filter { it.bonus == bonus }
                item { Text(title, fontWeight = FontWeight.Bold, color = Muted, modifier = Modifier.padding(top = 8.dp)) }
                if (list.isEmpty()) item { Text("пока нет", color = Muted, fontSize = 14.sp) }
                items(list, key = { it.id }) { t ->
                    Card2(onClick = { edit(t) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(t.icon, fontSize = 30.sp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(t.title, fontWeight = FontWeight.Bold, color = Ink)
                                val who = when (t.target) {
                                    "shared" -> "общее"
                                    else -> t.kidIds.mapNotNull { kids[it]?.name }.joinToString(", ")
                                }
                                Text(Rules.repeatText(t) + " · " + who + (if (t.photo) " · 📷" else ""), color = Muted, fontSize = 13.sp)
                            }
                            if (t.bonus) Badge2("+${t.points}", Orange)
                        }
                    }
                }
            }
        }
    }
    if (templates) TemplatesDialog { templates = false }
}

@Composable
private fun TemplatesDialog(close: () -> Unit) {
    val kids = Repo.kids.value
    var kid by remember { mutableStateOf(kids.first()) }
    val list = if (kid.small) TEMPLATES_7 else TEMPLATES_14
    val existing = Repo.tasks.value.filter { kid.id in it.kidIds }.map { it.title }.toSet()
    var picked by remember(kid.id) { mutableStateOf(list.filter { it.title !in existing }.map { it.title }.toSet()) }
    AlertDialog(close,
        confirmButton = {
            TextButton({
                list.filter { it.title in picked }.forEach { tp ->
                    Repo.saveTask(Task("", tp.title, tp.icon, tp.points, tp.bonus, tp.repeat, tp.days, tp.photo,
                        "one", listOf(kid.id), true, 0))
                }
                close()
            }, enabled = picked.isNotEmpty()) { Text("Добавить (${picked.size})") }
        },
        dismissButton = { TextButton(close) { Text("Отмена") } },
        title = { Text("Шаблоны") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    kids.forEach { k -> Chip2("${k.avatar} ${k.name}", k.id == kid.id) { kid = k } }
                }
                Text(if (kid.small) "Для 7 лет" else "Для 14 лет", color = Muted, fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 8.dp))
                list.forEach { tp ->
                    val on = tp.title in picked
                    Row(Modifier.fillMaxWidth().clickable { picked = if (on) picked - tp.title else picked + tp.title }
                        .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, { picked = if (on) picked - tp.title else picked + tp.title })
                        Text(tp.icon + " " + tp.title, Modifier.weight(1f), color = if (tp.title in existing) Muted else Ink)
                        Text(if (tp.bonus) "+${tp.points}" else "", color = Orange, fontWeight = FontWeight.Bold)
                    }
                }
            }
        })
}

@Composable
fun EditTaskScreen(task: Task?, back: () -> Unit) {
    val kids = Repo.kids.value
    var title by remember { mutableStateOf(task?.title ?: "") }
    var icon by remember { mutableStateOf(task?.icon ?: TASK_ICONS[0]) }
    var bonus by remember { mutableStateOf(task?.bonus ?: false) }
    var pts by remember { mutableStateOf((task?.points ?: 10).takeIf { it > 0 }?.toString() ?: "10") }
    var repeat by remember { mutableStateOf(task?.repeat ?: "daily") }
    var days by remember { mutableStateOf(task?.days?.toSet() ?: setOf(1, 2, 3, 4, 5)) }
    var photo by remember { mutableStateOf(task?.photo ?: false) }
    var target by remember { mutableStateOf(task?.target ?: if (kids.size > 1) "both" else "one") }
    var oneKid by remember { mutableStateOf(task?.kidIds?.firstOrNull() ?: kids.firstOrNull()?.id ?: "") }
    var pickIcon by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val kidIds = if (target == "one") listOf(oneKid) else kids.map { it.id }
    val ok = title.isNotBlank() && kidIds.all { it.isNotEmpty() } && kidIds.isNotEmpty() &&
        (!bonus || (pts.toIntOrNull() ?: 0) > 0) && (repeat != "days" || days.isNotEmpty())

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TopBar(if (task == null) "Новое задание" else "Задание", back)
        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).clickable { pickIcon = true },
                    contentAlignment = Alignment.Center) { Text(icon, fontSize = 36.sp) }
                Spacer(Modifier.width(12.dp))
                OutlinedTextField(title, { title = it }, Modifier.weight(1f), label = { Text("Название") },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            }

            Section("Тип") {
                Chip2("Обычное", !bonus) { bonus = false }
                Chip2("Бонусное ⭐", bonus) { bonus = true }
            }
            Text(if (bonus) "Дело сверх нормы — за него баллы." else "Обязательное дело — без баллов.", color = Muted, fontSize = 13.sp)
            if (bonus) OutlinedTextField(pts, { pts = it.filter { c -> c.isDigit() }.take(4) }, label = { Text("Баллы") },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))

            Section("Повтор") {
                Chip2("Каждый день", repeat == "daily") { repeat = "daily" }
                Chip2("Дни недели", repeat == "days") { repeat = "days" }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip2("Раз в неделю", repeat == "weekly") { repeat = "weekly" }
                Chip2("Один раз", repeat == "once") { repeat = "once" }
            }
            if (repeat == "days") Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (1..7).forEach { d ->
                    val on = d in days
                    Box(Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (on) Purple else Color(0xFFEDE7FF))
                        .clickable { days = if (on) days - d else days + d }, contentAlignment = Alignment.Center) {
                        Text(Dates.dayNames[d - 1], color = if (on) Color.White else Ink, fontSize = 14.sp)
                    }
                }
            }

            Section("Для кого") {
                if (kids.size > 1) {
                    Chip2("Один", target == "one") { target = "one" }
                    Chip2("Оба", target == "both") { target = "both" }
                    Chip2("Общее", target == "shared") { target = "shared" }
                }
            }
            if (target == "one" || kids.size <= 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                kids.forEach { k -> Chip2("${k.avatar} ${k.name}", oneKid == k.id) { oneKid = k.id; target = "one" } }
            }
            Text(when (target) {
                "both" -> "У каждого своё задание, баллы каждому."
                "shared" -> "Одно дело на двоих: кто сделал, тот и получает."
                else -> ""
            }, color = Muted, fontSize = 13.sp)
            if (kids.isEmpty()) Text("Сначала добавь детей на главном экране.", color = Red)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Нужно фото", fontWeight = FontWeight.Bold, color = Ink)
                    Text("Ребёнок сфотографирует результат", color = Muted, fontSize = 13.sp)
                }
                Switch(photo, { photo = it })
            }

            BigButton("Сохранить", enabled = ok) {
                Repo.saveTask(Task(task?.id ?: "", title.trim(), icon, pts.toIntOrNull() ?: 0, bonus, repeat,
                    days.sorted(), photo, if (kids.size <= 1) "one" else target, kidIds, true, task?.created ?: 0))
                back()
            }
            if (task != null) TextButton({ confirmDelete = true }, Modifier.fillMaxWidth()) { Text("Удалить задание", color = Red) }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (pickIcon) AlertDialog({ pickIcon = false }, confirmButton = {}, title = { Text("Иконка") }, text = {
        LazyVerticalGrid(GridCells.Fixed(5), Modifier.height(320.dp)) {
            items(TASK_ICONS) { i ->
                Box(Modifier.padding(4.dp).aspectRatio(1f).clip(RoundedCornerShape(12.dp))
                    .background(if (i == icon) Purple.copy(alpha = 0.2f) else Color.Transparent)
                    .clickable { icon = i; pickIcon = false }, contentAlignment = Alignment.Center) { Text(i, fontSize = 28.sp) }
            }
        }
    })
    if (confirmDelete && task != null) AlertDialog({ confirmDelete = false },
        confirmButton = { TextButton({ Repo.deleteTask(task); confirmDelete = false; back() }) { Text("Удалить", color = Red) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text("Отмена") } },
        title = { Text("Удалить «${task.title}»?") },
        text = { Text("Заработанные баллы останутся.") })
}

@Composable
private fun Section(title: String, content: @Composable RowScope.() -> Unit) {
    Column {
        Text(title, fontWeight = FontWeight.Bold, color = Ink)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

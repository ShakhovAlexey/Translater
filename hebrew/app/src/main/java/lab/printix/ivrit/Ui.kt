package lab.printix.ivrit

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object Pal {
    val Bg = Color(0xFF0E1621)
    val Card = Color(0xFF17212B)
    val Card2 = Color(0xFF1E2C3A)
    val Accent = Color(0xFF5AA9FF)
    val Gold = Color(0xFFFFD54F)
    val Text = Color(0xFFE8EEF4)
    val Muted = Color(0xFF8A9BAD)
    val Line = Color(0xFF2A3A4A)
    val Ok = Color(0xFF4CD27A)
    val Bad = Color(0xFFF2667A)
}

private val scheme = darkColorScheme(
    primary = Pal.Accent, onPrimary = Color(0xFF06213D), background = Pal.Bg, surface = Pal.Card,
    onBackground = Pal.Text, onSurface = Pal.Text, surfaceVariant = Pal.Card2, onSurfaceVariant = Pal.Muted,
    secondaryContainer = Color(0xFF1B3A5C), onSecondaryContainer = Pal.Accent, outline = Pal.Line
)

@Composable
fun IvritTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, content = content)

/** Иврит с огласовками или без — по настройке. */
@Composable
fun he(s: String): String = if (Prefs.niqqud(LocalContext.current)) s else Hebrew.plain(s)

@Composable
fun HeText(s: String, size: Int = 28, color: Color = Pal.Text, center: Boolean = true, showTr: Boolean = true) {
    val c = LocalContext.current
    Column(horizontalAlignment = if (center) Alignment.CenterHorizontally else Alignment.End) {
        Text(he(s), fontSize = size.sp, color = color, fontWeight = FontWeight.Medium,
            textAlign = if (center) TextAlign.Center else TextAlign.End, lineHeight = (size * 1.35).sp)
        if (showTr && Prefs.translit(c) && Hebrew.hasNiqqud(s))
            Text(Hebrew.translit(s), fontSize = (size * 0.5).coerceAtLeast(13.0).sp, color = Pal.Muted,
                textAlign = if (center) TextAlign.Center else TextAlign.End)
    }
}

@Composable
fun SayButton(text: String, slow: Boolean = false) {
    TextButton(onClick = { Speech.say(text, slow) }) { Text(if (slow) "🐢" else "🔊", fontSize = 20.sp) }
}

@Composable
fun Box2(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Pal.Card).padding(16.dp), content = content)
}

// ───────────────────────────── Корень приложения ─────────────────────────────

@Composable
fun App() {
    var tab by remember { mutableIntStateOf(0) }
    var session by remember { mutableStateOf<List<Trainer.Question>?>(null) }
    var openVerb by remember { mutableStateOf<String?>(null) }
    var ver by remember { mutableIntStateOf(0) }
    val c = LocalContext.current
    val scope = rememberCoroutineScope()

    fun start(hard: Boolean = false, verb: String? = null) {
        scope.launch {
            val q = withContext(Dispatchers.IO) { Trainer.session(c, hard, verb) }
            session = q
        }
    }

    Surface(Modifier.fillMaxSize(), color = Pal.Bg) {
        val s = session
        val v = openVerb
        when {
            s != null -> SessionScreen(s, onClose = { session = null; ver++ }, onMore = { start() })
            v != null -> VerbScreen(v, ver, onBack = { openVerb = null; ver++ }, onTrain = { start(verb = v) },
                onChanged = { ver++ })
            else -> Scaffold(
                containerColor = Pal.Bg,
                bottomBar = {
                    NavigationBar(containerColor = Pal.Card) {
                        listOf("Учить" to Icons.Default.Home, "Глаголы" to Icons.Default.List,
                            "Мои слова" to Icons.Default.Star, "Настройки" to Icons.Default.Settings)
                            .forEachIndexed { i, (label, icon) ->
                                NavigationBarItem(selected = tab == i, onClick = { tab = i },
                                    icon = { Icon(icon, null) }, label = { Text(label) })
                            }
                    }
                }
            ) { pad ->
                Box(Modifier.padding(pad).fillMaxSize()) {
                    when (tab) {
                        0 -> HomeTab(ver, onStart = { start(it) })
                        1 -> VerbsTab(ver, onOpen = { openVerb = it }, onChanged = { ver++ })
                        2 -> WordsTab(ver, onChanged = { ver++ })
                        else -> SettingsTab(onChanged = { ver++ })
                    }
                }
            }
        }
    }
}


@Composable
fun UpdateBanner() {
    val c = LocalContext.current
    val st by Updater.state
    when (val s = st) {
        is Updater.State.Available -> Box2 {
            Text("Есть новая версия: ${s.info.name}", fontWeight = FontWeight.SemiBold, color = Pal.Gold)
            if (s.info.notes.isNotBlank()) Text(s.info.notes.take(300), color = Pal.Muted, fontSize = 13.sp)
            Button(onClick = { Updater.install(c, s.info) }, Modifier.fillMaxWidth().padding(top = 8.dp)) { Text("Обновить") }
        }
        is Updater.State.Downloading -> Box2 {
            Text("Скачиваю обновление… ${s.percent}%")
            LinearProgressIndicator(progress = { s.percent / 100f }, Modifier.fillMaxWidth().padding(top = 8.dp))
        }
        is Updater.State.Installing -> Box2 { Text("Устанавливаю… подтверди установку в окне Android") }
        is Updater.State.Error -> Box2 { Text("Обновление: ${s.msg}", color = Pal.Bad, fontSize = 14.sp) }
        else -> {}
    }
}

// ───────────────────────────── Главная ─────────────────────────────

@Composable
fun HomeTab(ver: Int, onStart: (Boolean) -> Unit) {
    val c = LocalContext.current
    var st by remember { mutableStateOf<Trainer.Stats?>(null) }
    LaunchedEffect(ver) { st = withContext(Dispatchers.IO) { Trainer.stats(c) } }
    val s = st
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        UpdateBanner()
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF1B3A5C), Color(0xFF17212B))))
            .padding(20.dp)) {
            Text("שָׁלוֹם, אַלֶכְּסֵיי!", fontSize = 28.sp, color = Pal.Text, fontWeight = FontWeight.SemiBold)
            Text("шалом, Алексей", color = Pal.Muted)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat("🔥 ${Prefs.streak(c)}", "дней подряд")
                Stat("${Prefs.doneToday(c)}", "ответов сегодня")
                Stat("${s?.learned ?: 0}", "выучено")
            }
        }
        val due = s?.due ?: 0
        val newLeft = s?.newLeft ?: 0
        Button(onClick = { onStart(false) }, Modifier.fillMaxWidth().height(64.dp), shape = RoundedCornerShape(18.dp)) {
            Text(when {
                due > 0 || newLeft > 0 -> "Начать занятие"
                else -> "Повторить ещё"
            }, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Text("На повторение: $due · новых сегодня осталось: $newLeft", color = Pal.Muted, fontSize = 14.sp,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
        OutlinedButton(onClick = { onStart(true) }, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
            Text("Трудные слова и формы")
        }
        if (!Speech.hebrewOk) Box2 {
            Text("Нет голоса для иврита", color = Pal.Gold, fontWeight = FontWeight.SemiBold)
            Text("Установи голос «иврит» в Google TTS — без него не будет озвучки.", color = Pal.Muted, fontSize = 14.sp)
            TextButton(onClick = { Speech.installVoice(c) }) { Text("Установить голос") }
        }
        Box2 {
            Text("Как добавлять слова из WhatsApp", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("Выдели незнакомое слово → в меню выбери «В словарь иврита» (или «Поделиться» → «Иврит»). " +
                "ИИ найдёт словарную форму с огласовками и перевод, слово попадёт в тренировки.",
                color = Pal.Muted, fontSize = 14.sp)
        }
        Text("Всего в программе: ${s?.total ?: 0} карточек", color = Pal.Muted, fontSize = 13.sp,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

@Composable
private fun Stat(big: String, small: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(big, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Pal.Text)
        Text(small, fontSize = 12.sp, color = Pal.Muted)
    }
}

// ───────────────────────────── Занятие ─────────────────────────────

@Composable
fun SessionScreen(start: List<Trainer.Question>, onClose: () -> Unit, onMore: () -> Unit) {
    val c = LocalContext.current
    val qs = remember(start) { start.toMutableStateList() }
    var idx by remember(start) { mutableIntStateOf(0) }
    var picked by remember(start) { mutableStateOf<Int?>(null) }
    var intro by remember(start) { mutableStateOf(start.firstOrNull()?.isNew == true) }
    var ok by remember(start) { mutableIntStateOf(0) }
    var answered by remember(start) { mutableIntStateOf(0) }
    val requeued = remember(start) { mutableSetOf<String>() }

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Default.Close, "Закрыть", tint = Pal.Muted) }
            LinearProgressIndicator(progress = { if (qs.isEmpty()) 1f else idx.toFloat() / qs.size },
                Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)), color = Pal.Accent, trackColor = Pal.Card2)
            Text("  ${minOf(idx + 1, qs.size)}/${qs.size}", color = Pal.Muted)
        }
        Spacer(Modifier.height(12.dp))

        if (qs.isEmpty() || idx >= qs.size) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (qs.isEmpty()) "Сейчас нечего повторять 👍" else "כׇּל הַכָּבוֹד!", fontSize = 30.sp, color = Pal.Text)
                if (qs.isNotEmpty()) {
                    Text("кол hакавод — молодец!", color = Pal.Muted)
                    Spacer(Modifier.height(10.dp))
                    Text("Правильно с первого раза: $ok из $answered", fontSize = 18.sp)
                }
                Spacer(Modifier.height(24.dp))
                Button(onClick = onMore, Modifier.fillMaxWidth().height(56.dp)) { Text("Ещё занятие") }
                TextButton(onClick = onClose) { Text("На главную") }
            }
            return@Column
        }

        val q = qs[idx]
        LaunchedEffect(idx, intro) {
            if (intro) { if (Prefs.autoplay(c)) Speech.say(q.answerHe) }
            else if (q.audio != null) Speech.say(q.audio)
        }

        if (intro) {
            IntroCard(q) { intro = false }
            return@Column
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(q.title, color = Pal.Muted, fontSize = 16.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(16.dp))
            when {
                q.audio != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { Speech.say(q.audio) }, Modifier.size(96.dp), shape = RoundedCornerShape(48.dp)) {
                        Text("🔊", fontSize = 34.sp)
                    }
                    SayButton(q.audio, slow = true)
                }
                q.promptHe != null && q.promptRu != null -> {
                    Text(q.promptRu, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    HeText(q.promptHe, 32)
                }
                q.promptHe != null -> HeText(q.promptHe, 38)
                q.promptRu != null -> Text(q.promptRu, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(22.dp))
            q.opts.forEachIndexed { i, o ->
                val p = picked
                val border = when {
                    p == null -> Pal.Line
                    i == q.correct -> Pal.Ok
                    i == p -> Pal.Bad
                    else -> Pal.Line
                }
                val bg = when {
                    p != null && i == q.correct -> Color(0xFF173A28)
                    p != null && i == p -> Color(0xFF3A1A22)
                    else -> Pal.Card
                }
                Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).clip(RoundedCornerShape(16.dp)).background(bg)
                    .border(1.5.dp, border, RoundedCornerShape(16.dp))
                    .clickable(enabled = p == null) {
                        picked = i
                        val right = i == q.correct
                        val first = q.item.key !in requeued
                        Trainer.grade(c, q, right)
                        answered++
                        if (right && first) ok++
                        if (!right && first) {
                            requeued.add(q.item.key)
                            qs.add(minOf(idx + 4, qs.size), Trainer.question(q.item, false, Verbs.all(c), Db.get(c).words()))
                        }
                        if (Prefs.autoplay(c)) Speech.say(q.answerHe)
                    }
                    .padding(horizontal = 14.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
                    if (o.he) HeText(o.text, 26) else Text(o.text, fontSize = 19.sp, textAlign = TextAlign.Center)
                }
            }
            val p = picked
            if (p != null) {
                Spacer(Modifier.height(12.dp))
                Box2 {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (p == q.correct) "✅ Верно" else "❌ Правильно так:",
                            color = if (p == q.correct) Pal.Ok else Pal.Bad, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f))
                        SayButton(q.answerHe); SayButton(q.answerHe, true)
                    }
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeText(q.answerHe, 30) }
                    Text(q.answerRu, color = Pal.Text, fontSize = 16.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
        }
        if (picked != null) Button(onClick = {
            idx++; picked = null
            intro = idx < qs.size && qs[idx].isNew
        }, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(16.dp)) { Text("Дальше", fontSize = 17.sp) }
    }
}

@Composable
private fun IntroCard(q: Trainer.Question, onNext: () -> Unit) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text("НОВОЕ", color = Pal.Gold, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Spacer(Modifier.height(16.dp))
        Box2 {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeText(q.answerHe, 40) }
            Spacer(Modifier.height(10.dp))
            Text(q.answerRu, fontSize = 20.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                SayButton(q.answerHe); SayButton(q.answerHe, true)
            }
        }
        Spacer(Modifier.height(24.dp))
        Button(onClick = onNext, Modifier.fillMaxWidth().height(56.dp), shape = RoundedCornerShape(16.dp)) { Text("Запомнил → проверить") }
    }
}

// ───────────────────────────── Глаголы ─────────────────────────────

@Composable
fun VerbsTab(ver: Int, onOpen: (String) -> Unit, onChanged: () -> Unit) {
    val c = LocalContext.current
    var q by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    val verbs = remember(ver) { Verbs.all(c) }
    val srs = remember(ver) { Db.get(c).srsAll() }
    val hard = remember(ver) { Prefs.hard(c) }
    val list = verbs.filter {
        q.isBlank() || it.ru.contains(q, true) || Hebrew.plain(it.inf).contains(Hebrew.plain(q)) ||
            Hebrew.translit(it.inf).contains(q, true) || it.root.contains(Hebrew.plain(q))
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Поиск: по-русски, на иврите, корень") },
            leadingIcon = { Icon(Icons.Default.Search, null) }, singleLine = true, shape = RoundedCornerShape(14.dp))
        TextButton(onClick = { adding = true }) { Icon(Icons.Default.Add, null); Text(" Добавить глагол через ИИ") }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(list, key = { it.id }) { v ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Pal.Card).clickable { onOpen(v.id) }
                    .padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(v.ru + if (v.id in hard) "  ⭐" else "", fontSize = 17.sp, fontWeight = FontWeight.Medium)
                        Text((BINYAN[v.binyan] ?: v.binyan) + if (v.custom) " · добавлен" else "", color = Pal.Muted, fontSize = 13.sp)
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(progress = { Trainer.verbProgress(v, srs) }, Modifier.fillMaxWidth(0.6f).height(4.dp),
                            color = Pal.Ok, trackColor = Pal.Card2)
                    }
                    HeText(v.inf, 24, center = false)
                }
            }
        }
    }
    if (adding) AddVerbDialog(onDismiss = { adding = false }, onAdded = { adding = false; onChanged(); onOpen(it) })
}

@Composable
private fun AddVerbDialog(onDismiss: () -> Unit, onAdded: (String) -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onDismiss, containerColor = Pal.Card,
        title = { Text("Новый глагол") },
        text = {
            Column {
                Text("Напиши глагол на иврите или по-русски — ИИ составит полную таблицу спряжения.",
                    color = Pal.Muted, fontSize = 14.sp)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text("например: לְהַחְלִיף или менять") })
                err?.let { Text(it, color = Pal.Bad, fontSize = 13.sp) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && text.isNotBlank(), onClick = {
                busy = true; err = null
                scope.launch {
                    try { val v = withContext(Dispatchers.IO) { Ai.verb(c, text) }; onAdded(v.id) }
                    catch (e: AiException) { err = e.message } finally { busy = false }
                }
            }) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } })
}

@Composable
fun VerbScreen(id: String, ver: Int, onBack: () -> Unit, onTrain: () -> Unit, onChanged: () -> Unit) {
    val c = LocalContext.current
    val v = remember(id, ver) { Verbs.all(c).firstOrNull { it.id == id } }
    if (v == null) { LaunchedEffect(Unit) { onBack() }; return }
    val hard = Prefs.hard(c).contains(v.id)
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, "Назад") }
            Text(v.ru, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(onClick = { Prefs.toggleHard(c, v.id); onChanged() }) {
                Text(if (hard) "⭐ трудный" else "☆ трудный", color = if (hard) Pal.Gold else Pal.Muted)
            }
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Box2 {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeText(v.inf, 40) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { SayButton(v.inf); SayButton(v.inf, true) }
                    Text("биньян: ${BINYAN[v.binyan] ?: v.binyan} · корень: ${v.root.toList().joinToString("-")}" +
                        if (v.prep.isNotBlank()) " · с предлогом ${he(v.prep)}" else "",
                        color = Pal.Muted, fontSize = 14.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
                }
            }
            items(Tense.entries) { t ->
                Box2 {
                    Text(t.ru.replaceFirstChar { it.uppercase() }, color = Pal.Accent, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    for (i in 0 until t.size) {
                        val f = v.form(t, i)
                        if (f == "-") continue
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .clickable { Speech.say(if (t == Tense.IM || t == Tense.PR) f else "${t.hePron[i]} $f") }
                            .padding(vertical = 7.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(t.ruPron[i], color = Pal.Muted, fontSize = 14.sp, modifier = Modifier.width(110.dp))
                            Text(he(t.hePron[i]), color = Pal.Muted, fontSize = 15.sp, modifier = Modifier.width(56.dp))
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) { HeText(f, 22, center = false) }
                        }
                    }
                    if (t == Tense.PR && v.forms[t]!!.all { it == "-" }) Text("в настоящем времени не используется", color = Pal.Muted)
                }
            }
            if (v.custom) item {
                TextButton(onClick = { Db.get(c).deleteCustom(v.id); onBack() }) { Text("Удалить этот глагол", color = Pal.Bad) }
            }
            item { Spacer(Modifier.height(8.dp)) }
        }
        Button(onClick = onTrain, Modifier.fillMaxWidth().padding(16.dp).height(56.dp), shape = RoundedCornerShape(16.dp)) {
            Text("Тренировать этот глагол")
        }
    }
}

// ───────────────────────────── Мои слова ─────────────────────────────

@Composable
fun WordsTab(ver: Int, onChanged: () -> Unit) {
    val c = LocalContext.current
    val words = remember(ver) { Db.get(c).words() }
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 12.dp)) {
        item { Box2 { AddWordPanel("", "вручную", onSaved = onChanged) } }
        item {
            Text(if (words.isEmpty()) "Пока пусто. Добавь слово выше или выдели слово в WhatsApp → «В словарь иврита»."
                else "Слов: ${words.size}", color = Pal.Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
        }
        items(words, key = { it.id }) { w ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Pal.Card).clickable { Speech.say(w.he) }
                .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { Db.get(c).deleteWord(w.id); onChanged() }) { Icon(Icons.Default.Delete, "Удалить", tint = Pal.Muted) }
                Column(Modifier.weight(1f)) {
                    Text(w.ru, fontSize = 17.sp)
                    if (w.note.isNotBlank()) Text(w.note, color = Pal.Muted, fontSize = 12.sp)
                }
                HeText(w.he, 22, center = false)
            }
        }
    }
}

/** Поиск перевода через ИИ и сохранение слова. Используется во вкладке и в окне «В словарь иврита». */
@Composable
fun AddWordPanel(initial: String, src: String, autoLookup: Boolean = false, onSaved: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf(initial) }
    var heW by remember { mutableStateOf("") }
    var ruW by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    val hasKey = Prefs.apiKey(c).isNotEmpty()

    fun lookup() {
        busy = true; msg = null
        scope.launch {
            try {
                val r = withContext(Dispatchers.IO) { Ai.word(c, input) }
                heW = r.he; ruW = r.ru; note = r.note
            } catch (e: AiException) { msg = e.message } finally { busy = false }
        }
    }
    LaunchedEffect(Unit) {
        if (autoLookup && hasKey && input.isNotBlank()) lookup()
        else if (!hasKey && Hebrew.hasHebrew(input)) heW = input
    }

    Text("Добавить слово", fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(8.dp))
    if (hasKey) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(input, { input = it }, Modifier.weight(1f), singleLine = true,
                placeholder = { Text("на иврите или по-русски") }, shape = RoundedCornerShape(12.dp))
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(enabled = !busy && input.isNotBlank(), onClick = { lookup() }) { Text("Найти") }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    } else {
        Text("Без ключа API добавляй вручную (ключ — в «Настройках»).", color = Pal.Muted, fontSize = 13.sp)
    }
    if (heW.isNotBlank() || !hasKey) {
        Spacer(Modifier.height(10.dp))
        if (heW.isNotBlank()) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { HeText(heW, 32) }
        if (!hasKey) OutlinedTextField(heW, { heW = it }, Modifier.fillMaxWidth(), label = { Text("иврит") }, singleLine = true)
        OutlinedTextField(ruW, { ruW = it }, Modifier.fillMaxWidth(), label = { Text("перевод") }, singleLine = true)
        if (note.isNotBlank()) Text(note, color = Pal.Muted, fontSize = 13.sp)
        Row {
            if (heW.isNotBlank()) SayButton(heW)
            Spacer(Modifier.weight(1f))
            Button(enabled = heW.isNotBlank() && ruW.isNotBlank(), onClick = {
                val added = Db.get(c).addWord(heW.trim(), ruW.trim(), note, src)
                msg = if (added) "Сохранено ✓" else "Это слово уже есть"
                if (added) { input = ""; heW = ""; ruW = ""; note = ""; onSaved() }
            }) { Text("Сохранить") }
        }
    }
    msg?.let { Text(it, color = if (it.endsWith("✓")) Pal.Ok else Pal.Bad, fontSize = 14.sp) }
}

// ───────────────────────────── Настройки ─────────────────────────────

@Composable
fun SettingsTab(onChanged: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var key by remember { mutableStateOf(Prefs.apiKey(c)) }
    var keyMsg by remember { mutableStateOf<String?>(if (Prefs.apiKey(c).isNotEmpty()) "Ключ сохранён" else null) }
    var checking by remember { mutableStateOf(false) }
    var tr by remember { mutableStateOf(Prefs.translit(c)) }
    var nq by remember { mutableStateOf(Prefs.niqqud(c)) }
    var ap by remember { mutableStateOf(Prefs.autoplay(c)) }
    var npd by remember { mutableIntStateOf(Prefs.newPerDay(c)) }
    var ss by remember { mutableIntStateOf(Prefs.sessionSize(c)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box2 {
            Text("Ключ Claude API", fontWeight = FontWeight.SemiBold)
            Text("Нужен для перевода новых слов и добавления глаголов. Тренировки работают и без него, офлайн.",
                color = Pal.Muted, fontSize = 13.sp)
            OutlinedTextField(key, { key = it; keyMsg = null }, Modifier.fillMaxWidth(), singleLine = true,
                visualTransformation = PasswordVisualTransformation(), placeholder = { Text("sk-ant-…") },
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !checking && key.isNotBlank(), onClick = {
                    Prefs.setApiKey(c, key); checking = true; keyMsg = null
                    scope.launch {
                        keyMsg = try { withContext(Dispatchers.IO) { Ai.check(c) }; "Ключ работает ✓" }
                        catch (e: AiException) { "Ошибка: ${e.message}" }
                        checking = false; onChanged()
                    }
                }) { Text("Сохранить и проверить") }
                if (checking) CircularProgressIndicator(Modifier.padding(start = 12.dp).size(22.dp), strokeWidth = 2.dp)
            }
            keyMsg?.let { Text(it, color = if (it.startsWith("Ошибка")) Pal.Bad else Pal.Ok, fontSize = 14.sp) }
        }
        Box2 {
            SwitchRow("Транскрипция русскими буквами", tr) { tr = it; Prefs.setTranslit(c, it); onChanged() }
            SwitchRow("Огласовки (никуд)", nq) { nq = it; Prefs.setNiqqud(c, it); onChanged() }
            SwitchRow("Озвучивать ответы", ap) { ap = it; Prefs.setAutoplay(c, it) }
        }
        Box2 {
            StepRow("Новых карточек в день", npd, 5, 40, 5) { npd = it; Prefs.setNewPerDay(c, it); onChanged() }
            StepRow("Вопросов в занятии", ss, 10, 40, 5) { ss = it; Prefs.setSessionSize(c, it) }
        }
        Box2 {
            Text("Голос иврита", fontWeight = FontWeight.SemiBold)
            Text(if (Speech.hebrewOk) "Работает. Если звучит плохо — в настройках Google TTS выбери другой голос."
                else "Голос иврита не найден. Установи пакет «иврит» в Google TTS.", color = Pal.Muted, fontSize = 13.sp)
            Row {
                TextButton(onClick = { Speech.say("שָׁלוֹם, מָה שְׁלוֹמְךָ?") }) { Text("Проверить 🔊") }
                TextButton(onClick = { Speech.installVoice(c) }) { Text("Настройки голоса") }
            }
        }
        val upd by Updater.state
        Box2 {
            Text("Обновления", fontWeight = FontWeight.SemiBold)
            Text(when (upd) {
                is Updater.State.Checking -> "Проверяю…"
                is Updater.State.UpToDate -> "У тебя последняя версия ✓"
                else -> "Приложение само проверяет обновления при запуске."
            }, color = Pal.Muted, fontSize = 13.sp)
            TextButton(onClick = { Updater.check(c) }) { Text("Проверить сейчас") }
        }
        UpdateBanner()
        Text("Иврит · Printix Lab · версия ${versionName(c)}", color = Pal.Muted, fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    }
}

private fun versionName(c: Context) = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

@Composable
private fun SwitchRow(label: String, v: Boolean, on: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f)); Switch(v, on)
    }
}

@Composable
private fun StepRow(label: String, v: Int, min: Int, max: Int, step: Int, on: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        OutlinedButton(onClick = { on((v - step).coerceAtLeast(min)) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("−") }
        Text("$v", Modifier.width(44.dp), textAlign = TextAlign.Center, fontSize = 17.sp)
        OutlinedButton(onClick = { on((v + step).coerceAtMost(max)) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(40.dp)) { Text("+") }
    }
}

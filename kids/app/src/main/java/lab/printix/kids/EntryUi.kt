package lab.printix.kids

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private sealed class Step {
    object Choose : Step()
    object Parent : Step()
    object ParentJoin : Step()
    object Codes : Step()
    object KidCode : Step()
    data class KidPick(val fid: String, val kids: List<Kid>) : Step()
    data class KidAvatar(val fid: String, val kid: Kid) : Step()
    data class KidSecret(val fid: String, val kid: Kid, val avatar: String) : Step()
}

@Composable
fun EntryScreen(onDone: () -> Unit) {
    var step by remember { mutableStateOf<Step>(Step.Choose) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    fun run(block: suspend () -> Unit) {
        busy = true; error = ""
        scope.launch {
            try { block() } catch (e: Exception) { error = "Нет связи с базой. Проверь интернет и попробуй ещё раз." }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        when (val s = step) {
            Step.Choose -> {
                Spacer(Modifier.height(40.dp))
                Text("⭐", fontSize = 72.sp)
                Text("Дела за баллы", fontSize = 30.sp, fontWeight = FontWeight.Black, color = Ink)
                Text("Делай дела — копи баллы — меняй на награды", color = Muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(40.dp))
                RoleButton("👨", "Я родитель", Purple) { step = Step.Parent }
                Spacer(Modifier.height(16.dp))
                RoleButton("🧒", "Я ребёнок", Orange) { step = Step.KidCode }
            }

            Step.Parent -> {
                Header("Новая семья", "Придумай название, например «Шаховы»") { step = Step.Choose }
                var name by remember { mutableStateOf("") }
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Название семьи") },
                    singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words))
                Spacer(Modifier.height(16.dp))
                BigButton(if (busy) "Создаю…" else "Создать семью", enabled = !busy) {
                    run { Repo.createFamily(name.trim().ifEmpty { "Наша семья" }); Repo.start(); step = Step.Codes }
                }
                Spacer(Modifier.height(24.dp))
                TextButton({ step = Step.ParentJoin }) { Text("Семья уже есть — я второй родитель") }
            }

            Step.ParentJoin -> {
                Header("Второй родитель", "Введи код родителя. Его видно у первого родителя: кнопка «Коды» на главной.") { step = Step.Parent }
                CodeInput(busy) { code -> run {
                    Repo.join(code, "parent").fold({ Repo.start(); onDone() }, { error = it.message ?: "" })
                } }
            }

            Step.Codes -> {
                Header("Семья создана! 🎉", "Эти коды нужны, чтобы подключить другие телефоны. Их всегда можно посмотреть на главной: кнопка «Коды».", null)
                CodesCard()
                Spacer(Modifier.height(16.dp))
                Text("Сначала добавь детей на главном экране, потом введи детский код на их телефонах.",
                    color = Muted, textAlign = TextAlign.Center)
                Spacer(Modifier.height(16.dp))
                BigButton("Дальше") { onDone() }
            }

            Step.KidCode -> {
                Header("Привет! 👋", "Попроси у мамы или папы детский код и впиши его сюда") { step = Step.Choose }
                CodeInput(busy) { code -> run {
                    Repo.join(code, "kid").fold({ f ->
                        val kids = Repo.kidsOf(f)
                        if (kids.isEmpty()) error = "Родитель ещё не добавил детей. Попроси добавить тебя и попробуй снова."
                        else step = Step.KidPick(f, kids)
                    }, { error = it.message ?: "" })
                } }
            }

            is Step.KidPick -> {
                Header("Кто ты?", "Нажми на своё имя") { step = Step.KidCode }
                s.kids.forEach { k ->
                    Card2(Modifier.padding(vertical = 6.dp), onClick = { step = Step.KidAvatar(s.fid, k) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Avatar(k.avatar, 56); Spacer(Modifier.width(16.dp))
                            Text(k.name, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Ink)
                        }
                    }
                }
            }

            is Step.KidAvatar -> {
                Header("${s.kid.name}, выбери себе аватарку", null) { step = Step.KidCode }
                var pick by remember { mutableStateOf(s.kid.avatar.takeIf { it in AVATARS } ?: AVATARS[0]) }
                Avatar(pick, 96)
                Spacer(Modifier.height(16.dp))
                LazyVerticalGrid(GridCells.Fixed(6), Modifier.height(260.dp)) {
                    items(AVATARS) { a ->
                        Box(Modifier.padding(4.dp).aspectRatio(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (a == pick) Purple.copy(alpha = 0.25f) else Color.White)
                            .clickable { pick = a }, contentAlignment = Alignment.Center) { Text(a, fontSize = 28.sp) }
                    }
                }
                Spacer(Modifier.height(16.dp))
                BigButton("Дальше", color = Orange) { step = Step.KidSecret(s.fid, s.kid, pick) }
            }

            is Step.KidSecret -> {
                val isNew = s.kid.secretHash.isEmpty()
                val small = s.kid.small
                Header(
                    if (isNew) (if (small) "Придумай пароль из 3 картинок" else "Придумай пароль из 4 цифр")
                    else (if (small) "Нажми свои 3 картинки" else "Введи свои 4 цифры"),
                    if (isNew) "Запомни его! Он нужен, чтобы войти" else null
                ) { step = Step.KidAvatar(s.fid, s.kid) }
                val onSecret: (String) -> Unit = { secret -> run {
                    if (Repo.kidLogin(s.fid, s.kid, s.avatar, secret)) { Repo.start(); onDone() }
                    else error = "Неправильно. Попробуй ещё раз или попроси родителя сбросить пароль."
                } }
                if (small) PicturePad(busy, onSecret) else PinPad(busy, onSecret)
            }
        }
        if (error.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text(error, color = Red, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun RoleButton(emoji: String, text: String, color: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(24.dp)).background(color)
        .clickable(onClick = onClick).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(emoji, fontSize = 44.sp); Spacer(Modifier.width(16.dp))
        Text(text, fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

@Composable
private fun Header(title: String, sub: String?, onBack: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth()) { if (onBack != null) TextButton(onBack) { Text("‹ Назад") } }
    Spacer(Modifier.height(8.dp))
    Text(title, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Ink, textAlign = TextAlign.Center)
    if (sub != null) { Spacer(Modifier.height(6.dp)); Text(sub, color = Muted, textAlign = TextAlign.Center) }
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun CodeInput(busy: Boolean, onCode: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    OutlinedTextField(code, { code = it.uppercase().filter { ch -> ch.isLetterOrDigit() }.take(6) },
        Modifier.fillMaxWidth(), label = { Text("Код из 6 знаков") }, singleLine = true,
        textStyle = LocalTextStyle.current.copy(fontSize = 28.sp, letterSpacing = 6.sp, textAlign = TextAlign.Center),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii))
    Spacer(Modifier.height(16.dp))
    BigButton(if (busy) "Проверяю…" else "Войти", enabled = !busy && code.length == 6) { onCode(code) }
}

@Composable
fun CodesCard() {
    Card2 {
        Text("Детский код", color = Muted)
        Text(Repo.kidCode.value.ifEmpty { "…" }, fontSize = 34.sp, fontWeight = FontWeight.Black, color = Orange, letterSpacing = 4.sp)
        Text("вводят дети на своих телефонах", color = Muted, fontSize = 13.sp)
        Spacer(Modifier.height(16.dp))
        Text("Код родителя", color = Muted)
        Text(Repo.parentCode.value.ifEmpty { "…" }, fontSize = 34.sp, fontWeight = FontWeight.Black, color = Purple, letterSpacing = 4.sp)
        Text("для второго родителя. Детям не показывай!", color = Muted, fontSize = 13.sp)
    }
}

@Composable
private fun PicturePad(busy: Boolean, onDone: (String) -> Unit) {
    var seq by remember { mutableStateOf(listOf<Int>()) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        repeat(3) { i ->
            Box(Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(Color.White)
                .border(2.dp, if (i < seq.size) Orange else Color(0xFFDDD6F5), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center) {
                Text(seq.getOrNull(i)?.let { PICTURE_KEYS[it] } ?: "", fontSize = 34.sp)
            }
        }
    }
    Spacer(Modifier.height(24.dp))
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PICTURE_KEYS.indices.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { i ->
                    Box(Modifier.size(88.dp).clip(RoundedCornerShape(22.dp)).background(Color.White)
                        .clickable(enabled = !busy && seq.size < 3) {
                            seq = seq + i
                            if (seq.size == 3) { onDone(seq.joinToString(",")); seq = emptyList() }
                        }, contentAlignment = Alignment.Center) { Text(PICTURE_KEYS[i], fontSize = 48.sp) }
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    TextButton({ seq = emptyList() }) { Text("Стереть") }
}

@Composable
private fun PinPad(busy: Boolean, onDone: (String) -> Unit) {
    var pin by remember { mutableStateOf("") }
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        repeat(4) { i ->
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(50)).background(if (i < pin.length) Purple else Color(0xFFDDD6F5)))
        }
    }
    Spacer(Modifier.height(28.dp))
    val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        keys.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                row.forEach { k ->
                    Box(Modifier.size(76.dp).clip(RoundedCornerShape(50))
                        .background(if (k.isEmpty()) Color.Transparent else Color.White)
                        .clickable(enabled = !busy && k.isNotEmpty()) {
                            if (k == "⌫") pin = pin.dropLast(1)
                            else if (pin.length < 4) {
                                pin += k
                                if (pin.length == 4) { onDone(pin); pin = "" }
                            }
                        }, contentAlignment = Alignment.Center) {
                        Text(k, fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
                    }
                }
            }
        }
    }
}

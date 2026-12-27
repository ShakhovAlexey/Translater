package lab.printix.carcheck

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

// Общий вид приложения: тема, плитки, переключатели, ввод номера, шкала цен.

/**
 * По умолчанию Material даёт любому тексту строку 24sp — мелкие подписи «разъезжались». Высота строки — от размера шрифта.
 * Меняем стиль текста, а не Typography: поля ввода анимируют подпись между стилями и падают, если в одном em, а в другом sp.
 */
@Composable
fun CarTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme) {
    val st = MaterialTheme.typography.bodyLarge.copy(lineHeight = 1.36.em, letterSpacing = 0.sp)
    CompositionLocalProvider(LocalTextStyle provides st, content = content)
}

/** Равные вкладки во всю ширину. */
@Composable
fun Tabs(items: List<String>, sel: Int, modifier: Modifier = Modifier, onSel: (Int) -> Unit) {
    Row(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Pal.Card).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEachIndexed { i, t ->
            Text(t, color = if (sel == i) Color(0xFF1A1400) else Pal.Text, fontSize = 14.sp, fontWeight = if (sel == i) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center, maxLines = 1,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(if (sel == i) Pal.Accent else Color.Transparent)
                    .clickable { onSel(i) }.padding(vertical = 10.dp))
        }
    }
}

/** Второй уровень: прокручиваемые метки, выбранная — с рамкой (чтобы не спорила с вкладками). */
@Composable
fun SubTabs(items: List<String>, sel: Int, onSel: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, t ->
            val sh = RoundedCornerShape(11.dp)
            Text(t, color = if (sel == i) Pal.Accent else Pal.Muted, fontSize = 13.sp, maxLines = 1, softWrap = false,
                modifier = Modifier.clip(sh).background(Pal.Card).border(1.dp, if (sel == i) Pal.Accent else Color.Transparent, sh)
                    .clickable { onSel(i) }.padding(horizontal = 12.dp, vertical = 9.dp))
        }
    }
}

/** Плитка с главным числом. */
@Composable
fun RowScope.Tile(label: String, value: String, sub: String, subColor: Color = Pal.Muted, weight: Float = 1f) {
    Column(Modifier.weight(weight).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(Pal.Card).padding(horizontal = 12.dp, vertical = 11.dp)) {
        Text(label, color = Pal.Muted, fontSize = 12.sp, maxLines = 1)
        Text(value, color = Pal.Text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(vertical = 2.dp))
        Text(sub, color = subColor, fontSize = 11.sp, maxLines = 2)
    }
}

/** Цена, пробег и руки — три числа, с которых начинают смотреть машину. */
@Composable
fun KeyTiles(r: Gov.Report, price: Ai.Price?) {
    val c = LocalContext.current
    Levi.version.intValue; KmStore.version.intValue; MyCar.version.intValue
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val ref = Levi.reference(c, r.plate, price)
        val lv = Levi.get(c, r.plate)
        Tile("Цена", ref?.let { "${it.first.sp()} ₪" } ?: "—", when {
            ref == null -> "узнай ниже"
            ref.second != "Леви Ицхак" -> "оценка ИИ"
            lv != null && lv.base > 0 -> "Леви, с пробегом и руками"
            else -> "Леви, базовая"
        }, weight = 1.2f)
        val km = Facts.km(r); val py = Facts.kmPerYear(r)?.toInt()
        Tile("Пробег", km?.let { if (it >= 1000) "${it / 1000} т.км" else "$it км" } ?: "—", when {
            py != null -> "${"%.1f".format(py / 1000.0)} т.км в год"
            km != null -> "машине меньше года"
            Facts.noTestYet(r) -> "теста ещё не было"
            else -> "нет в базе"
        }, when { py == null -> Pal.Muted; py > 25000 -> Pal.Warn; py < 13000 -> Pal.Ok; else -> Pal.Muted })
        val h = Facts.hands(r); val d = Facts.dealers(r)
        Tile("Рук", if (h > 0) "$h" else "—", when {
            h == 0 -> "нет в базе"
            d > 0 -> "+$d перекупщик" + when (d) { 1 -> ""; in 2..4 -> "а"; else -> "ов" }
            h == 1 -> "один хозяин"
            else -> "владельцев"
        }, when { h == 1 && d == 0 -> Pal.Ok; h >= 4 -> Pal.Warn; else -> Pal.Muted }, weight = 1f)
    }
}

/** Все известные цены на одной шкале: сразу видно, дорого просят или нет. */
@Composable
fun PriceScale(r: Gov.Report, price: Ai.Price?) {
    val c = LocalContext.current
    class P(val name: String, val v: Long, val col: Color)
    val lv = Levi.get(c, r.plate)
    val asking = SavedListing.price(c, r.plate)
    val pts = listOfNotNull(
        lv?.takeIf { it.price > 0 }?.let { P(if (it.base > 0) "Леви Ицхак" else "Леви (базовая)", it.price, Pal.Accent) },
        price?.takeIf { it.mid > 0 }?.let { P("Оценка ИИ", it.mid, Pal.Blue) },
        asking.takeIf { it > 0 }?.let { P("Просит продавец", it, Color.White) })
    if (pts.size < 2) return
    val all = pts.map { it.v } + listOfNotNull(price?.low?.takeIf { it > 0 }, price?.high?.takeIf { it > 0 })
    val lo = all.min() * 0.95; val hi = all.max() * 1.05
    Card {
        SectionTitle("Цены рядом")
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            fun x(v: Double) = 8.dp.toPx() + ((v - lo) / (hi - lo)).toFloat() * (size.width - 16.dp.toPx())
            val y = size.height / 2
            drawLine(Pal.Line, Offset(0f, y), Offset(size.width, y), 6.dp.toPx(), StrokeCap.Round)
            if (price != null && price.low > 0 && price.high > price.low)
                drawLine(Pal.Blue.copy(alpha = 0.4f), Offset(x(price.low.toDouble()), y), Offset(x(price.high.toDouble()), y), 6.dp.toPx(), StrokeCap.Round)
            pts.forEach { drawCircle(Pal.Card, 10.dp.toPx(), Offset(x(it.v.toDouble()), y)); drawCircle(it.col, 7.dp.toPx(), Offset(x(it.v.toDouble()), y)) }
        }
        pts.sortedBy { it.v }.forEach { p ->
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(p.col)); Spacer(Modifier.width(8.dp))
                Text(p.name, color = Pal.Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("${p.v.sp()} ₪", color = Pal.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        val ref = lv?.price?.takeIf { it > 0 } ?: price?.mid ?: 0
        if (asking > 0 && ref > 0) {
            val d = asking - ref; val pct = d * 100 / ref
            Text(when {
                pct in -2..2 -> "Просят примерно по рынку."
                d > 0 -> "Просят на ${d.sp()} ₪ дороже рынка (+$pct%) — есть что торговать."
                else -> "Просят на ${(-d).sp()} ₪ дешевле рынка ($pct%)" + if (pct <= -20) " — ищи подвох." else "."
            }, color = if (pct > 2 || pct <= -20) Pal.Warn else Pal.Ok, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** Дефисы номера показываем сразу при вводе; хранятся только цифры. */
private object PlateDashes : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val n = text.length
        val cuts = when (n) { 7 -> listOf(2, 5); 8 -> listOf(3, 5); else -> return TransformedText(text, OffsetMapping.Identity) }
        return TransformedText(AnnotatedString(Plate.pretty(text.text)), object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + cuts.count { offset > it }
            override fun transformedToOriginal(offset: Int): Int {
                val a = cuts[0]; val b = cuts[1] + 1
                return (offset - (if (offset > a) 1 else 0) - (if (offset > b) 1 else 0)).coerceIn(0, n)
            }
        })
    }
}

/** Ввод номера в виде настоящей израильской таблички. */
@Composable
fun PlateInput(value: String, onChange: (String) -> Unit, onGo: () -> Unit, modifier: Modifier = Modifier) {
    val st = TextStyle(color = Color.Black, fontSize = 26.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
    Row(modifier.height(56.dp).clip(RoundedCornerShape(10.dp)).background(Pal.Accent).border(2.dp, Color.Black, RoundedCornerShape(10.dp)),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.fillMaxHeight().width(30.dp).background(Color(0xFF1F4FA8)), contentAlignment = Alignment.Center) {
            Text("IL", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        BasicTextField(value, { onChange(Plate.clean(it).take(8)) }, textStyle = st, singleLine = true, cursorBrush = SolidColor(Color.Black),
            visualTransformation = PlateDashes, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onGo() }),
            decorationBox = { inner ->
                Box(contentAlignment = Alignment.Center) {
                    if (value.isEmpty()) Text("123-45-678", style = st.copy(color = Color(0x55000000)), modifier = Modifier.fillMaxWidth())
                    inner()
                }
            })
    }
}

/** Сервер перестал обновлять данные — говорим прямо, а не показываем старое как свежее. */
@Composable
fun StaleNote(generated: String, maxDays: Long) {
    val days = try { java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.parse(generated.take(10)), java.time.LocalDate.now()) } catch (e: Exception) { return }
    if (days > maxDays) Text("⚠️ Данным уже $days дн. — автообновление, похоже, остановилось. Скажи Claude.", color = Pal.Warn, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
}

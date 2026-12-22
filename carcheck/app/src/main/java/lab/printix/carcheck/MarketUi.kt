package lab.printix.carcheck

import androidx.compose.foundation.horizontalScroll

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.pow

private fun f1(d: Double) = if (d.isNaN()) "—" else String.format("%.1f", d)
private fun f0(d: Double) = if (d.isNaN()) "—" else String.format("%.0f", d)

/** Цвет по потере в год: до 6% — держит цену, 6–10% — средне, больше — теряет быстро. */
private fun lossColor(l: Double) = when { l.isNaN() -> Pal.Muted; l < 6 -> Pal.Ok; l < 10 -> Pal.Warn; else -> Pal.Bad }

@Composable
fun MarketScreen(onOpen: (String) -> Unit, onBack: () -> Unit, onModel: (String) -> Unit = {}) {
    val c = LocalContext.current
    Market.version.intValue
    val cars = remember(Market.version.intValue) { Market.all(c) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var sub by rememberSaveable { mutableIntStateOf(0) }

    Column(Modifier.fillMaxSize()) {
        Header("Рынок", onBack, action = {
            if (tab == 2 && cars.isNotEmpty()) TextButton(onClick = {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Моя база машин")
                    .putExtra(Intent.EXTRA_TEXT, Market.csv(cars))
                c.startActivity(Intent.createChooser(i, "Выгрузить таблицу").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Выгрузить", color = Pal.Accent) }
        })
        // вкладки закреплены: не уезжают при прокрутке, у каждой своё место прокрутки
        Tabs(listOf("Израиль", "Прайс", "Моя база"), tab, Modifier.padding(horizontal = 16.dp)) { tab = it }
        val scrolls = List(3) { rememberScrollState() }
        Column(Modifier.fillMaxSize().padding(top = 10.dp).verticalScroll(scrolls[tab]).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (tab) {
                0 -> IsraelTab(onModel)
                1 -> PriceTab(onModel)
                else -> {
                    Card {
                        Text("${cars.size} машин в базе", color = Pal.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text(if (cars.size < 20) "Каждая проверенная машина с ценой попадает сюда сама. Закономерности станут надёжными примерно после 20–30 машин."
                             else "Сравнение по сохранности цены: сколько % от цены новой (у импортёра) машина теряет в среднем за год.",
                            color = Pal.Muted, fontSize = 13.sp)
                        val l = cars.map { it.lossPerYear }.filter { !it.isNaN() }
                        if (l.isNotEmpty()) Text("В среднем по базе: −${f1(l.average())}% в год", color = Pal.Text, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                    if (cars.isEmpty()) Text("Открой несколько машин и узнай цену — они появятся здесь.", color = Pal.Muted)
                    else {
                        SubTabs(listOf("Машины", "Модели", "Марки", "Что влияет на цену"), sub) { sub = it }
                        when (sub) {
                            0 -> AllCars(cars, onOpen)
                            1 -> GroupList(Market.byModel(cars), "Модели: кто лучше держит цену")
                            2 -> GroupList(Market.byMake(cars), "Марки: кто лучше держит цену")
                            else -> FactorsCard(cars)
                        }
                        if (sub in 1..2) RetentionChart(cars)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun GroupList(groups: List<Group>, title: String) {
    Card {
        SectionTitle(title)
        Text("Меньше % в год — лучше держит цену. Цвет: зелёный до 6%, жёлтый до 10%, красный больше.", color = Pal.Muted, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        groups.forEachIndexed { i, g ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}.", color = Pal.Muted, fontSize = 13.sp, modifier = Modifier.width(26.dp))
                Column(Modifier.weight(1f)) {
                    Text(g.name, color = Pal.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("машин: ${g.n} · возраст ~${f1(g.age)} г. · осталось ${f0(g.retention)}%" +
                        if (g.onRoad > 0) " · на дорогах ${g.onRoad.sp()}" else "", color = Pal.Muted, fontSize = 12.sp)
                }
                Text("−${f1(g.loss)}%/год", color = lossColor(g.loss), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (groups.any { it.n == 1 }) Text("Где машина одна — это ещё не статистика, а пример.", color = Pal.Muted, fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp))
    }
}

/** Точки «возраст → сколько % осталось» и средняя кривая по базе. */
@Composable
private fun RetentionChart(cars: List<MarketCar>) {
    val pts = cars.filter { it.age > 0 && it.retention > 0 }
    if (pts.size < 2) return
    val avgLoss = pts.map { it.lossPerYear }.filter { !it.isNaN() }.average() / 100
    val maxAge = (pts.maxOf { it.age }.coerceAtLeast(5.0) + 0.5)
    Card {
        SectionTitle("Сколько % цены остаётся с возрастом")
        Canvas(Modifier.fillMaxWidth().height(200.dp)) {
            val w = size.width; val h = size.height
            fun x(a: Double) = (a / maxAge * w).toFloat()
            fun y(p: Double) = (h - (p.coerceIn(0.0, 110.0) / 110.0 * h)).toFloat()
            listOf(25.0, 50.0, 75.0, 100.0).forEach { p ->
                drawLine(Pal.Line, Offset(0f, y(p)), Offset(w, y(p)), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            }
            if (!avgLoss.isNaN()) {
                var prev = Offset(x(0.0), y(100.0))
                for (i in 1..40) { val a = maxAge * i / 40; val o = Offset(x(a), y(100 * (1 - avgLoss).pow(a))); drawLine(Pal.Muted, prev, o, 3f); prev = o }
            }
            pts.forEach { drawCircle(lossColor(it.lossPerYear), 9f, Offset(x(it.age), y(it.retention))) }
        }
        Text("По горизонтали — лет на дороге (до ${f0(maxAge)}), по вертикали — % от цены новой; линии 25/50/75/100%. Серая кривая — среднее по базе.",
            color = Pal.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun FactorsCard(cars: List<MarketCar>) {
    val f = Market.factors(cars)
    val withLevi = cars.count { !it.leviAdj.isNaN() }
    Card {
        SectionTitle("Что влияет на цену (по полным расчётам Леви Ицхака)")
        if (f == null) {
            Text("Нужно хотя бы 6 машин с полным расчётом Леви Ицхака и известным пробегом. Сейчас: $withLevi.",
                color = Pal.Muted, fontSize = 14.sp)
        } else {
            Text("Посчитано по ${f.n} машинам — относительно базовой цены мехирона:", color = Pal.Muted, fontSize = 13.sp)
            Row2("+10 тыс. км в год сверх нормы", "${if (f.perKm10 >= 0) "+" else ""}${f1(f.perKm10)}%")
            Row2("Каждый лишний владелец", "${if (f.perOwner >= 0) "+" else ""}${f1(f.perOwner)}%")
            f.fleetEffect?.let { Row2("Прошлое в прокате/лизинге", "${if (it >= 0) "+" else ""}${f1(it)}%") }
            Text("«Норма» здесь — 15 тыс. км в год и один владелец. Чем больше машин в базе, тем точнее цифры.",
                color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
        }
        Spacer(Modifier.height(10.dp))
        SectionTitle("Возраст и модель")
        val young = cars.filter { it.age < 3 }.map { it.lossPerYear }.filter { !it.isNaN() }
        val old = cars.filter { it.age >= 5 }.map { it.lossPerYear }.filter { !it.isNaN() }
        if (young.size >= 2 && old.size >= 2)
            Text("Молодые (до 3 лет) теряют в среднем ${f1(young.average())}% в год, старше 5 лет — ${f1(old.average())}% в год. " +
                "Обычно самые большие потери — в первые годы.", color = Pal.Text, fontSize = 14.sp)
        else Text("Добавь машины разного возраста (до 3 лет и старше 5), чтобы увидеть, как меняется скорость потери цены.",
            color = Pal.Muted, fontSize = 13.sp)
        val pop = cars.filter { it.onRoad > 30_000 }.map { it.lossPerYear }.filter { !it.isNaN() }
        val rare = cars.filter { it.onRoad in 1..10_000 }.map { it.lossPerYear }.filter { !it.isNaN() }
        if (pop.size >= 2 && rare.size >= 2)
            Text("Популярные модели (>30 тыс. на дорогах) теряют ${f1(pop.average())}%/год, редкие (<10 тыс.) — ${f1(rare.average())}%/год.",
                color = Pal.Text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun AllCars(cars: List<MarketCar>, onOpen: (String) -> Unit) {
    val c = LocalContext.current
    Card {
        SectionTitle("Все машины")
        cars.sortedBy { it.lossPerYear.takeIf { l -> !l.isNaN() } ?: 99.0 }.forEach { m ->
            Row(Modifier.fillMaxWidth().clickable { onOpen(m.plate) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${m.make} ${m.model} ${m.year}", color = Pal.Text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("${m.newPrice.sp()} → ${m.price.sp()} ₪ (${f0(m.retention)}%) · ${f1(m.age)} г. · " +
                        (if (m.km > 0) "${m.km / 1000} т.км · " else "") + "влад. ${m.owners}" + (if (m.fleet) " · прокат/лизинг" else ""),
                        color = Pal.Muted, fontSize = 12.sp)
                    Text(m.source, color = Pal.Muted, fontSize = 11.sp)
                }
                Text("−${f1(m.lossPerYear)}%/г", color = lossColor(m.lossPerYear), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = { Market.remove(c, m.plate) }) { Text("✕", color = Pal.Muted) }
            }
        }
        Text("Цена новой — официальный прайс импортёра в год выпуска (Минтранс). Цена сейчас — Леви Ицхак, объявление или оценка ИИ.",
            color = Pal.Muted, fontSize = 11.sp)
    }
}

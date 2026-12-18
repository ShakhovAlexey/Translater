package lab.printix.carcheck

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate

@Composable
fun DemandCard(r: Gov.Report) {
    val c = LocalContext.current
    var d by remember { mutableStateOf(Demand.cached(c, r)) }
    var err by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(r.plate) { if (d == null) try { d = Demand.load(c, r) } catch (e: Exception) { err = "Нет связи с реестром Минтранса" } }
    Card {
        val x = d
        when {
            x != null -> {
                Text("${x.onRoad.sp()} на дорогах", color = Pal.Accent, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text("${x.model}: ${x.popularity()}", color = Pal.Text, fontSize = 14.sp)
                x.trend()?.let { (pct, txt) ->
                    Text("${if (pct >= 0) "+" else ""}$pct% — $txt", color = if (pct < -10) Pal.Warn else Pal.Ok, fontSize = 14.sp,
                        modifier = Modifier.padding(top = 6.dp))
                }
                // столбики по годам выпуска
                val max = (x.byYear.maxOfOrNull { it.second } ?: 1).coerceAtLeast(1)
                Text("Сколько на дорогах по году выпуска", color = Pal.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    x.byYear.forEach { (y, n) ->
                        val mine = y == r.car?.optInt("shnat_yitzur")
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                            Box(Modifier.fillMaxWidth().height((70f * n / max).coerceAtLeast(2f).dp).clip(RoundedCornerShape(4.dp))
                                .background(if (mine) Pal.Accent else Pal.Blue.copy(alpha = 0.6f)))
                            Text("${y % 100}", color = if (mine) Pal.Accent else Pal.Muted, fontSize = 10.sp)
                        }
                    }
                }
                if (x.byYear.lastOrNull()?.first == LocalDate.now().year)
                    Text("Текущий год ещё не закончился", color = Pal.Muted, fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                Row2("Кто владеет сейчас", "")
                listOf("פרטי" to "частные", "השכרה" to "прокат", "ליסינג" to "лизинг", "החכר" to "лизинг", "חברה" to "компании", "סוחר" to "у перекупщиков")
                    .filter { (x.owners[it.first] ?: 0) > 0 }
                    .groupBy({ it.second }, { x.owners[it.first] ?: 0 })
                    .forEach { (name, ns) -> val n = ns.sum(); Row2("   $name", "${n.sp()} (${n * 100 / x.onRoad.coerceAtLeast(1)}%)") }
                Row2("Прокат + лизинг + компании", "%.0f%%".format(x.fleetShare))
                if (x.fleetShare > 15) Text("Много машин из прокатов и компаний — на вторичке будет много предложений, цена ниже.",
                    color = Pal.Warn, fontSize = 12.sp)
                Row2("Снято с дороги навсегда", "${x.scrapped.sp()} (выжило %.0f%%)".format(x.survival))
                Text("Источник: реестр Минтранса (data.gov.il), обновляется раз в 2 недели.", color = Pal.Muted, fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp))
            }
            err != null -> Text(err!!, color = Pal.Bad, fontSize = 14.sp)
            else -> Busy("Считаю по реестру Минтранса…")
        }
    }
}

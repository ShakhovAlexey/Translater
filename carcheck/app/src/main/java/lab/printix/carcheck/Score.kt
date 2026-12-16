package lab.printix.carcheck

import android.content.Context
import androidx.compose.ui.graphics.Color

/** Оценка машины 0–100: флаги, расхождения с объявлением, пробег, руки, цена против рынка. */
class Score(val value: Int, val verdict: String, val color: Color, val pros: List<String>, val cons: List<String>)

object Scoring {
    fun of(c: Context, r: Gov.Report, price: Ai.Price?): Score? {
        if (r.car == null) return null
        var v = 100
        val pros = mutableListOf<String>(); val cons = mutableListOf<String>()
        Facts.flags(c, r).forEach { f ->
            when (f.level) { 2 -> { v -= 25; cons += short(f.text) }; 1 -> { v -= 10; cons += short(f.text) } }
        }
        SavedListing.mismatches(c, r.plate).filter { it.level > 0 }.forEach { mm ->
            if (cons.none { it == short(mm.text) }) { v -= if (mm.level == 2) 20 else 8; cons += short(mm.text) }
        }
        Accidents.get(c, r.plate)?.let { acc ->
            val ser = Accidents.serious(acc)
            if (acc.totalLoss) { v -= 40; cons += "Полная гибель (אובדן גמור) в отчёте страховых" }
            else if (ser.isEmpty()) pros += "Нет страховых выплат за аварии"
            else {
                val sum = ser.sumOf { it.amount }
                v -= if (sum > 30000) 25 else if (sum > 10000) 15 else 8
                cons += "Аварий в отчёте страховых: ${ser.size}" + if (sum > 0) " (${sum.sp()} ₪)" else ""
            }
        }
        val hands = r.owners.size
        if (hands == 1) pros += "Одна рука"
        if (Facts.noTestYet(r)) pros += "Почти новая, ещё без техосмотра"
        val km = Facts.km(r); val yrs = Facts.yearsOnRoad(r)
        if (km != null && yrs != null && yrs > 0.5) {
            val py = km / yrs
            if (py < 13000) pros += "Пробег ниже среднего (~${(py / 1000).toInt()} т.км/год)"
        }
        val asking = SavedListing.price(c, r.plate)
        val ref = Levi.reference(c, r.plate, price)
        if (asking > 0 && ref != null) {
            val (rv, src) = ref
            when {
                asking < rv * 0.8 -> {} // «подозрительно дёшево» — отдельно в расхождениях
                asking <= rv -> { pros += "Цена не выше: $src"; v += 5 }
                asking > rv * 1.1 -> { cons += "Дороже, чем $src, на ${((asking - rv) * 100 / rv)}%"; v -= 5 }
            }
        }
        if (r.recalls.isEmpty() && Facts.flags(c, r).none { it.level > 0 }) pros += "Чисто по базам Минтранса"
        r.model?.let { m ->
            val keys = listOf("bakarat_shyut_adaptivit_ind", "bakarat_stiya_menativ_ind", "zihuy_beshetah_nistar_ind", "matzlemat_reverse_ind", "halon_bagg_ind")
            if (keys.count { m.optInt(it) == 1 } >= 4) pros += "Богатое оснащение"
        }
        // красный флаг (просрочка, снята с учёта, скрученный пробег, скрытый лизинг) — не выше «Много вопросов»
        val acc = Accidents.get(c, r.plate)
        val hasRed = Facts.flags(c, r).any { it.level == 2 } || SavedListing.mismatches(c, r.plate).any { it.level == 2 } ||
            acc?.totalLoss == true || (acc?.let { a -> Accidents.serious(a).sumOf { it.amount } } ?: 0) > 30000
        v = v.coerceIn(0, if (hasRed) 59 else 100)
        val (verdict, color) = when {
            v >= 80 -> "Хороший вариант" to Pal.Ok
            v >= 60 -> "Смотреть, но торговаться" to Pal.Warn
            v >= 40 -> "Много вопросов" to Color(0xFFFF8A3D)
            else -> "Лучше пропустить" to Pal.Bad
        }
        Store.putCached(c, "sc_${r.plate}", v.toString())
        return Score(v, verdict, color, pros.take(3), cons.distinct().take(4))
    }

    private fun short(t: String) = t.substringBefore(":").substringBefore(" — ").take(60)

    fun cached(c: Context, plate: String) = Store.cached(c, "sc_$plate")?.toIntOrNull()

    fun color(v: Int) = when { v >= 80 -> Pal.Ok; v >= 60 -> Pal.Warn; v >= 40 -> Color(0xFFFF8A3D); else -> Pal.Bad }
}

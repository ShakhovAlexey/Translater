package lab.printix.carcheck

import android.content.Context
import androidx.compose.ui.graphics.Color

/** Оценка машины 0–100: флаги, расхождения с объявлением, пробег, руки, цена против рынка. */
class Score(val value: Int, val verdict: String, val color: Color, val pros: List<String>, val cons: List<String>, val unknown: List<String> = emptyList())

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
        val hands = Facts.hands(r); val unknown = Facts.unknown(r)
        if (hands == 1) pros += "Одна рука"
        if (hands > 3) v -= ((hands - 3) * 5).coerceAtMost(20)      // 6 хозяев — это не то же самое, что 4
        if (Facts.noTestYet(r)) pros += "Почти новая, ещё без техосмотра"
        Facts.kmPerYear(r)?.let { if (it < 13000) pros += "Пробег ниже среднего (~${kotlin.math.round(it / 1000).toInt()} т.км/год)" }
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
        if (unknown.isEmpty() && r.recalls.isEmpty() && Facts.flags(c, r).none { it.level > 0 }) pros += "Чисто по базам Минтранса"
        r.model?.let { m ->
            val keys = listOf("bakarat_shyut_adaptivit_ind", "bakarat_stiya_menativ_ind", "zihuy_beshetah_nistar_ind", "matzlemat_reverse_ind", "halon_bagg_ind")
            if (keys.count { m.optInt(it) == 1 } >= 4) pros += "Богатое оснащение"
        }
        // красный флаг (просрочка, снята с учёта, скрученный пробег, скрытый лизинг) — не выше «Много вопросов»
        val hasRed = Facts.flags(c, r).any { it.level == 2 } || SavedListing.mismatches(c, r.plate).any { it.level == 2 }
        // неизвестны пробег или руки — «хорошим вариантом» назвать нельзя
        v = v.coerceIn(0, if (hasRed) 59 else if (unknown.isNotEmpty()) 79 else 100)
        val (verdict, color) = when {
            unknown.isNotEmpty() && v >= 60 -> "Мало данных — проверь сам" to Pal.Warn
            v >= 80 -> "Хороший вариант" to Pal.Ok
            v >= 60 -> "Смотреть, но торговаться" to Pal.Warn
            v >= 40 -> "Много вопросов" to Color(0xFFFF8A3D)
            else -> "Лучше пропустить" to Pal.Bad
        }
        if (r.failed.isEmpty()) Store.putCached(c, "sc2_${r.plate}", v.toString())
        return Score(v, verdict, color, pros.take(3), cons.distinct().take(4), unknown)
    }

    private fun short(t: String) = t.substringBefore(":").substringBefore(" — ").take(60)

    fun cached(c: Context, plate: String) = Store.cached(c, "sc2_$plate")?.toIntOrNull()

    fun color(v: Int) = when { v >= 80 -> Pal.Ok; v >= 60 -> Pal.Warn; v >= 40 -> Color(0xFFFF8A3D); else -> Pal.Bad }
}

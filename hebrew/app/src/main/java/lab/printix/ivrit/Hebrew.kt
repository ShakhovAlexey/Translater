package lab.printix.ivrit

/** Иврит с огласовками → русская транскрипция. Ударение не ставится, это подсказка по звучанию. */
object Hebrew {
    private const val SHVA = 'ְ'
    private const val DAG = 'ּ'
    private const val SIN = 'ׂ'
    private val VOW = mapOf(
        'ֱ' to "е", 'ֲ' to "а", 'ֳ' to "о", 'ִ' to "и", 'ֵ' to "е",
        'ֶ' to "е", 'ַ' to "а", 'ָ' to "а", 'ֹ' to "о", 'ֺ' to "о", 'ֻ' to "у"
    )
    private const val HIR = 'ִ'; private const val TSE = 'ֵ'; private const val SEG = 'ֶ'
    private const val PAT = 'ַ'; private const val HOL = 'ֹ'; private const val HOLH = 'ֺ'
    private val FIN = mapOf('ך' to 'כ', 'ם' to 'מ', 'ן' to 'נ', 'ף' to 'פ', 'ץ' to 'צ')
    private val CONS = mapOf(
        'ג' to "г", 'ד' to "д", 'ז' to "з", 'ח' to "х", 'ט' to "т", 'ל' to "л", 'מ' to "м", 'נ' to "н",
        'ס' to "с", 'צ' to "ц", 'ק' to "к", 'ר' to "р", 'ת' to "т", 'א' to "", 'ע' to ""
    )
    private val WORD = Regex("[֐-׿]+")
    private val MARKS = Regex("[֑-ׇ]")

    fun hasHebrew(s: String) = s.any { it in 'א'..'ת' }
    fun hasNiqqud(s: String) = s.any { it in 'ְ'..'ּ' }
    fun plain(s: String) = s.replace(MARKS, "")

    fun translit(text: String): String = WORD.replace(text) { word(it.value) }

    private class Cl(val l: Char, val m: MutableSet<Char> = mutableSetOf())

    private fun vowelOf(m: Set<Char>): Char? {
        for (k in VOW.keys) if (k in m) return k
        return if (SHVA in m) SHVA else null
    }

    private fun word(w: String): String {
        val cs = mutableListOf<Cl>()
        for (ch in w) {
            if (ch in 'א'..'ת') cs.add(Cl(FIN[ch] ?: ch))
            else if (cs.isNotEmpty() && ch in '֑'..'ׇ') cs.last().m.add(ch)
        }
        val n = cs.size
        val vs = cs.map { vowelOf(it.m) }
        val sb = StringBuilder()
        for (i in 0 until n) {
            val l = cs[i].l; val m = cs[i].m; val v = vs[i]
            val nxt = if (i + 1 < n) cs[i + 1].l else null
            val prev = if (i > 0) vs[i - 1] else null
            val last = i == n - 1
            if (l == 'ו') {
                if (DAG in m && v == null) { sb.append("у"); continue }
                if (v == HOL || v == HOLH) { sb.append("о"); continue }
            }
            if (l == 'י' && v == null && DAG !in m) {
                if (prev != HIR && prev != TSE && prev != SEG) sb.append("й"); continue
            }
            if (l == 'ה' && v == null && last && DAG !in m) continue
            val c = when (l) {
                'ב' -> if (DAG in m) "б" else "в"
                'כ' -> if (DAG in m) "к" else "х"
                'פ' -> if (DAG in m) "п" else "ф"
                'ש' -> if (SIN in m) "с" else "ш"
                'ה' -> "х"; 'ו' -> "в"; 'י' -> "й"
                else -> CONS[l] ?: ""
            }
            when {
                v == null -> sb.append(c)
                v == SHVA -> {
                    val e = when {
                        last -> false
                        i == 0 -> l in "ילמנרתאהעו" || (nxt != null && nxt in "אהחע") || nxt == l
                        else -> prev == SHVA || nxt == l
                    }
                    sb.append(c); if (e) sb.append("е")
                }
                v == PAT && last && l in "חע" -> sb.append("а").append(c)
                else -> sb.append(c).append(VOW[v])
            }
        }
        // «е» в начале и после гласной читается как «э»
        val s = sb.toString()
        val out = StringBuilder()
        for (i in s.indices) {
            val ch = s[i]
            out.append(if (ch == 'е' && (i == 0 || s[i - 1] in "аеиоуэ")) 'э' else ch)
        }
        return out.toString()
    }
}

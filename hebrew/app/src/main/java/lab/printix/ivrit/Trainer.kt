package lab.printix.ivrit

import android.content.Context

/**
 * Что учим (элементы) и как повторяем.
 * Ключи: v:<глагол>:m — значение глагола, v:<глагол>:<время>:<n> — форма, w:<id> — моё слово.
 * Повторение по «коробкам»: правильно — следующая коробка и интервал больше, ошибка — снова в начало.
 */
object Trainer {
    private val DAYS = longArrayOf(0, 1, 2, 4, 8, 16, 35, 70)
    private const val DAY = 24 * 3600 * 1000L

    sealed class Item(val key: String) {
        class Meaning(val v: Verb) : Item("v:${v.id}:m")
        class Form(val v: Verb, val t: Tense, val i: Int) : Item("v:${v.id}:${t.code}:$i")
        class Mine(val w: Word) : Item("w:${w.id}")
    }

    class Opt(val text: String, val he: Boolean)
    class Question(
        val item: Item, val isNew: Boolean,
        val title: String,          // что спрашиваем (по-русски)
        val promptHe: String?,      // крупный иврит в вопросе
        val promptRu: String?,      // крупный русский в вопросе
        val audio: String?,         // что озвучить сразу (вопрос на слух)
        val opts: List<Opt>, val correct: Int,
        val answerHe: String, val answerRu: String
    )

    /** Порядок, в котором вводятся новые элементы. Мои слова — первыми. */
    fun order(c: Context): List<Item> {
        val verbs = Verbs.all(c)
        val out = mutableListOf<Item>()
        Db.get(c).words().reversed().forEach { out.add(Item.Mine(it)) }
        verbs.forEach { v ->
            out.add(Item.Meaning(v))
            for (i in 0 until Tense.PR.size) if (v.has(Tense.PR, i)) out.add(Item.Form(v, Tense.PR, i))
        }
        for (t in listOf(Tense.PA, Tense.FU, Tense.IM)) verbs.forEach { v ->
            for (i in 0 until t.size) if (v.has(t, i)) out.add(Item.Form(v, t, i))
        }
        return out
    }

    class Stats(val learned: Int, val due: Int, val total: Int, val newLeft: Int)

    fun stats(c: Context): Stats {
        val all = order(c); val srs = Db.get(c).srsAll(); val now = System.currentTimeMillis()
        val keys = all.map { it.key }.toSet()
        val mine = srs.values.filter { it.k in keys }
        return Stats(
            learned = mine.count { it.box >= 3 },
            due = mine.count { it.due <= now },
            total = all.size,
            newLeft = (Prefs.newPerDay(c) - Prefs.newToday(c)).coerceAtLeast(0)
        )
    }

    /** Список вопросов на занятие. hardOnly — только трудное. verbOnly — только один глагол. */
    fun session(c: Context, hardOnly: Boolean = false, verbOnly: String? = null): List<Question> {
        val all = order(c)
        val srs = Db.get(c).srsAll()
        val now = System.currentTimeMillis()
        val size = Prefs.sessionSize(c)
        val hardVerbs = Prefs.hard(c)
        fun verbId(it: Item) = when (it) { is Item.Meaning -> it.v.id; is Item.Form -> it.v.id; else -> null }

        val pool = when {
            verbOnly != null -> all.filter { verbId(it) == verbOnly }
            else -> all
        }
        val seen = pool.filter { srs[it.key] != null }
        val picked = mutableListOf<Pair<Item, Boolean>>()

        if (verbOnly != null) {
            pool.shuffled().take(size).forEach { picked.add(it to (srs[it.key] == null)) }
        } else if (hardOnly) {
            seen.filter { srs[it.key]!!.bad > 0 && srs[it.key]!!.box <= 3 || verbId(it) in hardVerbs }
                .sortedBy { srs[it.key]!!.box }.take(size).forEach { picked.add(it to false) }
        } else {
            seen.filter { srs[it.key]!!.due <= now }.sortedBy { srs[it.key]!!.due }.take(size)
                .forEach { picked.add(it to false) }
            val newLeft = (Prefs.newPerDay(c) - Prefs.newToday(c)).coerceAtLeast(0)
            val room = (size - picked.size).coerceAtMost(newLeft).coerceAtLeast(if (picked.isEmpty()) 0 else 0)
            pool.filter { srs[it.key] == null }.take(room).forEach { picked.add(it to true) }
            // Всё повторено и новых на сегодня нет — повторяем то, что скоро понадобится
            if (picked.isEmpty()) seen.sortedBy { srs[it.key]!!.due }.take(size).forEach { picked.add(it to false) }
        }
        val verbs = Verbs.all(c); val words = Db.get(c).words()
        // новые идут в исходном порядке, повторение — вперемешку, новые вкраплены
        val olds = picked.filter { !it.second }.shuffled().toMutableList()
        val news = picked.filter { it.second }
        val mixed = mutableListOf<Pair<Item, Boolean>>()
        var ni = 0
        while (olds.isNotEmpty() || ni < news.size) {
            if (ni < news.size) mixed.add(news[ni++])
            repeat(2) { if (olds.isNotEmpty()) mixed.add(olds.removeAt(0)) }
        }
        return mixed.map { (it, isNew) -> question(it, isNew, verbs, words) }
    }

    fun question(item: Item, isNew: Boolean, verbs: List<Verb>, words: List<Word>): Question {
        val r = kotlin.random.Random.nextInt(3)
        return when (item) {
            is Item.Meaning -> {
                val v = item.v
                val others = verbs.filter { it.id != v.id && it.ru != v.ru }.shuffled().take(3)
                when {
                    isNew || r == 0 -> choice(item, isNew, "Что значит этот глагол?", v.inf, null, null,
                        v.ru, others.map { it.ru }, false, v.inf, v.ru)
                    r == 1 -> choice(item, false, "Как сказать на иврите?", null, v.ru, null,
                        v.inf, others.map { it.inf }, true, v.inf, v.ru)
                    else -> choice(item, false, "Послушай. Что это значит?", null, null, v.inf,
                        v.ru, others.map { it.ru }, false, v.inf, v.ru)
                }
            }
            is Item.Form -> {
                val v = item.v; val t = item.t; val i = item.i
                val right = v.form(t, i)
                val label = "${t.ruPron[i]} · ${t.ru}"
                if (!isNew && r == 2) {
                    // на слух: какая это форма?
                    val wrong = Tense.entries.flatMap { tt -> (0 until tt.size).map { tt to it } }
                        .filter { (tt, k) -> v.has(tt, k) && v.form(tt, k) != right }
                        .map { (tt, k) -> "${tt.ruPron[k]} · ${tt.ru}" }.distinct().shuffled().take(3)
                    choice(item, false, "Послушай форму глагола «${v.ru}». Кто и когда?", null, null, right,
                        label, wrong, false, right, "«${v.ru}» · ${t.ru} · ${t.ruPron[i]}")
                } else {
                    val sameTense = (0 until t.size).filter { v.has(t, it) }.map { v.form(t, it) }
                    val otherTense = Tense.entries.filter { it != t }
                        .flatMap { tt -> (0 until tt.size).filter { v.has(tt, it) }.map { v.form(tt, it) } }
                    val wrong = (sameTense.shuffled() + otherTense.shuffled())
                        .filter { Hebrew.plain(it) != Hebrew.plain(right) }.distinct().take(3)
                    // Фраза-задание: «Вчера он … (писать)» / «אֶתְמוֹל הוּא ___»
                    val ruTask = if (t == Tense.IM) "Скажи (${t.ruPron[i]}): «…!»  — ${v.ru}"
                        else "${t.whenRu} ${t.shortRu(i)} …  — ${v.ru}"
                    val heTask = if (t == Tense.IM) "___!" else "${t.whenHe} ${t.hePron[i]} ___"
                    val heFull = if (t == Tense.IM) "$right!" else "${t.whenHe} ${t.hePron[i]} $right"
                    choice(item, isNew, "Вставь нужную форму глагола", heTask, ruTask, null,
                        right, wrong, true, heFull, "${t.whenRu.lowercase()}, ${t.shortRu(i)} — ${v.ru} (${t.ru} время)")
                }
            }
            is Item.Mine -> {
                val w = item.w
                val pool = (words.filter { it.id != item.w.id }.map { it.ru to it.he } +
                    verbs.map { it.ru to it.inf }).filter { it.first != w.ru }.shuffled().take(3)
                if (isNew || r != 1) choice(item, isNew, "Что значит это слово?", w.he, null, null,
                    w.ru, pool.map { it.first }, false, w.he, w.ru)
                else choice(item, false, "Как сказать на иврите?", null, w.ru, null,
                    w.he, pool.map { it.second }, true, w.he, w.ru)
            }
        }
    }

    private fun choice(
        item: Item, isNew: Boolean, title: String, promptHe: String?, promptRu: String?, audio: String?,
        right: String, wrong: List<String>, he: Boolean, answerHe: String, answerRu: String
    ): Question {
        val opts = (wrong.take(3) + right).shuffled()
        return Question(item, isNew, title, promptHe, promptRu, audio,
            opts.map { Opt(it, he) }, opts.indexOf(right), answerHe, answerRu)
    }

    /** Записать ответ в повторение. */
    fun grade(c: Context, q: Question, ok: Boolean) {
        val db = Db.get(c)
        val now = System.currentTimeMillis()
        val s = db.srsAll()[q.item.key]
        if (s == null) Prefs.addNewToday(c)
        val box = if (ok) ((s?.box ?: 0) + 1).coerceAtMost(DAYS.size - 1) else 0
        val due = if (ok) now + DAYS[box] * DAY - 3600_000L else now + 5 * 60_000L
        db.putSrs(Srs(q.item.key, box, due, (s?.ok ?: 0) + (if (ok) 1 else 0), (s?.bad ?: 0) + (if (ok) 0 else 1)))
        Prefs.markAnswer(c)
    }

    /** Насколько выучен глагол: 0..1 */
    fun verbProgress(v: Verb, srs: Map<String, Srs>): Float {
        val keys = srs.keys.filter { it.startsWith("v:${v.id}:") }
        if (keys.isEmpty()) return 0f
        val total = 1 + Tense.entries.sumOf { t -> (0 until t.size).count { v.has(t, it) } }
        return keys.sumOf { (srs[it]!!.box.coerceAtMost(4)).toDouble() / 4 }.toFloat() / total
    }
}

package lab.printix.ivrit

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate

/** Время глагола: подписи и местоимения для каждой формы. */
enum class Tense(val code: String, val ru: String, val ruPron: List<String>, val hePron: List<String>) {
    PR("pr", "настоящее", listOf("я / ты / он (муж.)", "я / ты / она (жен.)", "мы / вы / они (муж.)", "мы / вы / они (жен.)"),
        listOf("הוּא", "הִיא", "הֵם", "הֵן")),
    PA("pa", "прошедшее", listOf("я", "ты (м)", "ты (ж)", "он", "она", "мы", "вы (м)", "вы (ж)", "они"),
        listOf("אֲנִי", "אַתָּה", "אַתְּ", "הוּא", "הִיא", "אֲנַחְנוּ", "אַתֶּם", "אַתֶּן", "הֵם")),
    FU("fu", "будущее", listOf("я", "ты (м)", "ты (ж)", "он", "она", "мы", "вы", "они"),
        listOf("אֲנִי", "אַתָּה", "אַתְּ", "הוּא", "הִיא", "אֲנַחְנוּ", "אַתֶּם", "הֵם")),
    IM("im", "повелительное", listOf("ты (м)", "ты (ж)", "вы"), listOf("אַתָּה", "אַתְּ", "אַתֶּם"));

    val size get() = ruPron.size

    /** Слово времени для фразы-задания: «вчера он …». */
    val whenHe get() = when (this) { PR -> "עַכְשָׁיו"; PA -> "אֶתְמוֹל"; FU -> "מָחָר"; IM -> "" }
    val whenRu get() = when (this) { PR -> "Сейчас"; PA -> "Вчера"; FU -> "Завтра"; IM -> "Скажи" }
    /** Одно местоимение для фразы (в настоящем: он / она / они). */
    fun shortRu(i: Int) = if (this == PR) listOf("он", "она", "они", "они (жен.)")[i] else ruPron[i]
    companion object { fun of(code: String) = entries.first { it.code == code } }
}

val BINYAN = mapOf("paal" to "пааль", "piel" to "пиэль", "hifil" to "hифиль", "hitpael" to "hитпаэль",
    "nifal" to "нифъаль", "pual" to "пуаль", "hufal" to "hуфаль")

data class Verb(
    val id: String, val root: String, val binyan: String, val ru: String, val inf: String, val prep: String,
    val forms: Map<Tense, List<String>>, val custom: Boolean = false
) {
    fun form(t: Tense, i: Int) = forms[t]!![i]
    fun has(t: Tense, i: Int) = form(t, i) != "-"
}

/** Формат блоков описан в assets/verbs.txt. */
object VerbParser {
    fun parse(text: String, custom: Boolean = false): List<Verb> {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val out = mutableListOf<Verb>()
        var i = 0
        while (i < lines.size) {
            val h = lines[i]
            if (!h.contains('|') || i + 4 >= lines.size) { i++; continue }
            try {
                val p = h.split('|').map { it.trim() }
                val rows = (1..4).map { lines[i + it].split(',').map { s -> s.trim() } }
                val tenses = Tense.entries
                if (rows.indices.all { rows[it].size == tenses[it].size }) {
                    val id = (if (custom) "c:" else "") + p[0] + ":" + p[1]
                    out.add(Verb(id, p[0], p[1], p[2], p[3], p.getOrElse(4) { "" },
                        tenses.mapIndexed { k, t -> t to rows[k] }.toMap(), custom))
                }
                i += 5
            } catch (e: Exception) { i++ }
        }
        return out
    }
}

data class Word(val id: Long, val he: String, val ru: String, val note: String, val src: String, val ts: Long)
data class Srs(val k: String, val box: Int, val due: Long, val ok: Int, val bad: Int)

class Db private constructor(c: Context) : SQLiteOpenHelper(c, "ivrit.db", null, 1) {
    companion object {
        @Volatile private var inst: Db? = null
        fun get(c: Context) = inst ?: synchronized(this) { inst ?: Db(c.applicationContext).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE words(id INTEGER PRIMARY KEY, he TEXT, ru TEXT, note TEXT, src TEXT, ts INTEGER)")
        db.execSQL("CREATE TABLE srs(k TEXT PRIMARY KEY, box INTEGER, due INTEGER, ok INTEGER, bad INTEGER)")
        db.execSQL("CREATE TABLE cverbs(id TEXT PRIMARY KEY, block TEXT, ts INTEGER)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    fun words(): List<Word> {
        val out = mutableListOf<Word>()
        readableDatabase.rawQuery("SELECT id, he, ru, note, src, ts FROM words ORDER BY ts DESC", null).use { c ->
            while (c.moveToNext()) out.add(Word(c.getLong(0), c.getString(1), c.getString(2), c.getString(3) ?: "",
                c.getString(4) ?: "", c.getLong(5)))
        }
        return out
    }

    fun addWord(he: String, ru: String, note: String, src: String): Boolean {
        val plain = Hebrew.plain(he)
        if (words().any { Hebrew.plain(it.he) == plain }) return false
        writableDatabase.insert("words", null, ContentValues().apply {
            put("he", he); put("ru", ru); put("note", note); put("src", src); put("ts", System.currentTimeMillis())
        })
        return true
    }

    fun deleteWord(id: Long) {
        writableDatabase.delete("words", "id=?", arrayOf(id.toString()))
        writableDatabase.delete("srs", "k=?", arrayOf("w:$id"))
    }

    fun srsAll(): Map<String, Srs> {
        val out = HashMap<String, Srs>()
        readableDatabase.rawQuery("SELECT k, box, due, ok, bad FROM srs", null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = Srs(c.getString(0), c.getInt(1), c.getLong(2), c.getInt(3), c.getInt(4))
        }
        return out
    }

    fun putSrs(s: Srs) {
        writableDatabase.insertWithOnConflict("srs", null, ContentValues().apply {
            put("k", s.k); put("box", s.box); put("due", s.due); put("ok", s.ok); put("bad", s.bad)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun customBlocks(): String {
        val sb = StringBuilder()
        readableDatabase.rawQuery("SELECT block FROM cverbs ORDER BY ts", null).use { c ->
            while (c.moveToNext()) sb.append(c.getString(0)).append("\n\n")
        }
        return sb.toString()
    }

    fun addCustom(id: String, block: String) {
        writableDatabase.insertWithOnConflict("cverbs", null, ContentValues().apply {
            put("id", id); put("block", block); put("ts", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteCustom(id: String) {
        writableDatabase.delete("cverbs", "id=?", arrayOf(id.removePrefix("c:")))
        writableDatabase.delete("srs", "k LIKE ?", arrayOf("v:$id:%"))
    }
}

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun today() = LocalDate.now().toString()

    fun apiKey(c: Context) = sp(c).getString("api_key", "")!!.trim()
    fun setApiKey(c: Context, v: String) = sp(c).edit().putString("api_key", v.trim()).apply()
    fun translit(c: Context) = sp(c).getBoolean("translit", true)
    fun setTranslit(c: Context, v: Boolean) = sp(c).edit().putBoolean("translit", v).apply()
    fun niqqud(c: Context) = sp(c).getBoolean("niqqud", true)
    fun setNiqqud(c: Context, v: Boolean) = sp(c).edit().putBoolean("niqqud", v).apply()
    fun autoplay(c: Context) = sp(c).getBoolean("autoplay", true)
    fun setAutoplay(c: Context, v: Boolean) = sp(c).edit().putBoolean("autoplay", v).apply()
    fun newPerDay(c: Context) = sp(c).getInt("new_per_day", 10)
    fun setNewPerDay(c: Context, v: Int) = sp(c).edit().putInt("new_per_day", v).apply()
    fun sessionSize(c: Context) = sp(c).getInt("session", 15)
    fun setSessionSize(c: Context, v: Int) = sp(c).edit().putInt("session", v).apply()
    fun hard(c: Context): Set<String> = sp(c).getStringSet("hard", emptySet())!!.toSet()
    fun toggleHard(c: Context, id: String) {
        val cur = hard(c); sp(c).edit().putStringSet("hard", if (id in cur) cur - id else cur + id).apply()
    }

    fun newToday(c: Context) = if (sp(c).getString("new_day", "") == today()) sp(c).getInt("new_count", 0) else 0
    fun addNewToday(c: Context) = sp(c).edit().putString("new_day", today()).putInt("new_count", newToday(c) + 1).apply()
    fun doneToday(c: Context) = if (sp(c).getString("done_day", "") == today()) sp(c).getInt("done_count", 0) else 0

    /** Отметка ответа: счётчик за сегодня и серия дней подряд. */
    fun markAnswer(c: Context) {
        val t = today()
        val last = sp(c).getString("streak_day", "")
        val streak = when (last) {
            t -> streak(c)
            LocalDate.now().minusDays(1).toString() -> sp(c).getInt("streak", 0) + 1
            else -> 1
        }
        sp(c).edit().putString("done_day", t).putInt("done_count", doneToday(c) + 1)
            .putString("streak_day", t).putInt("streak", streak).apply()
    }
    fun streak(c: Context): Int {
        val last = sp(c).getString("streak_day", "") ?: ""
        val ok = last == today() || last == LocalDate.now().minusDays(1).toString()
        return if (ok) sp(c).getInt("streak", 0) else 0
    }
}

/** Все глаголы: встроенные + добавленные через ИИ. */
object Verbs {
    @Volatile private var builtIn: List<Verb>? = null
    fun all(c: Context): List<Verb> {
        val b = builtIn ?: VerbParser.parse(c.assets.open("verbs.txt").bufferedReader().use { it.readText() })
            .also { builtIn = it }
        return b + VerbParser.parse(Db.get(c).customBlocks(), custom = true)
    }
}

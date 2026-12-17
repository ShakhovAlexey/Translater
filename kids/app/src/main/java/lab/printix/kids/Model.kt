package lab.printix.kids

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

data class Kid(
    val id: String,
    val name: String,
    val age: Int,
    val avatar: String,
    val secretHash: String,
    val earned: Long,
    val spent: Long,
) {
    /** Младший ребёнок: большие картинки, звёздочки, пароль-картинка. */
    val small get() = age < 10
    val balance get() = earned - spent
}

/** repeat: daily | days | weekly | once. days: 1 = воскресенье … 7 = суббота (как Calendar). */
data class Task(
    val id: String,
    val title: String,
    val icon: String,
    val points: Int,
    val bonus: Boolean,
    val repeat: String,
    val days: List<Int>,
    val photo: Boolean,
    val target: String, // one | both | shared
    val kidIds: List<String>,
    val active: Boolean,
    val created: Long,
)

/** Отметка «сделал». status: pending | accepted | returned. */
data class Mark(
    val id: String,
    val taskId: String,
    val kidId: String,
    val title: String,
    val icon: String,
    val period: String,
    val status: String,
    val points: Int,
    val bonus: Boolean,
    val hasPhoto: Boolean,
    val comment: String,
    val ts: Long,
    val decidedTs: Long,
)

object Dates {
    private fun fmt() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun today(): String = fmt().format(Calendar.getInstance().time)

    /** Неделя в Израиле начинается в воскресенье. */
    fun weekStart(): Calendar = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        while (get(Calendar.DAY_OF_WEEK) != Calendar.SUNDAY) add(Calendar.DAY_OF_MONTH, -1)
    }

    fun weekKey(): String = "W" + fmt().format(weekStart().time)

    fun dayOfWeek(): Int = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)

    fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun time(ms: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(ms)

    fun dayTime(ms: Long): String =
        if (ms >= startOfToday()) "сегодня " + time(ms)
        else SimpleDateFormat("d.MM HH:mm", Locale.US).format(ms)

    val dayNames = listOf("Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб") // индекс = день − 1
}

object Rules {
    fun period(t: Task): String = when (t.repeat) {
        "weekly" -> Dates.weekKey()
        "once" -> "once"
        else -> Dates.today()
    }

    /** Чей это «слот»: у общего задания одна отметка на двоих. */
    fun owner(t: Task, kidId: String) = if (t.target == "shared") "shared" else kidId

    fun markId(t: Task, kidId: String) = "${t.id}_${owner(t, kidId)}_${period(t)}"

    fun forKid(t: Task, kidId: String) = t.active && kidId in t.kidIds

    /** Видно ли задание ребёнку сегодня. */
    fun visibleToday(t: Task, kidId: String, marks: Map<String, Mark>): Boolean {
        if (!forKid(t, kidId)) return false
        return when (t.repeat) {
            "days" -> Dates.dayOfWeek() in t.days
            "once" -> {
                val m = marks[markId(t, kidId)]
                m == null || m.status != "accepted" || m.decidedTs >= Dates.startOfToday()
            }
            else -> true
        }
    }

    fun repeatText(t: Task): String = when (t.repeat) {
        "daily" -> "каждый день"
        "days" -> t.days.sorted().joinToString(", ") { Dates.dayNames[it - 1] }
        "weekly" -> "раз в неделю"
        else -> "один раз"
    }
}

fun sha(s: String): String =
    MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

/** Картинки для пароля дочки. */
val PICTURE_KEYS = listOf("🍎", "🐱", "🚗", "⭐", "🌈", "🐶", "🎈", "🌸", "⚽")

val AVATARS = listOf("🦊", "🐱", "🐶", "🐰", "🐼", "🦁", "🐯", "🐸", "🦄", "🐵", "🐨", "🐧",
    "🦖", "🐙", "🦋", "🐝", "👧", "👦", "🧒", "🦸", "🧚", "🤖", "👾", "🎮")

val TASK_ICONS = listOf("🛏️", "🪥", "🎒", "🧸", "🧹", "🍽️", "🗑️", "🐱", "📖", "📚", "🌱", "🛒",
    "🧺", "👕", "🚿", "⚽", "🏃", "🎹", "✏️", "🤝", "🧽", "🍳", "🚲", "🐶", "💤", "🦷", "🧦", "⭐")

data class Template(val title: String, val icon: String, val bonus: Boolean, val points: Int,
                    val repeat: String, val days: List<Int> = emptyList(), val photo: Boolean = false)

val TEMPLATES_7 = listOf(
    Template("Заправить кровать", "🛏️", false, 0, "daily"),
    Template("Почистить зубы утром и вечером", "🪥", false, 0, "daily"),
    Template("Собрать портфель", "🎒", false, 0, "days", listOf(1, 2, 3, 4, 5)),
    Template("Убрать игрушки", "🧸", false, 0, "daily"),
    Template("Помочь накрыть на стол", "🍽️", true, 5, "daily"),
    Template("Покормить кота", "🐱", true, 5, "daily"),
    Template("Почитать книжку 15 минут", "📖", true, 10, "daily"),
    Template("Полить цветы", "🌱", true, 5, "days", listOf(1, 4)),
    Template("Помочь с уборкой", "🧹", true, 15, "weekly", photo = true),
)

val TEMPLATES_14 = listOf(
    Template("Убрать в комнате", "🧹", false, 0, "daily"),
    Template("Сделать уроки", "📚", false, 0, "days", listOf(1, 2, 3, 4, 5)),
    Template("Убрать за собой посуду", "🍽️", false, 0, "daily"),
    Template("Вынести мусор", "🗑️", true, 10, "daily"),
    Template("Помыть посуду", "🧽", true, 10, "daily"),
    Template("Спорт 30 минут", "⚽", true, 15, "daily"),
    Template("Прочитать 30 страниц", "📖", true, 15, "daily"),
    Template("Пропылесосить квартиру", "🧹", true, 25, "weekly", photo = true),
    Template("Помочь сестре с уроками", "🤝", true, 15, "weekly"),
    Template("Сходить в магазин", "🛒", true, 15, "once"),
)

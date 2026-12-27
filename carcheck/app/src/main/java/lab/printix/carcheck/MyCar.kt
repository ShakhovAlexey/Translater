package lab.printix.carcheck

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.app.NotificationCompat
import androidx.work.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

/** Срок, о котором напоминаем: лицензия, страховка, ТО. */
class Due(val kind: String, val icon: String, val title: String, val date: LocalDate, val hint: String) {
    fun days(today: LocalDate = LocalDate.now()) = ChronoUnit.DAYS.between(today, date)
}

/**
 * «Моя машина»: сроки лицензии и теста, страховка, ТО, отзывные кампании.
 * Лицензию и отзывы раз в день сверяет с Минтрансом [MyCarWorker], страховку и ТО вводит хозяин.
 */
class MyCar(
    val plate: String, val title: String,
    val license: String = "",                 // до какого числа лицензия (ГГГГ-ММ-ДД), из реестра
    val fee: Int = 0,                         // агра + радио, ₪
    val recalls: List<Pair<String, String>> = emptyList(), // невыполненные отзывы: id → узел (иврит)
    val checked: Long = 0,                    // когда последний раз ответил Минтранс
    val insurance: String = "",               // страховка до
    val serviceDate: String = "", val serviceKm: Int = 0,
    val everyKm: Int = 15000, val everyMonths: Int = 12,
    val recallsKnown: Boolean = false,        // база отзывов хоть раз ответила: «не знаю» ≠ «чисто»
    val hands: Int = 0,                       // рук — со слов хозяина, если в базе нет (машины до 2017)
) {
    fun copy(title: String = this.title, license: String = this.license, fee: Int = this.fee, recalls: List<Pair<String, String>> = this.recalls,
             checked: Long = this.checked, insurance: String = this.insurance, serviceDate: String = this.serviceDate, serviceKm: Int = this.serviceKm,
             everyKm: Int = this.everyKm, everyMonths: Int = this.everyMonths, recallsKnown: Boolean = this.recallsKnown, hands: Int = this.hands) =
        MyCar(plate, title, license, fee, recalls, checked, insurance, serviceDate, serviceKm, everyKm, everyMonths, recallsKnown, hands)

    /** Когда следующее ТО: по сроку или по пробегу — что наступит раньше. [odo] — пробег сейчас и дата, когда его вписали. */
    fun nextService(kmPerYear: Int, odo: Pair<Int, LocalDate>? = null): LocalDate? {
        val d = date(serviceDate) ?: return null
        val byTime = if (everyMonths > 0) d.plusMonths(everyMonths.toLong()) else null
        val byKm = if (everyKm <= 0 || kmPerYear <= 0) null
            else if (odo != null && serviceKm > 0 && odo.first >= serviceKm && !odo.second.isBefore(d)) odo.second.plusDays(((serviceKm + everyKm - odo.first) * 365.0 / kmPerYear).toLong())
            else d.plusDays((everyKm * 365.0 / kmPerYear).toLong())
        return listOfNotNull(byTime, byKm).minOrNull()
    }

    fun dues(c: Context): List<Due> = dues(Store.kmPerYear(c), KmStore.get(plate)?.let {
        it.km to java.time.Instant.ofEpochMilli(it.time).atZone(java.time.ZoneId.systemDefault()).toLocalDate() })

    /** Что пора сделать хозяину: сначала срочное. Уровни как у флагов: 2 — красный, 1 — жёлтый, 0 — не заполнено. */
    fun todo(dues: List<Due>, today: LocalDate = LocalDate.now()): List<Flag> {
        val out = mutableListOf<Flag>()
        dues.forEach { d ->
            val n = d.days(today); if (Remind.step(d.kind, n) == null) return@forEach
            val lvl = if (n <= 14) 2 else 1
            out += Flag(lvl, when (d.kind) {
                "license" -> if (n < 0) "Лицензия и тест просрочены на ${-n} дн. (с ${d.date.dmy()}). Оплати агру и пройди тест, до этого не езди" else "Оплати агру и пройди тест до ${d.date.dmy()} — ${Remind.left(n)}"
                "insurance" -> if (n < 0) "Страховка закончилась ${d.date.dmy()} — без неё ездить нельзя" else "Продли страховку до ${d.date.dmy()} — ${Remind.left(n)}"
                else -> if (n < 0) "ТО просрочено: было нужно ${d.date.dmy()}" else "Пора на ТО: ${d.date.dmy()}"
            })
        }
        if (recalls.isNotEmpty()) out += Flag(1, "Сделай отзыв завода (${recalls.size}) — бесплатно у импортёра")
        if (insurance.isEmpty()) out += Flag(0, "Впиши, до какого числа страховка")
        if (serviceDate.isEmpty()) out += Flag(0, "Впиши последнее ТО")
        return out.sortedByDescending { it.level }
    }

    fun dues(kmPerYear: Int, odo: Pair<Int, LocalDate>? = null): List<Due> = listOfNotNull(
        date(license)?.let { Due("license", "📄", "Лицензия и тест", it, if (fee > 0) "агра ${fee.sp()} ₪" else "") },
        date(insurance)?.let { Due("insurance", "🛡", "Страховка", it, "") },
        nextService(kmPerYear, odo)?.let { Due("service", "🔧", "ТО", it, if (serviceKm > 0 && everyKm > 0) "или на ${(serviceKm + everyKm).sp()} км" else "") },
    ).sortedBy { it.date }

    fun json(): JSONObject = JSONObject().put("p", plate).put("t", title).put("lic", license).put("fee", fee).put("chk", checked)
        .put("ins", insurance).put("sd", serviceDate).put("sk", serviceKm).put("ek", everyKm).put("em", everyMonths).put("rk", recallsKnown).put("h", hands)
        .put("rc", JSONArray().also { a -> recalls.forEach { a.put(JSONArray().put(it.first).put(it.second)) } })

    companion object {
        val version = mutableIntStateOf(0)
        private fun sp(c: Context) = c.getSharedPreferences("mycar", Context.MODE_PRIVATE)
        fun date(s: String): LocalDate? = try { LocalDate.parse(s.take(10)) } catch (e: Exception) { null }

        private fun from(j: JSONObject) = MyCar(j.optString("p"), j.optString("t"), j.optString("lic"), j.optInt("fee"),
            j.optJSONArray("rc")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).let { e -> e.optString(0) to e.optString(1) } } } ?: emptyList(),
            j.optLong("chk"), j.optString("ins"), j.optString("sd"), j.optInt("sk"), j.optInt("ek", 15000), j.optInt("em", 12), j.optBoolean("rk"), j.optInt("h"))

        fun all(c: Context): List<MyCar> { version.intValue; return try {
            val a = JSONArray(sp(c).getString("cars", "[]")); (0 until a.length()).map { from(a.getJSONObject(it)) }
        } catch (e: Exception) { emptyList() } }
        fun get(c: Context, plate: String) = all(c).firstOrNull { it.plate == plate }

        /** Для расчётов, где нет Context. */
        fun find(plate: String): MyCar? = KmStore.appOrNull()?.let { get(it, plate) }

        private fun write(c: Context, l: List<MyCar>) {
            sp(c).edit().putString("cars", JSONArray().also { a -> l.forEach { a.put(it.json()) } }.toString()).apply(); version.intValue++
        }
        /** Меняет только свои поля поверх свежей записи: экран и фоновая проверка не затирают друг друга. */
        @Synchronized fun update(c: Context, plate: String, f: (MyCar) -> MyCar) = write(c, all(c).map { if (it.plate == plate) f(it) else it })
        @Synchronized fun remove(c: Context, plate: String) = write(c, all(c).filter { it.plate != plate })
        @Synchronized fun add(c: Context, r: Gov.Report) {
            if (get(c, r.plate) == null) write(c, all(c) + merge(MyCar(r.plate, Facts.title(c, r)), c, r))
            MyCarWorker.schedule(c)
        }

        /** Свежие данные Минтранса. Если база отзывов не ответила — оставляем прежний список. */
        fun merge(m: MyCar, c: Context, r: Gov.Report): MyCar = if (r.car == null) m else m.copy(
            title = Facts.title(c, r),
            license = Facts.s(r.car, "tokef_dt").take(10).ifEmpty { m.license },
            fee = Fees.of(r)?.total ?: m.fee,
            recalls = if ("отзывные кампании" in r.failed) m.recalls else r.recalls.map { it.optString("RECALL_ID") to it.optString("SUG_TAKALA") },
            recallsKnown = m.recallsKnown || "отзывные кампании" !in r.failed,
            checked = System.currentTimeMillis())

        fun wasSent(c: Context, key: String) = key in sp(c).getStringSet("sent", emptySet())!!
        fun markSent(c: Context, key: String) = sp(c).edit().putStringSet("sent", (sp(c).getStringSet("sent", emptySet())!! + key).toList().takeLast(300).toSet()).apply()
    }
}

/** Что и когда напоминать — без Android, чтобы проверять тестами. */
object Remind {
    // 60 дней: с этого момента Минтранс разрешает платить агру и делать тест
    private val STEPS = mapOf("license" to listOf(0, 1, 3, 7, 14, 30, 60), "insurance" to listOf(0, 1, 3, 7, 14, 30), "service" to listOf(0, 7, 14))

    /** Ступень для этого числа дней (самая близкая сверху) или null, если рано. Просрочка: −1. */
    fun step(kind: String, days: Long): Int? = if (days < 0) -1 else STEPS.getValue(kind).firstOrNull { days <= it }

    fun left(days: Long): String = when {
        days < 0 -> "просрочено на ${-days} дн."
        days == 0L -> "сегодня последний день"
        days == 1L -> "остался 1 день"
        else -> "осталось $days дн."
    }

    fun text(d: Due, days: Long): String = when (d.kind) {
        "license" -> when {
            days < 0 -> "Ездить без действующей лицензии нельзя, и страховка может не сработать."
            else -> "До ${d.date.dmy()}. Сначала оплати агру, потом пройди тест" + (if (d.hint.isNotEmpty()) " (${d.hint})." else ".")
        }
        "insurance" -> if (days < 0) "Без обязательной страховки ездить нельзя." else "До ${d.date.dmy()}. Самое время сравнить цены."
        else -> "Плановое ТО: ${d.date.dmy()}" + if (d.hint.isNotEmpty()) " ${d.hint}." else "."
    }
}

object Notify {
    private const val CH = "mycar"
    fun allowed(c: Context) = (Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun show(c: Context, plate: String, id: String, title: String, text: String): Boolean {
        if (!allowed(c)) return false
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Моя машина", NotificationManager.IMPORTANCE_HIGH).apply { description = "Лицензия, тест, страховка, ТО и отзывы" })
        val open = PendingIntent.getActivity(c, ("$plate$id").hashCode(), Intent(c, MainActivity::class.java).putExtra("my_car", plate)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify("$plate$id".hashCode(), NotificationCompat.Builder(c, CH).setSmallIcon(R.drawable.ic_notify).setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setColor(0xFFFFC400.toInt()).setContentIntent(open).setAutoCancel(true).build())
        return true
    }
}

/** Раз в день: сверить с Минтрансом и напомнить о сроках. Нет сети — напоминаем по сохранённым датам. */
class MyCarWorker(ctx: Context, p: WorkerParameters) : CoroutineWorker(ctx, p) {
    override suspend fun doWork(): Result { check(applicationContext); return Result.success() }

    companion object {
        fun schedule(c: Context) {
            val wm = WorkManager.getInstance(c)
            if (MyCar.all(c).isEmpty()) { wm.cancelUniqueWork("mycar"); return }
            // первый запуск — ближайшие 10 утра, дальше раз в сутки
            val now = java.time.LocalDateTime.now()
            var at = now.toLocalDate().atTime(10, 0); if (!at.isAfter(now)) at = at.plusDays(1)
            wm.enqueueUniquePeriodicWork("mycar", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<MyCarWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(ChronoUnit.MINUTES.between(now, at), TimeUnit.MINUTES).build())
        }

        suspend fun check(c: Context, today: LocalDate = LocalDate.now()) {
            if (KmStore.appOrNull() == null) KmStore.app = c.applicationContext
            for (old in MyCar.all(c)) {
                val r = try { Gov.lookup(old.plate, fresh = true) } catch (e: Exception) { null }
                if (r?.car != null) MyCar.update(c, old.plate) { MyCar.merge(it, c, r) }
                val m = MyCar.get(c, old.plate) ?: continue
                // новый отзыв завода
                m.recalls.filter { n -> old.recalls.none { it.first == n.first } }.forEach { (id, part) ->
                    val key = "${m.plate}|recall|$id"
                    if (!MyCar.wasSent(c, key) && Notify.show(c, m.plate, "recall$id", "Новый отзыв завода: ${m.title}",
                            "${Ru.tr(c, part)}. Чинят бесплатно у официального импортёра.")) MyCar.markSent(c, key)
                }
                if (old.license.isNotEmpty() && m.license > old.license)
                    Notify.show(c, m.plate, "license", "Лицензия продлена ✅", "${m.title}: действует до ${dmy(m.license)}.")
                for (d in m.dues(c)) {
                    val days = d.days(today); val step = Remind.step(d.kind, days) ?: continue
                    // просрочку напоминаем раз в неделю, остальное — по разу на ступень
                    val key = "${m.plate}|${d.kind}|${d.date}|$step" + if (step < 0) "|${-days / 7}" else ""
                    if (!MyCar.wasSent(c, key) && Notify.show(c, m.plate, d.kind, "${d.icon} ${d.title}: ${Remind.left(days)}", "${m.title}. ${Remind.text(d, days)}")) MyCar.markSent(c, key)
                }
            }
        }
    }
}

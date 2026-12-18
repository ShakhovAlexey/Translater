package lab.printix.carcheck

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import java.io.File

/**
 * Автоматизация мехирона Леви Ицхака через «Специальные возможности»:
 * открыли их приложение → нашли поле номера → вписали → нажали поиск → дождались цены →
 * отдали текст экрана Claude → сохранили цену → вернулись в карточку машины.
 * Работает только пока есть задание (человек сам нажал кнопку) и только с приложением Леви Ицхака.
 */
class LeviService : AccessibilityService() {
    private val h = Handler(Looper.getMainLooper())
    private var cover: android.view.View? = null

    /** Заставка поверх приложения Леви Ицхака: оно работает под ней, человек видит только «Узнаю цену…». */
    override fun onServiceConnected() { super.onServiceConnected(); instance = this; mark("служба запущена") }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }

    fun showCoverNow(plate: String) = h.post { mark("СТАРТ задания: $plate"); showCover(plate); h.removeCallbacks(tick); h.postDelayed(tick, 2000) }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (LeviJob.current == null) return
            if (!scheduled) step()
            h.postDelayed(this, 2000)
        }
    }

    private fun showCover(plate: String) {
        if (cover != null) return
        val wm = getSystemService(WINDOW_SERVICE) as android.view.WindowManager
        val v = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER
            setBackgroundColor(0xFF0E1621.toInt())
            addView(android.widget.ProgressBar(context))
            addView(android.widget.TextView(context).apply {
                text = "Узнаю цену в Леви Ицхаке…\n${Plate.pretty(plate)}"
                setTextColor(0xFFE8EEF4.toInt()); textSize = 18f; gravity = android.view.Gravity.CENTER; setPadding(40, 40, 40, 40)
            })
        }
        val lp = android.view.WindowManager.LayoutParams(
            android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.OPAQUE)
        try { wm.addView(v, lp); cover = v } catch (_: Exception) {}
    }

    private fun hideCover() {
        cover?.let { try { (getSystemService(WINDOW_SERVICE) as android.view.WindowManager).removeView(it) } catch (_: Exception) {} }
        cover = null
    }
    private var scheduled = false
    private var lastDump = ""

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        val job = LeviJob.current ?: return
        val pkg = e?.packageName?.toString() ?: return
        if (pkg != job.pkg) return
        if (!scheduled) { scheduled = true; h.postDelayed({ scheduled = false; step() }, 700) }
    }

    override fun onInterrupt() {}

    private fun step() {
        val job = LeviJob.current ?: return
        if (System.currentTimeMillis() - job.started > 75_000) { finish(job, null, "не дождался цены за 75 секунд"); return }
        if (!job.needHelp) showCover(job.plate)
        // застряли без поля номера (вход, опрос, реклама) — убираем заставку, просим помочь
        if (job.stage == 0 && !job.needHelp && System.currentTimeMillis() - job.started > 15_000) {
            job.needHelp = true; hideCover()
            Toast.makeText(this, "Помоги дойти до поиска по номеру — дальше я сам", Toast.LENGTH_LONG).show()
        }
        val root = windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == job.pkg } ?: rootInActiveWindow ?: return
        if (root.packageName?.toString() != job.pkg) return
        val nodes = mutableListOf<AccessibilityNodeInfo>(); collect(root, nodes)
        val texts = nodes.mapNotNull { n -> listOfNotNull(n.text?.toString(), n.contentDescription?.toString(), n.hintText()).joinToString(" | ").takeIf { it.isNotBlank() } }
        dump(nodes)

        when (job.stage) {
            3 -> { fullCalc(job, root, nodes); return }
            0 -> {
                val edit = nodes.filter { it.isEditable }.sortedByDescending { score(it) }.firstOrNull()?.takeIf { score(it) > -10 }
                if (edit != null) {
                    edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                        Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, job.plate) })
                    h.postDelayed({
                        edit.refresh()
                        if (edit.text?.toString()?.filter(Char::isDigit) != job.plate) {
                            // поле не приняло текст напрямую — кликаем и вставляем из буфера (номер уже скопирован)
                            edit.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            edit.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                        }
                        val btn = findButton(root, listOf("אתר מספר רכב"), exclude = edit)
                            ?: findButton(root, SEARCH, exclude = edit)
                        when {
                            btn != null -> click(btn)
                            Build.VERSION.SDK_INT >= 30 -> edit.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                        }
                        job.stage = 1; job.typedAt = System.currentTimeMillis()
                    }, 600)
                    job.stage = -1 // ждём отложенное нажатие
                    return
                }
                // поля нет: закрыть рекламу или перейти к «поиску по номеру»
                // приложение открылось на старой странице машины — назад к поиску
                if (job.clicks < 8) {
                    (findButton(root, CLOSE) ?: findButton(root, BY_PLATE) ?: findButton(root, listOf("חזרה")))?.let { click(it); job.clicks++ }
                }
            }
            1 -> {
                val all = texts.joinToString("\n")
                val hasPrice = PRICE.containsMatchIn(all) && (all.contains("₪") || all.contains("מחיר") || all.contains("ש\"ח"))
                // страница машины: цена в поле с id «price» — читаем сами, без ИИ
                val priceNode = nodes.firstOrNull { (it.viewIdResourceName ?: "").substringAfter(":id/") == "price" && PRICE.containsMatchIn(it.text ?: "") }
                if (priceNode != null && System.currentTimeMillis() - job.typedAt > 1000) {
                    val price = priceNode.text.toString().filter(Char::isDigit).toLongOrNull() ?: 0
                    if (price > 1000) {
                        val tx = nodes.mapNotNull { it.text?.toString() }
                        val sub = tx.indexOf("תת דגם").takeIf { it >= 0 }?.let { tx.getOrNull(it + 1) } ?: ""
                        val year = tx.firstOrNull { Regex("""^(19|20)\d{2}$""").matches(it.trim()) } ?: ""
                        val road = tx.firstOrNull { it.contains("עליה לכביש") } ?: ""
                        val note = listOf("базовая цена мехирона, без учёта пробега и рук", sub, year, road).filter { it.isNotBlank() }.joinToString(" · ")
                        job.stage = 2
                        Levi.save(this, job.plate, price, 0, note)
                        // разведка: открыть «שקלול מחיר מלא» и записать этот экран в отчёт (15 сек), потом вернуться
                        val calc = nodes.firstOrNull { (it.viewIdResourceName ?: "").substringAfter(":id/") == "calcPriceInitB" }
                        if (calc != null && (job.km > 0 || job.hands > 0)) {
                            job.stage = 3; job.price = price; job.baseNote = note
                            mark("ПОЛНЫЙ РАСЧЁТ: пробег ${job.km}, владельцы ${job.types.joinToString(" → ")}")
                            click(calc)
                            // не дождались итога — оставляем базовую цену
                            h.postDelayed({ if (LeviJob.current === job) { mark("полный расчёт не завершён — оставляю базовую"); finish(job, price, null) } }, 60_000)
                        } else finish(job, price, null)
                        return
                    }
                }
                if (!hasPrice) {
                    if (job.clicks < 12) findButton(root, CLOSE)?.let { click(it); job.clicks++ }
                    return
                }
                if (System.currentTimeMillis() - job.typedAt < 1500) return
                if (all != job.lastText) { job.lastText = all; return } // ждём, пока экран перестанет меняться
                job.stage = 2
                Thread {
                    val res = try { Levi.readText(this, all, job.plate) } catch (ex: Exception) { null }
                    h.post {
                        if (res == null) finish(job, null, "не смог прочитать цену с экрана")
                        else { Levi.save(this, job.plate, res.optLong("price"), res.optLong("base"), res.optString("note")); finish(job, res.optLong("price"), null) }
                    }
                }.start()
            }
        }
    }

    /** Экран «שקלול מחיר»: вписать пробег, нажать «+» по числу рук, «שקלל מחיר», забрать итог. */
    private fun fullCalc(job: LeviJob.Job, root: AccessibilityNodeInfo, nodes: List<AccessibilityNodeInfo>) {
        fun id(n: AccessibilityNodeInfo) = (n.viewIdResourceName ?: "").substringAfter(":id/")
        if (!job.filled) {
            val kmField = nodes.firstOrNull { id(it) == "ion-input-0" && it.isEditable } ?: return
            job.filled = true
            if (job.km > 0) {
                kmField.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                kmField.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, job.km.toString()) })
            }
            // владельцы по порядку: «+» → в списке «סוג בעלות» выбрать тип → следующий
            val types = job.types.filter { it != "סוחר" }.ifEmpty { List(job.hands) { "פרטי" } }.take(9)
            fun submit() {
                val r2 = windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == job.pkg } ?: return
                val all = mutableListOf<AccessibilityNodeInfo>(); collect(r2, all)
                step()
                all.firstOrNull { id(it) == "countPricSub" }?.let { click(it); job.submitted = true; job.submittedAt = System.currentTimeMillis(); mark("нажал «שקלל מחיר»") }
                    ?: mark("не нашёл кнопку «שקלל מחיר»")
            }
            fun next(k: Int) {
                if (LeviJob.current !== job) return
                if (k >= types.size) { h.postDelayed({ submit() }, 1200); return }
                val r2 = windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == job.pkg } ?: return
                val all = mutableListOf<AccessibilityNodeInfo>(); collect(r2, all)
                all.firstOrNull { it.text?.toString()?.trim() == "+" && it.isClickable }?.let { click(it) }
                h.postDelayed({ chooseOwner(job, types[k], k, retry = true) { h.postDelayed({ next(k + 1) }, 900) } }, 1000)
            }
            h.postDelayed({ next(0) }, 700)
            return
        }
        if (!job.submitted || System.currentTimeMillis() - job.submittedAt < 1500) return
        // итог: сумма в ₪, отличная от базовой
        val sums = nodes.mapNotNull { n ->
            val t = n.text?.toString() ?: return@mapNotNull null
            if (!t.contains("₪") && !t.contains("ש\"ח")) return@mapNotNull null
            val v = t.filter(Char::isDigit).toLongOrNull() ?: return@mapNotNull null
            if (v in 1000..5_000_000) Triple(n, v, id(n)) else null
        }
        val full = sums.firstOrNull { it.third.contains("price", true) && it.second != job.price } ?: sums.firstOrNull { it.second != job.price }
        if (full != null) {
            val v = full.second
            val owners = job.types.count { it != "סוחר" }.takeIf { it > 0 } ?: job.hands
            val note = "полный расчёт Леви Ицхака: пробег ${if (job.km > 0) "%,d км".format(job.km).replace(',', ' ') else "—"}, владельцев $owners" +
                " · базовая ${"%,d".format(job.price).replace(',', ' ')} ₪"
            mark("ИТОГ полного расчёта: $v (базовая ${job.price})")
            Levi.save(this, job.plate, v, job.price, note)
            finish(job, v, null)
        }
    }

    /** В открытом списке «סוג בעלות» выбрать тип владельца по данным Минтранса. */
    private fun chooseOwner(job: LeviJob.Job, type: String, k: Int, retry: Boolean, then: () -> Unit) {
        val keys = when (type) {
            "פרטי" -> listOf("בעלות פרטית")
            "השכרה" -> listOf("חברה להשכרה")
            "החכר", "ליסינג" -> listOf("ליסינג תפעולי", "החכרה לחברה", "ליסינג")
            "חברה" -> listOf("חברה, עמותות", "חברה")
            "ממשלתי" -> listOf("משרד")
            else -> listOf("בעלות פרטית")
        }
        val r2 = windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == job.pkg } ?: return then()
        val all = mutableListOf<AccessibilityNodeInfo>(); collect(r2, all)
        val btn = keys.firstNotNullOfOrNull { kw -> all.firstOrNull { (it.text?.toString() ?: "").contains(kw) && it.isClickable } }
        when {
            btn != null -> { mark("владелец ${k + 1}: $type → «${btn.text.toString().take(40)}»"); click(btn); then() }
            retry -> { // нужного пункта не видно — пролистать список и попробовать ещё раз
                all.filter { it.isScrollable }.forEach { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
                h.postDelayed({ chooseOwner(job, type, k, retry = false, then) }, 700)
            }
            else -> { // не нашли — берём «частная», чтобы не застрять
                all.firstOrNull { (it.text?.toString() ?: "").contains("בעלות פרטית") && it.isClickable }?.let { click(it) }
                mark("владелец ${k + 1}: тип «$type» не найден в списке — выбрал частную"); then()
            }
        }
    }

    /** Пролистать все прокручиваемые элементы (чтобы в отчёт попали поля ниже экрана). */
    private fun scrollAll() {
        val root = windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == LeviJob.current?.pkg } ?: return
        val all = mutableListOf<AccessibilityNodeInfo>(); collect(root, all)
        all.filter { it.isScrollable }.forEach { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
        h.postDelayed({ step() }, 800)
    }

    private fun mark(t: String) = try {
        File(filesDir, "levi_dump.txt").appendText("\n===== " + java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date()) + " $t\n")
    } catch (_: Exception) {}

    private fun finish(job: LeviJob.Job, price: Long?, err: String?) {
        LeviJob.current = null
        hideCover()
        try {
            File(filesDir, "levi_dump.txt").appendText("\n===== " + java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date()) +
                " ИТОГ: " + (if (price != null) "цена $price сохранена для ${job.plate}" else "ошибка: $err") + "\n")
        } catch (_: Exception) {}
        LeviJob.status.value = if (price != null) "Леви Ицхак: ${price.sp()} ₪" else "Не получилось: $err"
        Toast.makeText(this, LeviJob.status.value, Toast.LENGTH_LONG).show()
        val back = Intent(this, MainActivity::class.java).putExtra("levi_plate", job.plate)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try { startActivity(back) } catch (_: Exception) {}
        // запасной путь возврата: через PendingIntent (Xiaomi иногда пропускает его, когда блокирует обычный запуск)
        h.postDelayed({
            try {
                android.app.PendingIntent.getActivity(this, 7, back,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE).send()
            } catch (_: Exception) {}
        }, 400)
    }

    // ---------- помощники ----------

    private fun collect(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (n == null || depth > 40 || out.size > 600) return
        if (n.isVisibleToUser) out += n
        for (i in 0 until n.childCount) collect(n.getChild(i), out, depth + 1)
    }

    private fun AccessibilityNodeInfo.hintText(): String? = if (Build.VERSION.SDK_INT >= 26) hintText?.toString() else null

    /** Насколько поле похоже на поле номера машины. */
    private fun score(n: AccessibilityNodeInfo): Int {
        val t = listOfNotNull(n.text?.toString(), n.hintText(), n.contentDescription?.toString(), n.viewIdResourceName).joinToString(" ").lowercase()
        var s = 0
        if (PLATE_WORDS.any { t.contains(it) }) s += 10
        if (listOf("טלפון", "phone", "נייד", "mail", "מייל", "שם").any { t.contains(it) }) s -= 30 // не поле входа
        if (n.inputType and 0x2 != 0) s += 3 // числовая клавиатура
        if (n.isFocused) s += 1
        return s
    }

    private fun findButton(root: AccessibilityNodeInfo, words: List<String>, exclude: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
        val all = mutableListOf<AccessibilityNodeInfo>(); collect(root, all)
        return all.firstOrNull { n ->
            n != exclude && !n.isEditable &&
                listOfNotNull(n.text?.toString(), n.contentDescription?.toString(), n.viewIdResourceName).joinToString(" ").lowercase()
                    .let { t -> t.length < 40 && NEVER.none { t.contains(it) } && words.any { w -> if (w.length <= 2) t.trim() == w else t.contains(w) } }
        }
    }

    private fun click(n: AccessibilityNodeInfo) {
        var x: AccessibilityNodeInfo? = n
        while (x != null && !x.isClickable) x = x.parent
        (x ?: n).performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    /** Снимок структуры экрана — для «отчёта для Claude», если автоматизация не сработала. */
    private fun dump(nodes: List<AccessibilityNodeInfo>) {
        val s = nodes.joinToString("\n") { n ->
            listOfNotNull(n.className?.toString()?.substringAfterLast('.'), n.viewIdResourceName?.substringAfter(":id/"),
                n.text?.toString()?.take(60)?.let { "\"$it\"" }, n.hintText()?.let { "hint=$it" },
                n.contentDescription?.toString()?.take(40)?.let { "desc=$it" },
                if (n.isEditable) "EDIT" else null, if (n.isClickable) "CLICK" else null,
                if (n.isScrollable) "SCROLL" else null, if (n.isCheckable) "CHECK=${n.isChecked}" else null,
                if (n.isSelected) "SELECTED" else null).joinToString(" ")
        }
        if (s == lastDump) return
        lastDump = s
        val f = File(filesDir, "levi_dump.txt")
        val old = if (f.exists()) f.readText().takeLast(40_000) else ""
        f.writeText(old + "\n===== " + java.text.SimpleDateFormat("HH:mm:ss").format(java.util.Date()) + " stage=${LeviJob.current?.stage}\n" + s)
    }

    companion object {
        @Volatile var instance: LeviService? = null
        val PLATE_WORDS = listOf("רישוי", "מספר", "לוחית", "plate", "license", "licence", "car_number", "carnumber", "number")
        val SEARCH = listOf("אתר", "חפש", "בדוק", "הצג מחיר", "search", "submit")
        val NEVER = listOf("אחרונים", "recent", "פרטי רכב", "cardna", "מימון", "ליסינג", "פרסומ", "advert")
        val CLOSE = listOf("לא עכשיו", "סגור", "דלג", "close", "skip", "dismiss", "לא תודה", "x", "✕", "×")
        val BY_PLATE = listOf("חיפוש לפי מספר רישוי", "לפי מספר רישוי", "by plate")
        val PRICE = Regex("""\d{1,3}[,.]\d{3}""")

        fun enabled(c: Context): Boolean {
            val list = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(c, LeviService::class.java).flattenToString()
            return list.split(':').any { it.equals(me, true) }
        }
    }
}

/** Текущее задание автоматизации. */
object LeviJob {
    class Job(val plate: String, val pkg: String, var km: Int = 0, var hands: Int = 0, val types: List<String> = emptyList()) {
        val started = System.currentTimeMillis()
        @Volatile var stage = 0
        var typedAt = 0L
        var clicks = 0
        var lastText = ""
        var needHelp = false
        var price = 0L
        var baseNote = ""
        var filled = false
        var submitted = false
        var submittedAt = 0L
    }
    /** Записывать экран полного расчёта в отчёт (этап 1 — разведка). */
    @Volatile var explore = true
    @Volatile var current: Job? = null
    val status = androidx.compose.runtime.mutableStateOf("")
}

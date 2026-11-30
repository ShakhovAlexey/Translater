package lab.printix.watranslate

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs

/**
 * Floating round button over any app. Tap → reads Hebrew text visible on the screen,
 * translates it and shows a panel. The panel also translates a Russian reply into Hebrew
 * and can paste it into the app's input field.
 */
class ScreenService : AccessibilityService() {

    private lateinit var wm: WindowManager
    private lateinit var ui: Context
    private val main = Handler(Looper.getMainLooper())
    private var bubble: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panel: View? = null
    private var inputField: AccessibilityNodeInfo? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onServiceConnected() {
        wm = getSystemService(WindowManager::class.java)
        ui = ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault)
        launchers = packageManager.queryIntentActivities(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0
        ).map { it.activityInfo.packageName }.toSet()
        if (!Prefs.bubbleOnlyWa(this)) showBubble()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val p = e.packageName?.toString()
        if (p == "com.whatsapp" || p == "com.whatsapp.w4b") scheduleCapture(p)
        if (p != null) onAutoEvent(e, p)
        if (e.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (!Prefs.bubbleOnlyWa(this)) { if (panel == null) showBubble(); return }
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui" ||
            pkg.contains("inputmethod") || pkg.contains("keyboard")) return
        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") { if (panel == null) showBubble() }
        else hideBubble()
    }

    override fun onInterrupt() {}

    // ---------- quietly remembering open digest chats ----------

    private var capturePkg = ""
    private val captureRun = Runnable { captureOpenChat(capturePkg) }

    private fun scheduleCapture(pkg: String) {
        capturePkg = pkg
        main.removeCallbacks(captureRun)
        main.postDelayed(captureRun, 1200)
    }

    /** If an open WhatsApp chat is marked "digest", stores visible messages on the phone. */
    private fun captureOpenChat(pkg: String) {
        if (panel != null) return
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return
        val title = root.findAccessibilityNodeInfosByViewId("$pkg:id/conversation_contact_name")
            .firstOrNull()?.text?.toString()?.trim()
        if (title.isNullOrEmpty()) return
        if (Prefs.chatMode(this, title) != Prefs.MODE_DIGEST) return
        val width = resources.displayMetrics.widthPixels
        val r = Rect()
        val now = System.currentTimeMillis()
        val found = root.findAccessibilityNodeInfosByViewId("$pkg:id/message_text").mapNotNull { n ->
            val t = n.text?.toString()?.trim()
            if (t.isNullOrEmpty()) null else {
                n.getBoundsInScreen(r)
                Pair(if (r.centerX() > width / 2) "Я" else "Собеседник", t)
            }
        }
        if (found.isEmpty()) return
        Store.io.execute { found.forEach { (who, t) -> Db.get(this).addMsg(title, who, t, now) } }
    }

    // ---------- auto-translate: Russian labels drawn over Hebrew text, no button ----------

    private var launchers = emptySet<String>()
    private var labels: android.widget.FrameLayout? = null
    private var scanBusy = false
    private var scanAgain = false
    private var scanGen = 0
    private val scanRun = Runnable { autoScan() }

    private fun excluded(pkg: String) = pkg == packageName || pkg == "com.android.systemui" ||
        pkg in launchers || pkg.contains("inputmethod") || pkg.contains("keyboard") || pkg.contains("launcher")

    private fun onAutoEvent(e: AccessibilityEvent, pkg: String) {
        if (!Prefs.autoMode(this) || panel != null) { clearLabels(); return }
        if (pkg == packageName) return
        when (e.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                scanGen++
                val l = labels
                val dy = if (android.os.Build.VERSION.SDK_INT >= 28) e.scrollDeltaY else 0
                val dx = if (android.os.Build.VERSION.SDK_INT >= 28) e.scrollDeltaX else 0
                if (l != null && (dy != 0 || dx != 0) && dy != -1) {
                    l.translationY -= dy; l.translationX -= dx   // labels ride along with the text
                } else clearLabels()
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> { scanGen++; clearLabels() }
        }
        if (excluded(pkg)) { if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) clearLabels(); return }
        main.removeCallbacks(scanRun)
        main.postDelayed(scanRun, 700)
    }

    private data class Spot(val text: String, val rect: Rect)

    private fun autoScan() {
        if (!Prefs.autoMode(this) || panel != null) return
        if (scanBusy) { scanAgain = true; return }
        val root = rootInActiveWindow ?: return
        val pkg = root.packageName?.toString() ?: return
        if (excluded(pkg) || pkg in Prefs.autoOffApps(this)) { clearLabels(); return }

        val spots = mutableListOf<Spot>()
        val screenH = resources.displayMetrics.heightPixels
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60 || spots.size >= 80) return
            if (!n.isEditable && n.isVisibleToUser) {
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty() && hasHebrew(t)) {
                    val r = Rect(); n.getBoundsInScreen(r)
                    if (r.width() > 0 && r.height() > 0 && r.bottom > 0 && r.top < screenH) spots.add(Spot(t, r))
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        if (spots.isEmpty()) { clearLabels(); return }
        Prefs.addAutoSeenApp(this, pkg)

        val gen = scanGen
        scanBusy = true
        Store.io.execute {
            val texts = spots.map { it.text }.distinct()
            val known = try { Db.get(this).cached(texts).toMutableMap() } catch (_: Exception) { mutableMapOf() }
            val missing = texts.filter { it !in known }.take(40)
            if (missing.isNotEmpty()) {
                try {
                    val tr = Claude.lines(this, missing)
                    val fresh = missing.indices.associate { missing[it] to (tr.getOrNull(it) ?: "") }.filterValues { it.isNotBlank() }
                    known.putAll(fresh)
                    Db.get(this).putCached(fresh)
                } catch (e: TranslateException) {
                    main.post { Toast.makeText(this, "Автоперевод: ${e.message}", Toast.LENGTH_SHORT).show() }
                }
            }
            main.post {
                scanBusy = false
                if (gen == scanGen && Prefs.autoMode(this) && panel == null) prepareAndDraw(spots, known, gen)
                if (scanAgain || texts.size > known.size && missing.size == 40) { scanAgain = false; main.postDelayed(scanRun, 300) }
            }
        }
    }

    private var lastSig = 0

    private data class Look(val bg: Int, val fg: Int)

    /** Same screen → keep labels. Otherwise hide ours, take a screenshot, match colours, draw. */
    private fun prepareAndDraw(spots: List<Spot>, tr: Map<String, String>, gen: Int) {
        val shown = spots.filter { !tr[it.text].isNullOrBlank() }
        if (shown.isEmpty()) { clearLabels(); return }
        val sig = shown.joinToString("|") { "${it.text}@${it.rect.toShortString()}" }.hashCode()
        if (labels != null && sig == lastSig && labels?.translationY == 0f && labels?.translationX == 0f) return
        labels?.visibility = View.INVISIBLE
        val draw = { looks: Map<Spot, Look> ->
            if (gen == scanGen && panel == null) { drawLabels(shown, tr, looks); lastSig = sig }
        }
        if (android.os.Build.VERSION.SDK_INT < 30) { draw(emptyMap()); return }
        main.postDelayed({
            try {
                takeScreenshot(android.view.Display.DEFAULT_DISPLAY, mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(res: ScreenshotResult) {
                            val looks = try {
                                val hw = android.graphics.Bitmap.wrapHardwareBuffer(res.hardwareBuffer, res.colorSpace)
                                val bmp = hw?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                                res.hardwareBuffer.close()
                                if (bmp == null) emptyMap() else shown.associateWith { sample(bmp, it.rect) }.also { bmp.recycle() }
                            } catch (_: Exception) { emptyMap() }
                            draw(looks)
                        }
                        override fun onFailure(code: Int) { draw(emptyMap()) }
                    })
            } catch (_: Exception) { draw(emptyMap()) }
        }, 90)
    }

    /** Background = most common colour on the edges of the text box; text = the most different colour inside. */
    private fun sample(b: android.graphics.Bitmap, r0: Rect): Look {
        val r = Rect(r0.left.coerceIn(0, b.width - 1), r0.top.coerceIn(0, b.height - 1),
            r0.right.coerceIn(1, b.width), r0.bottom.coerceIn(1, b.height))
        if (r.width() < 2 || r.height() < 2) return Look(0xFF111B21.toInt(), 0xFFE9EDEF.toInt())
        val edge = HashMap<Int, Int>()
        val all = ArrayList<Int>()
        val sx = maxOf(1, r.width() / 24); val sy = maxOf(1, r.height() / 10)
        var y = r.top
        while (y < r.bottom) {
            var x = r.left
            while (x < r.right) {
                val px = b.getPixel(x, y)
                all.add(px)
                if (y == r.top || y + sy >= r.bottom || x == r.left || x + sx >= r.right) {
                    val q = px and 0xF0F0F0
                    edge[q] = (edge[q] ?: 0) + 1
                }
                x += sx
            }
            y += sy
        }
        val bgQ = edge.maxByOrNull { it.value }?.key ?: 0
        val bg = all.filter { (it and 0xF0F0F0) == bgQ }.let { list ->
            if (list.isEmpty()) bgQ or 0xFF000000.toInt() else {
                var rr = 0L; var gg = 0L; var bb = 0L
                list.forEach { rr += (it shr 16) and 255; gg += (it shr 8) and 255; bb += it and 255 }
                android.graphics.Color.rgb((rr / list.size).toInt(), (gg / list.size).toInt(), (bb / list.size).toInt())
            }
        }
        fun dist(a: Int, c: Int): Int {
            val dr = ((a shr 16) and 255) - ((c shr 16) and 255)
            val dg = ((a shr 8) and 255) - ((c shr 8) and 255)
            val db = (a and 255) - (c and 255)
            return dr * dr + dg * dg + db * db
        }
        var fg = all.maxByOrNull { dist(it, bg) } ?: 0
        if (dist(fg, bg) < 60 * 60) {
            val lum = 0.299 * ((bg shr 16) and 255) + 0.587 * ((bg shr 8) and 255) + 0.114 * (bg and 255)
            fg = if (lum > 140) 0xFF111111.toInt() else 0xFFF0F0F0.toInt()
        }
        return Look(bg or 0xFF000000.toInt(), fg or 0xFF000000.toInt())
    }

    private fun drawLabels(spots: List<Spot>, tr: Map<String, String>, looks: Map<Spot, Look>) {
        clearLabels()
        val frame = android.widget.FrameLayout(ui)
        val px1sp = resources.displayMetrics.scaledDensity
        for (s in spots) {
            val ru = tr[s.text] ?: continue
            val look = looks[s] ?: Look(0xF0102A22.toInt(), 0xFFE9EDEF.toInt())
            val h = maxOf(s.rect.height(), dp(14))
            val maxSp = ((h * 0.72f) / px1sp).toInt().coerceIn(8, 18)
            val tv = TextView(ui).apply {
                text = ru
                setTextColor(look.fg)
                setBackgroundColor(look.bg)
                textDirection = View.TEXT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                setPadding(dp(1), 0, dp(1), 0)
                includeFontPadding = false
                setLineSpacing(0f, 0.92f)
                setAutoSizeTextTypeUniformWithConfiguration(7, maxOf(8, maxSp), 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            }
            val lp = android.widget.FrameLayout.LayoutParams(maxOf(s.rect.width(), dp(32)), h).apply {
                leftMargin = s.rect.left; topMargin = s.rect.top
            }
            frame.addView(tv, lp)
        }
        if (frame.childCount == 0) return
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 0; y = 0 }
        try {
            wm.addView(frame, p)
            labels = frame
            bubble?.let { b -> bubbleParams?.let { bp -> try { wm.removeView(b); wm.addView(b, bp) } catch (_: Exception) {} } }
        } catch (_: Exception) {}
    }

    private fun clearLabels() {
        lastSig = 0
        labels?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        labels = null
    }

    private fun toggleAuto() {
        val on = !Prefs.autoMode(this)
        Prefs.setAutoMode(this, on)
        paintBubble()
        Toast.makeText(this, if (on) "Автоперевод экрана включён" else "Автоперевод выключен", Toast.LENGTH_SHORT).show()
        if (on) { scanGen++; main.postDelayed(scanRun, 200) } else clearLabels()
    }

    private fun paintBubble() {
        val on = Prefs.autoMode(this)
        (bubble as? ImageView)?.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (on) { setColor(0xF025D366.toInt()); setStroke(dp(3), 0xFFFFFFFF.toInt()) }
            else setColor(0xE61FA855.toInt())
        }
    }

    override fun onDestroy() {
        clearLabels()
        hideBubble(); closePanel()
        super.onDestroy()
    }

    // ---------- floating button ----------

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        if (bubble != null) return
        val size = dp(52)
        val v = ImageView(ui).apply {
            setImageResource(R.drawable.ic_notif)
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xE61FA855.toInt()) }
            elevation = dp(6).toFloat()
        }
        val p = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = Prefs.bubbleX(this@ScreenService, resources.displayMetrics.widthPixels - size - dp(8))
            y = Prefs.bubbleY(this@ScreenService, resources.displayMetrics.heightPixels / 3)
        }
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var moved = false; var longDone = false
        val longPress = Runnable {
            if (!moved) { longDone = true; v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); toggleAuto() }
        }
        v.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY; startX = p.x; startY = p.y; moved = false; longDone = false
                    main.postDelayed(longPress, 550)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX; val dy = ev.rawY - downY
                    if (abs(dx) > dp(8) || abs(dy) > dp(8)) { moved = true; main.removeCallbacks(longPress) }
                    if (moved) { p.x = startX + dx.toInt(); p.y = startY + dy.toInt(); wm.updateViewLayout(v, p) }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(longPress)
                    if (moved) Prefs.setBubblePos(this, p.x, p.y)
                    else if (!longDone && ev.action == MotionEvent.ACTION_UP) onBubbleTap()
                }
            }
            true
        }
        wm.addView(v, p)
        bubble = v; bubbleParams = p
        paintBubble()
    }

    private fun hideBubble() {
        bubble?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        bubble = null
    }

    // ---------- reading the screen ----------

    private data class Piece(val text: String, val top: Int, val left: Int)

    private fun readScreen(): List<String> {
        val root = rootInActiveWindow ?: return emptyList()
        val pieces = mutableListOf<Piece>()
        inputField = null
        val r = Rect()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 60) return
            if (n.isEditable) {
                if (inputField == null) inputField = n
            } else if (n.isVisibleToUser) {
                val t = n.text?.toString()?.trim()
                if (!t.isNullOrEmpty()) {
                    n.getBoundsInScreen(r)
                    pieces.add(Piece(t, r.top, r.left))
                }
            }
            for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
        }
        walk(root, 0)
        return pieces.sortedWith(compareBy({ it.top }, { it.left }))
            .map { it.text }
            .distinct()
            .filter { hasHebrew(it) }
            .takeLast(40)
    }

    private fun onBubbleTap() {
        val lines = readScreen()
        if (lines.isEmpty()) {
            Toast.makeText(this, "На экране нет текста на иврите", Toast.LENGTH_SHORT).show()
            openPanel(emptyList())
            return
        }
        openPanel(lines)
    }

    // ---------- panel ----------

    private fun openPanel(lines: List<String>) {
        clearLabels()
        closePanel()
        hideBubble()

        val c = ui
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(0xFF111B21.toInt())
                cornerRadii = floatArrayOf(dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), dp(18).toFloat(), 0f, 0f, 0f, 0f)
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            elevation = dp(12).toFloat()
        }

        // header
        val header = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(c).apply {
            text = "Перевод экрана"; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(0xFFE9EDEF.toInt())
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(c).apply {
            text = "✕"; textSize = 18f; setOnClickListener { closePanel(); restoreBubble() }
        }, LinearLayout.LayoutParams(dp(56), dp(48)))
        root.addView(header)

        // translations list
        val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(c).apply { addView(list) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        if (lines.isEmpty()) {
            list.addView(TextView(c).apply { text = "На экране нет текста на иврите."; setTextColor(0xFF8696A0.toInt()) })
        } else {
            list.addView(TextView(c).apply { text = "Перевожу ${lines.size} строк…"; setTextColor(0xFF8696A0.toInt()) })
            Store.io.execute {
                val result = try { Result.success(Claude.lines(this, lines)) } catch (e: TranslateException) { Result.failure(e) }
                main.post {
                    list.removeAllViews()
                    result.onSuccess { tr ->
                        lines.forEachIndexed { i, orig ->
                            list.addView(TextView(c).apply {
                                text = orig; textSize = 12f; setTextColor(0xFF8696A0.toInt())
                                textDirection = View.TEXT_DIRECTION_RTL; setPadding(0, dp(8), 0, 0)
                            })
                            list.addView(TextView(c).apply {
                                text = tr.getOrElse(i) { "—" }; textSize = 16f; setTextColor(0xFFE9EDEF.toInt())
                                setTextIsSelectable(true)
                            })
                        }
                        main.post { scroll.fullScroll(View.FOCUS_DOWN) }
                    }.onFailure {
                        list.addView(TextView(c).apply { text = "Ошибка: ${it.message}"; setTextColor(0xFFF15C6D.toInt()) })
                    }
                }
            }
        }

        // reply area
        val replyRow = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        val edit = EditText(c).apply { hint = "Ответ по-русски"; setTextColor(0xFFE9EDEF.toInt()); setHintTextColor(0xFF8696A0.toInt()); maxLines = 4 }
        val toHe = Button(c).apply { text = "На иврит"; isAllCaps = false }
        replyRow.addView(edit, LinearLayout.LayoutParams(0, -2, 1f))
        replyRow.addView(toHe)
        root.addView(replyRow)

        val heView = TextView(c).apply {
            textSize = 17f; setTextColor(0xFFE9EDEF.toInt()); textDirection = View.TEXT_DIRECTION_RTL
            visibility = View.GONE; setTextIsSelectable(true); setPadding(0, dp(4), 0, dp(4))
        }
        root.addView(heView)
        val actions = LinearLayout(c).apply { visibility = View.GONE }
        val paste = Button(c).apply { text = "Вставить в чат"; isAllCaps = false }
        val copy = Button(c).apply { text = "Копировать"; isAllCaps = false }
        actions.addView(paste, LinearLayout.LayoutParams(0, -2, 1f))
        actions.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(actions)

        toHe.setOnClickListener {
            val ru = edit.text.toString().trim()
            if (ru.isEmpty()) return@setOnClickListener
            heView.visibility = View.VISIBLE; heView.text = "Перевожу…"; actions.visibility = View.GONE
            val context = lines.takeLast(8).map { Line("Собеседник", it, "") }
            Store.io.execute {
                val r = try { Claude.ruToHe(this, ru, context) } catch (e: TranslateException) { "Ошибка: ${e.message}" }
                main.post {
                    heView.text = r
                    if (!r.startsWith("Ошибка")) actions.visibility = View.VISIBLE
                }
            }
        }
        copy.setOnClickListener {
            copyText(heView.text.toString())
            Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
        }
        paste.setOnClickListener {
            val he = heView.text.toString()
            closePanel(); restoreBubble()
            main.postDelayed({ pasteIntoChat(he) }, 250)
        }

        val h = (resources.displayMetrics.heightPixels * 0.7).toInt()
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, h,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        wm.addView(root, p)
        panel = root
    }

    private fun closePanel() {
        panel?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        panel = null
    }

    private fun restoreBubble() {
        if (!Prefs.bubbleOnlyWa(this)) { showBubble(); return }
        val pkg = rootInActiveWindow?.packageName?.toString()
        if (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b") showBubble()
    }

    private fun copyText(t: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("иврит", t))
    }

    private fun pasteIntoChat(he: String) {
        val field = inputField
        var ok = false
        if (field != null) {
            try {
                field.refresh()
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, he)
                }
                ok = field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            } catch (_: Exception) {}
        }
        if (ok) {
            Toast.makeText(this, "Вставлено. Проверь и нажми «Отправить» в чате", Toast.LENGTH_LONG).show()
        } else {
            copyText(he)
            Toast.makeText(this, "Не нашёл поле ввода — скопировал, вставь вручную", Toast.LENGTH_LONG).show()
        }
    }
}

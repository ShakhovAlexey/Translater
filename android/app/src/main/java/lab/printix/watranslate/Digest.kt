package lab.printix.watranslate

import android.app.Activity
import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object DigestMaker {
    private const val SYS =
        "Ты делаешь выжимку переписки в WhatsApp для пользователя — русскоязычного мужчины в Израиле, " +
        "его зовут Алексей (в чатах могут писать אלכס, אלקסיי, Алекс). Он работает оператором на производстве по сменам. " +
        "Сообщения в основном на иврите. Сам реши, что из этого важно для него: например, смены и график, " +
        "просьбы и вопросы к нему, даты, сроки, встречи, решения, деньги, проблемы, новости, которые его касаются. " +
        "Болтовню, поздравления, стикеры и мелочи пропускай.\n" +
        "Формат ответа — по-русски, коротко и просто:\n" +
        "по каждому чату заголовок «Название чата:» и 1–5 пунктов «• ...». Если в чате ничего важного — " +
        "строка «ничего важного». В конце, если есть, блок «Ждут твоего ответа:» с пунктами. " +
        "Без вступлений и выводов. Сообщения с отметкой «Я» написал сам Алексей."

    /** Builds a digest of messages after [since]. Returns null when there is nothing new. */
    fun make(c: Context, since: Long): String? {
        val db = Db.get(c)
        db.cleanup()
        val chats = Prefs.chatModes(c).filterValues { it == Prefs.MODE_DIGEST }.keys
        val msgs = db.msgsSince(since).filter { it.chat in chats }
        if (msgs.isEmpty()) return null
        val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
        val sb = StringBuilder()
        for ((chat, list) in msgs.groupBy { it.chat }) {
            sb.append("=== Чат: ").append(chat).append(" ===\n")
            // keep the most recent part if a chat is very long
            var part = list.joinToString("\n") { "[${fmt.format(Date(it.ts))}] ${it.who}: ${it.text}" }
            if (part.length > 25000) part = "…\n" + part.takeLast(25000)
            sb.append(part).append("\n\n")
        }
        val text = Claude.raw(c, SYS, sb.toString(), 2000)
        db.addDigest(text)
        return text
    }

    fun notify(c: Context, text: String?, title: String) {
        Notifier.ensureChannels(c)
        val open = PendingIntent.getActivity(c, 7, Intent(c, MainActivity::class.java).putExtra("tab", 1),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val body = text ?: "Новых сообщений в выбранных чатах нет."
        val n = Notification.Builder(c, "info")
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        Notifier.nm(c).notify(777, n)
    }

    /** Runs the digest in the background; [scheduled] = from the daily alarm. */
    fun runAsync(c: Context, scheduled: Boolean, done: (() -> Unit)? = null) {
        Store.io.execute {
            val now = System.currentTimeMillis()
            val since = if (scheduled)
                Prefs.lastDigest(c).takeIf { it > 0 }?.coerceAtLeast(now - 48 * 3600 * 1000L) ?: (now - 24 * 3600 * 1000L)
            else now - 24 * 3600 * 1000L
            try {
                val text = make(c, since)
                if (scheduled) Prefs.setLastDigest(c, now)
                notify(c, text, if (scheduled) "Выжимка за день" else "Выжимка за 24 часа")
            } catch (e: TranslateException) {
                notify(c, "Не получилось: ${e.message}", "Выжимка не готова")
            } finally {
                done?.invoke()
            }
        }
    }

    // ---------- daily alarm ----------

    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c, 77, Intent(c, DigestReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        am.cancel(pi)
        val minutes = Prefs.digestTime(c)
        if (minutes < 0) return
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minutes / 60); set(Calendar.MINUTE, minutes % 60)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 30_000) add(Calendar.DAY_OF_YEAR, 1)
        }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
    }
}

class DigestReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        val pending = goAsync()
        DigestMaker.schedule(c)  // next day
        DigestMaker.runAsync(c, scheduled = true) { pending.finish() }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) = DigestMaker.schedule(c)
}

/** List of saved digests. */
class DigestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad * 2, pad, pad * 2) }
        root.addView(TextView(this).apply { text = "Выжимки"; textSize = 22f; setTypeface(null, Typeface.BOLD) })
        val fmt = SimpleDateFormat("EEEE, dd.MM HH:mm", Locale("ru"))
        val list = Db.get(this).digests()
        if (list.isEmpty()) root.addView(TextView(this).apply { text = "Пока нет ни одной выжимки."; setPadding(0, pad, 0, 0) })
        for (d in list) {
            root.addView(TextView(this).apply {
                text = fmt.format(Date(d.ts)); textSize = 15f; setTypeface(null, Typeface.BOLD); setPadding(0, pad, 0, pad / 3)
            })
            root.addView(TextView(this).apply { text = d.text; textSize = 15f; setTextIsSelectable(true) })
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }
}

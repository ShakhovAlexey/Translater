package lab.printix.watranslate

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat

/**
 * Receives a copy of every WhatsApp notification, translates new Hebrew messages
 * and shows our own notification with the Russian text.
 */
class WaListenerService : NotificationListenerService() {

    private val seen = LinkedHashSet<String>()

    override fun onListenerConnected() {
        Notifier.ensureChannels(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (pkg != "com.whatsapp" && pkg != "com.whatsapp.w4b") return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (n.flags and Notification.FLAG_ONGOING_EVENT != 0) return

        val extras = n.extras
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val chatTitle = (style?.conversationTitle ?: extras.getCharSequence(Notification.EXTRA_TITLE))
            ?.toString()?.trim().orEmpty()
            .replace(Regex("""\s*\(\d+[^)]*\)$"""), "")   // "Моше (2 сообщения)" -> "Моше"
        if (chatTitle.isEmpty() || chatTitle == "WhatsApp" || chatTitle == "WhatsApp Business") return
        val chat = "$pkg|$chatTitle"

        // Remember WhatsApp's reply button for this chat.
        n.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }?.let {
            Store.targets[chat] = ReplyTarget(it.actionIntent, it.remoteInputs)
        }
        Store.titles[chat] = chatTitle

        val mode = Prefs.chatMode(this, chatTitle)
        if (mode == Prefs.MODE_OFF) return

        // Collect messages: from MessagingStyle when present, otherwise the plain text.
        data class Msg(val who: String, val text: String, val time: Long, val mine: Boolean)
        val now = System.currentTimeMillis()
        val msgs = mutableListOf<Msg>()
        if (style != null) {
            for (m in style.messages) {
                val text = m.text?.toString()?.trim() ?: continue
                if (now - m.timestamp > 15 * 60 * 1000) continue
                val person = m.person
                msgs.add(Msg(person?.name?.toString() ?: if (person == null) "Я" else chatTitle,
                    text, m.timestamp, person == null))
            }
        } else {
            val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim() ?: return
            msgs.add(Msg(chatTitle, text, sbn.postTime, false))
        }

        val freshAll = msgs.filter { m ->
            val id = "$chat|${m.who}|${m.time}|${m.text.hashCode()}"
            synchronized(seen) {
                if (!seen.add(id)) false else {
                    if (seen.size > 500) seen.remove(seen.first())
                    true
                }
            }
        }

        if (mode == Prefs.MODE_DIGEST) {
            // Only collect for the daily digest, no translation now.
            Store.io.execute { freshAll.forEach { Db.get(this).addMsg(chatTitle, it.who, it.text, it.time) } }
            return
        }

        val fresh = freshAll.filter { !it.mine && hasHebrew(it.text) }
        if (fresh.isEmpty()) return

        val key = sbn.key
        Store.io.execute {
            var ok = false
            for (m in fresh) {
                try {
                    val ru = Claude.heToRu(this, m.text, Store.lines(chat))
                    Store.addLine(chat, Line(m.who, m.text, ru))
                    Prefs.addEntry(this, "in", chatTitle, m.who, m.text, ru)
                    ok = true
                } catch (e: TranslateException) {
                    Prefs.addEntry(this, "err", chatTitle, m.who, m.text, e.message ?: "")
                    Notifier.showInfo(this, null, "Перевод не удался", e.message ?: "")
                }
            }
            if (ok) {
                Notifier.showChat(this, chat)
                if (Prefs.hideWa(this)) try { cancelNotification(key) } catch (_: Exception) {}
            }
        }
    }
}

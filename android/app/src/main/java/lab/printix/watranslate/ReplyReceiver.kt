package lab.printix.watranslate

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** Handles "reply in Russian" → translate to Hebrew → confirm → send through WhatsApp. */
class ReplyReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_CHAT = "chat"
        const val ACTION_REPLY = "lab.printix.watranslate.REPLY"
        const val ACTION_SEND = "lab.printix.watranslate.SEND"
        const val ACTION_CANCEL = "lab.printix.watranslate.CANCEL"
    }

    override fun onReceive(c: Context, intent: Intent) {
        val chat = intent.getStringExtra(EXTRA_CHAT) ?: return
        Notifier.ensureChannels(c)
        when (intent.action) {
            ACTION_REPLY -> {
                val ru = RemoteInput.getResultsFromIntent(intent)
                    ?.getCharSequence(Notifier.KEY_RU)?.toString()?.trim()
                if (ru.isNullOrEmpty()) return
                val pending = goAsync()
                Store.io.execute {
                    try {
                        val he = Claude.ruToHe(c, ru, Store.lines(chat))
                        Store.pendingHebrew[chat] = he to ru
                        Notifier.showConfirm(c, chat, he, ru)
                    } catch (e: TranslateException) {
                        Notifier.showInfo(c, chat, "Перевод ответа не удался", e.message ?: "")
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_SEND -> {
                Store.pendingHebrew.remove(chat)
                val he = intent.getStringExtra("he") ?: return
                val ru = intent.getStringExtra("ru") ?: ""
                val target = Store.targets[chat]
                val title = Store.titles[chat] ?: chat
                if (target == null) {
                    Notifier.showInfo(c, chat, "Не получилось отправить",
                        "Скопируй и отправь вручную в WhatsApp:\n$he")
                    return
                }
                try {
                    val fill = Intent()
                    val results = Bundle()
                    for (ri in target.inputs) results.putCharSequence(ri.resultKey, he)
                    RemoteInput.addResultsToIntent(target.inputs, fill, results)
                    target.pi.send(c, 0, fill)
                    Store.addLine(chat, Line("Я", he, ru))
                    Prefs.addEntry(c, "out", title, "Я", ru, he)
                    Notifier.showInfo(c, chat, "Отправлено в «$title»", he)
                } catch (e: Exception) {
                    Store.targets.remove(chat)
                    Notifier.showInfo(c, chat, "Не получилось отправить",
                        "Кнопка ответа WhatsApp устарела. Скопируй и отправь вручную:\n$he")
                }
            }
            ACTION_CANCEL -> {
                Store.pendingHebrew.remove(chat)
                Notifier.nm(c).cancel(Notifier.idFor(chat))
            }
        }
    }
}

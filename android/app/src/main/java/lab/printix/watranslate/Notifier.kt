package lab.printix.watranslate

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent

/** Builds and shows our own notifications. One notification per chat. */
object Notifier {
    private const val CH_MSG = "translations"
    private const val CH_INFO = "info"
    const val KEY_RU = "ru_text"

    fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)!!

    fun ensureChannels(c: Context) {
        val nm = nm(c)
        nm.createNotificationChannel(
            NotificationChannel(CH_MSG, "Переводы сообщений", NotificationManager.IMPORTANCE_HIGH)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_INFO, "Ответы и ошибки", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    fun idFor(chat: String) = chat.hashCode() and 0x7fffffff

    private fun openApp(c: Context): PendingIntent {
        val i = c.packageManager.getLaunchIntentForPackage("com.whatsapp")
            ?: c.packageManager.getLaunchIntentForPackage("com.whatsapp.w4b")
            ?: Intent(c, MainActivity::class.java)
        return PendingIntent.getActivity(c, 1, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun broadcast(c: Context, chat: String, action: String, mutable: Boolean,
                          he: String? = null, ru: String? = null): PendingIntent {
        val i = Intent(c, ReplyReceiver::class.java).setAction(action).putExtra(ReplyReceiver.EXTRA_CHAT, chat)
        if (he != null) i.putExtra("he", he).putExtra("ru", ru)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        return PendingIntent.getBroadcast(c, (idFor(chat) * 4 + action.hashCode()) and 0x7fffffff, i, flags)
    }

    private fun replyAction(c: Context, chat: String, label: String): Notification.Action {
        val input = RemoteInput.Builder(KEY_RU).setLabel("Напиши по-русски").build()
        return Notification.Action.Builder(null, label, broadcast(c, chat, ReplyReceiver.ACTION_REPLY, true))
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            .build()
    }

    /** Shows the last translated lines of a chat. */
    fun showChat(c: Context, chat: String) {
        val title = Store.titles[chat] ?: chat
        val lines = Store.lines(chat).takeLast(5)
        val last = lines.lastOrNull() ?: return
        val big = lines.joinToString("\n\n") { "${it.who}: ${it.translated}" }
        val b = Notification.Builder(c, CH_MSG)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText("${last.who}: ${last.translated}")
            .setStyle(Notification.BigTextStyle().bigText(big))
            .setContentIntent(openApp(c))
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
        if (Store.targets.containsKey(chat)) b.addAction(replyAction(c, chat, "Ответить по-русски"))
        nm(c).notify(idFor(chat), b.build())
    }

    /** Asks to confirm the Hebrew text before sending. */
    fun showConfirm(c: Context, chat: String, he: String, ru: String) {
        val title = Store.titles[chat] ?: chat
        val b = Notification.Builder(c, CH_INFO)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Отправить в «$title»?")
            .setContentText(he)
            .setStyle(Notification.BigTextStyle().bigText("$he\n\nТвой текст: $ru"))
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(null, "Отправить",
                broadcast(c, chat, ReplyReceiver.ACTION_SEND, false, he, ru)).build())
            .addAction(replyAction(c, chat, "Изменить"))
            .addAction(Notification.Action.Builder(null, "Отмена",
                broadcast(c, chat, ReplyReceiver.ACTION_CANCEL, false)).build())
        nm(c).notify(idFor(chat), b.build())
    }

    fun showInfo(c: Context, chat: String?, title: String, text: String) {
        val b = Notification.Builder(c, CH_INFO)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp(c))
            .setAutoCancel(true)
        nm(c).notify(if (chat != null) idFor(chat) else 1, b.build())
    }
}

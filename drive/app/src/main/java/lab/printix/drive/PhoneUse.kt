package lab.printix.drive

import android.app.AppOpsManager
import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.PowerManager
import android.os.Process

/**
 * Пользуется ли человек телефоном прямо сейчас.
 * Экран включён и разблокирован, а на экране не навигатор, не звонок и не наше приложение.
 * Какое приложение открыто, видно только с разрешением «Доступ к истории использования».
 */
object PhoneUse {
    /** Это не считается: навигаторы (телефон на держателе), звонки, наше приложение. */
    private val allowed = setOf(
        "com.waze", "com.google.android.apps.maps", "com.google.android.apps.mapslite",
        "ru.yandex.yandexnavi", "ru.yandex.yandexmaps", "com.sygic.aura", "com.here.app.maps",
        "com.android.incallui", "com.google.android.dialer", "com.android.dialer", "com.android.server.telecom",
        "com.android.systemui",
    )

    private var fg: String? = null
    private var lastQuery = 0L

    fun hasAccess(c: Context): Boolean {
        val ops = c.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun reset() { fg = null; lastQuery = 0 }

    /** Какое приложение сейчас на экране (по журналу системы). */
    private fun foreground(c: Context): String? {
        val now = System.currentTimeMillis()
        val from = if (lastQuery == 0L) now - 30 * 60_000 else lastQuery - 2000
        lastQuery = now
        val usm = c.getSystemService(UsageStatsManager::class.java) ?: return fg
        val ev = usm.queryEvents(from, now)
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) fg = e.packageName
        }
        return fg
    }

    /** true — человек сейчас смотрит в телефон (не навигатор и не звонок). null — нет разрешения, не знаем. */
    fun usingNow(c: Context): Boolean? {
        val pm = c.getSystemService(PowerManager::class.java)
        val km = c.getSystemService(KeyguardManager::class.java)
        if (!pm.isInteractive || km.isKeyguardLocked) { if (hasAccess(c)) foreground(c); return false }
        if (!hasAccess(c)) return null
        val p = foreground(c) ?: return null
        return p != c.packageName && p !in allowed
    }
}

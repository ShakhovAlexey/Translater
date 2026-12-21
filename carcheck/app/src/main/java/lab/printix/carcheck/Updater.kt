package lab.printix.carcheck

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Updates from GitHub Releases of ShakhovAlexey/Translater, installed from inside the app.
 * Release tags are "car-N"; the APK built by run N has versionCode N + 100.
 */
object Updater {
    private const val API = "https://api.github.com/repos/ShakhovAlexey/Translater/releases?per_page=100"

    data class Info(val code: Long, val name: String, val url: String, val notes: String, val size: Long)

    sealed class State {
        object Idle : State()
        object Checking : State()
        object UpToDate : State()
        data class Available(val info: Info) : State()
        data class Downloading(val info: Info, val percent: Int) : State()
        object Installing : State()
        data class Error(val msg: String) : State()
    }

    val state = mutableStateOf<State>(State.Idle)
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    /** Открытый экран приложения: окно установки можно открыть только с него (Xiaomi блокирует из фона). */
    @Volatile var activity: java.lang.ref.WeakReference<android.app.Activity>? = null
    @Volatile var pendingConfirm: Intent? = null
    private var hooked = false

    private fun hook(c: Context) {
        if (hooked) return
        hooked = true
        (c.applicationContext as android.app.Application).registerActivityLifecycleCallbacks(
            object : android.app.Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(a: android.app.Activity) {
                    activity = java.lang.ref.WeakReference(a)
                    pendingConfirm?.let { pendingConfirm = null; try { a.startActivity(it) } catch (_: Exception) {} }
                }
                override fun onActivityPaused(a: android.app.Activity) { if (activity?.get() === a) activity = null }
                override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
                override fun onActivityStarted(a: android.app.Activity) {}
                override fun onActivityStopped(a: android.app.Activity) {}
                override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
                override fun onActivityDestroyed(a: android.app.Activity) {}
            })
        if (c is android.app.Activity) activity = java.lang.ref.WeakReference(c)
    }

    /** Показать окно подтверждения установки с открытого экрана, а если его нет — при следующем открытии. */
    fun confirm(i: Intent) {
        val a = activity?.get()
        if (a != null) a.runOnUiThread { try { a.startActivity(i) } catch (_: Exception) { pendingConfirm = i } }
        else pendingConfirm = i
    }

    fun currentCode(c: Context): Long {
        val pi = c.packageManager.getPackageInfo(c.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    fun currentName(c: Context): String = c.packageManager.getPackageInfo(c.packageName, 0).versionName ?: "?"

    /** Checks GitHub in the background and updates [state]. */
    fun check(c: Context, quiet: Boolean = false) {
        hook(c)
        val s = state.value
        if (s is State.Checking || s is State.Downloading || s is State.Installing) return
        if (!quiet) state.value = State.Checking
        io.execute {
            state.value = try {
                val latest = fetchLatest()
                if (latest != null && latest.code > currentCode(c)) State.Available(latest)
                else if (quiet) State.Idle else State.UpToDate
            } catch (e: Exception) {
                if (quiet) State.Idle else State.Error(if (e.message == "лимит GitHub") "GitHub временно ограничил проверки — попробуй через час" else "нет связи с GitHub")
            }
        }
    }

    private const val POINTER = "https://github.com/ShakhovAlexey/Translater/releases/download/market-data/car-latest.json"

    /** Сначала маленький файл car-latest.json (без лимитов API), если его нет — список релизов через API. */
    private fun fetchLatest(): Info? = try { fetchPointer() } catch (e: Exception) { null } ?: fetchApi()

    private fun fetchPointer(): Info? {
        val conn = (URL(POINTER).openConnection() as HttpURLConnection).apply { connectTimeout = 15000; readTimeout = 20000; instanceFollowRedirects = true }
        if (conn.responseCode != 200) { conn.disconnect(); return null }
        val j = org.json.JSONObject(conn.inputStream.bufferedReader().use { it.readText() }); conn.disconnect()
        val n = j.optString("tag").removePrefix("car-").toLongOrNull() ?: return null
        return Info(n + 100, j.optString("name"), j.getString("url"), "", j.optLong("size"))
    }

    private fun fetchApi(): Info? {
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        val code = conn.responseCode
        if (code == 403 || code == 429) { conn.disconnect(); throw IllegalStateException("лимит GitHub") }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val arr = JSONArray(body)
        var best: Info? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft") || r.optBoolean("prerelease")) continue
            val tag = r.optString("tag_name")
            val n = tag.takeIf { it.startsWith("car-") }?.removePrefix("car-")?.toLongOrNull() ?: continue
            val apk = (0 until r.getJSONArray("assets").length())
                .map { r.getJSONArray("assets").getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") } ?: continue
            val info = Info(n + 100, r.optString("name", tag), apk.getString("browser_download_url"),
                r.optString("body"), apk.optLong("size"))
            if (best == null || info.code > best.code) best = info
        }
        return best
    }

    /** Downloads the APK and hands it to Android's installer. */
    fun install(c: Context, info: Info) {
        val app = c.applicationContext
        if (Build.VERSION.SDK_INT >= 26 && !app.packageManager.canRequestPackageInstalls()) {
            Toast.makeText(c, "Разреши «Машине по номеру» устанавливать приложения и нажми «Обновить» ещё раз", Toast.LENGTH_LONG).show()
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        state.value = State.Downloading(info, 0)
        io.execute {
            try {
                val installer = app.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                val id = installer.createSession(params)
                installer.openSession(id).use { session ->
                    val conn = (URL(info.url).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15000; readTimeout = 60000; instanceFollowRedirects = true
                    }
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: info.size
                    conn.inputStream.use { input ->
                        session.openWrite("update.apk", 0, if (total > 0) total else -1).use { out ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L; var last = -1
                            while (true) {
                                val n = input.read(buf); if (n < 0) break
                                out.write(buf, 0, n); done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                if (pct != last) { last = pct; state.value = State.Downloading(info, pct) }
                            }
                            session.fsync(out)
                        }
                    }
                    conn.disconnect()
                    state.value = State.Installing
                    val pi = PendingIntent.getBroadcast(app, 9, Intent(app, InstallReceiver::class.java),
                        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                    session.commit(pi.intentSender)
                }
            } catch (e: Exception) {
                state.value = State.Error("не удалось скачать: ${e.javaClass.simpleName}")
            }
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                Updater.confirm(confirm)
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.state.value = Updater.State.Idle
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "установка отменена"
                Updater.state.value = Updater.State.Error(msg)
            }
        }
    }
}

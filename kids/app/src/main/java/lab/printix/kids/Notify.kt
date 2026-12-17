package lab.printix.kids

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.exifinterface.media.ExifInterface
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.Constraints
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Уведомления без своего сервера: телефон сам раз в ~15 минут заглядывает в базу
 * и показывает, что появилось нового.
 */
object Notify {
    private const val CH = "family"

    fun schedule(c: Context) {
        val req = PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork("check", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun cancel(c: Context) = WorkManager.getInstance(c).cancelUniqueWork("check")

    fun show(c: Context, id: Int, title: String, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Дела и баллы", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(c, 0,
            Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(c, CH)
            .setSmallIcon(R.drawable.ic_star)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).build()
        NotificationManagerCompat.from(c).notify(id, n)
    }
}

class CheckWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {
    override suspend fun doWork(): Result {
        Repo.init(applicationContext)
        if (!Repo.configured || Repo.fid.isEmpty()) return Result.success()
        val prefs = Repo.prefs
        return try {
            Repo.ensureAuth()
            if (Repo.role == "parent") {
                val since = prefs.getLong("seenPending", Repo.now())
                val fresh = Repo.fetchPendingSince(since)
                if (fresh.isNotEmpty()) {
                    val kids = Repo.fetchKids().associateBy { it.id }
                    val byKid = fresh.groupBy { it.kidId }
                    byKid.entries.forEachIndexed { i, (kidId, list) ->
                        val k = kids[kidId]
                        val who = k?.name ?: "Ребёнок"
                        Notify.show(applicationContext, 100 + i, "$who: дела ждут проверки",
                            list.joinToString(", ") { it.icon + " " + it.title })
                    }
                    prefs.edit().putLong("seenPending", fresh.maxOf { it.ts }).apply()
                }
            } else {
                val me = Repo.myKidId
                val sinceT = prefs.getLong("seenTasks", Repo.now())
                val newTasks = Repo.fetchTasksSince(sinceT).filter { it.active && me in it.kidIds }
                if (newTasks.isNotEmpty()) {
                    Notify.show(applicationContext, 200, if (newTasks.size == 1) "Новое задание" else "Новые задания",
                        newTasks.joinToString(", ") { it.icon + " " + it.title +
                            (if (it.bonus) " (+${it.points})" else "") })
                    prefs.edit().putLong("seenTasks", newTasks.maxOf { it.created }).apply()
                }
                val sinceD = prefs.getLong("seenDecided", Repo.now())
                val decided = Repo.fetchDecidedSince(sinceD).filter { it.kidId == me }
                decided.filter { it.status == "accepted" }.takeIf { it.isNotEmpty() }?.let { ok ->
                    val pts = ok.sumOf { it.points }
                    Notify.show(applicationContext, 201, "Принято! 🎉",
                        ok.joinToString(", ") { it.title } + if (pts > 0) ". +$pts" else "")
                }
                decided.filter { it.status == "returned" }.forEachIndexed { i, m ->
                    Notify.show(applicationContext, 210 + i, "Надо доделать: ${m.title}",
                        m.comment.ifBlank { "Посмотри в приложении" })
                }
                if (decided.isNotEmpty()) prefs.edit().putLong("seenDecided", decided.maxOf { it.decidedTs }).apply()
            }
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

object Photos {
    /** Сжимает фото с камеры до ~900 px и возвращает base64 JPEG (обычно 80–200 КБ). */
    fun compress(c: Context, uri: Uri): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 900) sample *= 2
        var bmp = c.contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }!!
        val rot = c.contentResolver.openInputStream(uri)!!.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }
        val scale = 900f / maxOf(bmp.width, bmp.height)
        val m = Matrix().apply { if (scale < 1f) postScale(scale, scale); postRotate(rot) }
        bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        var q = 70
        var bytes: ByteArray
        do {
            bytes = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray()
            q -= 15
        } while (bytes.size > 600_000 && q > 20)
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    }.getOrNull()

    fun decode(b64: String): Bitmap? = runCatching {
        val b = Base64.decode(b64, Base64.DEFAULT); BitmapFactory.decodeByteArray(b, 0, b.size)
    }.getOrNull()
}

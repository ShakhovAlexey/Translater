package lab.printix.drive

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityTransition
import com.google.android.gms.location.ActivityTransitionRequest
import com.google.android.gms.location.ActivityTransitionResult
import com.google.android.gms.location.DetectedActivity

/**
 * Автостарт через «распознавание движения» Android: система сама говорит «человек в машине».
 * Работает в фоне и не тратит батарею, Xiaomi такие сигналы не блокирует.
 */
object Motion {
    private fun pi(c: Context): PendingIntent = PendingIntent.getBroadcast(c, 40,
        Intent(c, MotionReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))

    fun hasPermission(c: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun start(c: Context) {
        if (!hasPermission(c)) return
        val req = ActivityTransitionRequest(listOf(
            ActivityTransition.Builder().setActivityType(DetectedActivity.IN_VEHICLE)
                .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_ENTER).build(),
            ActivityTransition.Builder().setActivityType(DetectedActivity.IN_VEHICLE)
                .setActivityTransition(ActivityTransition.ACTIVITY_TRANSITION_EXIT).build(),
        ))
        try { ActivityRecognition.getClient(c).requestActivityTransitionUpdates(req, pi(c)) } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    fun stop(c: Context) {
        try { ActivityRecognition.getClient(c).removeActivityTransitionUpdates(pi(c)) } catch (_: Exception) {}
    }
}

fun hasBackgroundLocation(c: Context) = Build.VERSION.SDK_INT < 29 ||
    ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

fun batteryFree(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)

/** Сигнал «сел в машину / вышел из машины». */
class MotionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (!ActivityTransitionResult.hasResult(i)) return
        Prefs.init(c)
        if (!Prefs.auto) return
        val r = ActivityTransitionResult.extractResult(i) ?: return
        val last = r.transitionEvents.lastOrNull() ?: return
        if (last.activityType != DetectedActivity.IN_VEHICLE) return
        val action = if (last.transitionType == ActivityTransition.ACTIVITY_TRANSITION_ENTER) TripService.ACT_VEHICLE
                     else TripService.ACT_LEFT
        try { TripService.send(c, action) } catch (_: Exception) {}
    }
}

/** После перезагрузки и после обновления приложения — снова включить ожидание. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Prefs.init(c)
        if (!Prefs.auto) return
        Motion.start(c)
        try { TripService.send(c, TripService.ACT_AUTO) } catch (_: Exception) {}
    }
}

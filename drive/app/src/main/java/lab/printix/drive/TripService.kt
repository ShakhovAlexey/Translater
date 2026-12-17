package lab.printix.drive

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import kotlin.math.abs
import kotlin.math.max

/** Что сейчас происходит — читает экран приложения. */
object Live {
    enum class Mode { OFF, WAITING, DRIVING }
    val mode = mutableStateOf(Mode.OFF)
    val kmh = mutableStateOf(0f)
    val limit = mutableStateOf(0)
    val km = mutableStateOf(0.0)
    val events = mutableStateOf(0)
    val score = mutableStateOf(100)
    val gpsOk = mutableStateOf(false)
    val lastSaved = mutableStateOf<String?>(null)
    /** >0 — похоже, вышли из машины: поездка закончится в это время, если не поедем дальше. */
    val endsAt = mutableStateOf(0L)
    val lastError = mutableStateOf<String?>(null)
    @Volatile var uiVisible = false
}

class TripService : Service() {
    companion object {
        const val ACT_AUTO = "auto"      // ждать поездку в фоне
        const val ACT_START = "start"    // начать поездку вручную
        const val ACT_STOP = "stop"      // закончить поездку
        const val ACT_OFF = "off"        // выключить всё
        const val ACT_VEHICLE = "vehicle" // система: сел в машину
        const val ACT_LEFT = "left"       // система: вышел из машины
        private const val CH = "trip"
        private const val NID = 7

        /** Порог для балла фиксированный, чтобы баллы друзей были сравнимы. */
        const val SCORE_TOL = 5
        /** Быстрее этого пешком не ходят: значит, едем. */
        const val DRIVE_KMH = 12f
        /** Сколько без езды, чтобы решить «вышел из машины», и сколько ещё ждать, вдруг это пробка. */
        const val IDLE_MS = 120_000L
        const val GRACE_MS = 180_000L

        fun send(c: Context, action: String) {
            val i = Intent(c, TripService::class.java).setAction(action)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }
    }

    private lateinit var lm: LocationManager
    private var tone: ToneGenerator? = null
    private var manual = false

    // --- текущая поездка ---
    private var recording = false
    private var tripStart = 0L
    private val pts = ArrayList<Pt>()
    private val evs = ArrayList<Ev>()
    private var km = 0.0
    private var maxKmh = 0f
    private var movingSec = 0.0
    private var overSec = 0.0
    private var knownSec = 0.0
    private var lastMoving = 0L      // часы телефона: когда последний раз ехали быстрее DRIVE_KMH
    private var lastMovingGps = 0L   // то же по времени GPS — для обрезки трека
    private var prev: Location? = null
    private var prevKmh = 0f
    private var prevBearing = Float.NaN
    private var lastDv = 0.0
    private var lastLat = 0.0
    private val cooldown = HashMap<String, Long>()
    // эпизод превышения
    private var overStart = 0L
    private var overMax = 0f
    private var overPt: Pt? = null
    private var lastBeep = 0L
    // ожидание поездки
    private var probeUntil = 0L
    private var lastNet: Location? = null
    private var lastNotif = 0L
    private var phoneSec = 0.0   // сколько секунд подряд смотрит в телефон на ходу

    private val gps = object : LocationListener {
        override fun onLocationChanged(l: Location) = onGps(l)
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }
    private val net = object : LocationListener {
        override fun onLocationChanged(l: Location) = onWaitingFix(l)
        @Deprecated("") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        override fun onProviderEnabled(p: String) {}
        override fun onProviderDisabled(p: String) {}
    }

    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!recording || Live.kmh.value < 15f) return
            val p = prev ?: return
            event(EvType.PHONE, p.time, p.latitude, p.longitude, 1f, 30_000)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this); Store.init(this)
        lm = getSystemService(LOCATION_SERVICE) as LocationManager
        tone = try { ToneGenerator(AudioManager.STREAM_MUSIC, 100) } catch (e: Exception) { null }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Поездка", NotificationManager.IMPORTANCE_LOW))
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unlock, IntentFilter(Intent.ACTION_USER_PRESENT), RECEIVER_EXPORTED)
        else registerReceiver(unlock, IntentFilter(Intent.ACTION_USER_PRESENT))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground("Готово")
        when (intent?.action) {
            ACT_START -> { manual = true; startTrip() }
            ACT_STOP -> {
                endTrip()
                if (Prefs.auto) waitMode() else { stopAll(); return START_NOT_STICKY }
            }
            ACT_OFF -> { endTrip(); stopAll(); return START_NOT_STICKY }
            ACT_AUTO -> { if (!recording) waitMode() }
            ACT_VEHICLE -> { if (!recording) { manual = false; startTrip() } }
            ACT_LEFT -> { if (!recording) waitMode() }  // конец поездки решают правила простоя
            else -> { // перезапуск системой
                if (!Prefs.auto) { stopAll(); return START_NOT_STICKY }
                if (!recording) waitMode()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (recording) endTrip()
        try { unregisterReceiver(unlock) } catch (_: Exception) {}
        lm.removeUpdates(gps); lm.removeUpdates(net)
        tone?.release()
        Live.mode.value = Live.Mode.OFF
        super.onDestroy()
    }

    private fun stopAll() {
        lm.removeUpdates(gps); lm.removeUpdates(net)
        Live.mode.value = Live.Mode.OFF
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- уведомление ----------

    private fun foreground(text: String) {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Лига водителей").setContentText(text)
            .setContentIntent(open).setOngoing(true)
        if (recording) {
            val stop = PendingIntent.getService(this, 1, Intent(this, TripService::class.java).setAction(ACT_STOP),
                PendingIntent.FLAG_IMMUTABLE)
            b.addAction(Notification.Action.Builder(null, "Закончить поездку", stop).build())
        }
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NID, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(NID, b.build())
        } catch (e: Exception) {
            // из фона без «геолокации всегда» Android не даст запустить запись
            Live.lastError.value = "Android не дал начать запись в фоне. Нужна геолокация «Разрешить всегда»."
            if (Build.VERSION.SDK_INT >= 29) try { startForeground(NID, b.build(), 0) } catch (_: Exception) {}
            stopSelf()
        }
    }

    // ---------- ожидание поездки ----------

    @SuppressLint("MissingPermission")
    private fun waitMode() {
        recording = false; manual = false; probeUntil = 0
        Live.mode.value = Live.Mode.WAITING
        lm.removeUpdates(gps); lm.removeUpdates(net)
        try {
            // чужой GPS (навигатор) — бесплатно; сеть — раз в 20 секунд
            lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 1000, 0f, net, Looper.getMainLooper())
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 20_000, 0f, net, Looper.getMainLooper())
            else
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 20_000, 0f, net, Looper.getMainLooper())
        } catch (e: SecurityException) { stopAll(); return }
        foreground("Жду поездку — запись начнётся сама")
    }

    private fun onWaitingFix(l: Location) {
        if (recording || probeUntil > System.currentTimeMillis()) return
        val fast = l.hasSpeed() && l.speed * 3.6f > 15f
        val p = lastNet
        val moved = p != null && l.time > p.time &&
            l.distanceTo(p) > 300 && l.distanceTo(p) / ((l.time - p.time) / 1000f) * 3.6f > 20f
        if (l.provider != LocationManager.PASSIVE_PROVIDER || !l.hasSpeed()) lastNet = l
        if (fast || moved) probeGps()
    }

    /** Похоже, едем: включаем точный GPS на 2 минуты и смотрим скорость. */
    @SuppressLint("MissingPermission")
    private fun probeGps() {
        probeUntil = System.currentTimeMillis() + 120_000
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, gps, Looper.getMainLooper()) }
        catch (e: SecurityException) { return }
    }

    // ---------- поездка ----------

    @SuppressLint("MissingPermission")
    private fun startTrip() {
        if (recording) return
        lm.removeUpdates(net)
        resetTrip()
        recording = true
        Live.mode.value = Live.Mode.DRIVING
        try { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, gps, Looper.getMainLooper()) }
        catch (e: SecurityException) { stopAll(); return }
        foreground("Поездка записывается")
    }

    private fun resetTrip() {
        tripStart = System.currentTimeMillis()
        pts.clear(); evs.clear(); cooldown.clear()
        km = 0.0; maxKmh = 0f; movingSec = 0.0; overSec = 0.0; knownSec = 0.0
        lastMoving = tripStart; lastMovingGps = tripStart; Live.endsAt.value = 0; prev = null; prevKmh = 0f; prevBearing = Float.NaN; lastDv = 0.0; lastLat = 0.0
        overStart = 0; overMax = 0f; overPt = null
        phoneSec = 0.0; PhoneUse.reset()
        Live.km.value = 0.0; Live.events.value = 0; Live.score.value = 100; Live.kmh.value = 0f; Live.limit.value = 0
    }

    private fun onGps(l: Location) {
        val now = System.currentTimeMillis()
        if (!recording) {
            // проверка во время ожидания
            if (l.hasSpeed() && l.speed * 3.6f > 15f && l.accuracy < 40) { manual = false; startTrip() }
            else if (now > probeUntil) { lm.removeUpdates(gps); probeUntil = 0 }
            return
        }
        Live.gpsOk.value = l.accuracy < 30
        if (l.accuracy > 30) return

        val p = prev
        val dt = if (p != null) (l.time - p.time) / 1000.0 else 1.0
        if (p != null && (dt <= 0.3 || dt > 10)) { prev = l; return }
        val kmh = if (l.hasSpeed()) l.speed * 3.6f else if (p != null) (l.distanceTo(p) / dt * 3.6).toFloat() else 0f
        val bearing = if (l.hasBearing() && kmh > 10) l.bearing else Float.NaN

        Limits.ensure(l.latitude, l.longitude)
        val limit = if (kmh > 3) Limits.at(l.latitude, l.longitude, bearing) else Live.limit.value
        val pt = Pt(l.time, l.latitude, l.longitude, kmh, limit)
        pts.add(pt)

        if (p != null && kmh > 3) km += l.distanceTo(p) / 1000.0
        if (kmh > 5) movingSec += dt
        if (kmh > DRIVE_KMH) { lastMoving = now; lastMovingGps = l.time; Live.endsAt.value = 0 }
        maxKmh = max(maxKmh, kmh)

        // --- скорость и ограничение ---
        if (limit > 0 && kmh > 5) {
            knownSec += dt
            if (kmh > limit + SCORE_TOL) {
                overSec += dt
                if (overStart == 0L) { overStart = l.time; overMax = 0f }
                if (kmh - limit > overMax) { overMax = kmh - limit; overPt = pt }
            } else closeOver(l.time)
            if (Prefs.sound && kmh > limit + Prefs.tolerance) {
                val hard = kmh > limit + 20
                if (now - lastBeep > (if (hard) 2500 else 4000)) {
                    lastBeep = now
                    tone?.startTone(if (hard) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, 300)
                }
            }
        } else closeOver(l.time)

        // --- резкий тормоз / разгон (по скорости GPS, два замера подряд) ---
        if (p != null && dt in 0.5..2.5) {
            val dv = (kmh - prevKmh) / 3.6 / dt
            val avg = (dv + lastDv) / 2
            if (dv < -3.4 && lastDv < -3.4) event(EvType.BRAKE, l.time, l.latitude, l.longitude, (-avg / 9.81).toFloat(), 6000)
            if (dv > 3.0 && lastDv > 3.0) event(EvType.ACCEL, l.time, l.latitude, l.longitude, (avg / 9.81).toFloat(), 6000)
            lastDv = dv

            // --- резкий поворот: боковое ускорение = скорость × скорость поворота ---
            if (kmh > 20 && !bearing.isNaN() && !prevBearing.isNaN()) {
                val turn = abs(((bearing - prevBearing) % 360 + 540) % 360 - 180)
                val lat = kmh / 3.6 * Math.toRadians(turn / dt)
                if (lat > 4.0 && lastLat > 4.0) event(EvType.TURN, l.time, l.latitude, l.longitude, ((lat + lastLat) / 2 / 9.81).toFloat(), 6000)
                lastLat = lat
            } else lastLat = 0.0
        }

        // --- телефон в руках: 4 секунды подряд в приложении (кроме навигатора и звонка) на скорости > 15 ---
        if (kmh > 15f && PhoneUse.usingNow(this) == true) {
            phoneSec += dt
            if (phoneSec >= 4) event(EvType.PHONE, l.time, l.latitude, l.longitude, phoneSec.toFloat(), 30_000)
        } else phoneSec = 0.0

        prev = l; prevKmh = kmh; prevBearing = bearing
        Live.kmh.value = kmh; Live.limit.value = limit; Live.km.value = km

        if (now - lastNotif > 5000) {
            lastNotif = now
            Live.score.value = Score.of(km, movingSec.toInt(), overSec.toInt(), knownSec.toInt(), evs)
            foreground("${kmh.toInt()} км/ч" + (if (limit > 0) " · лимит $limit" else "") + " · ${"%.1f".format(km)} км")
        }

        // --- конец поездки: 2 минуты не ехали (стоим или идём пешком) → ждём ещё 3 минуты, вдруг пробка ---
        val idle = now - lastMoving
        if (idle > IDLE_MS) Live.endsAt.value = lastMoving + IDLE_MS + GRACE_MS
        if (idle > IDLE_MS + GRACE_MS) {
            endTrip()
            if (Prefs.auto) waitMode() else stopAll()
        }
    }

    /** После поездки: балл и кнопка «Я был пассажиром». */
    private fun notifySaved(t: Trip) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("done", "Итог поездки", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val pass = PendingIntent.getBroadcast(this, 3,
            Intent(this, PassengerReceiver::class.java).putExtra("id", t.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, "done")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Поездка: балл ${t.score}")
            .setContentText("${"%.1f".format(t.km)} км · ${t.events.size} событий. Ты был за рулём?")
            .setContentIntent(open).setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, "Я был пассажиром", pass).build())
            .build()
        nm.notify(PassengerReceiver.NID, n)
    }

    private fun closeOver(t: Long) {
        if (overStart == 0L) return
        val p = overPt
        if (t - overStart >= 3000 && p != null) {
            evs.add(Ev(EvType.SPEED, p.t, p.lat, p.lon, overMax)); Live.events.value = evs.size
        }
        overStart = 0; overPt = null; overMax = 0f
    }

    private fun event(type: String, t: Long, lat: Double, lon: Double, v: Float, cool: Long) {
        val last = cooldown[type] ?: 0L
        if (t - last < cool) return
        cooldown[type] = t
        evs.add(Ev(type, t, lat, lon, v)); Live.events.value = evs.size
    }

    private fun endTrip() {
        if (!recording) return
        recording = false
        lm.removeUpdates(gps)
        prev?.let { closeOver(it.time) }
        Live.endsAt.value = 0
        // отрезаем стоянку и ходьбу в конце
        val cut = lastMovingGps + 15_000
        val track = pts.filter { it.t <= cut }
        km = 0.0; maxKmh = 0f
        for (k in 1 until track.size) {
            val a = track[k - 1]; val b = track[k]
            if (b.kmh > 3) km += Geo.dist(a.lat, a.lon, b.lat, b.lon) / 1000.0
            maxKmh = max(maxKmh, b.kmh)
        }
        evs.removeAll { it.t > cut }
        if (km >= 0.5 && track.size > 30) {
            val end = track.last().t
            val t = Trip(tripStart.toString(), track.first().t, end, km, maxKmh, movingSec.toInt(), overSec.toInt(),
                knownSec.toInt(), evs.toList(), Score.of(km, movingSec.toInt(), overSec.toInt(), knownSec.toInt(), evs))
            Store.save(t, track)
            Live.lastSaved.value = t.id
            notifySaved(t)
        }
        Live.mode.value = Live.Mode.WAITING
        Live.kmh.value = 0f
    }
}

/** Кнопка «Я был пассажиром» в уведомлении после поездки. */
class PassengerReceiver : BroadcastReceiver() {
    companion object { const val NID = 8 }
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getStringExtra("id") ?: return
        Prefs.init(c); Store.init(c)
        Store.setPassenger(id, true)
        c.getSystemService(NotificationManager::class.java).cancel(NID)
        android.widget.Toast.makeText(c, "Отмечено: ты был пассажиром", android.widget.Toast.LENGTH_SHORT).show()
    }
}

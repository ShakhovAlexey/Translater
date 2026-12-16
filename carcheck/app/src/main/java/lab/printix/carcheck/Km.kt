package lab.printix.carcheck

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * Пробег, когда его нет в открытой базе Минтранса (машины, вышедшие на дорогу до 2017):
 * пробег на тесте из объявления Yad2 → фото одометра → вручную.
 */
class KmInfo(val km: Int, val src: String, val time: Long)

object KmStore {
    lateinit var app: Context
    val version = androidx.compose.runtime.mutableIntStateOf(0)

    fun get(plate: String): KmInfo? = try {
        if (!::app.isInitialized) null else
        Store.cached(app, "km_$plate")?.takeIf { it.isNotBlank() }?.let { JSONObject(it) }
            ?.let { KmInfo(it.optInt("km"), it.optString("src"), it.optLong("time")) }?.takeIf { it.km > 0 }
    } catch (e: Exception) { null }

    /** Сохраняет, если новый пробег не меньше сохранённого (или источник надёжнее). */
    fun save(c: Context, plate: String, km: Int, src: String, force: Boolean = false) {
        if (km <= 0) return
        val old = get(plate)
        if (!force && old != null && old.km > km && old.src != "вручную") return
        Store.putCached(c, "km_$plate", JSONObject().put("km", km).put("src", src).put("time", System.currentTimeMillis()).toString())
        version.intValue++
    }

    fun clear(c: Context, plate: String) { Store.putCached(c, "km_$plate", ""); version.intValue++ }

    /** Claude (Haiku) читает пробег с фото приборной панели. */
    fun fromPhoto(c: Context, uri: Uri): Int {
        val content = JSONArray().put(Ai.image(c, uri)).put(Ai.text("""Это фото приборной панели машины. Найди общий пробег (одометр, ODO, не суточный TRIP).
Верни ТОЛЬКО JSON: {"km": число или 0, "unit": "km" или "mi"}"""))
        val j = Ai.json(Ai.call(c, Ai.FAST, "Ты точно читаешь цифры с фото. Не выдумывай.", content, 100), "{\"km\"")
        var km = j.optInt("km")
        if (j.optString("unit") == "mi") km = (km * 1.609).toInt()
        if (km <= 0) throw AiException("не вижу одометр — сфотографируй приборку ближе, при включённом зажигании")
        return km
    }
}

package lab.printix.carcheck

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Настройки и история проверенных машин (последние 100). */
object Store {
    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun apiKey(c: Context) = sp(c).getString("api_key", "")!!.trim()
    fun setApiKey(c: Context, v: String) = sp(c).edit().putString("api_key", v.trim()).apply()
    fun autoPrice(c: Context) = sp(c).getBoolean("auto_price", true)
    fun setAutoPrice(c: Context, v: Boolean) = sp(c).edit().putBoolean("auto_price", v).apply()

    // для расчёта стоимости владения
    fun kmPerYear(c: Context) = sp(c).getInt("km_year", 15000)
    fun setKmPerYear(c: Context, v: Int) = sp(c).edit().putInt("km_year", v).apply()
    fun driverAge(c: Context) = sp(c).getInt("age", 41)
    fun setDriverAge(c: Context, v: Int) = sp(c).edit().putInt("age", v).apply()
    fun experience(c: Context) = sp(c).getInt("exp", 15)
    fun setExperience(c: Context, v: Int) = sp(c).edit().putInt("exp", v).apply()

    // кэш ответов ИИ (JSON-строки): болячки — по модели, стоимость — по номеру
    private fun cache(c: Context) = c.getSharedPreferences("ai_cache", Context.MODE_PRIVATE)
    fun cached(c: Context, key: String): String? = cache(c).getString(key, null)
    fun putCached(c: Context, key: String, json: String) = cache(c).edit().putString(key, json).apply()

    // галочки чек-листа осмотра — по номеру
    fun checks(c: Context, plate: String): Set<String> = cache(c).getStringSet("chk_$plate", emptySet())!!.toSet()
    fun toggleCheck(c: Context, plate: String, item: String) {
        val cur = checks(c, plate); cache(c).edit().putStringSet("chk_$plate", if (item in cur) cur - item else cur + item).apply()
    }

    class Item(val plate: String, val title: String, val time: Long, val priceMid: Long, val priceLow: Long, val priceHigh: Long, val note: String, val priceTime: Long = 0)

    fun history(c: Context): List<Item> {
        val arr = try { JSONArray(sp(c).getString("history", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            Item(it.getString("p"), it.optString("t"), it.optLong("ts"), it.optLong("mid"), it.optLong("lo"), it.optLong("hi"), it.optString("n"), it.optLong("pts"))
        }
    }

    fun find(c: Context, plate: String) = history(c).firstOrNull { it.plate == plate }

    fun save(c: Context, plate: String, title: String, price: Ai.Price? = null) {
        val old = find(c, plate)
        val list = history(c).filter { it.plate != plate }.toMutableList()
        list.add(0, Item(plate, title, System.currentTimeMillis(),
            price?.mid ?: old?.priceMid ?: 0, price?.low ?: old?.priceLow ?: 0, price?.high ?: old?.priceHigh ?: 0,
            price?.note ?: old?.note ?: "", if (price != null) System.currentTimeMillis() else old?.priceTime ?: 0))
        val arr = JSONArray()
        list.take(100).forEach {
            arr.put(JSONObject().put("p", it.plate).put("t", it.title).put("ts", it.time)
                .put("mid", it.priceMid).put("lo", it.priceLow).put("hi", it.priceHigh).put("n", it.note).put("pts", it.priceTime))
        }
        sp(c).edit().putString("history", arr.toString()).apply()
    }

    fun remove(c: Context, plate: String) {
        val arr = JSONArray()
        history(c).filter { it.plate != plate }.forEach {
            arr.put(JSONObject().put("p", it.plate).put("t", it.title).put("ts", it.time)
                .put("mid", it.priceMid).put("lo", it.priceLow).put("hi", it.priceHigh).put("n", it.note).put("pts", it.priceTime))
        }
        sp(c).edit().putString("history", arr.toString()).apply()
    }
}

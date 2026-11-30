package lab.printix.watranslate

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

const val DEFAULT_MODEL = "claude-haiku-5-5"

private val HEBREW = Regex("[֐-׿]")
fun hasHebrew(s: String) = HEBREW.containsMatchIn(s)

/** Settings and translation log stored on the phone only. */
object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun apiKey(c: Context) = sp(c).getString("api_key", "")!!.trim()
    fun setApiKey(c: Context, v: String) = sp(c).edit().putString("api_key", v.trim()).apply()
    fun model(c: Context) = sp(c).getString("model", DEFAULT_MODEL)!!.ifBlank { DEFAULT_MODEL }
    fun setModel(c: Context, v: String) = sp(c).edit().putString("model", v.trim()).apply()
    fun hideWa(c: Context) = sp(c).getBoolean("hide_wa", false)
    fun setHideWa(c: Context, v: Boolean) = sp(c).edit().putBoolean("hide_wa", v).apply()

    /** Apps where auto-translate was seen / switched off. */
    fun autoSeenApps(c: Context): Set<String> = sp(c).getStringSet("auto_seen", emptySet())!!.toSet()
    fun addAutoSeenApp(c: Context, pkg: String) {
        val cur = autoSeenApps(c); if (pkg in cur) return
        sp(c).edit().putStringSet("auto_seen", cur + pkg).apply()
    }
    fun autoOffApps(c: Context): Set<String> = sp(c).getStringSet("auto_off", emptySet())!!.toSet()
    fun setAutoApp(c: Context, pkg: String, on: Boolean) {
        val cur = autoOffApps(c)
        sp(c).edit().putStringSet("auto_off", if (on) cur - pkg else cur + pkg).apply()
    }
    fun autoMode(c: Context) = sp(c).getBoolean("auto_mode", false)
    fun setAutoMode(c: Context, v: Boolean) = sp(c).edit().putBoolean("auto_mode", v).apply()
    fun bubbleOnlyWa(c: Context) = sp(c).getBoolean("bubble_only_wa", false)
    fun setBubbleOnlyWa(c: Context, v: Boolean) = sp(c).edit().putBoolean("bubble_only_wa", v).apply()
    fun bubbleX(c: Context, def: Int) = sp(c).getInt("bubble_x", def)
    fun bubbleY(c: Context, def: Int) = sp(c).getInt("bubble_y", def)
    fun setBubblePos(c: Context, x: Int, y: Int) = sp(c).edit().putInt("bubble_x", x).putInt("bubble_y", y).apply()

    const val MODE_TRANSLATE = "tr"
    const val MODE_DIGEST = "dg"
    const val MODE_OFF = "off"

    /** Known chats and their mode, in the order they first appeared. */
    @Synchronized
    fun chatModes(c: Context): LinkedHashMap<String, String> {
        val o = try { JSONObject(sp(c).getString("chats", "{}")) } catch (e: Exception) { JSONObject() }
        val m = LinkedHashMap<String, String>()
        o.keys().forEach { m[it] = o.getString(it) }
        return m
    }
    @Synchronized
    fun setChatMode(c: Context, chat: String, mode: String) {
        val o = try { JSONObject(sp(c).getString("chats", "{}")) } catch (e: Exception) { JSONObject() }
        o.put(chat, mode)
        sp(c).edit().putString("chats", o.toString()).apply()
    }
    @Synchronized
    fun removeChat(c: Context, chat: String) {
        val o = try { JSONObject(sp(c).getString("chats", "{}")) } catch (e: Exception) { JSONObject() }
        o.remove(chat)
        sp(c).edit().putString("chats", o.toString()).apply()
    }
    /** Mode for a chat; registers new chats as "translate". */
    fun chatMode(c: Context, chat: String): String {
        chatModes(c)[chat]?.let { return it }
        setChatMode(c, chat, MODE_TRANSLATE)
        return MODE_TRANSLATE
    }

    /** Daily digest time in minutes after midnight, -1 = off. */
    fun digestTime(c: Context) = sp(c).getInt("digest_time", -1)
    fun setDigestTime(c: Context, v: Int) = sp(c).edit().putInt("digest_time", v).apply()
    fun lastDigest(c: Context) = sp(c).getLong("last_digest", 0)
    fun setLastDigest(c: Context, v: Long) = sp(c).edit().putLong("last_digest", v).apply()

    /** Journal of translations. type: "in" (incoming, he→ru), "out" (my reply, ru→he), "err". */
    data class Entry(val t: Long, val type: String, val chat: String, val who: String, val orig: String, val tr: String)

    @Synchronized
    fun addEntry(c: Context, type: String, chat: String, who: String, orig: String, tr: String) {
        val arr = try { JSONArray(sp(c).getString("journal", "[]")) } catch (e: Exception) { JSONArray() }
        val out = JSONArray().put(JSONObject().put("t", System.currentTimeMillis()).put("type", type)
            .put("chat", chat).put("who", who).put("orig", orig).put("tr", tr))
        for (i in 0 until minOf(arr.length(), 99)) out.put(arr.get(i))
        sp(c).edit().putString("journal", out.toString()).apply()
    }
    fun entries(c: Context): List<Entry> {
        val arr = try { JSONArray(sp(c).getString("journal", "[]")) } catch (e: Exception) { JSONArray() }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Entry(o.optLong("t"), o.optString("type"), o.optString("chat"), o.optString("who"),
                o.optString("orig"), o.optString("tr"))
        }
    }
    fun clearLog(c: Context) = sp(c).edit().putString("journal", "[]").apply()
}

/** One line of chat history used as context for better translation. */
data class Line(val who: String, val original: String, val translated: String)

/** WhatsApp's own "reply" button for a chat, so we can send through it. */
data class ReplyTarget(val pi: PendingIntent, val inputs: Array<RemoteInput>)

/** In-memory state shared between the listener service and the reply receiver. */
object Store {
    val io = Executors.newFixedThreadPool(2)
    val history = ConcurrentHashMap<String, MutableList<Line>>()   // chatKey -> last lines
    val targets = ConcurrentHashMap<String, ReplyTarget>()         // chatKey -> WA reply action
    val titles = ConcurrentHashMap<String, String>()               // chatKey -> chat name
    val pendingHebrew = ConcurrentHashMap<String, Pair<String, String>>() // chatKey -> (he, ru)

    fun addLine(chat: String, line: Line) {
        val list = history.getOrPut(chat) { mutableListOf() }
        synchronized(list) {
            list.add(line)
            while (list.size > 8) list.removeAt(0)
        }
    }
    fun lines(chat: String): List<Line> =
        history[chat]?.let { synchronized(it) { it.toList() } } ?: emptyList()
}

class TranslateException(msg: String) : Exception(msg)

object Claude {
    private const val SYS_HE_RU =
        "Ты переводчик переписки в WhatsApp. Переведи последнее сообщение с иврита на русский " +
        "простым разговорным языком, как сказал бы живой человек. Сохраняй смайлики, имена, числа, время и адреса. " +
        "Сленг и сокращения переводи по смыслу. Если в сообщении есть и русский текст, оставь его как есть. " +
        "В ответе дай только перевод, без кавычек и пояснений."

    private const val SYS_RU_HE =
        "Ты помогаешь русскоязычному мужчине в Израиле отвечать в WhatsApp. Переведи его сообщение с русского " +
        "на иврит так, как естественно пишут израильтяне в переписке: просто, коротко, без книжных оборотов. " +
        "О себе автор пишет в мужском роде. Род собеседника бери из контекста переписки; если неясно, используй мужской. " +
        "Сохраняй смайлики, числа и время. В ответе дай только текст на иврите, без пояснений."

    fun heToRu(c: Context, text: String, context: List<Line>): String {
        val ctx = if (context.isEmpty()) "" else
            "Предыдущие сообщения чата (для контекста):\n" +
            context.joinToString("\n") { "${it.who}: ${it.original}" } + "\n\n"
        return call(c, SYS_HE_RU, ctx + "Переведи это сообщение:\n" + text)
    }

    fun ruToHe(c: Context, text: String, context: List<Line>): String {
        val ctx = if (context.isEmpty()) "" else
            "Переписка перед этим (оригинал на иврите):\n" +
            context.joinToString("\n") { "${it.who}: ${it.original}" } + "\n\n"
        return call(c, SYS_RU_HE, ctx + "Мой ответ по-русски:\n" + text)
    }

    /** Translates screen lines (top to bottom) in one request. Returns one translation per line. */
    fun lines(c: Context, lines: List<String>): List<String> {
        val numbered = JSONArray().also { a -> lines.forEach { a.put(it) } }
        val sys = "Ты переводчик. Тебе дают JSON-массив строк с экрана телефона (обычно переписка в WhatsApp, " +
            "сверху вниз). Переведи каждую строку с иврита на русский простым разговорным языком, " +
            "используя соседние строки как контекст. Имена, числа, время и смайлики сохраняй. " +
            "Переводи коротко — перевод показывается поверх оригинала и должен поместиться. " +
            "Ответ: только JSON-массив строк той же длины и в том же порядке, без пояснений."
        val raw = call(c, sys, numbered.toString())
        val json = raw.substring(raw.indexOf('[').coerceAtLeast(0), raw.lastIndexOf(']').let { if (it < 0) raw.length else it + 1 })
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { arr.optString(it) }
        } catch (e: Exception) {
            throw TranslateException("не понял ответ модели, попробуй ещё раз")
        }
    }

    /** Free-direction translation for the "select text" menu. */
    fun auto(c: Context, text: String): String =
        if (hasHebrew(text)) heToRu(c, text, emptyList()) else ruToHe(c, text, emptyList())

    fun raw(c: Context, system: String, user: String, maxTokens: Int) = call(c, system, user, maxTokens)

    private fun call(c: Context, system: String, user: String, maxTokens: Int = 4096): String {
        val key = Prefs.apiKey(c)
        if (key.isEmpty()) throw TranslateException("не задан ключ API — открой приложение и вставь ключ")
        val body = JSONObject()
            .put("model", Prefs.model(c))
            .put("max_tokens", maxTokens)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))

        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15000
            readTimeout = 90000
            doOutput = true
            setRequestProperty("content-type", "application/json")
            setRequestProperty("x-api-key", key)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val resp = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try { JSONObject(resp).getJSONObject("error").getString("message") } catch (e: Exception) { resp.take(200) }
                throw TranslateException(
                    when (code) {
                        401 -> "неверный ключ API"
                        402, 403 -> "нет доступа или закончился баланс ($msg)"
                        404 -> "модель не найдена — проверь название модели ($msg)"
                        429 -> "слишком много запросов, попробуй позже"
                        else -> "ошибка $code: $msg"
                    }
                )
            }
            val content = JSONObject(resp).getJSONArray("content")
            val sb = StringBuilder()
            for (i in 0 until content.length()) {
                val part = content.getJSONObject(i)
                if (part.optString("type") == "text") sb.append(part.getString("text"))
            }
            return sb.toString().trim()
        } catch (e: TranslateException) {
            throw e
        } catch (e: Exception) {
            throw TranslateException("нет связи: ${e.javaClass.simpleName}")
        } finally {
            conn.disconnect()
        }
    }
}

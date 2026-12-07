package lab.printix.ivrit

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class AiException(msg: String) : Exception(msg)

/** Запросы к Claude API. Простое (перевод слова) — Haiku, таблица глагола — Opus. */
object Ai {
    private const val FAST = "claude-haiku-5-5"
    private const val SMART = "claude-opus-5-5"

    class WordInfo(val he: String, val ru: String, val note: String)

    fun word(c: Context, text: String): WordInfo {
        val sys = """Ты помощник по ивриту для русскоязычного ученика (уровень алеф-бет).
Пользователь присылает слово или короткую фразу на иврите (возможно без огласовок, возможно форму глагола) или на русском.
Верни ТОЛЬКО JSON без пояснений: {"he": "...", "ru": "...", "note": "..."}
he — на иврите с полной огласовкой (никуд). Одно слово — в словарной форме: глагол в инфинитиве, существительное в ед. ч., прилагательное в м. р. ед. ч. Фраза — как есть, с огласовками.
ru — короткий перевод на русский (1–4 слова).
note — очень коротко по-русски: часть речи и род; если прислали форму глагола — какую (например «было: כָּתְבָה — она писала»)."""
        val raw = call(c, FAST, sys, text.trim().take(300), 400)
        val j = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
        return WordInfo(j.getString("he").trim(), j.getString("ru").trim(), j.optString("note").trim())
    }

    /** Таблица спряжения глагола в формате verbs.txt. */
    fun verb(c: Context, query: String): Verb {
        val sys = """Ты — точный справочник спряжения глаголов иврита (как pealim). Пользователь называет глагол (на иврите или по-русски).
Выведи РОВНО 5 строк, без пояснений и без markdown:
корень без огласовок|биньян (paal, piel, hifil, hitpael, nifal, pual, hufal)|перевод на русский (1–3 слова)|инфинитив с огласовками|главный предлог управления с огласовками или пусто
настоящее: м.ед, ж.ед, м.мн, ж.мн (через запятую)
прошедшее: я, ты м, ты ж, он, она, мы, вы м, вы ж, они (9 форм через запятую)
будущее: я, ты м, ты ж, он, она, мы, вы, они (8 форм через запятую)
повелительное: ты м, ты ж, вы (3 формы через запятую)
Все формы — с полной огласовкой, нормативные, как в словаре. Если формы не существует, ставь «-»."""
        val raw = call(c, SMART, sys, query.trim().take(100), 1500)
        val lines = raw.lines().map { it.trim().trim('`') }.filter { it.isNotEmpty() }
        val start = lines.indexOfFirst { it.count { ch -> ch == '|' } >= 3 }
        if (start < 0 || start + 4 >= lines.size) throw AiException("ИИ ответил не по формату, попробуй ещё раз")
        val block = lines.subList(start, start + 5).joinToString("\n")
        val v = VerbParser.parse(block, custom = true).firstOrNull()
            ?: throw AiException("не хватает форм в ответе ИИ, попробуй ещё раз")
        Db.get(c).addCustom(v.id.removePrefix("c:"), block)
        return v
    }

    /** Проверка ключа: короткий запрос к самой дешёвой модели. */
    fun check(c: Context) { call(c, FAST, "Ответь одним словом.", "ping", 5) }

    private fun call(c: Context, model: String, system: String, user: String, maxTokens: Int): String {
        val key = Prefs.apiKey(c)
        if (key.isEmpty()) throw AiException("нет ключа API — вставь его в «Настройках»")
        val body = JSONObject().put("model", model).put("max_tokens", maxTokens).put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 15000; readTimeout = 90000; doOutput = true
            setRequestProperty("content-type", "application/json")
            setRequestProperty("x-api-key", key)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try { JSONObject(resp).getJSONObject("error").getString("message") } catch (e: Exception) { resp.take(150) }
                throw AiException(when (code) {
                    401 -> "неверный ключ API"
                    402, 403 -> "нет доступа или закончился баланс"
                    429 -> "слишком много запросов, попробуй позже"
                    else -> "ошибка $code: $msg"
                })
            }
            val content = JSONObject(resp).getJSONArray("content")
            val sb = StringBuilder()
            for (i in 0 until content.length()) content.getJSONObject(i).let { if (it.optString("type") == "text") sb.append(it.getString("text")) }
            return sb.toString().trim()
        } catch (e: AiException) { throw e
        } catch (e: Exception) { throw AiException("нет связи: ${e.javaClass.simpleName}")
        } finally { conn.disconnect() }
    }
}

/** Озвучка голосом телефона (Google TTS, иврит). */
object Speech {
    private var tts: TextToSpeech? = null
    @Volatile var ready = false; private set
    @Volatile var hebrewOk = true; private set

    fun init(c: Context) {
        if (tts != null) return
        tts = TextToSpeech(c.applicationContext) { st ->
            if (st == TextToSpeech.SUCCESS) {
                val r = tts?.setLanguage(Locale.forLanguageTag("he-IL")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                hebrewOk = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                tts?.setSpeechRate(0.85f)
                ready = true
            } else hebrewOk = false
        }
    }

    fun say(text: String, slow: Boolean = false) {
        val t = tts ?: return
        t.setSpeechRate(if (slow) 0.55f else 0.85f)
        t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "u" + System.nanoTime())
    }

    fun installVoice(c: Context) {
        try {
            c.startActivity(Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            c.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

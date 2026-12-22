package lab.printix.carcheck

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

class AiException(msg: String) : Exception(msg)

/**
 * Claude API. Оценка цены — Sonnet с веб-поиском (сложная задача),
 * перевод слов и чтение номера с фото — Haiku (простые задачи).
 */
object Ai {
    const val FAST = "claude-haiku-5-5"
    const val SMART = "claude-sonnet-5-5"   // вдвое дешевле Opus, для оценки цены и болячек хватает

    class Price(val low: Long, val high: Long, val mid: Long, val note: String, val sources: List<String>)

    fun price(c: Context, r: Gov.Report): Price {
        val car = r.car ?: throw AiException("нет данных о машине")
        val s = { k: String -> Facts.s(car, k) }
        val m = { k: String -> Facts.s(r.model, k) }
        val np = Facts.newPrice(r)
        val km = Facts.km(r)
        val owners = r.owners.joinToString(", ") { "${it.first}:${it.second}" }
        val info = buildString {
            appendLine("Марка/производитель: ${s("tozeret_nm")} (${Facts.make(c, r)})")
            appendLine("Модель: ${s("kinuy_mishari")} ${s("degem_nm")}, комплектация: ${s("ramat_gimur")}")
            appendLine("Год выпуска: ${s("shnat_yitzur")}, на дороге с: ${Facts.s(r.history, "rishum_rishon_dt").ifEmpty { s("moed_aliya_lakvish") }}")
            appendLine("Топливо: ${s("sug_delek_nm")}, двигатель: ${m("nefah_manoa")} см³, ${m("koah_sus")} л.с., автомат: ${m("automatic_ind")}, кузов: ${m("merkav")}")
            appendLine("Пробег на последнем тесте: ${km ?: "неизвестно"} км, дата теста: ${s("mivchan_acharon_dt")}")
            appendLine("Текущее владение: ${s("baalut")}. Рук: ${Facts.hands(r)} (סוחר — перекупщик, рукой не считается). История владений (ГГГГММ:тип): ${owners.ifEmpty { "нет данных" }}")
            appendLine("Происхождение: ${Facts.s(r.history, "mkoriut_nm").ifEmpty { "обычное" }}")
            appendLine("Перекраска: ${r.history?.optInt("shnui_zeva_ind") == 1}, газ: ${r.history?.optInt("gapam_ind") == 1}, изменения конструкции: ${r.history?.optInt("shinui_mivne_ind") == 1}")
            appendLine("Официальная цена новой у импортёра (год выпуска): ${np?.let { "${it.first}–${it.second} ₪" } ?: "нет данных"}")
            appendLine("Статус в реестре: ${r.status}")
            Levi.get(c, r.plate)?.let { lv ->
                if (lv.base > 0 && lv.price != lv.base)
                    appendLine("ЦЕНА ЛЕВИ ИЦХАКА (уже с учётом пробега и всех рук): ${lv.price} ₪ (базовая ${lv.base} ₪). Это и есть рыночная цена — дай вилку вокруг неё, сильно не отходи.")
                else appendLine("ЦЕНА ЛЕВИ ИЦХАКА, базовая (без поправок на пробег и руки): ${lv.price} ₪ — это главный ориентир, считай от неё.")
            }
            Israel.cached(c)?.let { d -> Israel.model(d, r)?.km?.let { k ->
                appendLine("Обычный пробег этой модели в Израиле (по техосмотрам): середина ${k[2]} км/год, половина машин от ${k[1]} до ${k[3]}")
            } }
        }
        val sys = """Ты — эксперт по рынку подержанных автомобилей в Израиле. Сегодня ${LocalDate.now()}.
Оцени текущую рыночную цену продажи этой машины частным лицом в Израиле (в шекелях), как это делают мехироны Леви Ицхак и Yad2:
учти год, пробег (средний в Израиле ~15 000 км/год), число рук, лизинг/прокат в прошлом (в Израиле это снижает цену), комплектацию, перекраску.
Если дана цена Леви Ицхака — это главный ориентир рынка. Считай ОТ НЕЁ, как сам Леви: за пробег выше нормы обычно минус 1–2% на каждые 10 000 км сверх нормы,
за каждую руку после первой минус 2–4%, лизинг/прокат в прошлом минус 3–8%. Итог редко отличается от базовой цены Леви больше чем на 15–20% —
если твоя оценка отходит дальше, объясни причину в note.
Если есть веб-поиск — проверь реальные объявления и мехироны для этой модели и года (yad2.co.il, carzone, icar, levi-itzhak), не больше 4 запросов.
В конце ответа выведи ТОЛЬКО JSON одной строкой:
{"low": число, "high": число, "mid": число, "note": "2–3 коротких простых предложения по-русски: от чего зависит цена и что проверить при осмотре", "sources": ["домен1", "домен2"]}"""
        val raw = try {
            call(c, SMART, sys, JSONArray().put(JSONObject().put("type", "text").put("text", info)), 4000, webSearch = true)
        } catch (e: AiException) {
            if (e.message?.startsWith("ошибка 400") == true || e.message?.contains("search", true) == true || e.message?.contains("tool") == true)
                call(c, SMART, sys, JSONArray().put(JSONObject().put("type", "text").put("text", info)), 2000, webSearch = false)
            else throw e
        }
        val j = json(raw, "{\"low\"")
        val src = j.optJSONArray("sources")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        return Price(j.optLong("low"), j.optLong("high"), j.optLong("mid"), j.optString("note"), src)
    }

    /** Перевод оставшихся слов с иврита (цвета, марки, редкие значения). */
    fun translate(c: Context, words: List<String>): Map<String, String> {
        if (words.isEmpty()) return emptyMap()
        val sys = """Переведи значения из израильской базы автомобилей с иврита на русский. Марки и модели пиши латиницей, как принято (Hyundai, BMW).
Верни ТОЛЬКО JSON-объект {"иврит": "перевод", ...} без пояснений. Переводы короткие."""
        val raw = call(c, FAST, sys, JSONArray().put(JSONObject().put("type", "text").put("text", JSONArray(words).toString())), 800)
        val j = json(raw)
        return j.keys().asSequence().associateWith { j.getString(it) }
    }

    /** Запасной путь, если ML Kit не нашёл номер: Claude смотрит на фото. */
    fun plateFromPhoto(c: Context, uri: Uri): List<String> {
        val bmp = decodeScaled(c, uri, 1600) ?: throw AiException("не удалось открыть фото")
        val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        val b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        val content = JSONArray()
            .put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", "image/jpeg").put("data", b64)))
            .put(JSONObject().put("type", "text").put("text", "Найди на фото израильский автомобильный номер (7 или 8 цифр). Ответь только цифрами номера без дефисов. Если номеров несколько — каждый с новой строки. Если номера нет — ответь NONE."))
        val raw = call(c, FAST, "Ты читаешь автомобильные номера с фото.", content, 100)
        return raw.lines().map { Plate.clean(it) }.filter { it.length == 7 || it.length == 8 }.distinct()
    }

    /**
     * Вытаскивает JSON-объект из ответа модели. Перебирает все «{», находит парную «}» с учётом строк,
     * чинит переносы строк внутри строк и берёт последний объект, где есть нужный ключ.
     */
    fun json(raw: String, marker: String = "{"): JSONObject {
        val key = Regex("\"(\\w+)\"").find(marker)?.groupValues?.get(1)
        var best: JSONObject? = null
        var i = raw.indexOf('{')
        while (i >= 0) {
            val end = matchBrace(raw, i)
            if (end > i) {
                val obj = parse(raw.substring(i, end + 1))
                if (obj != null && (key == null || obj.has(key))) { best = obj; i = raw.indexOf('{', end + 1); continue }
            }
            i = raw.indexOf('{', i + 1)
        }
        return best ?: throw AiException("ИИ ответил не по формату, попробуй ещё раз")
    }

    private fun matchBrace(s: String, from: Int): Int {
        var depth = 0; var inStr = false; var esc = false
        for (k in from until s.length) {
            val ch = s[k]
            if (inStr) { if (esc) esc = false else if (ch == '\\') esc = true else if (ch == '"') inStr = false; continue }
            when (ch) { '"' -> inStr = true; '{' -> depth++; '}' -> { depth--; if (depth == 0) return k } }
        }
        return -1
    }

    private fun parse(t: String): JSONObject? {
        try { return JSONObject(t) } catch (_: Exception) {}
        // переносы и табы внутри строк → \n, «умные» кавычки вокруг ключей → обычные
        val sb = StringBuilder(); var inStr = false; var esc = false
        for (ch in t) {
            if (inStr) {
                when {
                    esc -> { sb.append(ch); esc = false }
                    ch == '\\' -> { sb.append(ch); esc = true }
                    ch == '"' -> { sb.append(ch); inStr = false }
                    ch == '\n' -> sb.append("\\n")
                    ch == '\r' -> {}
                    ch == '\t' -> sb.append(' ')
                    else -> sb.append(ch)
                }
            } else { if (ch == '"') inStr = true; sb.append(ch) }
        }
        return try { JSONObject(sb.toString()) } catch (_: Exception) { null }
    }

    fun text(t: String) = JSONObject().put("type", "text").put("text", t)

    fun image(c: Context, uri: Uri, maxSide: Int = 1568): JSONObject {
        val bmp = decodeScaled(c, uri, maxSide) ?: throw AiException("не удалось открыть картинку")
        val out = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64")
            .put("media_type", "image/jpeg").put("data", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)))
    }

    /** Opus с веб-поиском; если поиск в аккаунте выключен — без него. */
    fun smartWithSearch(c: Context, system: String, content: JSONArray, maxTokens: Int): String = try {
        call(c, SMART, system, content, maxTokens, webSearch = true)
    } catch (e: AiException) {
        if (e.message?.startsWith("ошибка 400") == true || e.message?.contains("search", true) == true || e.message?.contains("tool") == true)
            call(c, SMART, system, content, maxTokens, webSearch = false)
        else throw e
    }

    fun check(c: Context) {
        call(c, FAST, "Ответь одним словом.", JSONArray().put(JSONObject().put("type", "text").put("text", "ping")), 5)
    }

    fun decodeScaled(c: Context, uri: Uri, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val bmp = c.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val big = maxOf(bmp.width, bmp.height)
        return if (big <= maxSide) bmp else Bitmap.createScaledBitmap(bmp, bmp.width * maxSide / big, bmp.height * maxSide / big, true)
    }

    fun call(c: Context, model: String, system: String, content: JSONArray, maxTokens: Int, webSearch: Boolean = false): String {
        val key = Store.apiKey(c)
        if (key.isEmpty()) throw AiException("нет ключа API — вставь его в «Настройках»")
        val body = JSONObject().put("model", model).put("max_tokens", maxTokens).put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        if (webSearch) body.put("tools", JSONArray().put(JSONObject()
            .put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 4)
            .put("user_location", JSONObject().put("type", "approximate").put("country", "IL"))))
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 15000; readTimeout = 180000; doOutput = true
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
                throw AiException(when {
                    msg.contains("credit balance", true) ->
                        "на ключе Claude API закончились деньги. Пополни баланс: console.anthropic.com → Plans & Billing → Buy credits. Данные Минтранса и Леви Ицхак работают и без этого."
                    code == 529 || msg.contains("overloaded", true) -> "ИИ сейчас перегружен, попробуй через минуту"
                    else -> when (code) {
                    401 -> "неверный ключ API"
                    402, 403 -> "нет доступа или закончился баланс"
                    429 -> "слишком много запросов, попробуй позже"
                    else -> "ошибка $code: $msg"
                    }
                })
            }
            val arr = JSONObject(resp).getJSONArray("content")
            val sb = StringBuilder()
            // с веб-поиском текст приходит кусками между цитатами — склеиваем без разделителей, иначе ломается JSON
            for (i in 0 until arr.length()) arr.getJSONObject(i).let { if (it.optString("type") == "text") sb.append(it.getString("text")) }
            return sb.toString().trim()
        } catch (e: AiException) { throw e
        } catch (e: Exception) { throw AiException("нет связи: ${e.javaClass.simpleName}")
        } finally { conn.disconnect() }
    }
}

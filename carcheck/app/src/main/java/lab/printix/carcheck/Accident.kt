package lab.printix.carcheck

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * ДТП. Открытой базы аварий по номеру в Израиле нет. Источники:
 * 1) отчёт מרכז הסליקה של חברות הביטוח (выплаты страховых за 7 лет; выпускает только владелец, ~12 ₪) — продавец присылает PDF;
 * 2) косвенные признаки из баз Минтранса (перекраска, изменения конструкции);
 * 3) слова продавца в объявлении.
 */
class Claim(val date: String, val type: String, val amount: Long, val note: String)
class AccidentReport(val claims: List<Claim>, val totalLoss: Boolean, val period: String, val summary: String, val time: Long)

object Accidents {
    val version = androidx.compose.runtime.mutableIntStateOf(0)
    const val SLIKA_URL = "https://www.carzone.co.il/slika"

    fun get(c: Context, plate: String): AccidentReport? = try {
        Store.cached(c, "acc_$plate")?.takeIf { it.isNotBlank() }?.let { parse(JSONObject(it)) }
    } catch (e: Exception) { null }

    fun clear(c: Context, plate: String) { Store.putCached(c, "acc_$plate", ""); version.intValue++ }

    private fun parse(j: JSONObject): AccidentReport {
        val a = j.optJSONArray("claims") ?: JSONArray()
        return AccidentReport(
            (0 until a.length()).map { a.getJSONObject(it) }.map { Claim(it.optString("date"), it.optString("type"), it.optLong("amount"), it.optString("note")) },
            j.optBoolean("total_loss"), j.optString("period"), j.optString("summary"), j.optLong("time"))
    }

    /** Сообщение продавцу на иврите — простыми словами. */
    fun requestMessage(plate: String) =
        "היי, אני מתעניין ברכב ${Plate.pretty(plate)}. תוכל בבקשה להוציא דוח היסטוריית תביעות ממרכז הסליקה של חברות הביטוח ולשלוח לי? " +
        "זה עולה 12 ש\"ח ורק בעל הרכב יכול להוציא אותו: $SLIKA_URL . תודה!"

    /** Claude читает отчёт (PDF или фото/скриншот). */
    fun read(c: Context, uri: Uri): Pair<String, AccidentReport> {
        val mime = c.contentResolver.getType(uri) ?: ""
        val block = if (mime.contains("pdf")) {
            val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw AiException("не удалось открыть файл")
            if (bytes.size > 20_000_000) throw AiException("файл слишком большой")
            JSONObject().put("type", "document").put("source", JSONObject().put("type", "base64")
                .put("media_type", "application/pdf").put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)))
        } else Ai.image(c, uri)
        val content = JSONArray().put(block).put(Ai.text("""Это отчёт מרכז הסליקה של חברות הביטוח (история страховых выплат по машине в Израиле) или похожий отчёт о ДТП.
Вытащи все выплаты/тביעות: дата, тип (מקיף = своё каско, צד ג' = третьей стороне, חובה, גניבה, שבר שמשות и т. п. — переведи на русский), сумма в шекелях, примечание.
Отметь, если есть אובדן גמור / אובדן להלכה (полная гибель машины). Период отчёта. Номер машины, если виден.
Стёкла (שמשות) — отдельно, это не авария.
Верни ТОЛЬКО JSON:
{"plate":"цифры или пусто","period":"например 2019–2026","total_loss":true/false,
"claims":[{"date":"ММ.ГГГГ","type":"по-русски","amount":число или 0,"note":"коротко по-русски"}],
"summary":"1–2 простых предложения по-русски: насколько серьёзны аварии и что проверить на осмотре"}"""))
        val j = Ai.json(Ai.call(c, Ai.FAST, "Ты аккуратно читаешь страховые отчёты на иврите. Не выдумывай.", content, 1500), "{\"plate\"")
        j.put("time", System.currentTimeMillis())
        return Plate.clean(j.optString("plate")) to parse(j)
    }

    fun save(c: Context, plate: String, r: AccidentReport) {
        val a = JSONArray(); r.claims.forEach { a.put(JSONObject().put("date", it.date).put("type", it.type).put("amount", it.amount).put("note", it.note)) }
        Store.putCached(c, "acc_$plate", JSONObject().put("claims", a).put("total_loss", r.totalLoss).put("period", r.period)
            .put("summary", r.summary).put("time", r.time).toString())
        version.intValue++
    }

    /** Аварии без стёкол. */
    fun serious(r: AccidentReport) = r.claims.filter { !it.type.contains("стекл", true) && !it.type.contains("שמש") }

    /** Косвенные признаки ДТП из открытых баз. */
    fun signals(r: Gov.Report): List<String> = buildList {
        r.history?.let { h ->
            if (h.optInt("shnui_zeva_ind") == 1) add("Цвет меняли — часто после ремонта кузова")
            if (h.optInt("shinui_mivne_ind") == 1) add("Были изменения в конструкции")
        }
        if (r.status == "cancelled") add("Машина снята с дороги окончательно — бывает после тотальной аварии")
    }
}

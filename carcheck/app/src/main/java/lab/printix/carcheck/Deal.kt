package lab.printix.carcheck

import android.content.Context
import android.content.Intent
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

// ======================= сохранённая проверка объявления (для торга и сравнения) =======================

object SavedListing {
    fun save(c: Context, plate: String, price: Long, mism: List<Mismatch>, claims: String, photo: String = "") {
        val a = JSONArray(); mism.forEach { a.put(JSONObject().put("l", it.level).put("t", it.text)) }
        Store.putCached(c, "lst_$plate", JSONObject().put("price", price).put("m", a).put("claims", claims).put("photo", photo).toString())
    }
    fun photo(c: Context, plate: String): String = get(c, plate)?.optString("photo") ?: ""
    fun price(c: Context, plate: String): Long = get(c, plate)?.optLong("price") ?: 0
    fun mismatches(c: Context, plate: String): List<Mismatch> {
        val a = get(c, plate)?.optJSONArray("m") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Mismatch(it.optInt("l"), it.optString("t")) }
    }
    private fun get(c: Context, plate: String) = try { Store.cached(c, "lst_$plate")?.takeIf { it.isNotBlank() }?.let { JSONObject(it) } } catch (e: Exception) { null }
}

// ======================= 1. Помощник для торга =======================

class Haggle(val offer: Long, val target: Long, val walkAway: Long, val args: List<String>, val tips: String, val messageHe: String, val messageRu: String)

object Negotiate {
    fun load(c: Context, r: Gov.Report, asking: Long): Haggle {
        val car = r.car ?: throw AiException("нет данных о машине")
        val est = Store.find(c, r.plate)
        val flags = Facts.flags(c, r).filter { it.level > 0 }.map { it.text }
        val mism = SavedListing.mismatches(c, r.plate).filter { it.level > 0 }.map { it.text }
        val issues = ModelIssues.cached(c, r)
        val info = buildString {
            appendLine("Машина: ${Facts.title(c, r)}, ${Facts.s(car, "ramat_gimur")}, пробег на тесте ${Facts.km(r) ?: "?"} км, рук ${r.owners.size}")
            appendLine("Продавец просит: ${if (asking > 0) "${asking.sp()} ₪" else "неизвестно"}")
            appendLine("Мехирон Леви Ицхака: ${Levi.get(c, r.plate)?.let { "${it.price.sp()} ₪ (${it.note})" } ?: "нет"} — если есть, это главный ориентир для торга в Израиле")
            appendLine("Оценка рынка: ${est?.takeIf { it.priceMid > 0 }?.let { "${it.priceLow.sp()}–${it.priceHigh.sp()} ₪, середина ${it.priceMid.sp()}" } ?: "нет"}")
            appendLine("Отчёт страховых о ДТП: ${Accidents.get(c, r.plate)?.let { a -> (if (a.totalLoss) "ПОЛНАЯ ГИБЕЛЬ; " else "") + Accidents.serious(a).joinToString("; ") { "${it.date} ${it.type} ${it.amount} ₪" }.ifEmpty { "аварий нет" } } ?: "не запрашивали"}")
            appendLine("Флаги из баз: ${flags.joinToString("; ").ifEmpty { "нет" }}")
            appendLine("Расхождения с объявлением: ${mism.joinToString("; ").ifEmpty { "нет / не проверяли" }}")
            appendLine("Типичные болячки модели: ${issues?.issues?.filter { it.severity >= 1 }?.joinToString("; ") { it.title }?.ifEmpty { null } ?: "не загружены"}")
            val next = issues?.issues?.firstOrNull { it.severity == 2 }
            if (next != null) appendLine("Самая серьёзная: ${next.title} — ${next.detail}")
        }
        val sys = """Ты помогаешь покупателю подержанной машины в Израиле торговаться честно и уверенно.
По данным ниже: предложи стартовое предложение, целевую цену и цену, выше которой лучше уйти. Аргументы — только реальные факты из данных (не выдумывай дефекты).
Сообщение продавцу — на иврите, ПРОСТЫМИ короткими словами, вежливо, как пишут в WhatsApp обычные люди, 2–4 предложения, с конкретной суммой (стартовое предложение). Без канцелярита.
Верни ТОЛЬКО JSON:
{"offer":число,"target":число,"walk_away":число,"args":["аргумент по-русски", ...3–6],"tips":"1–2 совета по-русски, как вести торг с этим продавцом","message_he":"текст на иврите","message_ru":"перевод сообщения на русский"}"""
        val j = Ai.json(Ai.call(c, Ai.SMART, sys, JSONArray().put(Ai.text(info)), 2000), "{\"offer\"")
        val a = j.optJSONArray("args") ?: JSONArray()
        val h = Haggle(j.optLong("offer"), j.optLong("target"), j.optLong("walk_away"), (0 until a.length()).map { a.getString(it) },
            j.optString("tips"), j.optString("message_he"), j.optString("message_ru"))
        Store.putCached(c, "hg_${r.plate}", j.toString())
        return h
    }

    fun cached(c: Context, plate: String): Haggle? = try {
        Store.cached(c, "hg_$plate")?.takeIf { it.isNotBlank() }?.let { s ->
            val j = JSONObject(s); val a = j.optJSONArray("args") ?: JSONArray()
            Haggle(j.optLong("offer"), j.optLong("target"), j.optLong("walk_away"), (0 until a.length()).map { a.getString(it) },
                j.optString("tips"), j.optString("message_he"), j.optString("message_ru"))
        }
    } catch (e: Exception) { null }

    /** Отправить текст в WhatsApp (выбираешь чат сам); если WhatsApp нет — обычное «Поделиться». */
    fun toWhatsApp(c: Context, text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { c.startActivity(Intent(i).setPackage("com.whatsapp")) }
        catch (e: Exception) {
            try { c.startActivity(Intent.createChooser(i, "Отправить").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            catch (e2: Exception) { Toast.makeText(c, "Не удалось открыть WhatsApp", Toast.LENGTH_SHORT).show() }
        }
    }
}

// ======================= 2. Сравнение машин =======================

class Verdict(val best: String, val text: String, val perCar: Map<String, String>)

object Compare {
    fun verdict(c: Context, reports: List<Gov.Report>): Verdict {
        val info = reports.joinToString("\n\n") { r -> summary(c, r) }
        val sys = """Ты помогаешь выбрать одну из нескольких подержанных машин в Израиле. Покупатель — бывший гарантийный инженер Hyundai/KIA, бюджет около 150 000 ₪.
Сравни по деньгам (цена против оценки, расходы в месяц), риску (флаги, расхождения, болячки), пробегу и рукам. Будь конкретным.
Верни ТОЛЬКО JSON:
{"best":"номер лучшей машины цифрами","text":"3–5 простых предложений по-русски: какую брать и почему, чем рискуешь с остальными","per_car":{"номер":"одна строка: главный плюс и главный минус"}}"""
        val j = Ai.json(Ai.call(c, Ai.SMART, sys, JSONArray().put(Ai.text(info)), 1500), "{\"best\"")
        val pc = j.optJSONObject("per_car") ?: JSONObject()
        return Verdict(Plate.clean(j.optString("best")), j.optString("text"), pc.keys().asSequence().associate { Plate.clean(it) to pc.getString(it) })
    }

    fun summary(c: Context, r: Gov.Report): String {
        val car = r.car ?: return "Номер ${r.plate}: нет в базе"
        val est = Store.find(c, r.plate)
        val cost = OwnCost.cached(c, r)
        val iss = ModelIssues.cached(c, r)
        return buildString {
            appendLine("Номер ${r.plate}: ${Facts.title(c, r)}, ${Facts.s(car, "ramat_gimur")}")
            appendLine("Пробег ${Facts.km(r) ?: "?"} км, рук ${r.owners.size}, владения: ${r.owners.joinToString(",") { it.second }}")
            appendLine("Просят: ${SavedListing.price(c, r.plate).takeIf { it > 0 }?.sp() ?: "?"} ₪, Леви Ицхак: ${Levi.get(c, r.plate)?.price?.sp() ?: "?"} ₪, оценка ИИ: ${est?.priceMid?.takeIf { it > 0 }?.sp() ?: "?"} ₪")
            appendLine("Расходы в месяц: ${cost?.total?.sp() ?: "?"} ₪")
            appendLine("Флаги: ${Facts.flags(c, r).filter { it.level > 0 }.joinToString("; ") { it.text }.ifEmpty { "нет" }}")
            appendLine("Расхождения с объявлением: ${SavedListing.mismatches(c, r.plate).filter { it.level > 0 }.joinToString("; ") { it.text }.ifEmpty { "нет/не проверяли" }}")
            appendLine("ДТП (отчёт страховых): ${Accidents.get(c, r.plate)?.let { a -> (if (a.totalLoss) "полная гибель; " else "") + "аварий ${Accidents.serious(a).size}, сумма ${Accidents.serious(a).sumOf { it.amount }} ₪" } ?: "не запрашивали"}")
            appendLine("Болячки: ${iss?.summary ?: "не загружены"}")
        }
    }
}

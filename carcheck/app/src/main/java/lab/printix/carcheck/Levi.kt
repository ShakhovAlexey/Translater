package lab.printix.carcheck

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * Мехирон Леви Ицхака. Открытого API нет — цена берётся из их официального приложения:
 * открываем его с номером в буфере, человек делится скриншотом результата, Claude читает цену.
 */
class LeviPrice(val price: Long, val base: Long, val note: String, val time: Long)

object Levi {
    /** Счётчик изменений — чтобы карточка перерисовалась после сохранения цены. */
    val version = androidx.compose.runtime.mutableIntStateOf(0)
    fun get(c: Context, plate: String): LeviPrice? = try {
        Store.cached(c, "levi_$plate")?.takeIf { it.isNotBlank() }?.let { JSONObject(it) }?.let {
            LeviPrice(it.optLong("price"), it.optLong("base"), it.optString("note"), it.optLong("time"))
        }?.takeIf { it.price > 0 }
    } catch (e: Exception) { null }

    fun save(c: Context, plate: String, price: Long, base: Long = 0, note: String = "") {
        Store.putCached(c, "levi_$plate", JSONObject().put("price", price).put("base", base).put("note", note)
            .put("time", System.currentTimeMillis()).toString())
        version.intValue++
    }

    fun clear(c: Context, plate: String) { Store.putCached(c, "levi_$plate", ""); version.intValue++ }

    /** Опорная цена машины: Леви Ицхак, если есть, иначе оценка ИИ. */
    fun reference(c: Context, plate: String, ai: Ai.Price?): Pair<Long, String>? {
        get(c, plate)?.let { return it.price to "Леви Ицхак" }
        val mid = ai?.mid ?: Store.find(c, plate)?.priceMid ?: 0
        return if (mid > 0) mid to "оценка ИИ" else null
    }

    /** Пакет установленного приложения Леви Ицхака (ищем по названию). */
    fun pkg(c: Context): String? {
        val pm = c.packageManager
        val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launch, PackageManager.MATCH_ALL).firstOrNull {
            val label = it.loadLabel(pm).toString()
            label.contains("לוי יצחק") || label.contains("Levi", true) || label.contains("Леви") || label.contains("Livex", true)
        }?.activityInfo?.packageName
    }

    /** Автоматически: задание для LeviService и запуск их приложения. */
    fun auto(c: Context, plate: String, km: Int = 0, hands: Int = 0, types: List<String> = emptyList()): String? {
        val p = pkg(c) ?: return "Приложение Леви Ицхака не найдено"
        if (!LeviService.enabled(c)) return "Сначала включи автоматизацию"
        // включена в настройках, но служба не запущена (Xiaomi гасит её после обновления приложения)
        if (LeviService.instance == null) {
            try { c.startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            return "Автоматизация не запущена. В «Спец. возможностях» выключи «Машина по номеру» и включи снова"
        }
        LeviJob.current?.let { if (it.plate == plate && System.currentTimeMillis() - it.started < 10_000) return null }
        LeviJob.current = LeviJob.Job(plate, p, km, hands, types)
        LeviJob.status.value = "Узнаю цену в Леви Ицхаке…"
        copy(c, plate)
        val i = c.packageManager.getLaunchIntentForPackage(p) ?: return "Не удалось открыть приложение"
        LeviService.instance?.showCoverNow(plate) // заставка до того, как появится Леви Ицхак
        c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return null
    }

    /** Цена из текста экрана их приложения (собирает LeviService). */
    fun readText(c: Context, screen: String, plate: String): JSONObject {
        val content = JSONArray().put(Ai.text("""Это текст с экрана приложения мехирона Леви Ицхака (מחירון לוי יצחק) после поиска машины с номером $plate.
Найди базовую цену мехирона (מחיר מחירון / מחיר בסיס) и цену с учётом пробега, рук и т. п. (מחיר מתואם / מחיר סופי / שווי).
Если на экране другая машина или цены нет — price = 0. Рекламу и кредитные предложения игнорируй.
Верни ТОЛЬКО JSON: {"plate":"цифры номера на экране или пусто","car":"марка модель год","base":число,"price":число,"note":"что учтено, коротко по-русски"}

ЭКРАН:
${screen.take(6000)}"""))
        val j = Ai.json(Ai.call(c, Ai.FAST, "Ты точно читаешь цифры. Не выдумывай: нет числа — 0.", content, 400), "{\"plate\"")
        if (j.optLong("price") <= 0 && j.optLong("base") > 0) j.put("price", j.optLong("base"))
        if (j.optLong("price") <= 0) throw AiException("нет цены на экране")
        return j
    }

    /** Открыть приложение Леви Ицхака (ищем по названию среди установленных), иначе — Google Play. */
    fun open(c: Context, plate: String) {
        copy(c, plate)
        val pm = c.packageManager
        val i = pkg(c)?.let { pm.getLaunchIntentForPackage(it) }
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=" + Uri.encode("מחירון רכב לוי יצחק")))
        try { c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: Exception) { openUrl(c, "https://play.google.com/store/search?q=" + Uri.encode("מחירון לוי יצחק") + "&c=apps") }
    }

    /** Claude (Haiku) читает скриншот мехирона. */
    fun read(c: Context, uri: Uri): JSONObject {
        val content = JSONArray().put(Ai.image(c, uri)).put(Ai.text("""Это скриншот мехирона Леви Ицхака (מחירון לוי יצחק) для машины в Израиле.
Найди: номер машины (если виден), марку/модель/год, базовую цену мехирона (מחיר מחירון / מחיר בסיס)
и цену с учётом пробега, рук и т. п. (מחיר מתואם / מחיר סופי / שווי הרכב). Если цена одна — это price, base = 0.
Верни ТОЛЬКО JSON: {"plate":"цифры или пусто","car":"марка модель год латиницей","base":число,"price":число,"note":"что учтено, коротко по-русски"}"""))
        val j = Ai.json(Ai.call(c, Ai.FAST, "Ты точно читаешь цифры со скриншотов. Не выдумывай: нет числа — 0.", content, 400), "{\"plate\"")
        if (j.optLong("price") <= 0 && j.optLong("base") > 0) j.put("price", j.optLong("base"))
        if (j.optLong("price") <= 0) throw AiException("на скриншоте не нашёл цену — пришли экран с результатом мехирона")
        return j
    }
}

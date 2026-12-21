package lab.printix.carcheck

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Фото машины по приоритету: своё фото (снимал номер) → фото из объявления → фото модели из Википедии.
 * Всё кэшируется в памяти телефона.
 */
object Photos {
    private fun dir(c: Context) = File(c.filesDir, "carphotos").apply { mkdirs() }
    private fun own(c: Context, plate: String) = File(dir(c), "own_$plate.jpg")
    private fun ad(c: Context, plate: String) = File(dir(c), "ad_$plate.jpg")

    /** Файл фото, уже найденный для этого номера (для миниатюр в истории). */
    fun known(c: Context, plate: String): File? {
        own(c, plate).takeIf { it.exists() }?.let { return it }
        ad(c, plate).takeIf { it.exists() }?.let { return it }
        return Store.cached(c, "ph4_$plate")?.let { File(it) }?.takeIf { it.exists() }
    }

    /** Сохранить снимок с номером как фото машины (в фоне, с поворотом по EXIF). */
    fun saveOwn(c: Context, uri: Uri, plate: String) { Thread { saveOwnNow(c, uri, plate) }.start() }

    /** То же, но сразу (вызывать не в главном потоке). */
    fun saveOwnNow(c: Context, uri: Uri, plate: String): File? {
            try {
                val bmp = Ai.decodeScaled(c, uri, 1280) ?: return null
                val rot = c.contentResolver.openInputStream(uri)?.use {
                    when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                        ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f
                    }
                } ?: 0f
                val out = if (rot == 0f) bmp else Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot) }, true)
                own(c, plate).outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                return own(c, plate)
            } catch (_: Exception) { return null }
    }

    suspend fun get(c: Context, r: Gov.Report): File? = withContext(Dispatchers.IO) {
        known(c, r.plate)?.let { return@withContext it }
        // фото из проверенного объявления
        SavedListing.photo(c, r.plate).takeIf { it.isNotBlank() }?.let { url ->
            if (download(url, ad(c, r.plate))) return@withContext ad(c, r.plate)
        }
        // фото модели из Википедии / Commons
        val car = r.car ?: return@withContext null
        val year = car.optInt("shnat_yitzur")
        val make = Facts.make(c, r).takeIf { it.isNotBlank() && !Ru.hasHebrew(it) }
            ?: Israel.cached(c)?.let { Israel.model(it, r)?.brand } ?: return@withContext null
        val rawName = Facts.s(car, "kinuy_mishari").uppercase()
        val noise = setOf("HSD", "HB", "TS", "HYBRID", "PHEV", "HEV", "EV", "SW", "SEDAN", "5D", "4D", "3D", "AUTO", "SPORT", "PLUS", "FL")
        val words = rawName.split(' ', '-').filter { it.isNotBlank() && it !in noise && it != make.uppercase() && !Regex("""\d\.\d+""").matches(it) }
        if (words.isEmpty()) return@withContext null
        fun nice(w: String) = when {
            Regex("""[A-Z]\d{1,3}""").matches(w) -> w.lowercase()                       // I10 → i10
            w.length <= 3 && w.any(Char::isDigit) -> w                                      // CX5, 3
            else -> w.lowercase().replaceFirstChar { it.uppercase() }
        }
        val two = words.take(2).joinToString(" ") { nice(it) }; val one = nice(words[0])
        val w0 = words[0]
        val split = w0.replace(Regex("(?<=\\d)(?=[A-Z])|(?<=[A-Z])(?=\\d)"), " ")             // 296GTS → 296 GTS
        val head = Regex("^(\\d+|[A-Z]+)").find(w0)?.value ?: w0                                  // 296GTS → 296
        val titles = linkedSetOf("$make $two", "$make $one", "$make ${words.take(2).joinToString("") { nice(it) }}",
            "$make $w0", "$make $split", "$make ${w0.replace(Regex("([A-Z]+)(\\d+)"), "$1-$2")}", "$make $head")
        val key = "${make}_${two}_$year".replace(Regex("[^A-Za-z0-9_]"), "_")
        // старые версии поиска фото (mdl3/4/5) могли подобрать не то поколение — удаляем один раз
        dir(c).listFiles()?.filter { it.name.startsWith("mdl") && !it.name.startsWith("mdl6_") && !it.name.startsWith("mdlx6_") }?.forEach { it.delete() }
        val exact = File(dir(c), "mdl6_$key.jpg"); val approx = File(dir(c), "mdlx6_$key.jpg")
        val none = File(dir(c), "mdl6_$key.none")
        if (none.exists() && System.currentTimeMillis() - none.lastModified() > 3L * 24 * 3600 * 1000) none.delete()
        if (!exact.exists() && !approx.exists() && !none.exists()) {
            var fallback: String? = null; var found: String? = null
            try {
                for (t in titles) {
                    val (gen, top) = articleImage(t, year) ?: continue
                    if (gen != null) { found = gen; break }
                    if (fallback == null) fallback = top
                }
                if (found == null && fallback == null) wikiSearch("$make ${words.take(2).joinToString(" ")}", make)?.let { t ->
                    articleImage(t, year)?.let { (gen, top) -> found = gen; fallback = top }
                }
                if (found == null) found = commonsImage(make, two, year) ?: if (two != one) commonsImage(make, one, year) else null
            } catch (_: Exception) { return@withContext null }   // нет сети — попробуем в другой раз
            when {
                found != null -> if (!download(found, exact)) return@withContext null
                fallback != null -> if (!download(fallback, approx)) return@withContext null
                else -> none.writeText("")
            }
        }
        val f = if (exact.exists()) exact else if (approx.exists()) approx else null
        f?.also { Store.putCached(c, "ph4_${r.plate}", it.absolutePath) }
    }

    /** Поиск статьи Википедии, если точное название не подошло: первый результат, где есть марка. */
    private fun wikiSearch(q: String, make: String): String? {
        val d = JSONObject(http("https://en.wikipedia.org/w/api.php?action=query&format=json&list=search&srlimit=3&srsearch=" + URLEncoder.encode(q, "UTF-8")))
        val a = d.optJSONObject("query")?.optJSONArray("search") ?: return null
        return (0 until a.length()).map { a.getJSONObject(it).optString("title") }
            .firstOrNull { it.contains(make, ignoreCase = true) && !it.contains("list", true) }
    }

    /** Фото модели не того поколения (общее фото статьи) — показываем с пометкой. */
    fun isApprox(f: File?) = f?.name?.startsWith("mdlx") == true

    /**
     * Статья Википедии о модели. Возвращает (фото нужного поколения или null, общее фото статьи или null);
     * null — статьи нет. Нужное поколение: блок «Infobox automobile» с годами выпуска, куда попадает год машины,
     * или фото в тексте статьи, в имени файла которого есть год рядом с годом машины.
     */
    private fun wikitext(title: String): String? {
        val d = JSONObject(http("https://en.wikipedia.org/w/api.php?action=query&format=json&redirects=1&prop=revisions&rvprop=content&rvslots=main&titles=" +
            URLEncoder.encode(title, "UTF-8")))
        val pages = d.optJSONObject("query")?.optJSONObject("pages") ?: return null
        val page = pages.optJSONObject(pages.keys().next()) ?: return null
        if (page.has("missing")) return null
        return page.optJSONArray("revisions")?.optJSONObject(0)?.optJSONObject("slots")?.optJSONObject("main")?.optString("*")
    }

    private class Gen(val lo: Int, val hi: Int, val file: String)
    private val imgRe = Regex("""\|\s*image\s*=\s*(?:\[\[)?(?:File:|Image:)?([^\n|\]]+\.(?:jpe?g|png|webp))""", RegexOption.IGNORE_CASE)

    /** Блоки «Infobox automobile»: годы выпуска и фото каждого. */
    private fun gensOf(text: String): List<Gen> {
        val now = java.time.LocalDate.now().year
        return text.split(Regex("""\{\{\s*Infobox automobile""", RegexOption.IGNORE_CASE)).drop(1).mapNotNull { raw ->
            val blk = raw.take(4000)
            val img = imgRe.find(blk)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val prod = Regex("""\|\s*production\s*=\s*([^\n]+)""").find(blk)?.groupValues?.get(1)
                ?: Regex("""\|\s*model_years\s*=\s*([^\n]+)""").find(blk)?.groupValues?.get(1) ?: return@mapNotNull Gen(0, 0, img)
            val yrs = Regex("""(19\d\d|20\d\d)""").findAll(prod).map { it.value.toInt() }.toList()
            if (yrs.isEmpty()) Gen(0, 0, img) else Gen(yrs.min(), if (prod.contains("present", true)) now + 1 else yrs.max(), img)
        }
    }

    /**
     * Статья Википедии о модели. Возвращает (фото нужного поколения или null, общее фото статьи или null);
     * null — статьи нет. Нужное поколение ищем так:
     *  1) блок «Infobox automobile» в самой статье, куда попадает год машины;
     *  2) отдельные статьи поколений по ссылкам «Main article» (например, «Nissan Sentra (B17)»);
     *  3) фото в тексте статьи, имя файла которого НАЧИНАЕТСЯ с года рядом с годом машины («2017 Nissan Sentra …»).
     */
    private fun articleImage(title: String, year: Int): Pair<String?, String?>? {
        if (year < 1990) return null
        val text = wikitext(title) ?: return null
        val gens = gensOf(text)
        val top = gens.firstOrNull()?.file
        fun pick(list: List<Gen>, single: Boolean) =
            list.filter { year in it.lo..it.hi && (single || list.size > 1 || it.hi - it.lo <= 12) }.maxByOrNull { it.lo }?.file
        var gen = pick(gens, false)
        if (gen == null) {
            val subs = Regex("""\{\{\s*(?:Main|Main article|Further)\s*\|([^}]+)\}\}""", RegexOption.IGNORE_CASE).findAll(text)
                .flatMap { m -> m.groupValues[1].split('|').map { it.trim() } }
                .filter { it.isNotBlank() && !it.contains('=') && it != title }
                .distinct().take(10).toList()
            val found = subs.mapNotNull { t -> try { wikitext(t) } catch (e: Exception) { null } }
                .flatMap { gensOf(it).take(1) }
            gen = pick(found, true)
        }
        val bad = listOf("interior", "dashboard", "engine", "badge", "logo", "wheel", "rear", "seat", "trunk", "detail", "cockpit", "motor", "inside")
        val inText = gen ?: Regex("""\[\[(?:File|Image):([^|\]]+\.(?:jpe?g|png|webp))""", RegexOption.IGNORE_CASE).findAll(text)
            .map { it.groupValues[1].trim() }
            .mapNotNull { f -> Regex("""^(19\d\d|20\d\d)[ _-]""").find(f)?.groupValues?.get(1)?.toInt()?.let { y -> f to y } }
            .filter { (f, y) -> y in year - 2..year + 1 && bad.none { f.lowercase().contains(it) } }
            .minByOrNull { (_, y) -> kotlin.math.abs(y - year) }?.first
        return (inText?.let { thumb(it) }) to (top?.let { thumb(it) })
    }

    private fun thumb(file: String): String? {
        val ii = JSONObject(http("https://en.wikipedia.org/w/api.php?action=query&format=json&prop=imageinfo&iiprop=url&iiurlwidth=800&titles=" +
            URLEncoder.encode("File:$file", "UTF-8")))
        val ip = ii.optJSONObject("query")?.optJSONObject("pages") ?: return null
        return ip.optJSONObject(ip.keys().next())?.optJSONArray("imageinfo")?.optJSONObject(0)?.optString("thumburl")?.takeIf { it.isNotBlank() }
    }

    /**
     * Фото нужного поколения: ищем в Wikimedia Commons файлы с годом в названии
     * («2016 Hyundai Elantra … .jpg»), пробуем год, год+1, год−1. Не нашли — лучше без фото, чем чужое поколение.
     */
    private fun commonsImage(make: String, model: String, year: Int): String? {
        if (year < 1990) return null
        val first = model.split(' ').first().lowercase()
        if (make.isBlank()) return null
        val makeL = make.lowercase().split(' ').first()
        val bad = listOf("interior", "dashboard", "engine", "badge", "logo", "wheel", "rear", "seat", "trunk", "detail", "cockpit", "motor")
        for (y in listOf(year, year + 1, year - 1)) {
            val q = URLEncoder.encode("$y $make $model", "UTF-8")
            val u = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=20" +
                "&gsrsearch=$q&prop=imageinfo&iiprop=url&iiurlwidth=800"
            val pages = JSONObject(http(u)).optJSONObject("query")?.optJSONObject("pages") ?: continue
            val list = pages.keys().asSequence().map { pages.getJSONObject(it) }.sortedBy { it.optInt("index", 99) }.toList()
            val hit = list.firstOrNull { p ->
                val t = p.optString("title").lowercase()
                Regex("^file:$y[ _-]").containsMatchIn(t) && t.contains(first) && t.contains(makeL) &&
                    (t.endsWith(".jpg") || t.endsWith(".jpeg")) && bad.none { t.contains(it) }
            } ?: continue
            hit.optJSONArray("imageinfo")?.optJSONObject(0)?.optString("thumburl")?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun http(u: String): String {
        val conn = (URL(u).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 20000
            setRequestProperty("User-Agent", "CarCheck/1.0 (personal Android app)")
        }
        try { return conn.inputStream.bufferedReader().use { it.readText() } } finally { conn.disconnect() }
    }

    private fun download(u: String, to: File): Boolean = try {
        val conn = (URL(u).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 30000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "CarCheck/1.0 (personal Android app)")
        }
        val bytes = conn.inputStream.use { it.readBytes() }; conn.disconnect()
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth > 50) { to.writeBytes(bytes); true } else false
    } catch (_: Exception) { false }

    fun decode(f: File, maxSide: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, o)
        var s = 1; while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= maxSide) s *= 2
        return BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
    }
}

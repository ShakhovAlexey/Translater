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
        return Store.cached(c, "ph3_$plate")?.let { File(it) }?.takeIf { it.exists() }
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
        // фото модели из Википедии
        val car = r.car ?: return@withContext null
        val make = Facts.make(c, r).takeIf { !Ru.hasHebrew(it) } ?: ""
        val noise = setOf("HSD", "HB", "TS", "HYBRID", "PHEV", "HEV", "EV", "SW", "SEDAN", "5D", "4D", "3D", "AUTO", "SPORT", "PLUS")
        val model = Facts.s(car, "kinuy_mishari").split(' ', '-').filter { it.isNotBlank() && it.uppercase() !in noise }.take(2)
            .joinToString(" ") { w -> if (w.length <= 3 && w.any(Char::isDigit)) w else w.lowercase().replaceFirstChar { it.uppercase() } }
        if (model.isBlank()) return@withContext null
        val key = "${make}_${model}_${car.optInt("shnat_yitzur")}".replace(Regex("[^A-Za-z0-9_]"), "_")
        val f = File(dir(c), "mdl3_$key.jpg")
        val none = File(dir(c), "mdl3_$key.none")
        if (!f.exists() && !none.exists()) {
            val url = try { generationImage(make, model, car.optInt("shnat_yitzur")) ?: commonsImage(make, model, car.optInt("shnat_yitzur")) }
                      catch (_: Exception) { return@withContext null } // нет сети — попробуем в другой раз
            if (url == null) none.writeText("") else if (!download(url, f)) return@withContext null
        }
        if (f.exists()) { Store.putCached(c, "ph3_${r.plate}", f.absolutePath); f } else null
    }

    /**
     * Фото нужного поколения из статьи Википедии о модели: у каждого поколения свой блок
     * «Infobox automobile» с фото и годами выпуска. Берём самое новое поколение, которое уже выпускалось в год машины.
     */
    private fun generationImage(make: String, model: String, year: Int): String? {
        if (year < 1990 || make.isBlank()) return null
        val title = URLEncoder.encode("$make $model", "UTF-8")
        val d = JSONObject(http("https://en.wikipedia.org/w/api.php?action=query&format=json&redirects=1&prop=revisions&rvprop=content&rvslots=main&titles=$title"))
        val pages = d.optJSONObject("query")?.optJSONObject("pages") ?: return null
        val page = pages.optJSONObject(pages.keys().next()) ?: return null
        val text = page.optJSONArray("revisions")?.optJSONObject(0)?.optJSONObject("slots")?.optJSONObject("main")?.optString("*") ?: return null
        val now = java.time.LocalDate.now().year
        data class Gen(val lo: Int, val hi: Int, val file: String)
        val gens = text.split(Regex("""\{\{\s*Infobox automobile""", RegexOption.IGNORE_CASE)).drop(1).mapNotNull { raw ->
            val blk = raw.take(4000)
            val img = Regex("""\|\s*image\s*=\s*(?:\[\[)?(?:File:|Image:)?([^\n|\]]+\.(?:jpe?g|png))""", RegexOption.IGNORE_CASE).find(blk)?.groupValues?.get(1)?.trim() ?: return@mapNotNull null
            val prod = Regex("""\|\s*production\s*=\s*([^\n]+)""").find(blk)?.groupValues?.get(1)
                ?: Regex("""\|\s*model_years\s*=\s*([^\n]+)""").find(blk)?.groupValues?.get(1) ?: return@mapNotNull null
            val yrs = Regex("""(19\d\d|20\d\d)""").findAll(prod).map { it.value.toInt() }.toList()
            if (yrs.isEmpty()) return@mapNotNull null
            val hi = if (prod.contains("present", true)) now + 1 else yrs.max()
            Gen(yrs.min(), hi, img)
        }
        val gen = gens.filter { year in it.lo..it.hi }.maxByOrNull { it.lo } ?: return null
        val ii = JSONObject(http("https://en.wikipedia.org/w/api.php?action=query&format=json&prop=imageinfo&iiprop=url&iiurlwidth=800&titles=" +
            URLEncoder.encode("File:" + gen.file, "UTF-8")))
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
                t.contains("$y") && t.contains(first) && t.contains(makeL) &&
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

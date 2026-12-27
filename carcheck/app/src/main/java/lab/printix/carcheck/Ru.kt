package lab.printix.carcheck

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Перевод значений из баз с иврита. Чего нет в словаре — переводит Claude (Haiku) и запоминает. */
object Ru {
    private val words = mapOf(
        // владение
        "פרטי" to "частная", "סוחר" to "у дилера/перекупщика", "החכר" to "лизинг", "ליסינג" to "лизинг",
        "השכרה" to "прокат", "חברה" to "компания", "ממשלתי" to "государственная", "מדינת ישראל" to "государство",
        "ביס לנהיגה" to "автошкола", "בית ספר לנהיגה" to "автошкола", "סיור ותיור" to "экскурсии/туризм",
        "דפלומטי" to "дипломатическая", "יבוא אישי-משומש" to "личный импорт (б/у)", "יבוא אישי-חדש" to "личный импорт (новая)",
        "מונית" to "такси", "ציבורי" to "общественный транспорт",
        // узлы в отзывных кампаниях (все 9 категорий базы)
        "אחר" to "другое", "היגוי ומתלים" to "руль и подвеска", "אביזרים" to "аксессуары", "מרכב ושילדה" to "кузов и рама",
        "חשמל אליקטרוניקה ומיזוג" to "электрика, электроника и кондиционер", "מנוע ומערכותיו" to "двигатель",
        "חגורות בטיחות" to "ремни безопасности", "בלמים" to "тормоза", "כריות אוויר" to "подушки безопасности",
        // топливо
        "בנזין" to "бензин", "דיזל" to "дизель", "סולר" to "дизель", "חשמל" to "электро",
        "חשמל/בנזין" to "гибрид (бензин)", "חשמל/דיזל" to "гибрид (дизель)", "גפמ\"" to "газ (LPG)", "גפ\"מ" to "газ (LPG)",
        "היברידי" to "гибрид",
        // кузов
        "סדאן" to "седан", "פנאי-שטח" to "кроссовер / SUV", "קופה" to "купе", "קבריולט" to "кабриолет",
        "הצ'בק" to "хэтчбек", "האצ'בק" to "хэтчбек", "קומבי" to "комби", "סטיישן" to "универсал", "MPV" to "минивэн",
        "מיניוואן" to "минивэн", "טנדר" to "пикап", "מסחרי" to "коммерческий",
        // коробка, привод и прочее
        "אין וו גרירה" to "нет", "וו גרירה" to "есть", "לא ידוע" to "неизвестно", "לא ידוע קוד" to "неизвестно",
        "הנעה רגילה" to "обычный", "אירופאית" to "европейская", "לוכד חלקיקים" to "сажевый фильтр",
        // страны
        "יפן" to "Япония", "קוריאה" to "Корея", "ד. קוריאה" to "Корея", "ד. קורי" to "Корея", "גרמניה" to "Германия", "צ'כיה" to "Чехия", "סלובקיה" to "Словакия",
        "סין" to "Китай", "צרפת" to "Франция", "ספרד" to "Испания", "איטליה" to "Италия", "טורקיה" to "Турция",
        "ארה\"ב" to "США", "אנגליה" to "Англия", "בריטניה" to "Великобритания", "שוודיה" to "Швеция", "הודו" to "Индия",
        "רומניה" to "Румыния", "הונגריה" to "Венгрия", "פולין" to "Польша", "תאילנד" to "Таиланд", "בלגיה" to "Бельгия",
        "מקסיקו" to "Мексика", "ברזיל" to "Бразилия", "אוסטריה" to "Австрия", "פורטוגל" to "Португалия", "הולנד" to "Нидерланды",
        "סלובניה" to "Словения", "רוסיה" to "Россия", "קנדה" to "Канада", "דרום אפריקה" to "ЮАР", "אינדונזיה" to "Индонезия",
        "טיוואן" to "Тайвань", "מרוקו" to "Марокко", "סרביה" to "Сербия", "פינלנד" to "Финляндия", "ויאטנם" to "Вьетнам",
        // марки
        "יונדאי" to "Hyundai", "קיה" to "Kia", "טויוטה" to "Toyota", "מאזדה" to "Mazda", "מזדה" to "Mazda", "סקודה" to "Skoda",
        "סובארו" to "Subaru", "מיצובישי" to "Mitsubishi", "ניסאן" to "Nissan", "הונדה" to "Honda", "סוזוקי" to "Suzuki",
        "פולקסווגן" to "Volkswagen", "רנו" to "Renault", "פיג'ו" to "Peugeot", "סיטרואן" to "Citroen", "שברולט" to "Chevrolet",
        "פורד" to "Ford", "סיאט" to "Seat", "אאודי" to "Audi", "ב מ וו" to "BMW", "ב.מ.וו" to "BMW", "מרצדס" to "Mercedes", "דיימלר" to "Mercedes",
        "דיימל" to "Mercedes", "פיאט" to "Fiat", "אופל" to "Opel", "וולוו" to "Volvo", "לקסוס" to "Lexus", "דאצ'יה" to "Dacia",
        "ג'יפ" to "Jeep", "לנד רובר" to "Land Rover", "טסלה" to "Tesla", "ב י ד" to "BYD", "בי.ווי.די" to "BYD", "ג'ילי" to "Geely",
        "צ'רי" to "Chery", "אם ג'י" to "MG", "גרייט וול" to "Great Wall", "קופרה" to "Cupra", "מיני" to "Mini", "פורשה" to "Porsche",
        "אינפיניטי" to "Infiniti", "דייהטסו" to "Daihatsu", "איסוזו" to "Isuzu", "סאנגיונג" to "SsangYong", "ג'נסיס" to "Genesis",
        "אלפא רומיאו" to "Alfa Romeo", "קרייזלר" to "Chrysler", "דודג'" to "Dodge", "ניאו" to "Neo", "פולסטאר" to "Polestar",
        "אקספנג" to "Xpeng", "ליפמוטור" to "Leapmotor", "זיקר" to "Zeekr", "אורה" to "ORA", "ג'אקו" to "Jaecoo", "אומודה" to "Omoda",
        "סמארט" to "Smart", "ג'י.איי.סי" to "GAC", "דונגפנג" to "Dongfeng", "צ'אנג יאנג" to "Chang Yang", "צ'אנגאן" to "Changan",
        "לינק אנד קו" to "Lynk & Co", "אייווייס" to "Aiways", "סרס" to "Seres", "ווי" to "Wey", "האבאל" to "Haval",
        "פרארי" to "Ferrari", "למבורגיני" to "Lamborghini", "מזארטי" to "Maserati", "יגואר" to "Jaguar", "קאדילק" to "Cadillac", "בנטלי" to "Bentley",
        // цвета
        "לבן" to "белый", "שנהב לבן" to "белый (слоновая кость)", "שן פיל" to "слоновая кость", "שחור" to "чёрный",
        "כסף" to "серебристый", "כסוף" to "серебристый", "אפור" to "серый", "כחול" to "синий", "תכלת" to "голубой",
        "אדום" to "красный", "ירוק" to "зелёный", "צהוב" to "жёлтый", "חום" to "коричневый", "בז" to "бежевый", "בז'" to "бежевый",
        "כתום" to "оранжевый", "סגול" to "фиолетовый", "זהב" to "золотистый", "ורוד" to "розовый", "ברונזה" to "бронзовый",
        "פלטינה" to "платиновый", "קרם" to "кремовый", "קפה" to "кофейный", "בורדו" to "бордовый", "טורקיז" to "бирюзовый",
        "כהה" to "тёмный", "בהיר" to "светлый", "מטלי" to "металлик", "מטל" to "металлик", "מטאלי" to "металлик",
        "פנינה" to "перламутр", "פלדה" to "стальной", "פחם" to "угольный", "יין" to "винный",
    )

    private fun cache(c: Context) = c.getSharedPreferences("tr", Context.MODE_PRIVATE)

    /** Перевод по словарю: целиком, иначе по словам. null — если остался иврит. */
    fun dict(s: String): String? {
        val t = s.trim()
        if (t.isEmpty()) return ""
        words[t]?.let { return it }
        if (!hasHebrew(t)) return t
        // марка + страна: «יונדאי צ'כיה», «ב מ וו גרמניה» — подбираем самые длинные совпадения
        var rest = t.replace("(", " ").replace(")", " ")
        val parts = mutableListOf<String>()
        while (rest.isNotBlank()) {
            rest = rest.trim()
            val key = words.keys.filter { rest.startsWith(it) && (rest.length == it.length || rest[it.length] == ' ') }.maxByOrNull { it.length }
            if (key != null) { parts += words.getValue(key); rest = rest.substring(key.length) }
            else {
                val w = rest.substringBefore(' ')
                if (hasHebrew(w)) return null
                parts += w; rest = rest.substring(w.length)
            }
        }
        return parts.joinToString(" ")
    }

    fun hasHebrew(s: String) = s.any { it in '֐'..'׿' }

    /** Синхронно: словарь → кэш → как есть (иврит). */
    fun tr(c: Context, s: String?): String {
        if (s.isNullOrBlank()) return ""
        return dict(s) ?: cache(c).getString(s.trim(), null) ?: s.trim()
    }

    fun missing(c: Context, all: Collection<String>): List<String> =
        all.map { it.trim() }.filter { it.isNotEmpty() && dict(it) == null && cache(c).getString(it, null) == null }.distinct()

    fun remember(c: Context, map: Map<String, String>) {
        val e = cache(c).edit(); map.forEach { (k, v) -> e.putString(k.trim(), v.trim()) }; e.apply()
    }
}

/** Готовая к показу сводка + «флаги» — на что обратить внимание. */
class Flag(val level: Int, val text: String) // 2 — красный, 1 — жёлтый, 0 — информация

object Facts {
    fun s(j: JSONObject?, k: String) = j?.optString(k)?.takeIf { it.isNotBlank() && it != "null" }?.trim() ?: ""

    /** Сколько «рук»: перекупщик (סוחר) рукой не считается — так же считают в Израиле и в мехиронах. */
    fun hands(r: Gov.Report): Int = if (r.owners.isEmpty()) MyCar.find(r.plate)?.hands ?: 0 else r.owners.count { it.second != "סוחר" }
    fun dealers(r: Gov.Report): Int = r.owners.count { it.second == "סוחר" }

    /** Чего о машине не знаем (нет в базе или база не ответила) — это не повод писать «чисто». */
    fun unknown(r: Gov.Report): List<String> {
        if (r.car == null) return emptyList()
        val out = mutableListOf<String>()
        if (km(r) == null && !noTestYet(r)) out += "пробег"
        if (hands(r) == 0) out += "число рук"
        if ("отзывные кампании" in r.failed) out += "отзывные кампании"
        return out
    }

    fun title(c: Context, r: Gov.Report): String {
        val car = r.car ?: return "Номер ${Plate.pretty(r.plate)}"
        val make = make(c, r)
        val name = s(car, "kinuy_mishari").ifEmpty { s(car, "degem_nm") }
        return listOf(make, Ru.tr(c, name), s(car, "shnat_yitzur")).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** Марка без страны: «יונדאי צ'כיה» → «Hyundai». */
    fun make(c: Context, r: Gov.Report): String {
        s(r.model, "tozar").takeIf { it.isNotEmpty() }?.let { return Ru.tr(c, it) }
        val full = s(r.car, "tozeret_nm")
        val country = s(r.car, "tozeret_eretz_nm").ifEmpty { s(r.model, "tozeret_eretz_nm") }
        val words = full.split(' ').filter { it.isNotBlank() }
        val brand = if (country.isNotEmpty() && full.endsWith(country)) full.removeSuffix(country).trim()
            else if (words.size > 1 && Ru.dict(words.last()) != null && Ru.dict(words.last()) != words.last()) words.dropLast(1).joinToString(" ")
            else full
        return Ru.tr(c, brand)
    }

    fun country(c: Context, r: Gov.Report): String {
        val explicit = s(r.car, "tozeret_eretz_nm").ifEmpty { s(r.model, "tozeret_eretz_nm") }
        if (explicit.isNotEmpty()) return Ru.tr(c, explicit)
        val last = s(r.car, "tozeret_nm").split(' ').lastOrNull() ?: return ""
        return Ru.dict(last)?.takeIf { it != last } ?: ""
    }

    private fun firstRoad(r: Gov.Report): LocalDate? =
 s(r.history, "rishum_rishon_dt").takeIf { it.length >= 10 }?.let { LocalDate.parse(it.take(10)) }
            ?: s(r.car, "moed_aliya_lakvish").let { Regex("""(\d{4})-(\d{1,2})""").find(it) }
                ?.let { LocalDate.of(it.groupValues[1].toInt(), it.groupValues[2].toInt().coerceIn(1, 12), 1) }
            ?: r.car?.optInt("shnat_yitzur")?.takeIf { it > 1900 }?.let { LocalDate.of(it, 7, 1) }

    fun yearsOnRoad(r: Gov.Report): Double? = firstRoad(r)?.let { ChronoUnit.DAYS.between(it, LocalDate.now()) / 365.25 }

    /** Пробег в год. Пробег с техосмотра делим на срок ДО ТЕСТА, а не до сегодня — иначе он занижен (и у сводки рынка так же). */
    fun kmPerYear(r: Gov.Report): Double? {
        val km = km(r) ?: return null
        val first = firstRoad(r) ?: return null
        val fromTest = ownKm(r) == null && (r.history?.optInt("kilometer_test_aharon") ?: 0) > 0
        val end = s(r.car, "mivchan_acharon_dt").takeIf { fromTest && it.length >= 10 }?.let { LocalDate.parse(it.take(10)) }
            ?: ownKm(r)?.let { java.time.Instant.ofEpochMilli(it.time).atZone(java.time.ZoneId.systemDefault()).toLocalDate() } ?: LocalDate.now()
        val y = ChronoUnit.DAYS.between(first, end) / 365.25
        return if (y > 0.5) km / y else null
    }

    /** Периоды владения: подряд идущие записи одного типа — одно владение. */
    fun ownerPeriods(r: Gov.Report): List<Pair<String, String>> =
        r.owners.map { (dt, type) ->
            val ym = if (dt > 190000) "%02d.%d".format(dt % 100, dt / 100) else dt.toString()
            ym to type
        }

    /** Свою машину хозяин знает лучше: его пробег свежее, чем на прошлогоднем тесте. */
    private fun ownKm(r: Gov.Report): KmInfo? = KmStore.get(r.plate)?.takeIf { it.km >= (r.history?.optInt("kilometer_test_aharon") ?: 0) && MyCar.find(r.plate) != null }

    fun km(r: Gov.Report): Int? = ownKm(r)?.km ?: r.history?.optInt("kilometer_test_aharon")?.takeIf { it > 0 } ?: KmStore.get(r.plate)?.km

    /** Машина ещё не проходила техосмотр: «последний тест» в базе = дата регистрации, пробег 0. */
    fun noTestYet(r: Gov.Report): Boolean {
        if ((r.history?.optInt("kilometer_test_aharon") ?: 0) > 0) return false
        val test = s(r.car, "mivchan_acharon_dt").take(10)
        val reg = s(r.history, "rishum_rishon_dt").take(10)
        if (test.isNotEmpty() && test == reg) return true
        val road = s(r.car, "moed_aliya_lakvish") // «2025-3»
        return test.length >= 7 && road.isNotEmpty() && test.take(7) == road.split('-').let { if (it.size == 2) "%s-%02d".format(it[0], it[1].toIntOrNull() ?: 0) else road }
    }

    /** Откуда пробег: «тест Минтранса» или запасной источник. */
    fun kmSource(r: Gov.Report): String? = when {
        ownKm(r) != null -> ownKm(r)!!.src
        (r.history?.optInt("kilometer_test_aharon") ?: 0) > 0 -> "тест Минтранса"
        else -> KmStore.get(r.plate)?.src
    }

    fun flags(c: Context, r: Gov.Report): List<Flag> {
        val f = mutableListOf<Flag>()
        when (r.status) {
            "notfound" -> f += Flag(2, "Номер не найден в базах Минтранса")
            "cancelled" -> f += Flag(2, "Машина снята с дороги окончательно (ביטול סופי)" +
                s(r.car, "bitul_dt").let { if (it.isNotEmpty()) " — $it" else "" })
            "inactive" -> f += Flag(2, "Машина не активна в реестре (не на ходу или снята с учёта)")
            "import" -> f += Flag(1, "Личный импорт: " + Ru.tr(c, s(r.car, "sug_yevu")).ifEmpty { "да" })
        }
        val tokef = s(r.car, "tokef_dt")
        if (tokef.length >= 10) {
            val d = LocalDate.parse(tokef.take(10))
            if (d.isBefore(LocalDate.now())) f += Flag(2, "Лицензия на машину просрочена с ${d.dmy()}")
        }
        val types = r.owners.map { it.second }.toSet()
        val origin = s(r.history, "mkoriut_nm")
        if ("השכרה" in types || origin == "השכרה") f += Flag(1, "Была в прокате (השכרה)")
        if ("החכר" in types || origin == "החכר") f += Flag(1, "Была в лизинге (ליסינג)")
        if (origin.isNotEmpty() && origin !in listOf("השכרה", "החכר")) f += Flag(1, "Происхождение: ${Ru.tr(c, origin)}")
        val hands = hands(r)
        if (hands >= 4) f += Flag(1, "Много владельцев: $hands")
        val perYear = kmPerYear(r); val yrs = yearsOnRoad(r)
        if (perYear != null && yrs != null) {
            if (perYear > 25000) f += Flag(1, "Большой пробег: ~${perYear.toInt().sp()} км в год")
            else if (perYear < 7000 && yrs > 3) f += Flag(0, "Маленький пробег: ~${perYear.toInt().sp()} км в год — проверь, что он правдивый")
        }
        r.history?.let { h ->
            if (h.optInt("shnui_zeva_ind") == 1) f += Flag(1, "Цвет меняли (перекраска)")
            if (h.optInt("shinui_mivne_ind") == 1) f += Flag(1, "Были изменения в конструкции (שינוי מבנה)")
            if (h.optInt("gapam_ind") == 1) f += Flag(1, "Ставили газ (LPG)")
            if (h.optInt("shinui_zmig_ind") == 1) f += Flag(0, "Меняли размер шин")
        }
        if (r.recalls.isNotEmpty()) f += Flag(1, "Не выполнено отзывных кампаний (ריקול): ${r.recalls.size}")
        val unk = unknown(r)
        if (r.failed.isNotEmpty()) f += Flag(0, "Сейчас не ответили базы: ${r.failed.joinToString(", ")}. Открой машину ещё раз позже.")
        if (unk.isNotEmpty()) f += Flag(0, "Неизвестно: ${unk.joinToString(", ")}. " + if (MyCar.get(c, r.plate) != null) "Впиши их выше." else "Спроси у продавца и проверь документы.")
        if (f.none { it.level > 0 } && unk.isEmpty() && r.car != null) f += Flag(0, "Явных красных флагов в открытых базах нет")
        return f.sortedByDescending { it.level }
    }

    fun newPrice(r: Gov.Report): Pair<Long, Long>? {
        val p = r.prices.map { it.optLong("mehir") }.filter { it > 0 }
        return if (p.isEmpty()) null else p.min() to p.max()
    }
}

fun LocalDate.dmy() = "%02d.%02d.%d".format(dayOfMonth, monthValue, year)
// неразрывный пробел: «321 187» не рвётся на две строки
fun Int.sp() = "%,d".format(java.util.Locale.US, this).replace(',', '\u00A0')
fun Long.sp() = "%,d".format(java.util.Locale.US, this).replace(',', '\u00A0')
fun dmy(s: String): String = if (s.length >= 10) try { LocalDate.parse(s.take(10)).dmy() } catch (e: Exception) { s } else s
@Suppress("unused") fun ym(s: String) = try { YearMonth.parse(s) } catch (e: Exception) { null }

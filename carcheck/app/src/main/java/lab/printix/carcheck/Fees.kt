package lab.printix.carcheck

import java.time.LocalDate

/**
 * Ежегодная лицензия на машину (אגרת רישוי) — официальная таблица Минтранса,
 * «אגרות רכב – בתוקף מ-01.04.2026» (gov.il/BlobFolder/policy/car_fees_2026).
 * Частные и коммерческие до 3500 кг. Группа (קבוצת אגרה) — из базы моделей Минтранса.
 * Таблица меняется каждый год 1 апреля — тогда обновить TABLE и VALID_*.
 */
object Fees {
    val VALID_FROM: LocalDate = LocalDate.of(2026, 4, 1)
    val VALID_TO: LocalDate = LocalDate.of(2027, 3, 31)
    const val SOURCE = "таблица Минтранса с 01.04.2026"
    const val RADIO = 135 // העברה לרשות השידור — платится вместе с лицензией

    // группа → [выпуск до 2016, 2017–2020, 2021–2023, 2024–2026]
    private val TABLE = mapOf(
        1 to intArrayOf(849, 972, 1109, 1266),
        2 to intArrayOf(1076, 1230, 1404, 1610),
        3 to intArrayOf(1297, 1487, 1698, 1941),
        4 to intArrayOf(1422, 1674, 1968, 2315),
        5 to intArrayOf(1490, 1802, 2184, 2651),
        6 to intArrayOf(1585, 2117, 2823, 3764),
        7 to intArrayOf(1840, 2627, 3753, 5364),
    )

    class Fee(val group: Int, val year: Int, val annual: Int, val outdated: Boolean) {
        val total get() = annual + RADIO
    }

    fun group(r: Gov.Report): Int? =
        r.model?.optString("kvuzat_agra_cd")?.trim()?.toDoubleOrNull()?.toInt()?.takeIf { it in 1..7 }

    fun of(r: Gov.Report): Fee? {
        val car = r.car ?: return null
        if (car.optString("sug_degem").let { it.isNotEmpty() && it != "P" && it != "M" }) return null
        val g = group(r) ?: return null
        val y = car.optInt("shnat_yitzur").takeIf { it > 1900 } ?: return null
        val col = when { y >= 2024 -> 3; y >= 2021 -> 2; y >= 2017 -> 1; else -> 0 }
        return Fee(g, y, TABLE.getValue(g)[col], LocalDate.now().isAfter(VALID_TO))
    }
}

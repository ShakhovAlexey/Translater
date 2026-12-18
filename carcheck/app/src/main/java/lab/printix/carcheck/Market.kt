package lab.printix.carcheck

import android.content.Context
import org.json.JSONObject
import kotlin.math.pow

/**
 * Личная база рынка: каждая проверенная машина — точка «цена новой → цена сейчас».
 * Из неё: сколько % стоимости сохраняется, сколько теряет в год, влияние пробега и владельцев.
 */
class MarketCar(
    val plate: String, val make: String, val model: String, val trim: String, val year: Int,
    val age: Double, val km: Int, val owners: Int, val fleet: Boolean,
    val newPrice: Long, val price: Long, val source: String,
    val leviBase: Long, val leviFull: Long, val onRoad: Int, val time: Long,
) {
    /** Сколько % от цены новой осталось. */
    val retention get() = if (newPrice > 0) price * 100.0 / newPrice else 0.0
    /** Средняя потеря в год (сложный процент), %. */
    val lossPerYear get() = if (newPrice > 0 && price > 0 && age >= 0.5) (1 - (price.toDouble() / newPrice).pow(1 / age)) * 100 else Double.NaN
    val kmPerYear get() = if (age > 0.3 && km > 0) km / age else Double.NaN
    /** Поправка Леви Ицхака за пробег и владельцев, % к базовой. */
    val leviAdj get() = if (leviBase > 0 && leviFull > 0 && leviFull != leviBase) (leviFull - leviBase) * 100.0 / leviBase else Double.NaN

    fun json() = JSONObject().put("plate", plate).put("make", make).put("model", model).put("trim", trim).put("year", year)
        .put("age", age).put("km", km).put("owners", owners).put("fleet", fleet).put("new", newPrice).put("price", price)
        .put("src", source).put("lb", leviBase).put("lf", leviFull).put("road", onRoad).put("time", time)

    companion object {
        fun from(j: JSONObject) = MarketCar(j.optString("plate"), j.optString("make"), j.optString("model"), j.optString("trim"),
            j.optInt("year"), j.optDouble("age"), j.optInt("km"), j.optInt("owners"), j.optBoolean("fleet"), j.optLong("new"),
            j.optLong("price"), j.optString("src"), j.optLong("lb"), j.optLong("lf"), j.optInt("road"), j.optLong("time"))
    }
}

class Group(val name: String, val cars: List<MarketCar>) {
    val n get() = cars.size
    val loss get() = cars.map { it.lossPerYear }.filter { !it.isNaN() }.average()
    val retention get() = cars.map { it.retention }.average()
    val age get() = cars.map { it.age }.average()
    val onRoad get() = cars.maxOfOrNull { it.onRoad } ?: 0
}

/** Влияние факторов по поправкам Леви Ицхака: adj% ≈ a + b·(т.км/год − 15) + c·(владельцев − 1). */
class Factors(val n: Int, val perKm10: Double, val perOwner: Double, val fleetEffect: Double?)

object Market {
    val version = androidx.compose.runtime.mutableIntStateOf(0)
    private fun sp(c: Context) = c.getSharedPreferences("market", Context.MODE_PRIVATE)

    fun all(c: Context): List<MarketCar> = sp(c).all.values.mapNotNull { v ->
        try { MarketCar.from(JSONObject(v as String)) } catch (e: Exception) { null }
    }.filter { it.newPrice > 0 && it.price > 0 }

    fun remove(c: Context, plate: String) { sp(c).edit().remove(plate).apply(); version.intValue++ }

    /** Записать/обновить машину в базе (вызывается при открытии карточки и после обновления цены). */
    fun record(c: Context, r: Gov.Report, ai: Ai.Price?) {
        val car = r.car ?: return
        val np = Facts.newPrice(r) ?: return
        val newPrice = (np.first + np.second) / 2
        val levi = Levi.get(c, r.plate)
        val asking = SavedListing.price(c, r.plate)
        val (price, src) = when {
            levi != null && levi.base > 0 -> levi.price to "Леви Ицхак (полный)"
            levi != null -> levi.price to "Леви Ицхак (базовая)"
            asking > 0 -> asking to "объявление"
            (ai?.mid ?: 0) > 0 -> ai!!.mid to "оценка ИИ"
            else -> return
        }
        val age = Facts.yearsOnRoad(r) ?: return
        val types = r.owners.map { it.second }
        val m = MarketCar(r.plate, Facts.make(c, r), Facts.s(car, "kinuy_mishari"), Facts.s(car, "ramat_gimur"), car.optInt("shnat_yitzur"),
            age, Facts.km(r) ?: 0, types.count { it != "סוחר" }, types.any { it == "השכרה" || it == "החכר" || it == "ליסינג" } ||
                Facts.s(r.history, "mkoriut_nm").let { it == "השכרה" || it == "החכר" },
            newPrice, price, src, levi?.base?.takeIf { it > 0 } ?: levi?.price ?: 0, if ((levi?.base ?: 0) > 0) levi!!.price else 0,
            Demand.cached(c, r)?.onRoad ?: 0, System.currentTimeMillis())
        val old = sp(c).getString(r.plate, null)
        val s = m.json().toString()
        if (old != s) { sp(c).edit().putString(r.plate, s).apply(); version.intValue++ }
    }

    fun byModel(cars: List<MarketCar>) = cars.groupBy { "${it.make} ${it.model}" }.map { Group(it.key, it.value) }
        .filter { !it.loss.isNaN() }.sortedBy { it.loss }

    fun byMake(cars: List<MarketCar>) = cars.groupBy { it.make }.map { Group(it.key, it.value) }
        .filter { !it.loss.isNaN() }.sortedBy { it.loss }

    /** Линейная регрессия по машинам с полным расчётом Леви Ицхака (нужно ≥ 6). */
    fun factors(cars: List<MarketCar>): Factors? {
        val pts = cars.filter { !it.leviAdj.isNaN() && !it.kmPerYear.isNaN() }
        if (pts.size < 6) return null
        // y = a + b*x1 + c*x2 — решаем нормальные уравнения 3×3
        val xs = pts.map { doubleArrayOf(1.0, (it.kmPerYear - 15000) / 10000, (it.owners - 1).toDouble()) }
        val ys = pts.map { it.leviAdj }
        val a = Array(3) { DoubleArray(3) }; val b = DoubleArray(3)
        for (k in pts.indices) for (i in 0..2) { b[i] += xs[k][i] * ys[k]; for (j in 0..2) a[i][j] += xs[k][i] * xs[k][j] }
        val sol = solve3(a, b) ?: return null
        val fleet = pts.filter { it.fleet }.map { it.leviAdj }
        val priv = pts.filter { !it.fleet }.map { it.leviAdj }
        return Factors(pts.size, sol[1], sol[2], if (fleet.size >= 2 && priv.size >= 2) fleet.average() - priv.average() else null)
    }

    private fun solve3(m: Array<DoubleArray>, v: DoubleArray): DoubleArray? {
        val a = Array(3) { i -> doubleArrayOf(m[i][0], m[i][1], m[i][2], v[i]) }
        for (col in 0..2) {
            val piv = (col..2).maxByOrNull { kotlin.math.abs(a[it][col]) } ?: return null
            if (kotlin.math.abs(a[piv][col]) < 1e-9) return null
            val t = a[col]; a[col] = a[piv]; a[piv] = t
            for (r in 0..2) if (r != col) { val f = a[r][col] / a[col][col]; for (k in col..3) a[r][k] -= f * a[col][k] }
        }
        return DoubleArray(3) { a[it][3] / a[it][it] }
    }

    /** CSV для таблицы (Excel / Google Sheets). */
    fun csv(cars: List<MarketCar>): String = buildString {
        appendLine("Номер,Марка,Модель,Комплектация,Год,Возраст лет,Пробег км,Владельцев,Прокат/лизинг,Цена новой,Цена сейчас,Источник,Сохранилось %,Теряет в год %,Леви база,Леви полный,На дорогах")
        cars.sortedBy { it.lossPerYear }.forEach {
            appendLine(listOf(it.plate, it.make, it.model, it.trim, it.year, String.format(java.util.Locale.US, "%.1f", it.age), it.km, it.owners, if (it.fleet) "да" else "нет",
                it.newPrice, it.price, it.source, String.format(java.util.Locale.US, "%.0f", it.retention), if (it.lossPerYear.isNaN()) "" else String.format(java.util.Locale.US, "%.1f", it.lossPerYear),
                it.leviBase, it.leviFull, it.onRoad).joinToString(",") { v -> v.toString().replace(",", " ") })
        }
    }
}

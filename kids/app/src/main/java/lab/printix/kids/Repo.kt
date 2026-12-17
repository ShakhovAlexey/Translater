package lab.printix.kids

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

/** Всё общение с общей базой семьи (Firebase Firestore). */
object Repo {
    private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    lateinit var prefs: SharedPreferences
        private set

    /** false — в APK ещё нет настроек базы (google-services.json). */
    var configured = false
        private set

    val db: FirebaseFirestore get() = FirebaseFirestore.getInstance()

    // --- кто я на этом телефоне ---
    val role get() = prefs.getString("role", "") ?: ""          // parent | kid | ""
    val fid get() = prefs.getString("fid", "") ?: ""
    val myKidId get() = prefs.getString("kidId", "") ?: ""

    // --- живые данные семьи ---
    val familyName = mutableStateOf("")
    val kidCode = mutableStateOf("")
    val parentCode = mutableStateOf("")
    val kids = mutableStateOf<List<Kid>>(emptyList())
    val tasks = mutableStateOf<List<Task>>(emptyList())
    val marks = mutableStateOf<Map<String, Mark>>(emptyMap())
    val online = mutableStateOf(true)
    /** Сколько баллов заработал каждый ребёнок с воскресенья. */
    val weekPoints = mutableStateOf<Map<String, Long>>(emptyMap())

    private var recentMarks: Map<String, Mark> = emptyMap()
    private var pendingMarks: Map<String, Mark> = emptyMap()
    private val listeners = mutableListOf<ListenerRegistration>()
    private var listeningKey = ""

    fun init(c: Context) {
        prefs = c.getSharedPreferences("kids", Context.MODE_PRIVATE)
        if (FirebaseApp.getApps(c).isNotEmpty()) { configured = true; return }
        configured = try {
            val json = JSONObject(c.assets.open("google-services.json").bufferedReader().use { it.readText() })
            val project = json.getJSONObject("project_info")
            val client = json.getJSONArray("client").getJSONObject(0)
            val opts = FirebaseOptions.Builder()
                .setApiKey(client.getJSONArray("api_key").getJSONObject(0).getString("current_key"))
                .setApplicationId(client.getJSONObject("client_info").getString("mobilesdk_app_id"))
                .setProjectId(project.getString("project_id"))
                .setGcmSenderId(project.optString("project_number"))
                .setStorageBucket(project.optString("storage_bucket"))
                .build()
            FirebaseApp.initializeApp(c, opts)
            true
        } catch (e: Exception) {
            false
        }
    }

    private suspend fun uid(): String {
        val auth = FirebaseAuth.getInstance()
        return auth.currentUser?.uid ?: auth.signInAnonymously().await().user!!.uid
    }

    private fun fam() = db.collection("families").document(fid)

    private fun newCode(): String = (1..6).map { CODE_CHARS.random() }.joinToString("")

    // ---------------- вход ----------------

    /** Родитель создаёт семью. */
    suspend fun createFamily(name: String) {
        val u = uid()
        val ref = db.collection("families").document()
        ref.collection("members").document(u).set(mapOf("role" to "parent", "ts" to now())).await()
        val kc = freeCode(); val pc = freeCode()
        ref.set(mapOf("name" to name, "kidCode" to kc, "parentCode" to pc, "created" to now())).await()
        db.collection("codes").document(kc).set(mapOf("fid" to ref.id, "role" to "kid")).await()
        db.collection("codes").document(pc).set(mapOf("fid" to ref.id, "role" to "parent")).await()
        prefs.edit().putString("role", "parent").putString("fid", ref.id).putLong("seenPending", now()).apply()
    }

    private suspend fun freeCode(): String {
        repeat(10) {
            val c = newCode()
            if (!db.collection("codes").document(c).get().await().exists()) return c
        }
        return newCode()
    }

    /** Проверяет код. Возвращает id семьи или ошибку для показа. */
    suspend fun join(code: String, asRole: String): Result<String> {
        val u = uid()
        val doc = db.collection("codes").document(code.trim().uppercase()).get().await()
        if (!doc.exists()) return Result.failure(Exception("Такого кода нет. Проверь буквы и цифры."))
        val r = doc.getString("role")
        if (r != asRole) return Result.failure(Exception(
            if (asRole == "kid") "Это код для родителя. Для ребёнка нужен детский код."
            else "Это детский код. Для второго родителя нужен код родителя."))
        val f = doc.getString("fid") ?: return Result.failure(Exception("Код испорчен"))
        db.collection("families").document(f).collection("members").document(u)
            .set(mapOf("role" to asRole, "ts" to now())).await()
        if (asRole == "parent") prefs.edit().putString("role", "parent").putString("fid", f).putLong("seenPending", now()).apply()
        else prefs.edit().putString("fidPending", f).apply()
        return Result.success(f)
    }

    /** Список детей семьи до входа (ребёнок выбирает себя). */
    suspend fun kidsOf(f: String): List<Kid> =
        db.collection("families").document(f).collection("kids").get().await().documents.mapNotNull { kid(it) }

    suspend fun kidLogin(f: String, k: Kid, avatar: String, secret: String): Boolean {
        val ref = db.collection("families").document(f).collection("kids").document(k.id)
        val h = sha(k.id + ":" + secret)
        if (k.secretHash.isNotEmpty() && k.secretHash != h) return false
        ref.update(mapOf("avatar" to avatar, "secretHash" to h)).await()
        prefs.edit().putString("role", "kid").putString("fid", f).putString("kidId", k.id)
            .putLong("seenTasks", now()).putLong("seenDecided", now()).apply()
        return true
    }

    fun logout() {
        stop()
        prefs.edit().clear().apply()
    }

    // ---------------- живые данные ----------------

    fun start() {
        if (!configured || fid.isEmpty()) return
        val key = fid + Dates.today()
        if (key == listeningKey) return
        stop(); listeningKey = key
        listeners += fam().addSnapshotListener { s, e ->
            online.value = e == null
            if (s != null) {
                familyName.value = s.getString("name") ?: ""
                kidCode.value = s.getString("kidCode") ?: ""
                parentCode.value = s.getString("parentCode") ?: ""
            }
        }
        listeners += fam().collection("kids").addSnapshotListener { s, _ ->
            if (s != null) kids.value = s.documents.mapNotNull { kid(it) }.sortedBy { it.name }
        }
        listeners += fam().collection("tasks").addSnapshotListener { s, _ ->
            if (s != null) tasks.value = s.documents.mapNotNull { task(it) }.filter { it.active }.sortedBy { it.created }
        }
        listeners += fam().collection("marks")
            .whereIn("period", listOf(Dates.today(), Dates.weekKey(), "once"))
            .addSnapshotListener { s, _ ->
                if (s != null) { recentMarks = s.documents.mapNotNull { mark(it) }.associateBy { it.id }; mergeMarks() }
            }
        listeners += fam().collection("marks").whereEqualTo("status", "pending")
            .addSnapshotListener { s, _ ->
                if (s != null) { pendingMarks = s.documents.mapNotNull { mark(it) }.associateBy { it.id }; mergeMarks() }
            }
        listenLedger()
    }

    private fun listenLedger() {
        listeners += fam().collection("ledger").whereGreaterThanOrEqualTo("ts", Dates.weekStart().timeInMillis)
            .addSnapshotListener { s, _ ->
                if (s != null) weekPoints.value = s.documents.groupBy { it.getString("kidId") ?: "" }
                    .mapValues { (_, l) -> l.sumOf { it.getLong("points") ?: 0L } }
            }
    }

    private fun mergeMarks() { marks.value = recentMarks + pendingMarks }

    fun stop() {
        listeners.forEach { it.remove() }; listeners.clear(); listeningKey = ""
    }

    // ---------------- родитель ----------------

    fun addKid(name: String, age: Int) {
        fam().collection("kids").document().set(mapOf(
            "name" to name, "age" to age, "avatar" to (if (age < 10) "🧒" else "🙂"),
            "secretHash" to "", "earned" to 0L, "spent" to 0L, "created" to now()))
    }

    fun resetSecret(k: Kid) { fam().collection("kids").document(k.id).update("secretHash", "") }

    fun saveTask(t: Task) {
        val ref = if (t.id.isEmpty()) fam().collection("tasks").document() else fam().collection("tasks").document(t.id)
        ref.set(mapOf(
            "title" to t.title, "icon" to t.icon, "points" to (if (t.bonus) t.points else 0), "bonus" to t.bonus,
            "repeat" to t.repeat, "days" to t.days, "photo" to t.photo, "target" to t.target,
            "kidIds" to t.kidIds, "active" to true,
            "created" to (if (t.id.isEmpty()) now() else t.created)), SetOptions.merge())
    }

    fun deleteTask(t: Task) { fam().collection("tasks").document(t.id).update("active", false) }

    /** Принять: баллы начисляются один раз (транзакция), отнять их потом нельзя. */
    suspend fun accept(m: Mark) {
        val mref = fam().collection("marks").document(m.id)
        db.runTransaction { tr ->
            val cur = tr.get(mref)
            if (cur.getString("status") != "pending") return@runTransaction
            val pts = (cur.getLong("points") ?: 0L)
            tr.update(mref, mapOf("status" to "accepted", "decidedTs" to now(), "comment" to ""))
            if (pts > 0) {
                tr.update(fam().collection("kids").document(m.kidId), "earned", FieldValue.increment(pts))
                tr.set(fam().collection("ledger").document(), mapOf(
                    "kidId" to m.kidId, "points" to pts, "title" to m.title, "markId" to m.id, "ts" to now()))
            }
        }.await()
    }

    /** Вернуть можно только то, что ещё ждёт проверки (второй родитель мог уже принять). */
    fun giveBack(m: Mark, comment: String) {
        val mref = fam().collection("marks").document(m.id)
        db.runTransaction { tr ->
            if (tr.get(mref).getString("status") != "pending") return@runTransaction
            tr.update(mref, mapOf("status" to "returned", "comment" to comment, "decidedTs" to now()))
        }
    }

    suspend fun photo(markId: String): String? =
        fam().collection("photos").document(markId).get().await().getString("data")

    // ---------------- ребёнок ----------------

    /** Ребёнок отмечает дело. photoB64 — сжатое фото, если нужно. */
    suspend fun markDone(t: Task, kidId: String, photoB64: String?) {
        val id = Rules.markId(t, kidId)
        val mref = fam().collection("marks").document(id)
        // уже на проверке или принято — второй раз не отмечаем (иначе баллы начислились бы дважды)
        val st = mref.get().await().getString("status")
        if (st == "pending" || st == "accepted") return
        if (photoB64 != null) fam().collection("photos").document(id).set(mapOf("data" to photoB64, "ts" to now())).await()
        mref.set(mapOf(
            "taskId" to t.id, "kidId" to kidId, "title" to t.title, "icon" to t.icon,
            "period" to Rules.period(t), "status" to "pending",
            "points" to (if (t.bonus) t.points else 0), "bonus" to t.bonus,
            "hasPhoto" to (photoB64 != null), "comment" to "", "ts" to now(), "decidedTs" to 0L)).await()
    }

    // ---------------- для фоновой проверки ----------------

    suspend fun fetchPendingSince(since: Long): List<Mark> =
        fam().collection("marks").whereGreaterThan("ts", since).get().await().documents
            .mapNotNull { mark(it) }.filter { it.status == "pending" }

    suspend fun fetchTasksSince(since: Long): List<Task> =
        fam().collection("tasks").whereGreaterThan("created", since).get().await().documents.mapNotNull { task(it) }

    suspend fun fetchDecidedSince(since: Long): List<Mark> =
        fam().collection("marks").whereGreaterThan("decidedTs", since).get().await().documents.mapNotNull { mark(it) }

    suspend fun fetchKids(): List<Kid> = fam().collection("kids").get().await().documents.mapNotNull { kid(it) }

    suspend fun ensureAuth() { uid() }

    // ---------------- разбор документов ----------------

    fun now() = System.currentTimeMillis()

    private fun kid(d: DocumentSnapshot) = runCatching {
        Kid(d.id, d.getString("name") ?: "?", (d.getLong("age") ?: 7).toInt(), d.getString("avatar") ?: "🙂",
            d.getString("secretHash") ?: "", d.getLong("earned") ?: 0, d.getLong("spent") ?: 0)
    }.getOrNull()

    @Suppress("UNCHECKED_CAST")
    private fun task(d: DocumentSnapshot) = runCatching {
        Task(d.id, d.getString("title") ?: "", d.getString("icon") ?: "⭐", (d.getLong("points") ?: 0).toInt(),
            d.getBoolean("bonus") ?: false, d.getString("repeat") ?: "daily",
            (d.get("days") as? List<Number>)?.map { it.toInt() } ?: emptyList(),
            d.getBoolean("photo") ?: false, d.getString("target") ?: "one",
            (d.get("kidIds") as? List<String>) ?: emptyList(), d.getBoolean("active") ?: true, d.getLong("created") ?: 0)
    }.getOrNull()

    private fun mark(d: DocumentSnapshot) = runCatching {
        Mark(d.id, d.getString("taskId") ?: "", d.getString("kidId") ?: "", d.getString("title") ?: "",
            d.getString("icon") ?: "⭐", d.getString("period") ?: "", d.getString("status") ?: "pending",
            (d.getLong("points") ?: 0).toInt(), d.getBoolean("bonus") ?: false, d.getBoolean("hasPhoto") ?: false,
            d.getString("comment") ?: "", d.getLong("ts") ?: 0, d.getLong("decidedTs") ?: 0)
    }.getOrNull()
}

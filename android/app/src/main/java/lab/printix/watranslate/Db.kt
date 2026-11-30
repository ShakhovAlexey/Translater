package lab.printix.watranslate

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Local storage (only on the phone): messages of digest chats and saved digests. */
class Db private constructor(c: Context) : SQLiteOpenHelper(c, "wa.db", null, 2) {
    companion object {
        @Volatile private var inst: Db? = null
        fun get(c: Context) = inst ?: synchronized(this) { inst ?: Db(c.applicationContext).also { inst = it } }
        private const val DAY = 24 * 3600 * 1000L
    }

    data class Msg(val chat: String, val who: String, val text: String, val ts: Long)
    data class Digest(val ts: Long, val text: String)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE msgs(id INTEGER PRIMARY KEY, chat TEXT, who TEXT, text TEXT, ts INTEGER, " +
            "dkey TEXT UNIQUE)")
        db.execSQL("CREATE INDEX msgs_ts ON msgs(ts)")
        db.execSQL("CREATE TABLE digests(id INTEGER PRIMARY KEY, ts INTEGER, text TEXT)")
        onUpgrade(db, 1, 2)
    }

    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) db.execSQL("CREATE TABLE IF NOT EXISTS tcache(he TEXT PRIMARY KEY, ru TEXT, ts INTEGER)")
    }

    /** Translation cache for auto-translate: each Hebrew line is paid for only once. */
    fun cached(lines: Collection<String>): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (chunk in lines.chunked(200)) {
            val q = chunk.joinToString(",") { "?" }
            readableDatabase.rawQuery("SELECT he, ru FROM tcache WHERE he IN ($q)", chunk.toTypedArray()).use { c ->
                while (c.moveToNext()) out[c.getString(0)] = c.getString(1)
            }
        }
        return out
    }

    fun putCached(map: Map<String, String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            for ((he, ru) in map) db.insertWithOnConflict("tcache", null,
                ContentValues().apply { put("he", he); put("ru", ru); put("ts", now) }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        db.delete("tcache", "ts < ?", arrayOf((System.currentTimeMillis() - 30 * DAY).toString()))
    }

    /** Saves a message; the same text in the same chat on the same day is stored once. */
    fun addMsg(chat: String, who: String, text: String, ts: Long) {
        val day = ts / DAY
        val v = ContentValues().apply {
            put("chat", chat); put("who", who); put("text", text); put("ts", ts)
            put("dkey", "$chat|$day|${text.trim().hashCode()}")
        }
        writableDatabase.insertWithOnConflict("msgs", null, v, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun msgsSince(since: Long): List<Msg> {
        val out = mutableListOf<Msg>()
        readableDatabase.rawQuery("SELECT chat, who, text, ts FROM msgs WHERE ts > ? ORDER BY chat, ts",
            arrayOf(since.toString())).use { c ->
            while (c.moveToNext()) out.add(Msg(c.getString(0), c.getString(1), c.getString(2), c.getLong(3)))
        }
        return out
    }

    fun countsSince(since: Long): Map<String, Int> {
        val out = mutableMapOf<String, Int>()
        readableDatabase.rawQuery("SELECT chat, COUNT(*) FROM msgs WHERE ts > ? GROUP BY chat",
            arrayOf(since.toString())).use { c -> while (c.moveToNext()) out[c.getString(0)] = c.getInt(1) }
        return out
    }

    fun cleanup() {
        writableDatabase.delete("msgs", "ts < ?", arrayOf((System.currentTimeMillis() - 7 * DAY).toString()))
    }

    fun addDigest(text: String) {
        writableDatabase.insert("digests", null, ContentValues().apply {
            put("ts", System.currentTimeMillis()); put("text", text)
        })
    }

    fun digests(limit: Int = 30): List<Digest> {
        val out = mutableListOf<Digest>()
        readableDatabase.rawQuery("SELECT ts, text FROM digests ORDER BY ts DESC LIMIT $limit", null).use { c ->
            while (c.moveToNext()) out.add(Digest(c.getLong(0), c.getString(1)))
        }
        return out
    }
}

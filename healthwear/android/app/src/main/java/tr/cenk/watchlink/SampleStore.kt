package tr.cenk.watchlink

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import tr.cenk.watchlink.YcProtocol.History
import tr.cenk.watchlink.YcProtocol.Sample

/**
 * Saatten gelen kayıtları telefonda saklar. (tür, zaman) tekil olduğu için
 * saatin tekrar gönderdiği kayıtlar ikinci kez eklenmez.
 */
class SampleStore(context: Context) : SQLiteOpenHelper(context, "watchlink.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE samples (kind TEXT NOT NULL, time INTEGER NOT NULL, " +
                "a INTEGER, b INTEGER, c INTEGER, d INTEGER, PRIMARY KEY (kind, time))"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v2: uyku toplamları dilimlerden hesaplanıyor; eski uyku kayıtları bir sonraki senkronda yeniden gelir.
        if (oldVersion < 2) db.delete("samples", "kind = ?", arrayOf("SLEEP"))
    }

    /** Yeni eklenen kayıt sayısını döner. */
    fun insert(samples: List<Sample>): Int {
        var added = 0
        writableDatabase.run {
            beginTransaction()
            try {
                for (s in samples) {
                    val v = ContentValues().apply {
                        put("kind", s.kind.name); put("time", s.time)
                        put("a", s.a); put("b", s.b); put("c", s.c); put("d", s.d)
                    }
                    if (insertWithOnConflict("samples", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) added++
                }
                setTransactionSuccessful()
            } finally {
                endTransaction()
            }
        }
        return added
    }

    fun latest(kind: History, limit: Int = 1): List<Sample> =
        query("kind = ?", arrayOf(kind.name), "time DESC", limit)

    fun since(kind: History, fromMillis: Long): List<Sample> =
        query("kind = ? AND time >= ?", arrayOf(kind.name, fromMillis.toString()), "time ASC", null)

    fun between(kind: History, fromMillis: Long, toMillis: Long): List<Sample> =
        query("kind = ? AND time >= ? AND time < ?", arrayOf(kind.name, fromMillis.toString(), toMillis.toString()), "time ASC", null)

    fun all(): List<Sample> = query("1 = 1", emptyArray(), "time ASC", null)

    fun count(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM samples", null).use {
        if (it.moveToFirst()) it.getInt(0) else 0
    }

    private fun query(where: String, args: Array<String>, order: String, limit: Int?): List<Sample> =
        readableDatabase.query(
            "samples", arrayOf("kind", "time", "a", "b", "c", "d"),
            where, args, null, null, order, limit?.toString(),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(Sample(History.valueOf(c.getString(0)), c.getLong(1), c.getInt(2), c.getInt(3), c.getInt(4), c.getInt(5)))
                }
            }
        }
}

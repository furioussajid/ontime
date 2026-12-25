package com.ontime.battery.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.ontime.battery.core.CapacitySample
import com.ontime.battery.core.Session
import com.ontime.battery.core.Trigger

data class LevelPoint(val wall: Long, val level: Int, val plugged: Boolean)
data class AppDrain(val pkg: String, val ms: Long, val drop: Double)
data class Habits(val lowDips: Int, val fullCharges: Int)

/** Plain SQLite: no annotation processing and nothing extra to load at start-up. */
class Db private constructor(context: Context) : SQLiteOpenHelper(context, "ontime.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE sessions(start INTEGER PRIMARY KEY, trig TEXT NOT NULL, startLevel INTEGER NOT NULL, " +
                "fin INTEGER NOT NULL, endLevel INTEGER NOT NULL, onMs INTEGER NOT NULL, offMs INTEGER NOT NULL, " +
                "onDrop REAL NOT NULL, offDrop REAL NOT NULL, gapDrop REAL NOT NULL)",
        )
        // pend: time since the last level change, still waiting for its share of drain.
        db.execSQL(
            "CREATE TABLE apps(session INTEGER NOT NULL, pkg TEXT NOT NULL, ms INTEGER NOT NULL, " +
                "pend INTEGER NOT NULL, dropPct REAL NOT NULL, PRIMARY KEY(session, pkg)) WITHOUT ROWID",
        )
        db.execSQL("CREATE TABLE levels(wall INTEGER PRIMARY KEY, level INTEGER NOT NULL, plugged INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE caps(wall INTEGER PRIMARY KEY, mah REAL NOT NULL, weight INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun saveSession(s: Session) {
        writableDatabase.insertWithOnConflict("sessions", null, ContentValues().apply {
            put("start", s.start); put("trig", s.trigger.name); put("startLevel", s.startLevel)
            put("fin", s.end); put("endLevel", s.endLevel); put("onMs", s.onMs); put("offMs", s.offMs)
            put("onDrop", s.onDrop); put("offDrop", s.offDrop); put("gapDrop", s.gapDrop)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun sessions(limit: Int = 60): List<Session> = readableDatabase.rawQuery(
        "SELECT trig,start,startLevel,fin,endLevel,onMs,offMs,onDrop,offDrop,gapDrop FROM sessions ORDER BY start DESC LIMIT $limit",
        null,
    ).map {
        Session(
            Trigger.valueOf(getString(0)), getLong(1), getInt(2), getLong(3), getInt(4),
            getLong(5), getLong(6), getDouble(7), getDouble(8), getDouble(9),
        )
    }

    fun addAppTime(session: Long, times: Map<String, Long>) {
        if (times.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((pkg, ms) in times) {
                db.execSQL("INSERT OR IGNORE INTO apps VALUES(?,?,0,0,0)", arrayOf<Any>(session, pkg))
                db.execSQL(
                    "UPDATE apps SET ms=ms+?, pend=pend+? WHERE session=? AND pkg=?",
                    arrayOf<Any>(ms, ms, session, pkg),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Shares a drop between the apps on screen since the previous drop, by time. */
    fun shareDrop(session: Long, drop: Double) {
        val db = writableDatabase
        val total = db.rawQuery("SELECT SUM(pend) FROM apps WHERE session=$session", null)
            .map { getLong(0) }.firstOrNull() ?: 0
        if (total <= 0) return
        db.execSQL(
            "UPDATE apps SET dropPct=dropPct+?*pend/?, pend=0 WHERE session=? AND pend>0",
            arrayOf<Any>(drop, total.toDouble(), session),
        )
    }

    fun scaleDrain(session: Long, factor: Double) = writableDatabase.execSQL(
        "UPDATE apps SET dropPct=dropPct*? WHERE session=?", arrayOf<Any>(factor, session),
    )

    fun apps(sinceSession: Long): List<AppDrain> = readableDatabase.rawQuery(
        "SELECT pkg, SUM(ms), SUM(dropPct) FROM apps WHERE session>=$sinceSession GROUP BY pkg HAVING SUM(ms)>=60000",
        null,
    ).map { AppDrain(getString(0), getLong(1), getDouble(2)) }

    fun addLevel(p: LevelPoint) {
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO levels VALUES(?,?,?)",
            arrayOf<Any>(p.wall, p.level, if (p.plugged) 1 else 0),
        )
    }

    fun levels(since: Long): List<LevelPoint> = readableDatabase.rawQuery(
        "SELECT wall,level,plugged FROM levels WHERE wall>=$since ORDER BY wall", null,
    ).map { LevelPoint(getLong(0), getInt(1), getInt(2) == 1) }

    fun habits(since: Long): Habits = readableDatabase.rawQuery(
        "SELECT COALESCE(SUM(level=15 AND plugged=0),0), COALESCE(SUM(level=100 AND plugged=1),0) FROM levels WHERE wall>=$since",
        null,
    ).map { Habits(getInt(0), getInt(1)) }.first()

    fun addCapacity(c: CapacitySample) {
        writableDatabase.execSQL("INSERT OR REPLACE INTO caps VALUES(?,?,?)", arrayOf<Any>(c.wall, c.mah, c.weight))
    }

    fun capacities(): List<CapacitySample> = readableDatabase.rawQuery(
        "SELECT wall,mah,weight FROM caps ORDER BY wall DESC LIMIT 12", null,
    ).map { CapacitySample(getLong(0), getDouble(1), getInt(2)) }

    fun prune(now: Long) {
        val day = 86_400_000L
        writableDatabase.execSQL("DELETE FROM levels WHERE wall<${now - 30 * day}")
        writableDatabase.execSQL("DELETE FROM apps WHERE session<${now - 60 * day}")
        writableDatabase.execSQL("DELETE FROM sessions WHERE start<${now - 365 * day}")
    }

    private inline fun <T> Cursor.map(read: Cursor.() -> T): List<T> = use {
        ArrayList<T>(count).also { out -> while (moveToNext()) out.add(read()) }
    }

    companion object {
        @Volatile private var instance: Db? = null
        fun get(context: Context): Db = instance ?: synchronized(this) {
            instance ?: Db(context.applicationContext).also { instance = it }
        }
    }
}

package com.ontime.battery.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.ontime.battery.core.CapacitySample
import com.ontime.battery.core.ChargeLog
import com.ontime.battery.core.Rest
import com.ontime.battery.core.Session
import com.ontime.battery.core.Trigger

data class LevelPoint(val wall: Long, val level: Int, val plugged: Boolean)
data class AppDrain(val pkg: String, val ms: Long, val drop: Double)

/** [wear] is the percent of charge used, weighted by heat. */
data class AppWear(val pkg: String, val ms: Long, val wear: Double, val tempC: Double?)
/** A finished charge as stored. */
data class Charge(
    val start: Long, val end: Long, val startLevel: Int, val endLevel: Int, val type: Int, val full: Boolean,
    val maxTempC: Double, val hotMs: Long, val peakW: Double, val avgW: Double?,
    val readMah: Double?, val countedMah: Double?, val name: String?,
) {
    val countsForTest: Boolean get() = startLevel <= ChargeLog.TEST_START && full && readMah != null
}
data class ChargeUse(val pkg: String, val ms: Long, val hotMs: Long, val tempC: Double)
data class WearReport(val apps: List<AppWear>, val idle: Double, val sessions: Int, val since: Long)
data class Habits(val lowDips: Int, val fullCharges: Int)

/** Plain SQLite: no annotation processing and nothing extra to load at start-up. */
class Db private constructor(context: Context) : SQLiteOpenHelper(context, "ontime.db", null, 2) {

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
        addWearColumns(db)
        addChargeTables(db)
        db.execSQL("CREATE TABLE levels(wall INTEGER PRIMARY KEY, level INTEGER NOT NULL, plugged INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE caps(wall INTEGER PRIMARY KEY, mah REAL NOT NULL, weight INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            addWearColumns(db)
            addChargeTables(db)
            // No temperature was stored before version 2, so old drain counts at the normal rate.
            db.execSQL("UPDATE apps SET wear=dropPct")
        }
    }

    /** heat: time multiplied by temperature, over the heatMs for which the temperature is known. */
    private fun addWearColumns(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE apps ADD COLUMN wear REAL NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE apps ADD COLUMN heat REAL NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE apps ADD COLUMN heatMs INTEGER NOT NULL DEFAULT 0")
    }

    private fun addChargeTables(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE charges(start INTEGER PRIMARY KEY, fin INTEGER NOT NULL, startLevel INTEGER NOT NULL, " +
                "endLevel INTEGER NOT NULL, type INTEGER NOT NULL, full INTEGER NOT NULL, maxTempC REAL NOT NULL, " +
                "hotMs INTEGER NOT NULL, peakW REAL NOT NULL, avgW REAL, readMah REAL, countedMah REAL, name TEXT)",
        )
        // Apps used while plugged in, per day. heat is time multiplied by temperature.
        db.execSQL(
            "CREATE TABLE chargeuse(day INTEGER NOT NULL, pkg TEXT NOT NULL, ms INTEGER NOT NULL, " +
                "hotMs INTEGER NOT NULL, heat REAL NOT NULL, PRIMARY KEY(day, pkg)) WITHOUT ROWID",
        )
        // The longest rest that ended on each day.
        db.execSQL(
            "CREATE TABLE rests(day INTEGER PRIMARY KEY, start INTEGER NOT NULL, fin INTEGER NOT NULL, " +
                "startLevel REAL NOT NULL, endLevel REAL NOT NULL, charged INTEGER NOT NULL)",
        )
    }

    fun saveCharge(c: ChargeLog, readMah: Double?, countedMah: Double?) {
        writableDatabase.insertWithOnConflict("charges", null, ContentValues().apply {
            put("start", c.start); put("fin", c.end); put("startLevel", c.startLevel); put("endLevel", c.endLevel)
            put("type", c.type); put("full", if (c.fullAt != null) 1 else 0); put("maxTempC", c.maxTempC.toDouble())
            put("hotMs", c.hotMs); put("peakW", c.peakW); put("avgW", c.avgW)
            put("readMah", readMah); put("countedMah", countedMah)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun nameCharge(start: Long, name: String?) =
        writableDatabase.execSQL("UPDATE charges SET name=? WHERE start=?", arrayOf<Any?>(name, start))

    fun charges(from: Long = 0, to: Long = Long.MAX_VALUE, limit: Int = 60): List<Charge> = readableDatabase.rawQuery(
        "SELECT start,fin,startLevel,endLevel,type,full,maxTempC,hotMs,peakW,avgW,readMah,countedMah,name FROM charges " +
            "WHERE fin>=$from AND fin<=$to ORDER BY start DESC LIMIT $limit",
        null,
    ).map {
        fun real(i: Int) = if (isNull(i)) null else getDouble(i)
        Charge(
            getLong(0), getLong(1), getInt(2), getInt(3), getInt(4), getInt(5) == 1, getDouble(6), getLong(7),
            getDouble(8), real(9), real(10), real(11), getString(12),
        )
    }

    fun addChargeUse(day: Long, times: Map<String, Long>, tempC: Float) {
        for ((pkg, ms) in times) {
            writableDatabase.execSQL("INSERT OR IGNORE INTO chargeuse VALUES(?,?,0,0,0)", arrayOf<Any>(day, pkg))
            writableDatabase.execSQL(
                "UPDATE chargeuse SET ms=ms+?, hotMs=hotMs+?, heat=heat+? WHERE day=? AND pkg=?",
                arrayOf<Any>(ms, if (tempC >= ChargeLog.HOT_C) ms else 0L, ms * tempC.toDouble(), day, pkg),
            )
        }
    }

    /** Hottest habits first. */
    fun chargeUse(sinceDay: Long): List<ChargeUse> = readableDatabase.rawQuery(
        "SELECT pkg, SUM(ms), SUM(hotMs), SUM(heat)/SUM(ms) FROM chargeuse WHERE day>=$sinceDay " +
            "GROUP BY pkg HAVING SUM(ms)>=60000 ORDER BY 3 DESC, 2 DESC LIMIT 8",
        null,
    ).map { ChargeUse(getString(0), getLong(1), getLong(2), getDouble(3)) }

    fun saveRest(day: Long, r: Rest) {
        val longer = readableDatabase.rawQuery("SELECT 1 FROM rests WHERE day=$day AND fin-start>${r.ms}", null).map { 1 }
        if (longer.isNotEmpty()) return
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO rests VALUES(?,?,?,?,?,?)",
            arrayOf<Any>(day, r.start, r.end, r.startLevel, r.endLevel, if (r.charged) 1 else 0),
        )
    }

    fun rests(limit: Int = 7): List<Rest> = readableDatabase.rawQuery(
        "SELECT start,fin,startLevel,endLevel,charged FROM rests ORDER BY day DESC LIMIT $limit", null,
    ).map { Rest(getLong(0), getLong(1), getDouble(2), getDouble(3), getInt(4) == 1) }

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

    fun addAppTime(session: Long, times: Map<String, Long>, tempC: Float) {
        if (times.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for ((pkg, ms) in times) {
                db.execSQL("INSERT OR IGNORE INTO apps(session,pkg,ms,pend,dropPct) VALUES(?,?,0,0,0)", arrayOf<Any>(session, pkg))
                db.execSQL(
                    "UPDATE apps SET ms=ms+?, pend=pend+?, heat=heat+?, heatMs=heatMs+? WHERE session=? AND pkg=?",
                    arrayOf<Any>(ms, ms, ms * tempC.toDouble(), ms, session, pkg),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Shares a drop between the apps on screen since the previous drop, by time. */
    fun shareDrop(session: Long, drop: Double, heatFactor: Double) {
        val db = writableDatabase
        val total = db.rawQuery("SELECT SUM(pend) FROM apps WHERE session=$session", null)
            .map { getLong(0) }.firstOrNull() ?: 0
        if (total <= 0) return
        db.execSQL(
            "UPDATE apps SET dropPct=dropPct+?*pend/?, wear=wear+?*pend/?, pend=0 WHERE session=? AND pend>0",
            arrayOf<Any>(drop, total.toDouble(), drop * heatFactor, total.toDouble(), session),
        )
    }

    fun scaleDrain(session: Long, factor: Double) = writableDatabase.execSQL(
        "UPDATE apps SET dropPct=dropPct*?, wear=wear*? WHERE session=?", arrayOf<Any>(factor, factor, session),
    )

    fun apps(sinceSession: Long): List<AppDrain> = readableDatabase.rawQuery(
        "SELECT pkg, SUM(ms), SUM(dropPct) FROM apps WHERE session>=$sinceSession GROUP BY pkg HAVING SUM(ms)>=60000",
        null,
    ).map { AppDrain(getString(0), getLong(1), getDouble(2)) }

    fun sessionCount(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM sessions", null).map { getInt(0) }.first()

    /** What used the battery over the last [limit] sessions, including [current]. */
    fun wear(current: Session?, limit: Int): WearReport {
        val used = (listOfNotNull(current?.takeIf { it.worthKeeping }) + sessions(limit)).take(limit)
        if (used.isEmpty()) return WearReport(emptyList(), 0.0, 0, 0)
        val since = used.minOf { it.start }
        val apps = readableDatabase.rawQuery(
            "SELECT pkg, SUM(ms), SUM(wear), SUM(heat)/NULLIF(SUM(heatMs),0) FROM apps WHERE session>=$since " +
                "GROUP BY pkg HAVING SUM(wear)>=0.1 ORDER BY 3 DESC",
            null,
        ).map { AppWear(getString(0), getLong(1), getDouble(2), if (isNull(3)) null else getDouble(3)) }
        return WearReport(apps, used.sumOf { it.offDrop }, used.size, since)
    }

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

    /** Newest first. Only the last [days] before the newest one, because a battery's capacity falls over time. */
    fun capacities(days: Int = 90, limit: Int = 20): List<CapacitySample> = readableDatabase.rawQuery(
        "SELECT wall,mah,weight FROM caps WHERE wall>=(SELECT MAX(wall) FROM caps)-${days * 86_400_000L} ORDER BY wall DESC LIMIT $limit",
        null,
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

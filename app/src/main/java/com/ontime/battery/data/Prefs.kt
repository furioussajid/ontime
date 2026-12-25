package com.ontime.battery.data

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import com.ontime.battery.core.ChargeLog
import com.ontime.battery.core.EngineState

class Prefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("ontime", Context.MODE_PRIVATE)

    fun loadState(): EngineState = p.getString("state", null)
        ?.let { runCatching { StateCodec.decode(it) }.getOrNull() } ?: EngineState()

    /** True when the saved state was written by version 1.0. */
    fun needsRepair(): Boolean = p.getString("state", null)
        ?.let { runCatching { StateCodec.needsRepair(it) }.getOrDefault(false) } ?: false

    /** When the phone last froze the app in the background, or 0. */
    var frozenAt: Long
        get() = p.getLong("frozenAt", 0)
        set(v) = p.edit { putLong("frozenAt", v) }

    fun saveState(s: EngineState) = p.edit { putString("state", StateCodec.encode(s)) }

    fun loadCharge(): ChargeLog? = p.getString("charge", null)
        ?.let { runCatching { StateCodec.decodeCharge(it) }.getOrNull() }

    fun saveCharge(c: ChargeLog?) = p.edit { if (c == null) remove("charge") else putString("charge", StateCodec.encodeCharge(c)) }

    /** Level that sounds the charge alarm, or 0 when it is off. */
    var alarmLevel: Int
        get() = p.getInt("alarmLevel", 0)
        set(v) = p.edit { putInt("alarmLevel", v) }

    /** Capacity test: when it was turned on, and when its report was finished. 0 means not yet. */
    var testSince: Long
        get() = p.getLong("testSince", 0)
        set(v) = p.edit { putLong("testSince", v) }
    var testEnd: Long
        get() = p.getLong("testEnd", 0)
        set(v) = p.edit { putLong("testEnd", v) }
    val testRunning: Boolean get() = testSince > 0 && testEnd == 0L

    /** Capacity when new, as confirmed by the user. */
    var designMah: Int
        get() = p.getInt("designMah", 0)
        set(v) = p.edit { putInt("designMah", v) }

    var autostartDone: Boolean
        get() = p.getBoolean("autostartDone", false)
        set(v) = p.edit { putBoolean("autostartDone", v) }
}

/** The phone's own idea of its original capacity. Not a public API and often wrong, so only a suggestion. */
@SuppressLint("PrivateApi")
fun suggestedDesignMah(context: Context): Int? = runCatching {
    val c = Class.forName("com.android.internal.os.PowerProfile")
    val profile = c.getConstructor(Context::class.java).newInstance(context)
    (c.getMethod("getBatteryCapacity").invoke(profile) as Double).toInt()
}.getOrNull()?.takeIf { it in 1000..30_000 }

package com.ontime.battery.core

enum class Trigger { FULL, MANUAL }

/** One battery run. Time and drain are only added while the phone is unplugged. */
data class Session(
    val trigger: Trigger,
    /** Wall-clock start; also the session's key in the database. */
    val start: Long,
    val startLevel: Int,
    val end: Long = start,
    val endLevel: Int = startLevel,
    val onMs: Long = 0,
    val offMs: Long = 0,
    val onDrop: Double = 0.0,
    val offDrop: Double = 0.0,
    /** Drain that happened while tracking was interrupted and could not be split. */
    val gapDrop: Double = 0.0,
) {
    val used: Double get() = onDrop + offDrop + gapDrop
    val worthKeeping: Boolean get() = onMs >= 60_000 || used >= 1.0
}

/** Everything known about the phone at one moment. */
data class Reading(
    val elapsed: Long,
    val wall: Long,
    val boot: Int,
    val level: Int,
    val plugged: Boolean,
    val full: Boolean,
    val screenOn: Boolean,
    val uah: Long?,
)

/** A charge in progress, measured between two level changes. */
data class ChargeRun(
    val startLevel: Int,
    val startUah: Long,
    val endLevel: Int = startLevel,
    val endUah: Long = startUah,
)

data class CapacitySample(val wall: Long, val mah: Double, val weight: Int)

data class EngineState(
    val last: Reading? = null,
    val session: Session? = null,
    /** The phone reached 100% on the charger; unplugging starts a new session. */
    val armed: Boolean = false,
    // Time and charge since the last level change, used to split the next 1% drop.
    val pendOnMs: Long = 0,
    val pendOffMs: Long = 0,
    val pendOnUah: Long = 0,
    val pendOffUah: Long = 0,
    /** The charge counter has moved between level changes, so it is a real measurement. */
    val fineCounter: Boolean = false,
    // Long-term usage pattern, slowly forgetting old data.
    val lifeOnMs: Long = 0,
    val lifeOffMs: Long = 0,
    val lifeOnDrop: Double = 0.0,
    val lifeOffDrop: Double = 0.0,
    val chargedPct: Double = 0.0,
    val charge: ChargeRun? = null,
)

data class Step(
    val state: EngineState,
    val finished: Session? = null,
    val onMsAdded: Long = 0,
    val onDropAdded: Double = 0.0,
    val capacity: CapacitySample? = null,
)

/** How tracking resumed after the service was not running. */
data class Gap(
    /** Screen-on time during the gap, or null when usage access is missing. */
    val onMs: Long?,
)

object Engine {
    /** Typical screen-on drain relative to screen-off, used when charge data is too coarse. */
    private const val ON_WEIGHT = 8.0
    private const val MIN_CHARGE_SPAN = 20
    private const val FULL_ENOUGH = 95
    private const val LIFE_LIMIT_MS = 40L * 3_600_000

    fun step(s: EngineState, r: Reading, gap: Gap? = null): Step {
        val last = s.last ?: return Step(s.copy(last = r, armed = r.isFull()))
        var state = s
        var onAdd = 0L
        var onDropAdd = 0.0

        if (gap == null && last.level == r.level && last.uah != null && r.uah != null && last.uah != r.uah) {
            state = state.copy(fineCounter = true)
        }

        if (!last.plugged) {
            val sameBoot = last.boot == r.boot
            val dt = if (sameBoot) (r.elapsed - last.elapsed).coerceAtLeast(0)
            else (r.wall - last.wall).coerceAtLeast(0)
            val unknown = gap != null && gap.onMs == null
            onAdd = when {
                gap != null -> (gap.onMs ?: 0).coerceIn(0, dt)
                last.screenOn -> dt
                else -> 0
            }
            // Time spent powered off is not standby time.
            val offAdd = if (unknown || !sameBoot) 0 else dt - onAdd
            val spent = if (last.uah != null && r.uah != null && gap == null) {
                (last.uah - r.uah).coerceAtLeast(0)
            } else 0
            state = state.copy(
                pendOnMs = state.pendOnMs + onAdd,
                pendOffMs = state.pendOffMs + offAdd,
                pendOnUah = state.pendOnUah + if (last.screenOn) spent else 0,
                pendOffUah = state.pendOffUah + if (last.screenOn) 0 else spent,
            )

            val drop = (last.level - r.level).coerceAtLeast(0).toDouble()
            var offDropAdd = 0.0
            var gapDropAdd = 0.0
            if (drop > 0) {
                if (unknown) gapDropAdd = drop
                else {
                    onDropAdd = drop * onShare(state, useCharge = gap == null)
                    offDropAdd = drop - onDropAdd
                }
                state = state.clearPending()
            }
            state = state.copy(
                session = state.session?.let {
                    it.copy(
                        end = r.wall,
                        endLevel = r.level,
                        onMs = it.onMs + onAdd,
                        offMs = it.offMs + offAdd,
                        onDrop = it.onDrop + onDropAdd,
                        offDrop = it.offDrop + offDropAdd,
                        gapDrop = it.gapDrop + gapDropAdd,
                    )
                },
            ).addLife(onAdd, offAdd, onDropAdd, offDropAdd)
        }

        val rise = r.level - last.level
        if (rise > 0) state = state.copy(chargedPct = state.chargedPct + rise)

        // Capacity: charge gained between two level changes while plugged in.
        var capacity: CapacitySample? = null
        if (gap != null || !last.plugged) {
            state = state.copy(charge = null)
        } else if (r.plugged && rise > 0 && r.level < 100 && r.uah != null) {
            val run = state.charge
            state = state.copy(
                charge = run?.copy(endLevel = r.level, endUah = r.uah) ?: ChargeRun(r.level, r.uah),
            )
        }
        if (!r.plugged) {
            val run = state.charge
            if (run != null && state.fineCounter) capacity = measure(run, r.wall)
            state = state.copy(charge = null)
        }

        // Session start.
        var finished: Session? = null
        val unplugged = last.plugged && !r.plugged
        // A level may slip a little after 100%; far below that it is no longer a full charge.
        val armed = r.isFull() || (state.armed && r.level >= FULL_ENOUGH)
        val missedFull = !last.plugged && !r.plugged && last.level < 100 && r.level >= 100
        if ((unplugged && armed) || missedFull) {
            finished = state.session?.takeIf { it.worthKeeping }
            state = state.clearPending().copy(
                session = Session(Trigger.FULL, r.wall, r.level),
                armed = false,
            )
        } else {
            state = state.copy(armed = armed)
            if (unplugged) {
                val cur = state.session
                state = state.clearPending().copy(
                    // Started by hand while charging: the real start is the moment of unplugging.
                    session = if (cur != null && cur.onMs + cur.offMs == 0L) {
                        cur.copy(startLevel = r.level, endLevel = r.level)
                    } else cur,
                )
            }
        }
        return Step(state.copy(last = r), finished, onAdd, onDropAdd, capacity)
    }

    fun startManual(s: EngineState, r: Reading): Step {
        val stepped = step(s, r)
        // The step itself may already have closed a session (unplugged at 100%).
        val old = stepped.finished ?: stepped.state.session?.takeIf { it.worthKeeping }
        return stepped.copy(
            state = stepped.state.clearPending().copy(
                session = Session(Trigger.MANUAL, r.wall, r.level),
            ),
            finished = old,
        )
    }

    private fun Reading.isFull() = plugged && (full || level >= 100)

    private fun onShare(s: EngineState, useCharge: Boolean): Double {
        val uah = s.pendOnUah + s.pendOffUah
        if (useCharge && s.fineCounter && uah > 0) return s.pendOnUah.toDouble() / uah
        val on = s.pendOnMs * ON_WEIGHT
        val total = on + s.pendOffMs
        return if (total > 0) on / total else 0.0
    }

    private fun measure(run: ChargeRun, wall: Long): CapacitySample? {
        val span = run.endLevel - run.startLevel
        if (span < MIN_CHARGE_SPAN) return null
        val mah = (run.endUah - run.startUah) / 1000.0 / span * 100
        return if (mah in 500.0..30_000.0) CapacitySample(wall, mah, span) else null
    }

    private fun EngineState.clearPending() =
        copy(pendOnMs = 0, pendOffMs = 0, pendOnUah = 0, pendOffUah = 0)

    private fun EngineState.addLife(on: Long, off: Long, onD: Double, offD: Double): EngineState {
        val a = copy(
            lifeOnMs = lifeOnMs + on, lifeOnDrop = lifeOnDrop + onD,
            lifeOffMs = lifeOffMs + off, lifeOffDrop = lifeOffDrop + offD,
        )
        val b = if (a.lifeOnMs > LIFE_LIMIT_MS) a.copy(lifeOnMs = a.lifeOnMs / 2, lifeOnDrop = a.lifeOnDrop / 2) else a
        return if (b.lifeOffMs > LIFE_LIMIT_MS * 4) b.copy(lifeOffMs = b.lifeOffMs / 2, lifeOffDrop = b.lifeOffDrop / 2) else b
    }
}

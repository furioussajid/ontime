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
    val totalMs: Long get() = onMs + offMs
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

/** A charge in progress. The counter is absolute, so missed readings in between do not matter. */
data class ChargeRun(
    val startLevel: Int,
    val startUah: Long,
    val endLevel: Int = startLevel,
    val endUah: Long = startUah,
    /** The start was read just as the level changed, which is more exact than mid-level. */
    val edge: Boolean = false,
)

data class CapacitySample(val wall: Long, val mah: Double, val weight: Int) {
    companion object {
        /** Read directly at a confirmed full charge. */
        const val FULL = 100
    }
}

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
    /** Highest counter reading while at 100%, and whether the phone confirmed it was full. */
    val fullUah: Long? = null,
    val fullSure: Boolean = false,
)

data class Step(
    val state: EngineState,
    val finished: Session? = null,
    val onMsAdded: Long = 0,
    val onDropAdded: Double = 0.0,
    val capacity: List<CapacitySample> = emptyList(),
)

/** Screen-on time since the previous reading, taken from Android's log. Null when it cannot be known. */
data class Span(val onMs: Long?)

object Engine {
    /** Typical screen-on drain relative to screen-off, used when charge data is too coarse. */
    private const val ON_WEIGHT = 8.0
    private const val MIN_CHARGE_SPAN = 20
    private const val FULL_ENOUGH = 95
    private const val LIFE_LIMIT_MS = 40L * 3_600_000

    fun step(s: EngineState, r: Reading, span: Span? = null): Step {
        val last = s.last ?: return Step(s.copy(last = r, armed = r.isFull()))
        var state = s
        var onAdd = 0L
        var onDropAdd = 0.0

        if (last.level == r.level && last.uah != null && r.uah != null && last.uah != r.uah) {
            state = state.copy(fineCounter = true)
        }

        if (!last.plugged) {
            val sameBoot = last.boot == r.boot
            val dt = if (sameBoot) (r.elapsed - last.elapsed).coerceAtLeast(0)
            else (r.wall - last.wall).coerceAtLeast(0)
            val unknown = span != null && span.onMs == null
            onAdd = when {
                span != null -> (span.onMs ?: 0).coerceIn(0, dt)
                last.screenOn -> dt
                else -> 0
            }
            // Time spent powered off is not standby time.
            val offAdd = if (unknown || !sameBoot) 0 else dt - onAdd
            val spent = if (last.uah != null && r.uah != null) (last.uah - r.uah).coerceAtLeast(0) else 0
            val spentOn = (spent * timeShare(onAdd, offAdd)).toLong()
            state = state.copy(
                pendOnMs = state.pendOnMs + onAdd,
                pendOffMs = state.pendOffMs + offAdd,
                pendOnUah = state.pendOnUah + spentOn,
                pendOffUah = state.pendOffUah + spent - spentOn,
            )

            val drop = (last.level - r.level).coerceAtLeast(0).toDouble()
            var offDropAdd = 0.0
            var gapDropAdd = 0.0
            if (drop > 0) {
                if (unknown) gapDropAdd = drop
                else {
                    onDropAdd = drop * onShare(state)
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

        state = followCharge(state, last, r)
        var capacity = emptyList<CapacitySample>()
        if (!r.plugged) {
            capacity = measure(state, r.wall)
            state = state.copy(charge = null, fullUah = null, fullSure = false)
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

    fun startManual(s: EngineState, r: Reading, span: Span? = null): Step {
        val stepped = step(s, r, span)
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

    private fun onShare(s: EngineState): Double {
        val uah = s.pendOnUah + s.pendOffUah
        if (s.fineCounter && uah > 0) return s.pendOnUah.toDouble() / uah
        return timeShare(s.pendOnMs, s.pendOffMs)
    }

    private fun timeShare(onMs: Long, offMs: Long): Double {
        val on = onMs * ON_WEIGHT
        val total = on + offMs
        return if (total > 0) on / total else 0.0
    }

    /** Corrects a session whose screen-on time was miscounted, keeping its total time and drain. */
    fun repair(s: EngineState, onMs: Long): EngineState {
        val x = s.session ?: return s
        val on = onMs.coerceIn(0, x.onMs + x.offMs)
        val off = x.onMs + x.offMs - on
        val onDrop = (x.onDrop + x.offDrop) * timeShare(on, off)
        val offDrop = x.onDrop + x.offDrop - onDrop
        return s.copy(
            session = x.copy(onMs = on, offMs = off, onDrop = onDrop, offDrop = offDrop),
            lifeOnMs = on, lifeOffMs = off, lifeOnDrop = onDrop, lifeOffDrop = offDrop,
        )
    }

    /** Works from any two readings, so a charge still counts if the app slept through most of it. */
    private fun followCharge(s: EngineState, last: Reading, r: Reading): EngineState {
        val uah = r.uah ?: return s
        val rising = r.level > last.level
        if (!r.plugged && !rising) return s
        if (r.level >= 100) {
            return s.copy(fullUah = maxOf(s.fullUah ?: 0, uah), fullSure = s.fullSure || (r.plugged && r.full))
        }
        val run = s.charge
        val next = when {
            run == null || r.level < run.endLevel ->
                if (rising && last.uah != null) ChargeRun(last.level, last.uah, r.level, uah) else ChargeRun(r.level, uah)
            r.level == run.endLevel -> run
            !run.edge && run.startLevel == run.endLevel && r.level == run.endLevel + 1 ->
                ChargeRun(r.level, uah, edge = true)
            else -> run.copy(endLevel = r.level, endUah = uah)
        }
        return s.copy(charge = next)
    }

    /** Up to two independent results: the reading at full, and the charge counted on the way up. */
    private fun measure(s: EngineState, wall: Long): List<CapacitySample> {
        // A counter that only moves with the level is calculated from it, and proves nothing.
        if (!s.fineCounter) return emptyList()
        val out = ArrayList<CapacitySample>(2)
        fun add(mah: Double, weight: Int) {
            if (mah in 500.0..30_000.0) out += CapacitySample(wall + out.size, mah, weight)
        }
        s.fullUah?.let { add(it / 1000.0, if (s.fullSure) CapacitySample.FULL else 60) }
        s.charge?.let { run ->
            val span = run.endLevel - run.startLevel
            if (span >= MIN_CHARGE_SPAN) add((run.endUah - run.startUah) / 1000.0 / span * 100, span.coerceAtMost(99))
        }
        return out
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

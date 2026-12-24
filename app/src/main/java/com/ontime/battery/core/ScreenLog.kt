package com.ontime.battery.core

/**
 * Adds up screen-on time from a list of events in time order.
 *
 * After a crash or an empty battery Android records a start-up but no shutdown, so an open stretch
 * is closed at the last moment the phone was known to be running, never at the start-up itself.
 */
class ScreenLog(private val from: Long, onAtStart: Boolean) {
    enum class Kind { ON, OFF, STARTUP, OTHER }

    private var total = 0L
    private var since = if (onAtStart) from else -1L
    private var alive = from

    fun add(kind: Kind, at: Long) {
        when (kind) {
            Kind.ON -> if (since < 0) since = at
            Kind.OFF -> close(at)
            Kind.STARTUP -> {
                close(alive)
                since = at
            }
            Kind.OTHER -> Unit
        }
        alive = at
    }

    fun total(to: Long): Long {
        close(to)
        return total
    }

    private fun close(at: Long) {
        if (since >= 0) total += (at - since).coerceAtLeast(0)
        since = -1
    }
}

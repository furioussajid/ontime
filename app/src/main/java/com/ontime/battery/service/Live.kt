package com.ontime.battery.service

import com.ontime.battery.core.ChargeLog
import com.ontime.battery.core.EngineState
import kotlinx.coroutines.flow.MutableStateFlow

data class LiveState(
    val engine: EngineState,
    val tempC: Float,
    val voltage: Int,
    val health: Int,
    /** Cycle count reported by the phone itself, Android 14 and later. */
    val cycles: Int?,
    /** Changes whenever stored history changes, so screens know when to reload. */
    val revision: Int,
    /** The charge in progress. */
    val charge: ChargeLog? = null,
)

/** The service publishes here and the screens read from it; both run in one process. */
object Live {
    val state = MutableStateFlow<LiveState?>(null)
}

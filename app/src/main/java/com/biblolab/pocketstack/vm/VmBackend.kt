package com.biblolab.pocketstack.vm

import com.biblolab.pocketstack.docker.VmPhase

import kotlinx.coroutines.flow.StateFlow

/** Result of probing whether a backend can run on this device. */
data class BackendProbe(
    val available: Boolean,
    val summary: String,
    val notes: List<String> = emptyList(),
)

/**
 * Clean boundary between the Android app and the thing that actually runs the
 * Linux guest. QEMU TCG is the first implementation; AVF/Gunyah can slot in
 * later without the UI caring.
 */
interface VmBackend {
    val id: String
    val displayName: String
    val phase: StateFlow<VmPhase>
    suspend fun probe(): BackendProbe
    suspend fun start()
    suspend fun stop()
}

package com.biblolab.pocketstack.vm

import com.biblolab.pocketstack.docker.VmPhase

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class AvfPermissionReport(
    val sdkInt: Int,
    val featurePresent: Boolean,
    val manageVirtualMachineGranted: Boolean,
    val useCustomVirtualMachineGranted: Boolean,
    val vmBinaryPresent: Boolean,
    val vhostVsockPresent: Boolean,
    val hypervisorProperties: List<Pair<String, String>>,
    val binderReachable: Boolean,
    val capability: AvfBackend.Capability,
) {
    val readyForDirectTest: Boolean
        get() = featurePresent && manageVirtualMachineGranted && useCustomVirtualMachineGranted

    val summary: String
        get() = when {
            readyForDirectTest -> "AVF permissions granted — backend boot is the next step"
            featurePresent && hypervisorProperties.isNotEmpty() ->
                "AVF/Gunyah present, but the app permissions are not granted yet"
            featurePresent -> "Virtualization feature present, no hypervisor properties exposed"
            else -> "No AVF support reported on this device"
        }
}

/**
 * Probe-only AVF/Gunyah backend for the prototype. It reports what the device
 * exposes and whether the two development permissions are granted, without
 * pretending to boot a VM yet.
 */
class AvfStubBackend(private val context: Context) : VmBackend {

    override val id: String = "avf"
    override val displayName: String = "AVF / Gunyah (probe only)"

    private val _phase = MutableStateFlow<VmPhase>(VmPhase.Idle)
    override val phase: StateFlow<VmPhase> = _phase

    fun report(): AvfPermissionReport {
        val manage = ContextCompat.checkSelfPermission(
            context,
            "android.permission.MANAGE_VIRTUAL_MACHINE",
        ) == PackageManager.PERMISSION_GRANTED
        val custom = ContextCompat.checkSelfPermission(
            context,
            "android.permission.USE_CUSTOM_VIRTUAL_MACHINE",
        ) == PackageManager.PERMISSION_GRANTED
        val capability = AvfBackend(context).capability()
        return AvfPermissionReport(
            sdkInt = android.os.Build.VERSION.SDK_INT,
            featurePresent = context.packageManager.hasSystemFeature(
                "android.software.virtualization_framework",
            ),
            manageVirtualMachineGranted = manage,
            useCustomVirtualMachineGranted = custom,
            vmBinaryPresent = File("/apex/com.android.virt/bin/vm").exists(),
            vhostVsockPresent = File("/dev/vhost-vsock").exists(),
            hypervisorProperties = capability.properties,
            binderReachable = capability.binderReachable,
            capability = capability,
        )
    }

    override suspend fun probe(): BackendProbe {
        val r = report()
        return BackendProbe(
            available = r.readyForDirectTest,
            summary = r.summary,
            notes = r.hypervisorProperties.map { (k, v) -> "$k=$v" },
        )
    }

    override suspend fun start() {
        throw UnsupportedOperationException("AVF boot is not implemented in this prototype.")
    }

    override suspend fun stop() {
        _phase.value = VmPhase.Idle
    }
}

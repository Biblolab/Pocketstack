package com.biblolab.vmdroid.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.biblolab.vmdroid.core.LocalGraph
import com.biblolab.vmdroid.docker.VmPhase
import com.biblolab.vmdroid.ui.components.AppleSlider
import com.biblolab.vmdroid.ui.components.FilledAction
import com.biblolab.vmdroid.ui.components.GroupBody
import com.biblolab.vmdroid.ui.components.Hairline
import com.biblolab.vmdroid.ui.components.InsetGroup
import com.biblolab.vmdroid.ui.components.LargeTitleScaffold
import com.biblolab.vmdroid.ui.components.MinTouchTarget
import com.biblolab.vmdroid.ui.components.MonoText
import com.biblolab.vmdroid.ui.components.OutlineAction
import com.biblolab.vmdroid.ui.components.StatusBadge
import com.biblolab.vmdroid.ui.components.TapTag
import com.biblolab.vmdroid.ui.components.rememberHaptics
import com.biblolab.vmdroid.ui.theme.AppTheme
import com.biblolab.vmdroid.vm.AssetKind
import com.biblolab.vmdroid.vm.AvfPermissionReport
import com.biblolab.vmdroid.vm.OnDeviceAdb
import com.biblolab.vmdroid.vm.parseHostPort
import com.biblolab.vmdroid.vm.HypervisorReport
import com.biblolab.vmdroid.vm.VmService
import kotlinx.coroutines.launch

@Composable
fun VmScreen() {
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val haptics = rememberHaptics()

    val phase by graph.vm.phase.collectAsState()
    val accelerator by graph.vm.accelerator.collectAsState()
    val consoleLines by graph.vm.consoleLines.collectAsState()
    val bootLog by graph.vm.bootLog.collectAsState()
    val settings by graph.settings.settings.collectAsState(initial = null)

    var assetReport by remember { mutableStateOf(graph.assets.report()) }
    var hyp by remember { mutableStateOf<HypervisorReport?>(null) }
    var avfReport by remember { mutableStateOf<AvfPermissionReport?>(null) }
    val adb = remember(context) { OnDeviceAdb(context) }
    var pairTarget by remember { mutableStateOf("") }
    var pairCode by remember { mutableStateOf("") }
    var manualTarget by remember { mutableStateOf("") }
    var showManualConnect by remember { mutableStateOf(false) }
    var lastPairHost by remember { mutableStateOf("127.0.0.1") }
    var adbBusy by remember { mutableStateOf(false) }
    var adbLog by remember { mutableStateOf("") }
    var avfBusy by remember { mutableStateOf(false) }
    var avfNote by remember { mutableStateOf("") }

    fun recheckAvf() {
        if (avfBusy) return
        avfBusy = true
        avfNote = "Checking…"
        scope.launch {
            var r = graph.avf.report()
            if (!r.readyForDirectTest && adb.available) {
                val g = adb.grantConnected()
                if (g.output.isNotBlank()) adbLog = g.output
                r = graph.avf.report()
            }
            avfReport = r
            avfNote = when {
                r.readyForDirectTest -> "Both permissions are granted."
                else -> "Not granted yet. The adb log under Wireless debugging shows why."
            }
            avfBusy = false
        }
    }

    fun openDeveloperSettings() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { adbLog = "Could not open Developer options: ${it.message}" }
    }

    fun testAdbHelper() {
        if (adbBusy) return
        adbBusy = true
        adbLog = "Testing ADB helper…"
        scope.launch {
            val r = if (adb.available) adb.version() else com.biblolab.vmdroid.vm.AdbResult(-1, "ADB helper cannot run: ${adb.diagnostics()}")
            adbLog = r.output
            adbBusy = false
        }
    }

    fun pairAndGrantWireless() {
        if (adbBusy) return
        val target = parseHostPort(pairTarget)
        val code = pairCode.trim()
        if (target == null || code.isBlank()) {
            adbLog = "Enter the IP:Port and Wi-Fi pairing code from the pairing popup."
            return
        }
        adbBusy = true
        adbLog = "Pairing…"
        lastPairHost = target.host
        showManualConnect = false
        scope.launch {
            val r = adb.pairAndGrant(target, code)
            adbLog = r.output.ifBlank { if (r.ok) "Done." else "Failed." }
            if (r.ok) pairCode = ""
            if (r.needsManualConnect) showManualConnect = true
            avfReport = graph.avf.report()
            adbBusy = false
        }
    }

    fun connectManualAndGrant() {
        if (adbBusy) return
        val target = parseHostPort(manualTarget, lastPairHost.ifBlank { "127.0.0.1" })
        if (target == null) {
            adbLog = "Enter the IP:Port shown on the main Wireless debugging screen."
            return
        }
        adbBusy = true
        adbLog = "Connecting and granting…"
        scope.launch {
            val r = adb.connectAndGrant(target)
            adbLog = r.output.ifBlank { if (r.ok) "Done." else "Failed." }
            if (r.ok) showManualConnect = false
            avfReport = graph.avf.report()
            adbBusy = false
        }
    }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var mirror by remember { mutableStateOf("") }
    var showQemuLog by remember { mutableStateOf(false) }
    var consoleInput by remember { mutableStateOf("") }
    val consoleScroll = rememberScrollState()

    LaunchedEffect(Unit) {
        mirror = graph.assets.snapshotSettings().assetMirror
        assetReport = graph.assets.report()
        hyp = graph.vm.hypervisorReport()
        avfReport = graph.avf.report()
    }

    LaunchedEffect(consoleLines) {
        if (consoleLines.isNotEmpty()) consoleScroll.scrollTo(Int.MAX_VALUE)
    }

    val pickKernel = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busyMessage = "Importing kernel…"
            runCatching { graph.assets.import(uri, AssetKind.KERNEL) }
                .onSuccess { busyMessage = it }
                .onFailure { busyMessage = "Import failed: ${it.message}" }
            assetReport = graph.assets.report()
        }
    }
    val pickInitramfs = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busyMessage = "Importing initramfs…"
            runCatching { graph.assets.import(uri, AssetKind.INITRAMFS) }
                .onSuccess { busyMessage = it }
                .onFailure { busyMessage = "Import failed: ${it.message}" }
            assetReport = graph.assets.report()
        }
    }
    val pickRootfs = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            busyMessage = "Importing root filesystem (this can take a minute)…"
            runCatching { graph.assets.import(uri, AssetKind.ROOTFS) }
                .onSuccess { busyMessage = it }
                .onFailure { busyMessage = "Import failed: ${it.message}" }
            assetReport = graph.assets.report()
        }
    }

    val requestNotifPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) VmService.start(context)
    }

    var logNote by remember { mutableStateOf("") }

    fun buildLogs(): String = buildString {
        val appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "?"
        appendLine("Vmdroid $appVersion")
        appendLine("phase: $phase")
        appendLine("accelerator: $accelerator")
        (phase as? VmPhase.Booting)?.let { appendLine("booting: ${it.message}") }
        (phase as? VmPhase.Failed)?.let { appendLine("failure: ${it.message}") }
        appendLine(
            "assets: kernel=${assetReport.kernel != null} " +
                "initramfs=${assetReport.initramfs != null} " +
                "rootfs=${assetReport.rootfs != null} " +
                "qemu=${assetReport.qemuBinary != null}"
        )
        settings?.let { s ->
            appendLine(
                "settings: sshPort=${s.sshPort} daemonPort=${s.daemonPort} " +
                    "ramMb=${s.vmRamMb} cpus=${s.vmCpus} mirror=${s.assetMirror}"
            )
        }
        appendLine("avf: ${avfReport?.summary ?: "not checked"}")
        appendLine()
        appendLine("=== Terminal ===")
        appendLine(consoleLines.takeLast(200).joinToString("\n").ifBlank { "(empty)" })
        appendLine()
        appendLine("=== ADB ===")
        appendLine(adbLog.ifBlank { "(empty)" })
        appendLine()
        appendLine("=== qemu.log ===")
        val qemu = runCatching { graph.vm.logTail(300) }.getOrDefault("")
        appendLine(qemu.ifBlank { bootLog.joinToString("\n") }.ifBlank { "(empty)" })
    }

    fun copyLogs() {
        runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("Vmdroid logs", buildLogs()))
            logNote = "Copied to clipboard."
        }.onFailure { logNote = "Copy failed: ${it.message}" }
    }

    val saveLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val stream = context.contentResolver.openOutputStream(uri)
                    ?: error("Cannot open the selected file")
                stream.use { it.write(buildLogs().toByteArray()) }
            }.onSuccess { logNote = "Log file saved." }
                .onFailure { logNote = "Save failed: ${it.message}" }
        }
    }

    fun startVm() {
        haptics.success()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            VmService.start(context)
        }
    }

    LargeTitleScaffold(
        title = "Vmdroid",
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                "Prototype companion runtime: a plain Ubuntu 24.04 guest runs inside a QEMU TCG VM. " +
                    "No Docker or Dockhand is preinstalled — log in with the Terminal below and follow your " +
                    "Pangolin guide. Stop the VM before changing its resources.",
                style = MaterialTheme.typography.bodySmall,
                color = AppTheme.colors.labelSecondary,
            )

            // ------------------------------------------------------- runtime
            InsetGroup(header = "Runtime") {
                GroupBody {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusBadge(
                            when (phase) {
                                is VmPhase.Idle -> "stopped"
                                is VmPhase.Booting -> "booting"
                                is VmPhase.Running -> "running"
                                is VmPhase.Stopping -> "stopping"
                                is VmPhase.Failed -> "failed"
                            }
                        )
                        Spacer(Modifier.weight(1f))
                        if (phase is VmPhase.Booting) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Terminal below — root / vmdroid · SSH 127.0.0.1:${settings?.sshPort ?: 2222}",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Ports: 127.0.0.1:8080 → 80 · 127.0.0.1:8443 → 443 · 127.0.0.1:${settings?.daemonPort ?: 3000} → 3000",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppTheme.colors.labelSecondary,
                    )
                    (phase as? VmPhase.Booting)?.let { boot ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            boot.message,
                            style = MaterialTheme.typography.labelMedium,
                            color = AppTheme.colors.labelSecondary,
                        )
                    }
                    (phase as? VmPhase.Failed)?.let { failed ->
                        Spacer(Modifier.height(8.dp))
                        MonoText(failed.message.take(600), color = AppTheme.colors.statusError)
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledAction(
                            label = "Start",
                            onClick = { startVm() },
                            enabled = phase is VmPhase.Idle || phase is VmPhase.Failed,
                            modifier = Modifier.weight(1f),
                        )
                        OutlineAction(
                            label = "Stop",
                            onClick = { haptics.warning(); VmService.stop(context) },
                            enabled = phase is VmPhase.Running || phase is VmPhase.Booting,
                            destructive = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // ----------------------------------------------------- resources
            InsetGroup(header = "Resources", footer = "Changes apply the next time the VM starts.") {
                GroupBody {
                    val s = settings
                    if (s == null) {
                        Text(
                            "Loading…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = AppTheme.colors.labelSecondary,
                        )
                    } else {
                        Row {
                            Text("Memory", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(
                                "${s.vmRamMb} MB",
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppTheme.colors.labelSecondary,
                            )
                        }
                        AppleSlider(
                            value = s.vmRamMb.toFloat(),
                            onValueChange = { scope.launch { graph.settings.setVmRamMb((it / 128).toInt() * 128) } },
                            valueRange = 512f..4096f,
                        )
                        Spacer(Modifier.height(4.dp))
                        val cores = Runtime.getRuntime().availableProcessors()
                        Row {
                            Text("Processors", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            Text(
                                "${s.vmCpus} of $cores",
                                style = MaterialTheme.typography.bodyMedium,
                                color = AppTheme.colors.labelSecondary,
                            )
                        }
                        AppleSlider(
                            value = s.vmCpus.toFloat(),
                            onValueChange = { scope.launch { graph.settings.setVmCpus(it.toInt()) } },
                            valueRange = 1f..cores.toFloat().coerceAtLeast(1f),
                            steps = (cores - 2).coerceAtLeast(0),
                        )
                    }
                }
            }

            // ---------------------------------------------------- hypervisor
            InsetGroup(
                header = "Hypervisor",
                footer = hyp?.summary,
            ) {
                val report = hyp
                if (report == null) {
                    GroupBody {
                        Text(
                            "Probing device capabilities…",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppTheme.colors.labelSecondary,
                        )
                    }
                } else {
                    CapabilityRow(
                        "Software emulation (TCG)",
                        true,
                        "Always available, every arm64 device",
                    )
                    Hairline(startIndent = 52.dp)
                    CapabilityRow(
                        "KVM via /dev/kvm",
                        report.kvmDeviceAccessible,
                        if (report.kvmDeviceAccessible) "Near-native speed, selected automatically at boot"
                        else "Needs root, or a ROM that exposes /dev/kvm to apps",
                    )
                    Hairline(startIndent = 52.dp)
                    CapabilityRow(
                        "Android Virtualization Framework",
                        report.avfLikely,
                        if (report.avfLikely) "Present, but stock SELinux blocks app access — see docs/AVF_BACKEND.md"
                        else "Not exposed by this device",
                    )
                    Hairline(startIndent = 16.dp)
                    GroupBody {
                        Text(
                            "${if (phase is VmPhase.Running) "Using" else "Will use"}: ${accelerator.label}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }

            // ------------------------------------------------------ backends
            InsetGroup(
                header = "Backends",
                footer = "QEMU TCG is the active runtime. AVF/Gunyah is probe-only in this prototype.",
            ) {
                CapabilityRow(
                    "QEMU TCG",
                    true,
                    graph.vm.displayName + " · software emulation",
                )
                Hairline(startIndent = 52.dp)
                CapabilityRow(
                    "AVF / Gunyah",
                    avfReport?.readyForDirectTest == true,
                    avfReport?.summary ?: "Probing…",
                )
            }

            // ------------------------------------------------- AVF permissions
            InsetGroup(
                header = "AVF permissions",
                footer = "Recheck AVF reconnects with the saved adb key, retries the two grants, and refreshes the rows. No re-pairing needed after an app update.",
            ) {
                val r = avfReport
                if (r == null) {
                    GroupBody {
                        Text(
                            "Probing AVF/Gunyah permissions…",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppTheme.colors.labelSecondary,
                        )
                    }
                } else {
                    CapabilityRow("Virtualization feature", r.featurePresent, "android.software.virtualization_framework")
                    Hairline(startIndent = 52.dp)
                    CapabilityRow("MANAGE_VIRTUAL_MACHINE", r.manageVirtualMachineGranted, "android.permission.MANAGE_VIRTUAL_MACHINE")
                    Hairline(startIndent = 52.dp)
                    CapabilityRow("USE_CUSTOM_VIRTUAL_MACHINE", r.useCustomVirtualMachineGranted, "android.permission.USE_CUSTOM_VIRTUAL_MACHINE")
                    Hairline(startIndent = 52.dp)
                    CapabilityRow("vm binary", r.vmBinaryPresent, "/apex/com.android.virt/bin/vm")
                    Hairline(startIndent = 52.dp)
                    CapabilityRow("/dev/vhost-vsock", r.vhostVsockPresent, "present (app access may still be denied)")
                    Hairline(startIndent = 52.dp)
                    CapabilityRow("VirtualizationService binder", r.binderReachable, r.capability.headline)
                    Hairline(startIndent = 16.dp)
                    GroupBody {
                        if (r.hypervisorProperties.isNotEmpty()) {
                            Text(
                                r.hypervisorProperties.joinToString("  ·  ") { (k, v) -> "$k=$v" },
                                style = MaterialTheme.typography.labelMedium,
                                color = AppTheme.colors.labelSecondary,
                            )
                            Spacer(Modifier.height(8.dp))
                        }
                        if (!r.readyForDirectTest) {
                            MonoText(
                                "adb shell pm grant ${context.packageName} android.permission.MANAGE_VIRTUAL_MACHINE\n" +
                                    "adb shell pm grant ${context.packageName} android.permission.USE_CUSTOM_VIRTUAL_MACHINE",
                                modifier = Modifier.fillMaxWidth(),
                                color = AppTheme.colors.labelSecondary,
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        TapTag(
                            label = if (avfBusy) "Checking…" else "Recheck AVF",
                            onClick = { recheckAvf() },
                        )
                        if (avfNote.isNotBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                avfNote,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (avfReport?.readyForDirectTest == true) AppTheme.colors.statusRunning else AppTheme.colors.statusWarn,
                            )
                        }
                    }
                }
            }

            // ---------------------------------------- on-device adb pairing
            InsetGroup(
                header = "Grant over Wireless debugging",
                footer = "Wireless debugging is in Developer options. Vmdroid auto-detects the connection port after pairing.",
            ) {
                GroupBody {
                    Text(
                        "1. Open Developer options and enable Wireless debugging.\n" +
                            "2. Tap Pair device with pairing code. Enter the IP:Port and Wi-Fi pairing code from that popup, then tap Pair & grant.",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppTheme.colors.labelSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlineAction(
                            label = "Developer options",
                            onClick = { openDeveloperSettings() },
                            modifier = Modifier.weight(1f),
                        )
                        OutlineAction(
                            label = "Test ADB",
                            onClick = { testAdbHelper() },
                            enabled = !adbBusy,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (adb.available) "ADB helper: ready" else "ADB helper: not runnable — ${adb.diagnostics()}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (adb.available) AppTheme.colors.labelSecondary else AppTheme.colors.statusError,
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = pairTarget,
                        onValueChange = { pairTarget = it.trim().take(64) },
                        label = { Text("Pairing IP:Port") },
                        placeholder = { Text("192.168.1.50:37000") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = pairCode,
                            onValueChange = { pairCode = it.filter(Char::isDigit).take(6) },
                            label = { Text("Wi-Fi pairing code") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledAction(
                            label = "Pair & grant",
                            onClick = { pairAndGrantWireless() },
                            enabled = !adbBusy,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (showManualConnect) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            "Paired, but the connection port wasn't found automatically. Open the main Wireless debugging screen and enter its IP:Port:",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppTheme.colors.statusWarn,
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = manualTarget,
                            onValueChange = { manualTarget = it.trim().take(64) },
                            label = { Text("Connection IP:Port") },
                            placeholder = { Text("192.168.1.50:41234") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlineAction(
                            label = "Connect & grant",
                            onClick = { connectManualAndGrant() },
                            enabled = !adbBusy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    MonoText(
                        adbLog.ifBlank { "ADB output will appear here. Tap Test ADB or Pair & grant." }.takeLast(3000),
                        modifier = Modifier.fillMaxWidth(),
                        color = AppTheme.colors.labelSecondary,
                    )
                }
            }

            // -------------------------------------------------------- assets
            InsetGroup(
                header = "VM assets",
                footer = if (!assetReport.allPresent) "The VM can't start until all three files are present."
                else "Built by tools/build-vm-image.sh; the mirror URL is prefilled.",
            ) {
                AssetRow("Kernel", assetReport.kernel != null, "vmlinuz-virt · Ubuntu 24.04 kernel (~18 MB)") { pickKernel.launch("*/*") }
                Hairline(startIndent = 52.dp)
                AssetRow("Initramfs", assetReport.initramfs != null, "initramfs-virt · virtio + ext4 (~19 MB)") { pickInitramfs.launch("*/*") }
                Hairline(startIndent = 52.dp)
                AssetRow("Root filesystem", assetReport.rootfs != null, "rootfs.img · ~6 GB image, plain Ubuntu + SSH") { pickRootfs.launch("*/*") }
                Hairline(startIndent = 52.dp)
                AssetRow("QEMU", assetReport.qemuBinary != null, "Bundled in the APK", onImport = null)
                Hairline(startIndent = 16.dp)
                GroupBody {
                    OutlinedTextField(
                        value = mirror,
                        onValueChange = { mirror = it },
                        label = { Text("Asset mirror URL") },
                        placeholder = { Text("https://…/releases/download/v1") },
                        singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FilledAction(
                            label = "Download all",
                            enabled = mirror.startsWith("http"),
                            modifier = Modifier.weight(1f),
                            onClick = {
                                scope.launch {
                                    busyMessage = "Downloading…"
                                    runCatching {
                                        graph.settings.setAssetMirror(mirror)
                                        graph.assets.downloadAll(mirror) { msg, frac ->
                                            busyMessage = if (frac != null) "$msg ${(frac * 100).toInt()}%" else msg
                                        }
                                    }
                                        .onSuccess { busyMessage = it }
                                        .onFailure { busyMessage = "Download failed: ${it.message}" }
                                    assetReport = graph.assets.report()
                                }
                            },
                        )
                        OutlineAction(
                            label = "Rescan",
                            icon = Icons.Filled.Refresh,
                            onClick = { assetReport = graph.assets.report() },
                        )
                    }
                    busyMessage?.let {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            it,
                            style = MaterialTheme.typography.labelMedium,
                            color = AppTheme.colors.labelSecondary,
                        )
                    }
                }
            }

            // ------------------------------------------------------ terminal
            InsetGroup(
                header = "Terminal",
                footer = "Ubuntu login on ttyAMA0 — root / vmdroid. Type or paste a command, then tap Send.",
            ) {
                GroupBody {
                    SelectionContainer {
                        MonoText(
                            consoleLines.takeLast(200).joinToString("\n")
                                .ifBlank { "Boot output and the Ubuntu login prompt appear here." },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp)
                                .verticalScroll(consoleScroll),
                            color = AppTheme.colors.labelSecondary,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = consoleInput,
                            onValueChange = { consoleInput = it },
                            placeholder = { Text("Type a command…") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        TapTag(
                            label = "Send",
                            onClick = {
                                graph.vm.sendConsole(consoleInput)
                                consoleInput = ""
                            },
                        )
                    }
                }
            }

            // --------------------------------------------------- diagnostics
            InsetGroup(header = "Diagnostics") {
                GroupBody {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TapTag(
                            label = if (showQemuLog) "Hide qemu.log" else "Show qemu.log",
                            onClick = { showQemuLog = !showQemuLog },
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TapTag(label = "Copy logs", onClick = { copyLogs() })
                        TapTag(
                            label = "Save log file",
                            onClick = { saveLogLauncher.launch("vmdroid-logs.txt") },
                        )
                    }
                    if (logNote.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            logNote,
                            style = MaterialTheme.typography.labelMedium,
                            color = AppTheme.colors.labelSecondary,
                        )
                    }
                    if (showQemuLog) {
                        Spacer(Modifier.height(8.dp))
                        SelectionContainer {
                            MonoText(
                                bootLog.joinToString("\n").ifBlank { "(no output yet)" },
                                modifier = Modifier.fillMaxWidth().height(200.dp),
                                color = AppTheme.colors.labelSecondary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Capability rows pair the tint with a filled/hollow glyph, so availability
 * survives a colour-blind reading of the screen.
 */
@Composable
private fun CapabilityRow(label: String, ok: Boolean, hint: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (ok) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = if (ok) "Available" else "Unavailable",
            tint = if (ok) AppTheme.colors.statusRunning else AppTheme.colors.labelTertiary,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.labelSecondary)
        }
    }
}

@Composable
private fun AssetRow(label: String, present: Boolean, hint: String, onImport: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (present) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = if (present) "Present" else "Missing",
            tint = if (present) AppTheme.colors.statusRunning else AppTheme.colors.statusWarn,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(hint, style = MaterialTheme.typography.labelMedium, color = AppTheme.colors.labelSecondary)
        }
        if (!present && onImport != null) {
            TextButton(onClick = onImport, modifier = Modifier.height(MinTouchTarget)) {
                Text("Import", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

package com.biblolab.vmdroid.vm

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class AdbResult(
    val exitCode: Int,
    val output: String,
    val needsManualConnect: Boolean = false,
) {
    val ok: Boolean get() = exitCode == 0
}

data class HostPort(val host: String, val port: Int) {
    val target: String
        get() = if (host.contains(':')) "[$host]:$port" else "$host:$port"
}

/** Accepts `192.168.1.5:37000`, `[::1]:37000`, or a bare port (uses defaultHost). */
fun parseHostPort(input: String, defaultHost: String = "127.0.0.1"): HostPort? {
    val raw = input.trim()
    if (raw.isEmpty()) return null
    if (raw.all { it.isDigit() }) {
        val port = raw.toIntOrNull() ?: return null
        return if (port in 1..65535) HostPort(defaultHost, port) else null
    }
    val host: String
    val portText: String
    if (raw.startsWith("[")) {
        val end = raw.indexOf(']')
        if (end <= 1) return null
        host = raw.substring(1, end)
        if (end + 2 > raw.length || raw[end + 1] != ':') return null
        portText = raw.substring(end + 2)
    } else {
        val colon = raw.lastIndexOf(':')
        if (colon <= 0 || colon == raw.length - 1) return null
        host = raw.substring(0, colon)
        portText = raw.substring(colon + 1)
    }
    val port = portText.toIntOrNull() ?: return null
    if (port !in 1..65535 || host.isBlank()) return null
    return HostPort(host, port)
}

/**
 * Runs the bundled Termux adb client from nativeLibraryDir for on-device
 * Wireless debugging: pair, discover the connection port over mDNS, connect,
 * and grant the two AVF development permissions.
 */
class OnDeviceAdb(private val context: Context) {

    private val binary: File
        get() = File(context.applicationInfo.nativeLibraryDir, "libadb.so")

    fun ensureExecutable(): Boolean {
        val file = binary
        if (!file.exists()) return false
        if (file.canExecute()) return true
        runCatching { file.setExecutable(true, true) }
        return file.canExecute()
    }

    val available: Boolean
        get() = ensureExecutable()

    fun diagnostics(): String {
        val file = binary
        return "path=${file.absolutePath} exists=${file.exists()} canExecute=${file.canExecute()}"
    }

    private suspend fun run(vararg args: String, timeoutSec: Long = 45): AdbResult = withContext(Dispatchers.IO) {
        if (!available) {
            return@withContext AdbResult(-1, "ADB helper is missing from this APK (libadb.so).")
        }
        try {
            val home = File(context.filesDir, "adbhome").apply { mkdirs() }
            val pb = ProcessBuilder(listOf(binary.absolutePath) + args)
                .directory(context.filesDir)
                .redirectErrorStream(true)
            val env = pb.environment()
            env["HOME"] = home.absolutePath
            env["TMPDIR"] = context.cacheDir.absolutePath
            env["LD_LIBRARY_PATH"] = context.applicationInfo.nativeLibraryDir
            env["ANDROID_ADB_SERVER_PORT"] = "5038"
            val proc = pb.start()
            val out = StringBuilder()
            val reader = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { out.appendLine(it) }
                    }
                }
            }
            reader.start()
            if (!proc.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                reader.join(1000)
                return@withContext AdbResult(-1, "adb timed out after ${timeoutSec}s\n${out.toString().trim()}")
            }
            reader.join(1000)
            AdbResult(proc.exitValue(), out.toString().trim())
        } catch (e: Exception) {
            AdbResult(-1, e.message ?: e.toString())
        }
    }

    private suspend fun discoverConnectWithNsd(): HostPort? {
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return null
        return withContext(Dispatchers.Main) {
            withTimeoutOrNull(6000) {
                suspendCancellableCoroutine<HostPort?> { cont ->
                    var done = false
                    lateinit var discovery: NsdManager.DiscoveryListener
                    discovery = object : NsdManager.DiscoveryListener {
                        override fun onDiscoveryStarted(regType: String) = Unit
                        override fun onServiceFound(service: NsdServiceInfo) {
                            if (done) return
                            runCatching {
                                nsd.resolveService(service, object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                                    override fun onServiceResolved(info: NsdServiceInfo) {
                                        if (done) return
                                        val host = info.host?.hostAddress
                                        val port = info.port
                                        if (!host.isNullOrBlank() && port in 1..65535) {
                                            done = true
                                            runCatching { nsd.stopServiceDiscovery(discovery) }
                                            if (cont.isActive) cont.resume(HostPort(host, port))
                                        }
                                    }
                                })
                            }
                        }
                        override fun onServiceLost(service: NsdServiceInfo) = Unit
                        override fun onDiscoveryStopped(serviceType: String) = Unit
                        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                            if (done) return
                            done = true
                            if (cont.isActive) cont.resume(null)
                        }
                        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
                    }
                    cont.invokeOnCancellation { runCatching { nsd.stopServiceDiscovery(discovery) } }
                    runCatching {
                        nsd.discoverServices("_adb-tls-connect._tcp.", NsdManager.PROTOCOL_DNS_SD, discovery)
                    }.onFailure {
                        if (!done && cont.isActive) {
                            done = true
                            cont.resume(null)
                        }
                    }
                }
            }
        }
    }

    private suspend fun discoverConnectWithAdbMdns(log: StringBuilder): HostPort? {
        val result = run("mdns", "services", timeoutSec = 15)
        log.appendLine("adb mdns services:")
        if (result.output.isNotBlank()) log.appendLine(result.output)
        val line = result.output.lineSequence()
            .firstOrNull { it.contains("_adb-tls-connect._tcp") } ?: return null
        val match = Regex("(\\[[0-9a-fA-F:]+\\]|[0-9.]+):(\\d{1,5})").find(line) ?: return null
        val host = match.groupValues[1].trim('[', ']')
        val port = match.groupValues[2].toIntOrNull() ?: return null
        return if (port in 1..65535) HostPort(host, port) else null
    }

    suspend fun version(): AdbResult {
        val r = run("version")
        return r.copy(output = "adb version\n${r.output.ifBlank { "exit ${r.exitCode}" }}".trim())
    }

    suspend fun pairAndGrant(pairTarget: HostPort, code: String): AdbResult {
        val log = StringBuilder()
        if (!available) {
            return AdbResult(-1, "ADB helper cannot run: ${diagnostics()}")
        }
        val ver = run("version")
        log.appendLine(ver.output.ifBlank { "adb version exit ${ver.exitCode}" })
        if (ver.exitCode != 0) {
            return AdbResult(
                -1,
                log.toString().trim() + "\nADB client failed to start. ${diagnostics()}",
            )
        }
        log.appendLine("adb pair ${pairTarget.target}")
        val pair = run("pair", pairTarget.target, code.trim())
        log.appendLine(pair.output)
        val paired = pair.exitCode == 0 && !pair.output.contains("Failed", ignoreCase = true)
        if (!paired) {
            return AdbResult(-1, log.toString().trim() + "\nPairing failed. Check the pairing port/code and try again.")
        }

        log.appendLine("Looking for the Wireless debugging connection service…")
        val target = discoverConnectWithNsd() ?: discoverConnectWithAdbMdns(log)
        if (target == null) {
            return AdbResult(
                exitCode = 1,
                output = log.toString().trim() +
                    "\nPaired, but couldn't find the connection port automatically.\n" +
                    "Enter the IP:Port from the main Wireless debugging screen below.",
                needsManualConnect = true,
            )
        }
        log.appendLine("Found connection target ${target.target}")
        val result = connectAndGrant(target, log)
        return result
    }

    suspend fun connectAndGrant(target: HostPort, existingLog: StringBuilder? = null): AdbResult {
        val log = existingLog ?: StringBuilder()
        log.appendLine("adb connect ${target.target}")
        val connect = run("connect", target.target)
        log.appendLine(connect.output)
        val connected = connect.exitCode == 0 &&
            (connect.output.contains("connected to", ignoreCase = true) ||
                connect.output.contains("already connected", ignoreCase = true))
        if (!connected) {
            return AdbResult(-1, log.toString().trim() + "\nCould not connect. Check Wireless debugging is enabled and the port is current.")
        }
        val ok = grantPermissions(target.target, log)
        return AdbResult(if (ok) 0 else 1, log.toString().trim())
    }

    private suspend fun grantPermissions(serial: String, log: StringBuilder): Boolean {
        val permissions = listOf(
            "android.permission.MANAGE_VIRTUAL_MACHINE",
            "android.permission.USE_CUSTOM_VIRTUAL_MACHINE",
        )
        var failed = false
        for (permission in permissions) {
            val result = run("-s", serial, "shell", "pm", "grant", context.packageName, permission)
            log.appendLine("pm grant $permission -> exit ${result.exitCode}${if (result.output.isNotBlank()) ": ${result.output}" else ""}")
            if (result.exitCode != 0) failed = true
        }
        return !failed
    }

    /** Reuses an already-connected Wireless debugging device to retry the two grants. */
    suspend fun grantConnected(): AdbResult {
        if (!available) return AdbResult(-1, "ADB helper cannot run: ${diagnostics()}")
        val log = StringBuilder()
        val devices = run("devices")
        log.appendLine("adb devices")
        log.appendLine(devices.output.ifBlank { "exit ${devices.exitCode}" })
        val serials = devices.output.lineSequence()
            .map { it.trim() }
            .filter { it.endsWith("\tdevice") }
            .map { it.substringBefore("\t").trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (serials.isEmpty()) {
            log.appendLine("No connected device; trying to reconnect with the saved adb key…")
            val target = discoverConnectWithNsd() ?: discoverConnectWithAdbMdns(log)
            if (target != null) {
                log.appendLine("Found connection target ${target.target}")
                val connect = run("connect", target.target)
                log.appendLine("adb connect ${target.target}")
                log.appendLine(connect.output)
                val connected = connect.exitCode == 0 &&
                    (connect.output.contains("connected to", ignoreCase = true) ||
                        connect.output.contains("already connected", ignoreCase = true))
                if (connected) {
                    return AdbResult(if (grantPermissions(target.target, log)) 0 else 1, log.toString().trim())
                }
            }
            return AdbResult(
                -1,
                log.toString().trim() +
                    "\nCould not reconnect automatically. Use Pair & grant again (or Connect & grant).",
            )
        }
        var allOk = true
        for (serial in serials) {
            log.appendLine("Using $serial")
            if (!grantPermissions(serial, log)) allOk = false
        }
        return AdbResult(if (allOk) 0 else 1, log.toString().trim())
    }
}

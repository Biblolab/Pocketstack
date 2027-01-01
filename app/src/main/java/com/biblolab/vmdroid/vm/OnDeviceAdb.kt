package com.biblolab.vmdroid.vm

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class AdbResult(val exitCode: Int, val output: String) {
    val ok: Boolean get() = exitCode == 0
}

/**
 * Runs the bundled Termux adb client from nativeLibraryDir. Used only for the
 * on-device Wireless debugging pairing flow: Android requires a shell UID to
 * grant the two development permissions, and adb is the supported way to get
 * there without a PC.
 */
class OnDeviceAdb(private val context: Context) {

    private val binary: File
        get() = File(context.applicationInfo.nativeLibraryDir, "libadb.so")

    val available: Boolean
        get() = binary.exists() && binary.canExecute()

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

    suspend fun pair(port: Int, code: String): AdbResult {
        val result = run("pair", "127.0.0.1:$port", code.trim())
        return result.copy(output = "adb pair 127.0.0.1:$port\n${result.output}".trim())
    }

    suspend fun connectAndGrant(port: Int): AdbResult {
        val target = "127.0.0.1:$port"
        val log = StringBuilder()
        log.appendLine("adb connect $target")
        val connect = run("connect", target)
        log.appendLine(connect.output)
        val connected = connect.exitCode == 0 &&
            (connect.output.contains("connected to", ignoreCase = true) ||
                connect.output.contains("already connected", ignoreCase = true))
        if (!connected) {
            return AdbResult(-1, log.toString().trim())
        }
        val permissions = listOf(
            "android.permission.MANAGE_VIRTUAL_MACHINE",
            "android.permission.USE_CUSTOM_VIRTUAL_MACHINE",
        )
        var failed = false
        for (permission in permissions) {
            val label = "pm grant $permission"
            val result = run("-s", target, "shell", "pm", "grant", context.packageName, permission)
            log.appendLine("$label -> exit ${result.exitCode}${if (result.output.isNotBlank()) ": ${result.output}" else ""}")
            if (result.exitCode != 0) failed = true
        }
        return AdbResult(if (failed) 1 else 0, log.toString().trim())
    }
}

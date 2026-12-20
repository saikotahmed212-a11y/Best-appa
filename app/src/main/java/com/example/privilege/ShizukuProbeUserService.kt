package com.example.privilege

import android.content.Context
import android.os.Process
import androidx.annotation.Keep
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

/**
 * Shizuku / Sui UserService executing inside UID 2000 shell process.
 */
@Keep
class ShizukuProbeUserService : IShizukuProbeService.Stub {

    constructor() : super()

    @Keep
    constructor(@Suppress("UNUSED_PARAMETER") context: Context) : super()

    override fun destroy() {
        exitProcess(0)
    }

    override fun runCommand(cmd: String?): String {
        val safeCmd = cmd?.trim().orEmpty()
        if (safeCmd.isEmpty()) return "EMPTY_COMMAND"
        return runCatching {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", safeCmd))
            val out = BufferedReader(InputStreamReader(proc.inputStream)).readText()
            val err = BufferedReader(InputStreamReader(proc.errorStream)).readText()
            val code = proc.waitFor()
            buildString {
                if (out.isNotBlank()) append(out.trim())
                if (err.isNotBlank()) {
                    if (isNotEmpty()) append('\n')
                    append("ERR: ").append(err.trim())
                }
                if (isEmpty()) append("EXIT=$code")
            }
        }.getOrElse { e ->
            "IPC_ERROR: ${e.message ?: "unknown"}"
        }
    }

    override fun runVerificationProbe(): String {
        val start = System.currentTimeMillis()
        val res = runCommand("id; getprop ro.build.version.release; echo AUTOPILOT_IPC_OK")
        val latency = System.currentTimeMillis() - start
        return "$res\nUID=${Process.myUid()} LATENCY=${latency}ms"
    }
}

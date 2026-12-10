package dev.odinnpu.setup

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** Runs shell scripts through `su`. Every call asks the root manager the first time; nothing runs without it. */
object Root {
    data class Result(val code: Int, val out: String) {
        val values: Map<String, String> by lazy { parseValues(out) }
        val ok get() = code == 0
        fun tail(lines: Int = 3) = out.trim().lines().takeLast(lines).joinToString("\n")
    }

    suspend fun run(script: String, timeoutSec: Long = 90): Result = withContext(Dispatchers.IO) {
        val p = try {
            ProcessBuilder("su").redirectErrorStream(true).start()
        } catch (e: IOException) {
            return@withContext Result(-1, e.message ?: "su not found")
        }
        val output = async { p.inputStream.bufferedReader().readText() }
        try {
            p.outputStream.bufferedWriter().use { it.write(script); it.write("\nexit\n") }
        } catch (_: IOException) {
            // su closed its input: denied or crashed; the exit code says which
        }
        val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) p.destroyForcibly()
        val out = output.await()
        Result(if (finished) p.exitValue() else -2, out)
    }
}

/** `key=value` lines as a map (split at the first `=`); later keys win, other lines are ignored. */
fun parseValues(out: String): Map<String, String> {
    val map = LinkedHashMap<String, String>()
    for (line in out.lines()) {
        val eq = line.indexOf('=')
        if (eq <= 0) continue
        val key = line.substring(0, eq)
        if (key.matches(Regex("[a-z_]+"))) map[key] = line.substring(eq + 1).trim()
    }
    return map
}

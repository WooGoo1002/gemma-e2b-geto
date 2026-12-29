package com.example.engine

import android.os.Process
import java.io.File

/**
 * Best-effort unrooted Linux CPU affinity & frequency probe tailored to
 * Poco X6 Pro 5G (MediaTek Dimensity 8300-Ultra / MT6897):
 * - Cores 0..3: 4x Cortex-A510 efficiency cores (up to 2.2 GHz)
 * - Cores 4..6: 3x Cortex-A715 performance cores (up to 3.20 GHz)
 * - Core  7:    1x Cortex-A715 prime core (up to 3.35 GHz)
 *
 * Uses toybox `taskset` strictly on our own Process.myPid() and always verifies
 * the actual kernel Cpus_allowed_list from /proc/self/status so telemetry never lies.
 */
object CpuAffinityHelper {

    const val MASK_BIG_4_CORES = "0xf0" // cores 4,5,6,7 (4x Cortex-A715)
    const val MASK_6_CORES = "0xfc"     // cores 2..7 (4x A715 + 2x A510)
    const val MASK_ALL_CORES = "0xff"   // cores 0..7

    private val tasksetCandidates = listOf("/system/bin/taskset", "taskset")

    fun applyMaskToSelf(maskHex: String): String {
        val pid = Process.myPid().toString()
        val normalized = maskHex.trim().lowercase().removePrefix("0x")
        val targetMask = if (normalized.isNotEmpty()) normalized else "f0"

        var commandRan = false
        for (bin in tasksetCandidates) {
            val invoked = runCatching {
                val proc = ProcessBuilder(bin, "-ap", targetMask, pid)
                    .redirectErrorStream(true)
                    .start()
                proc.waitFor() == 0
            }.getOrDefault(false)
            if (invoked) {
                commandRan = true
                break
            }
        }

        val allowed = readAllowedCpusList()
        val (pinnedThreads, totalThreads) = countThreadsMatchingExpected(targetMask)

        return when {
            isExpectedAllowed(allowed, targetMask) -> {
                if (totalThreads > 0) "$allowed (PINNED $pinnedThreads/$totalThreads)" else "$allowed (PINNED)"
            }
            commandRan -> "$allowed (PARTIAL $pinnedThreads/$totalThreads)"
            allowed.isNotEmpty() -> "$allowed (OS BLOCKED)"
            else -> "UNAVAILABLE"
        }
    }

    fun restoreAllCores() {
        val pid = Process.myPid().toString()
        for (bin in tasksetCandidates) {
            val ok = runCatching {
                val proc = ProcessBuilder(bin, "-ap", "ff", pid)
                    .redirectErrorStream(true)
                    .start()
                proc.waitFor() == 0
            }.getOrDefault(false)
            if (ok) break
        }
    }

    fun readAllowedCpusList(): String {
        return runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("Cpus_allowed_list:") }
                    ?.substringAfter(":")
                    ?.trim()
                    .orEmpty()
            }
        }.getOrDefault("")
    }

    /**
     * Reads live scaling_cur_freq (in MHz) across Dimensity 8300-Ultra big cores (cpu4..cpu7).
     * Returns null if sysfs is inaccessible on this ROM/device.
     */
    fun readBigCoreAvgMhz(): Int? {
        val freqs = (4..7).mapNotNull { cpu ->
            runCatching {
                val raw = File("/sys/devices/system/cpu/cpu$cpu/cpufreq/scaling_cur_freq")
                    .readText()
                    .trim()
                    .toLongOrNull()
                raw?.let { (it / 1000L).toInt() }
            }.getOrNull()?.takeIf { it in 200..4500 }
        }
        return if (freqs.isEmpty()) null else freqs.sum() / freqs.size
    }

    private fun countThreadsMatchingExpected(targetMaskHex: String): Pair<Int, Int> {
        val taskDir = File("/proc/self/task")
        val children = taskDir.listFiles() ?: return 0 to 0
        var total = 0
        var matching = 0
        children.forEach { tidDir ->
            val allowed = runCatching {
                File(tidDir, "status").useLines { lines ->
                    lines.firstOrNull { it.startsWith("Cpus_allowed_list:") }
                        ?.substringAfter(":")
                        ?.trim()
                        .orEmpty()
                }
            }.getOrDefault("")
            if (allowed.isNotEmpty()) {
                total++
                if (isExpectedAllowed(allowed, targetMaskHex)) {
                    matching++
                }
            }
        }
        return matching to total
    }

    private fun isExpectedAllowed(allowedList: String, targetMaskHex: String): Boolean {
        return when (targetMaskHex.lowercase()) {
            "f0" -> allowedList == "4-7"
            "fc" -> allowedList == "2-7"
            "fe" -> allowedList == "1-7"
            "ff" -> allowedList == "0-7"
            else -> allowedList.isNotEmpty() && allowedList != "0-7"
        }
    }
}

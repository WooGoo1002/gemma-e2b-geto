package com.example.engine

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.example.model.CoreClockInfo
import com.example.model.HardwareSnapshot
import com.example.model.ProcessMemoryStats
import java.io.File

/**
 * Reads genuine Android and Linux runtime telemetry without simulation or mocks.
 */
object HardwareTelemetryProbe {

    fun capture(context: Context): HardwareSnapshot {
        val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it.isNotBlank() && it != "unknown" } ?: Build.HARDWARE
        } else {
            Build.HARDWARE
        }
        val hardwareBoard = Build.BOARD

        val totalCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cores = (0 until totalCores).map { index ->
            val maxKhz = readIntFromFile("/sys/devices/system/cpu/cpu$index/cpufreq/cpuinfo_max_freq") ?: 0
            val curKhz = readIntFromFile("/sys/devices/system/cpu/cpu$index/cpufreq/scaling_cur_freq") ?: 0
            val maxMhz = maxKhz / 1000
            val curMhz = curKhz / 1000
            val cluster = when {
                maxMhz >= 3250 -> "Prime"
                maxMhz >= 2600 -> "Perf"
                maxMhz > 0 -> "Eff"
                else -> "Core"
            }
            CoreClockInfo(
                coreIndex = index,
                currentMhz = curMhz,
                maxMhz = maxMhz,
                clusterLabel = cluster
            )
        }

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamMb = memInfo.totalMem / (1024L * 1024L)
        val availRamMb = memInfo.availMem / (1024L * 1024L)

        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val thermalCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
        } else {
            PowerManager.THERMAL_STATUS_NONE
        }
        val thermalLabel = thermalStatusLabel(thermalCode)

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        val batteryTempC = rawTemp / 10f

        val openClPath = listOf(
            "/vendor/lib64/libOpenCL.so",
            "/system/vendor/lib64/libOpenCL.so",
            "/system/lib64/libOpenCL.so",
            "/vendor/lib64/egl/libGLES_mali.so"
        ).firstOrNull { File(it).exists() }
        val openClLoadable = openClPath != null || runCatching {
            System.loadLibrary("OpenCL")
            true
        }.getOrDefault(false)

        val hasVulkan13 = context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_VERSION,
            0x403000 // Vulkan 1.3
        )
        val hasVulkanAny = context.packageManager.hasSystemFeature(
            PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL
        )
        val vulkanLabel = when {
            hasVulkan13 -> "Vulkan 1.3+"
            hasVulkanAny -> "Vulkan Supported"
            else -> "Unavailable"
        }

        val npuLib = listOf(
            "/system_ext/lib64/libneuronusdk_adapter.9.mtk.so",
            "/system_ext/lib64/libneuronusdk_adapter.mtk.so",
            "/vendor/lib64/mt6897/libneuron_runtime.7.so",
            "/vendor/lib64/mt6897/libneuron_runtime.so",
            "/vendor/lib64/libneuron_adapter_mgvi.so",
            "/vendor/lib64/libneuron_adapter.so",
            "/vendor/lib64/libneuropilot_hal_utils.so",
            "/vendor/lib64/mt6897/libneuron_adapter.so"
        ).firstOrNull { File(it).exists() }

        val matchText = "$deviceName $socModel $hardwareBoard".lowercase()
        val isPocoX6Pro = matchText.contains("poco x6 pro") ||
            matchText.contains("2311drk48") ||
            matchText.contains("duchamp") ||
            matchText.contains("mt6897") ||
            matchText.contains("8300")

        return HardwareSnapshot(
            deviceName = deviceName,
            socModel = socModel,
            hardwareBoard = hardwareBoard,
            androidRelease = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            totalCores = totalCores,
            cores = cores,
            totalRamMb = totalRamMb,
            availableRamMb = availRamMb,
            isLowMemory = memInfo.lowMemory,
            thermalStatusCode = thermalCode,
            thermalStatusLabel = thermalLabel,
            batteryTempC = batteryTempC,
            hasOpenCl = openClLoadable,
            openClSource = openClPath ?: if (openClLoadable) "System linker" else "Not found",
            hasVulkan13 = hasVulkan13,
            vulkanLabel = vulkanLabel,
            hasNeuroPilotNpu = npuLib != null,
            npuLabel = when {
                npuLib == null -> "No NeuroPilot runtime"
                npuLib.contains("adapter.9.mtk") -> "AIDL v9 (${File(npuLib).name})"
                npuLib.contains("runtime.7") -> "MT6897 v7 (${File(npuLib).name})"
                else -> "Found (${File(npuLib).name})"
            },
            isPocoX6ProMatch = isPocoX6Pro,
            sampledAtMs = System.currentTimeMillis(),
            processMemory = captureProcessMemory()
        )
    }

    /**
     * Reads real kernel process memory & page-fault counters from /proc/self/status and /proc/self/stat.
     * Detects zRAM swap pressure (VmSwap) and mmap weight eviction stalls (majflt).
     */
    fun captureProcessMemory(): ProcessMemoryStats {
        var rssKb = 0L
        var swapKb = 0L
        runCatching {
            File("/proc/self/status").useLines { lines ->
                for (line in lines) {
                    when {
                        line.startsWith("VmRSS:") -> rssKb = parseProcKb(line)
                        line.startsWith("VmSwap:") -> swapKb = parseProcKb(line)
                    }
                }
            }
        }
        var minflt = 0L
        var majflt = 0L
        runCatching {
            val raw = File("/proc/self/stat").readText()
            // Comm field is enclosed in '(' ... ')'; skip past the last ')' safely.
            val closeIdx = raw.lastIndexOf(')')
            if (closeIdx > 0 && closeIdx + 2 < raw.length) {
                val fields = raw.substring(closeIdx + 2).trim().split(Regex("\\s+"))
                // After ')': index 0=state, 7=minflt (field 10), 9=majflt (field 12)
                if (fields.size > 9) {
                    minflt = fields[7].toLongOrNull() ?: 0L
                    majflt = fields[9].toLongOrNull() ?: 0L
                }
            }
        }
        return ProcessMemoryStats(
            rssMb = rssKb / 1024L,
            swapMb = swapKb / 1024L,
            minorFaults = minflt,
            majorFaults = majflt
        )
    }

    private fun parseProcKb(line: String): Long =
        line.substringAfter(":").trim().substringBefore(" ").toLongOrNull() ?: 0L

    private fun readIntFromFile(path: String): Int? = runCatching {
        File(path).takeIf { it.canRead() }?.readText()?.trim()?.toIntOrNull()
    }.getOrNull()

    private fun thermalStatusLabel(code: Int): String = when (code) {
        PowerManager.THERMAL_STATUS_NONE -> "Nominal"
        PowerManager.THERMAL_STATUS_LIGHT -> "Light"
        PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "Severe"
        PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "Emergency"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
        else -> "Nominal"
    }
}

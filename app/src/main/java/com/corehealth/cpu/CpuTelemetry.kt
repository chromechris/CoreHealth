package com.corehealth.cpu

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import java.io.File

class CpuTelemetry(private val context: Context) {

    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val batteryManager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    private val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

    private val cpuInfoCache: Map<String, String> by lazy { readProcCpuInfo() }
    private val thermalZoneFiles: List<File> by lazy { discoverCpuThermalZones() }

    // Android 14–17 rate-limits PowerManager.getThermalHeadroom() (~1 call / 10s)
    @Volatile
    private var lastHeadroomPollMs: Long = 0L
    @Volatile
    private var cachedHeadroom: Float? = null

    fun readSpecs(): CpuSpecs {
        val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val freqs = readCoreFrequencies(coreCount)
        val clusters = buildClusters(freqs)

        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)
        val totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(0L)

        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
        } else null
        val socVendor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MANUFACTURER.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
        } else null

        val cpuHardware = cpuInfoCache["hardware"]
        val rawSoc = socModel
            ?: cpuHardware?.takeIf { it.isNotBlank() }
            ?: Build.HARDWARE.takeIf { it.isNotBlank() }
            ?: Build.BOARD
        val resolvedSoc = friendlySocName(rawSoc)

        return CpuSpecs(
            manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercaseChar() },
            model = Build.MODEL,
            socName = resolvedSoc,
            socVendor = socVendor ?: Build.BRAND.replaceFirstChar { it.uppercaseChar() },
            hardware = Build.HARDWARE,
            board = Build.BOARD,
            abis = Build.SUPPORTED_ABIS.toList(),
            coreCount = coreCount,
            androidVersion = Build.VERSION.RELEASE ?: "?",
            apiLevel = Build.VERSION.SDK_INT,
            totalRamMb = totalRamMb,
            clusters = clusters,
            cpuInfoPart = cpuInfoCache["model name"] ?: cpuInfoCache["processor"],
            cpuFeatures = cpuInfoCache["features"]
        )
    }

    fun sample(): LiveTelemetry {
        val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val coreFreqs = readCoreFrequencies(coreCount)
        val freqAccessible = coreFreqs.any { it.curKhz != null && it.curKhz > 0L }

        val thermalCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { powerManager.currentThermalStatus }.getOrDefault(0)
        } else {
            0
        }
        val thermalLabel = thermalStatusName(thermalCode)

        val thermalHeadroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val now = System.currentTimeMillis()
            if (now - lastHeadroomPollMs >= 9_000L || cachedHeadroom == null) {
                lastHeadroomPollMs = now
                val fresh = runCatching {
                    val raw = powerManager.getThermalHeadroom(10)
                    if (raw.isFinite() && raw > 0f && raw < 5f) raw else null
                }.getOrNull()
                if (fresh != null) cachedHeadroom = fresh
            }
            cachedHeadroom
        } else {
            null
        }

        val cpuTempC = readCpuTempC()
        val battery = readBatteryInfo()

        val memInfo = ActivityManager.MemoryInfo()
        activityManager.getMemoryInfo(memInfo)

        return LiveTelemetry(
            timestampMs = System.currentTimeMillis(),
            coreFreqs = coreFreqs,
            freqAccessible = freqAccessible,
            thermalStatusCode = thermalCode,
            thermalStatusLabel = thermalLabel,
            thermalHeadroom = thermalHeadroom,
            cpuTempC = cpuTempC,
            batteryTempC = battery.tempC,
            batteryLevelPct = battery.levelPct,
            batteryVoltageMv = battery.voltageMv,
            batteryCurrentUa = battery.currentUa,
            isCharging = battery.isCharging,
            batteryHealthLabel = battery.healthLabel,
            availRamMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L),
            totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(0L)
        )
    }

    private fun readCoreFrequencies(coreCount: Int): List<CoreFreqInfo> {
        return (0 until coreCount).map { idx ->
            val base = "/sys/devices/system/cpu/cpu$idx/cpufreq"
            CoreFreqInfo(
                coreIndex = idx,
                curKhz = readSysfsLong("$base/scaling_cur_freq")
                    ?: readSysfsLong("$base/cpuinfo_cur_freq"),
                minKhz = readSysfsLong("$base/cpuinfo_min_freq")
                    ?: readSysfsLong("$base/scaling_min_freq"),
                maxKhz = readSysfsLong("$base/cpuinfo_max_freq")
                    ?: readSysfsLong("$base/scaling_max_freq"),
                governor = readSysfsText("$base/scaling_governor")
            )
        }
    }

    private fun buildClusters(freqs: List<CoreFreqInfo>): List<CoreCluster> {
        val withMax = freqs.filter { (it.maxKhz ?: 0L) > 0L }
        if (withMax.isEmpty()) {
            return listOf(CoreCluster("Detected Cores", freqs.size, 0L))
        }
        val grouped = withMax.groupBy { ((it.maxKhz ?: 0L) / 50_000L) * 50_000L }
            .entries
            .sortedByDescending { it.key }

        return grouped.mapIndexed { idx, entry ->
            val maxMhz = entry.value.maxOf { (it.maxKhz ?: 0L) / 1000L }
            val name = when {
                grouped.size == 1 -> "Uniform Cluster"
                grouped.size == 2 && idx == 0 -> "Performance"
                grouped.size == 2 && idx == 1 -> "Efficiency"
                grouped.size >= 3 && idx == 0 -> "Prime"
                grouped.size >= 3 && idx == grouped.lastIndex -> "Efficiency"
                else -> "Performance"
            }
            CoreCluster(name = name, coreCount = entry.value.size, maxMhz = maxMhz)
        }
    }

    private fun discoverCpuThermalZones(): List<File> {
        val root = File("/sys/class/thermal")
        val zones = runCatching {
            root.listFiles { f -> f.name.startsWith("thermal_zone") }?.toList().orEmpty()
        }.getOrDefault(emptyList())

        val excludeTokens = listOf(
            "bcl", "mmw", "sdr", "modem", "pa", "batt", "chg", "usb",
            "camera", "gpu", "nsp", "video", "mdm", "ddr", "pm", "ac", "skin"
        )
        val preferredTokens = listOf("cpu", "cpuss", "tsens", "big", "little", "prime", "cluster", "soc")

        val preferred = mutableListOf<File>()
        val fallback = mutableListOf<File>()
        for (zone in zones) {
            val type = readSysfsText(File(zone, "type").absolutePath)?.lowercase().orEmpty()
            val tempFile = File(zone, "temp")
            if (!tempFile.canRead()) continue
            if (excludeTokens.any { type.contains(it) }) continue
            if (preferredTokens.any { type.contains(it) }) {
                preferred.add(tempFile)
            } else if (type == "ap" || type.startsWith("ap-") || type.startsWith("ap_")) {
                fallback.add(tempFile)
            }
        }
        return if (preferred.isNotEmpty()) preferred else fallback
    }

    private fun readCpuTempC(): Float? {
        val readings = thermalZoneFiles.mapNotNull { file ->
            val raw = readSysfsLong(file.absolutePath) ?: return@mapNotNull null
            if (raw <= 0L) return@mapNotNull null
            val celsius = when {
                raw in 15000..125000 -> raw / 1000f
                raw in 150..1250 -> raw / 10f
                raw in 15..125 -> raw.toFloat()
                else -> return@mapNotNull null
            }
            celsius.takeIf { it in 15f..120f }
        }
        if (readings.isEmpty()) return null
        // Use trimmed upper-average (average of top half) to stay responsive without single-sensor spike noise
        val sorted = readings.sortedDescending()
        val topHalf = sorted.take(((sorted.size + 1) / 2).coerceAtLeast(1))
        return topHalf.average().toFloat()
    }

    private data class BatterySnapshot(
        val tempC: Float?,
        val levelPct: Int,
        val voltageMv: Int,
        val currentUa: Int?,
        val isCharging: Boolean,
        val healthLabel: String
    )

    private fun readBatteryInfo(): BatterySnapshot {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return BatterySnapshot(null, -1, 0, null, false, "Unknown")
        val rawTemp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val tempC = if (rawTemp != Int.MIN_VALUE && rawTemp > -100 && rawTemp < 1200) {
            rawTemp / 10f
        } else null

        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else -1
        val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val rawCurrent = runCatching {
            batteryManager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        }.getOrNull()
        // Some OEMs return mA instead of uA or Integer.MIN_VALUE when unsupported
        val currentUa = rawCurrent?.takeIf { it != Int.MIN_VALUE && it != 0 && kotlin.math.abs(it) < 25_000_000 }

        val healthLabel = when (intent.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "Good"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "Overheat"
            BatteryManager.BATTERY_HEALTH_DEAD -> "Dead"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "Over-voltage"
            BatteryManager.BATTERY_HEALTH_COLD -> "Cold"
            else -> "Unknown"
        }

        return BatterySnapshot(tempC, pct, voltage, currentUa, isCharging, healthLabel)
    }

    private fun readProcCpuInfo(): Map<String, String> {
        val map = mutableMapOf<String, String>()
        runCatching {
            File("/proc/cpuinfo").useLines { lines ->
                for (line in lines) {
                    val idx = line.indexOf(':')
                    if (idx <= 0) continue
                    val key = line.substring(0, idx).trim().lowercase()
                    val value = line.substring(idx + 1).trim()
                    if (value.isNotEmpty() && !map.containsKey(key)) {
                        map[key] = value
                    }
                }
            }
        }
        return map
    }

    private fun readSysfsLong(path: String): Long? = runCatching {
        val file = File(path)
        if (!file.canRead()) return@runCatching null
        file.readText().trim().toLongOrNull()
    }.getOrNull()

    private fun readSysfsText(path: String): String? = runCatching {
        val file = File(path)
        if (!file.canRead()) return@runCatching null
        file.readText().trim().takeIf { it.isNotEmpty() }
    }.getOrNull()

    companion object {
        fun friendlySocName(raw: String): String {
            val key = raw.uppercase()
            val mapped = when {
                key.contains("SM8750") -> "Snapdragon 8 Elite"
                key.contains("SM8650") -> "Snapdragon 8 Gen 3"
                key.contains("SM8550") -> "Snapdragon 8 Gen 2"
                key.contains("SM8475") -> "Snapdragon 8+ Gen 1"
                key.contains("SM8450") -> "Snapdragon 8 Gen 1"
                key.contains("SM8350") -> "Snapdragon 888"
                key.contains("SM8250") -> "Snapdragon 865"
                key.contains("SM8150") -> "Snapdragon 855"
                key.contains("TENSOR G5") -> "Google Tensor G5"
                key.contains("TENSOR G4") -> "Google Tensor G4"
                key.contains("TENSOR G3") -> "Google Tensor G3"
                key.contains("MT6991") -> "Dimensity 9400"
                key.contains("MT6989") -> "Dimensity 9300"
                key.contains("MT6985") -> "Dimensity 9200"
                key.contains("S5E9945") -> "Exynos 2400"
                key.contains("S5E9955") -> "Exynos 2500"
                key.contains("RANCHU") || key.contains("GOLDFISH") -> "Android Emulator CPU"
                else -> null
            }
            return if (mapped != null) "$mapped ($raw)" else raw
        }

        fun thermalStatusName(code: Int): String = when (code) {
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
}

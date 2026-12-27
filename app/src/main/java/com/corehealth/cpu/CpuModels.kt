package com.corehealth.cpu

enum class TestProfile(
    val label: String,
    val stressDurationSec: Int,
    val cooldownDurationSec: Int,
    val sdcBurstCount: Int
) {
    QUICK("Quick · 20s", 15, 5, 4),
    STANDARD("Standard · 70s", 60, 10, 8),
    ENDURANCE("Endurance · 195s", 180, 15, 12)
}

enum class TestStatus {
    PENDING,
    RUNNING,
    PASSED,
    WARNING,
    FAILED,
    ABORTED
}

enum class HealthVerdict(val label: String, val summary: String) {
    HEALTHY(
        "Healthy",
        "All integrity, SDC, latency, PMIC voltage, and thermal-recovery checks look strong."
    ),
    FAIR(
        "Fair · Throttling",
        "Compute accuracy is intact, but sustained load or tail-latency checks revealed noticeable throttling or jitter."
    ),
    ATTENTION(
        "Attention Needed",
        "Thermal limits, excessive voltage sag, or major performance drops were detected. Review diagnostics below."
    ),
    CRITICAL(
        "Critical Error",
        "Deterministic compute, crypto, or Silent Data Corruption (SDC) checks detected bit/precision errors."
    )
}

data class CoreFreqInfo(
    val coreIndex: Int,
    val curKhz: Long?,
    val minKhz: Long?,
    val maxKhz: Long?,
    val governor: String?
) {
    val utilizationRatio: Float
        get() {
            val cur = curKhz ?: return 0f
            val max = maxKhz ?: return 0f
            val min = minKhz ?: 0L
            if (max <= min) return if (cur > 0L) 1f else 0f
            return ((cur - min).toFloat() / (max - min).toFloat()).coerceIn(0f, 1f)
        }
}

data class CoreCluster(
    val name: String,
    val coreCount: Int,
    val maxMhz: Long
)

data class CpuSpecs(
    val manufacturer: String,
    val model: String,
    val socName: String,
    val socVendor: String,
    val hardware: String,
    val board: String,
    val abis: List<String>,
    val coreCount: Int,
    val androidVersion: String,
    val apiLevel: Int,
    val totalRamMb: Long,
    val clusters: List<CoreCluster>,
    val cpuInfoPart: String?,
    val cpuFeatures: String?
)

data class LiveTelemetry(
    val timestampMs: Long,
    val coreFreqs: List<CoreFreqInfo>,
    val freqAccessible: Boolean,
    val thermalStatusCode: Int,
    val thermalStatusLabel: String,
    val thermalHeadroom: Float?,
    val cpuTempC: Float?,
    val batteryTempC: Float?,
    val batteryLevelPct: Int,
    val batteryVoltageMv: Int,
    val batteryCurrentUa: Int?,
    val isCharging: Boolean,
    val batteryHealthLabel: String,
    val availRamMb: Long,
    val totalRamMb: Long
)

data class SubCheckDetail(
    val id: String,
    val name: String,
    val status: TestStatus,
    val value: String,
    val detail: String,
    val explanation: String = ""
)

data class StatPair(
    val label: String,
    val value: String
)

data class SubTestResult(
    val id: String,
    val title: String,
    val category: String,
    val subtitle: String,
    val status: TestStatus,
    val primaryMetric: String,
    val detail: String,
    val durationMs: Long = 0L,
    val errorCount: Int = 0,
    val subChecks: List<SubCheckDetail> = emptyList(),
    val stats: List<StatPair> = emptyList()
)

data class StressSample(
    val elapsedSec: Float,
    val throughputMops: Float,
    val tempC: Float?,
    val thermalStatusCode: Int,
    val avgFreqMhz: Float?,
    val voltageMv: Int = 0,
    val isCooldownPhase: Boolean = false
)

data class LatencyStats(
    val samplesMs: List<Float>,
    val p50Ms: Float,
    val p95Ms: Float,
    val p99Ms: Float,
    val p999Ms: Float,
    val maxMs: Float,
    val meanMs: Float,
    val cvPct: Float
) {
    val tailRatio: Float
        get() = if (p50Ms > 0.0001f) p99Ms / p50Ms else 1f
}

data class HealthReport(
    val id: Long,
    val timestampMs: Long,
    val profile: TestProfile,
    val overallScore: Int,
    val verdict: HealthVerdict,
    // 6-dimension scores (0-100)
    val integrityScore: Int,
    val thermalScore: Int,
    val latencyScore: Int,
    val powerScore: Int,
    val scalingScore: Int,
    val bandwidthScore: Int,
    // Core integrity & SDC
    val totalErrors: Int,
    val sdcErrors: Int,
    // Throughput & scaling
    val singleCoreMops: Float,
    val multiCoreMops: Float,
    val scalingRatio: Float,
    // Memory & microarchitecture
    val memoryBandwidthMbps: Float,
    val pointerChaseNs: Float,
    val branchPenaltyRatio: Float,
    val cryptoMbps: Float,
    // Stress & thermal recovery
    val peakStressMops: Float,
    val avgStressMops: Float,
    val minStressMops: Float,
    val stabilityPct: Float,
    val throttleDropPct: Float,
    val startTempC: Float?,
    val maxTempC: Float?,
    val endCooldownTempC: Float?,
    val cooldownRateCPerMin: Float?,
    val thermalHeadroomPeak: Float?,
    // Latency & DVFS
    val latencyP50Ms: Float,
    val latencyP95Ms: Float,
    val latencyP99Ms: Float,
    val latencyTailRatio: Float,
    val dvfsRampRatio: Float,
    // Power / PMIC co-diagnosis
    val idleVoltageMv: Int,
    val loadVoltageMv: Int,
    val voltageSagMv: Int,
    val peakPowerWatts: Float?,
    val impedanceMohm: Float?,
    val batteryHealthLabel: String,
    // Safety / metadata
    val safetyAborted: Boolean,
    val abortReason: String?,
    val tests: List<SubTestResult>,
    val stressSamples: List<StressSample>,
    val latencySamplesMs: List<Float>,
    val recommendations: List<String>,
    val socLabel: String,
    val deviceLabel: String,
    val coreCount: Int
)

data class AgingDrift(
    val baselineTimestampMs: Long,
    val runCount: Int,
    val scoreDelta: Int,
    val singleCoreDeltaPct: Float?,
    val stabilityDeltaPct: Float,
    val p99DeltaPct: Float?,
    val voltageSagDeltaMv: Int,
    val summary: String
)

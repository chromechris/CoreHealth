package com.corehealth.cpu

import android.os.PowerManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CpuDiagnosticsEngineTest {

    private val engine = CpuDiagnosticsEngine(telemetry = null)

    @Test
    fun aluChecksumIsDeterministic() {
        val a = engine.computeAluChecksum(0x123456789ABCDEF0L, 50_000)
        val b = engine.computeAluChecksum(0x123456789ABCDEF0L, 50_000)
        assertEquals(a, b)
    }

    @Test
    fun fpuDigestIsFiniteAndRepeatable() {
        val a = engine.computeFpuDigest(20_000)
        val b = engine.computeFpuDigest(20_000)
        assertTrue(a.isFinite())
        assertEquals(a, b, 1e-12)
    }

    @Test
    fun abftMatrixMultiplyPassesVerification() {
        assertTrue(engine.verifyAbftMatrixMultiply(48))
    }

    @Test
    fun highToggleDmrDigestIsDeterministic() {
        val a = engine.computeHighToggleDigest(10_000)
        val b = engine.computeHighToggleDigest(10_000)
        assertEquals(a, b)
    }

    @Test
    fun tailLatencyStatsComputeAccuratePercentiles() {
        val samples = (1..360).map { it.toFloat() }
        val stats = engine.computeLatencyStats(samples)
        assertEquals(180f, stats.p50Ms, 2f)
        assertEquals(342f, stats.p95Ms, 2f)
        assertEquals(356f, stats.p99Ms, 2f)
        assertTrue(stats.tailRatio > 1.8f)
        assertTrue(stats.cvPct > 40f)
        // Verify stride sampling preserves full distribution including tail max
        assertEquals(120, stats.samplesMs.size)
        assertEquals(1f, stats.samplesMs.first(), 0.01f)
        assertEquals(360f, stats.samplesMs.last(), 0.01f)
    }

    @Test
    fun friendlySocNamesMapFlagshipAndEmulatorIdentifiers() {
        assertEquals("Snapdragon 8 Elite (SM8750)", CpuTelemetry.friendlySocName("SM8750"))
        assertEquals("Snapdragon 8 Gen 3 (SM8650)", CpuTelemetry.friendlySocName("SM8650"))
        assertEquals("Android Emulator CPU (ranchu)", CpuTelemetry.friendlySocName("ranchu"))
        assertEquals("CustomSoC99", CpuTelemetry.friendlySocName("CustomSoC99"))
    }

    @Test
    fun educationGuideCoversAllTenTestsAndSixDimensions() {
        val testIds = listOf("alu", "fpu", "mem", "crypto", "sdc", "micro", "dvfs", "latency", "scale", "stress")
        testIds.forEach { id ->
            val guide = TestEducationGuide.forTest(id)
            assertTrue("Missing whatItDoes for $id", guide.whatItDoes.isNotBlank())
            assertTrue("Missing whyItMatters for $id", guide.whyItMatters.isNotBlank())
            assertTrue("Missing previewSubChecks for $id", guide.previewSubChecks.isNotEmpty())
        }
        val dims = listOf("integrity", "thermal", "latency", "power", "scaling", "bandwidth")
        dims.forEach { dim ->
            val guide = TestEducationGuide.forDimension(dim)
            assertTrue("Missing dimension explanation for $dim", guide.whatItDoes.isNotBlank())
        }
    }

    @Test
    fun engineTestsPopulateDetailedSubChecksAndStats() {
        val alu = engine.runAluIntegrityTest(coreCount = 2)
        assertEquals(0, alu.errorCount)
        assertTrue(alu.subChecks.size >= 3)
        assertTrue(alu.stats.size >= 3)

        val fpu = engine.runFpuPrecisionTest(coreCount = 2)
        assertEquals(0, fpu.errorCount)
        assertTrue(fpu.subChecks.size >= 2)
        assertTrue(fpu.stats.size >= 3)
    }

    @Test
    fun healthyV2ProfileScoresHighAcrossAllSixDimensions() {
        val scores = engine.computeScores(
            totalErrors = 0,
            scalingRatio = 4.5f,
            coreCount = 8,
            memoryBandwidthMbps = 6500f,
            stabilityPct = 94f,
            throttleDropPct = 5f,
            maxThermalStatus = PowerManager.THERMAL_STATUS_NONE,
            cooldownRateCPerMin = 9.5f,
            tailRatio = 1.25f,
            dvfsRampRatio = 0.90f,
            voltageSagMv = 45,
            batteryHealthLabel = "Good",
            isCharging = false,
            safetyAborted = false
        )
        assertEquals(HealthVerdict.HEALTHY, scores.verdict)
        assertEquals(100, scores.integrity)
        assertEquals(100, scores.power)
        assertTrue(scores.latency >= 90)
        assertTrue("Expected >= 88 overall, got ${scores.overall}", scores.overall >= 88)
    }

    @Test
    fun sdcErrorsTriggerCriticalVerdictAndRecommendation() {
        val scores = engine.computeScores(
            totalErrors = 1,
            scalingRatio = 4.4f,
            coreCount = 8,
            memoryBandwidthMbps = 6000f,
            stabilityPct = 94f,
            throttleDropPct = 4f,
            maxThermalStatus = PowerManager.THERMAL_STATUS_NONE
        )
        assertEquals(HealthVerdict.CRITICAL, scores.verdict)

        val recs = engine.buildRecommendations(
            totalErrors = 1,
            totalSdcErrors = 1,
            stabilityPct = 94f,
            throttleDropPct = 4f,
            scalingRatio = 4.4f,
            coreCount = 8,
            maxTempC = 39f,
            maxThermalStatus = PowerManager.THERMAL_STATUS_NONE,
            cooldownRateCPerMin = 7f,
            tailRatio = 1.3f,
            dvfsRampRatio = 0.9f,
            voltageSagMv = 50,
            batteryHealthLabel = "Good",
            safetyAborted = false,
            isCharging = false
        )
        assertTrue(recs.any { it.contains("Silent Data Corruption", ignoreCase = true) })
    }

    @Test
    fun severeVoltageSagTriggersAttentionVerdictAndPmicAdvice() {
        val scores = engine.computeScores(
            totalErrors = 0,
            scalingRatio = 3.8f,
            coreCount = 8,
            memoryBandwidthMbps = 5500f,
            stabilityPct = 85f,
            throttleDropPct = 10f,
            maxThermalStatus = PowerManager.THERMAL_STATUS_LIGHT,
            voltageSagMv = 380,
            batteryHealthLabel = "Good"
        )
        assertEquals(HealthVerdict.ATTENTION, scores.verdict)
        assertTrue(scores.power <= 65)
    }

    @Test
    fun agingDriftDetectsDeclineAndVoltageSagIncrease() {
        val baseline = sampleReport(id = 1L, ts = 1000L, score = 92, singleCore = 500f, stability = 94f, p99 = 1.2f, sag = 60)
        val latest = sampleReport(id = 2L, ts = 2000L, score = 77, singleCore = 410f, stability = 82f, p99 = 1.8f, sag = 160)
        val drift = TestHistoryStore.computeAgingDrift(listOf(latest, baseline))
        assertNotNull(drift)
        assertEquals(-15, drift!!.scoreDelta)
        assertEquals(100, drift.voltageSagDeltaMv)
        assertTrue(drift.singleCoreDeltaPct!! < -15f)
        assertTrue(drift.p99DeltaPct!! > 40f)
    }

    @Test
    fun v2ReportTextFormatterContainsNovelTelemetry() {
        val report = sampleReport(id = 1L, ts = 1_766_700_000_000L, score = 91, singleCore = 480f, stability = 93f, p99 = 1.4f, sag = 55)
        val formatted = TestHistoryStore.formatReportText(report)
        assertTrue(formatted.contains("CoreHealth v2.0"))
        assertTrue(formatted.contains("Silicon & SDC Integrity"))
        assertTrue(formatted.contains("Cooldown Recovery"))
        assertTrue(formatted.contains("Pointer-Chase DRAM"))
        assertTrue(formatted.contains("Latency p50/p95/p99"))
        assertFalse(formatted.contains("null"))
    }

    private fun sampleReport(
        id: Long,
        ts: Long,
        score: Int,
        singleCore: Float,
        stability: Float,
        p99: Float,
        sag: Int
    ) = HealthReport(
        id = id,
        timestampMs = ts,
        profile = TestProfile.QUICK,
        overallScore = score,
        verdict = HealthVerdict.HEALTHY,
        integrityScore = 100,
        thermalScore = 88,
        latencyScore = 90,
        powerScore = 94,
        scalingScore = 92,
        bandwidthScore = 85,
        totalErrors = 0,
        sdcErrors = 0,
        singleCoreMops = singleCore,
        multiCoreMops = singleCore * 4.2f,
        scalingRatio = 4.2f,
        memoryBandwidthMbps = 5600f,
        pointerChaseNs = 78f,
        branchPenaltyRatio = 1.9f,
        cryptoMbps = 320f,
        peakStressMops = 2000f,
        avgStressMops = 1860f,
        minStressMops = 1750f,
        stabilityPct = stability,
        throttleDropPct = 7f,
        startTempC = 32.0f,
        maxTempC = 39.5f,
        endCooldownTempC = 36.2f,
        cooldownRateCPerMin = 8.4f,
        thermalHeadroomPeak = 0.72f,
        latencyP50Ms = 1.0f,
        latencyP95Ms = 1.2f,
        latencyP99Ms = p99,
        latencyTailRatio = p99 / 1.0f,
        dvfsRampRatio = 0.88f,
        idleVoltageMv = 4120,
        loadVoltageMv = 4120 - sag,
        voltageSagMv = sag,
        peakPowerWatts = 6.2f,
        impedanceMohm = 82f,
        batteryHealthLabel = "Good",
        safetyAborted = false,
        abortReason = null,
        tests = listOf(
            SubTestResult("sdc", "SDC / Mercurial Core Probe", "NOVEL", "DMR + ABFT", TestStatus.PASSED, "0 SDC", "Clean")
        ),
        stressSamples = emptyList(),
        latencySamplesMs = listOf(1.0f, 1.1f, 1.2f, p99),
        recommendations = listOf("Healthy baseline."),
        socLabel = "Snapdragon 8 Gen 3",
        deviceLabel = "Test Phone",
        coreCount = 8
    )
}

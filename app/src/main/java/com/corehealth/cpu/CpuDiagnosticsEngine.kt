package com.corehealth.cpu

import android.os.PowerManager
import android.os.SystemClock
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class CpuDiagnosticsEngine(
    private val telemetry: CpuTelemetry? = null
) {

    interface Listener {
        fun onOverallProgress(progressPct: Int, stageLabel: String)
        fun onTestUpdated(result: SubTestResult)
        fun onStressSample(sample: StressSample)
        fun onLatencyStats(stats: LatencyStats)
    }

    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    fun isCancelled(): Boolean = cancelled.get()

    fun runFullSuite(
        profile: TestProfile,
        specs: CpuSpecs,
        listener: Listener
    ): HealthReport? {
        cancelled.set(false)
        val coreCount = specs.coreCount.coerceAtLeast(1)
        val results = mutableListOf<SubTestResult>()
        val samples = mutableListOf<StressSample>()

        // Capture clean idle baseline for PMIC voltage-sag & thermal co-diagnosis
        val initialTel = telemetry?.sample()
        val startTempC = initialTel?.cpuTempC ?: initialTel?.batteryTempC
        val idleVoltageMv = initialTel?.batteryVoltageMv ?: 0
        val idleCurrentUa = initialTel?.batteryCurrentUa
        val batteryHealth = initialTel?.batteryHealthLabel ?: "Unknown"

        val testDefs = listOf(
            SubTestResult("alu", "ALU & Integer Pipeline", "CLASSIC", "Bitwise, rotate, multiply & integer-div golden check", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("fpu", "FPU & Kahan Precision", "CLASSIC", "FP64 trig/sqrt & compensated summation drift check", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("mem", "March-C– Cache & DRAM", "CLASSIC", "Walking-bit, checkerboard & PRBS across L1/L2/DRAM", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("crypto", "AES-256 & SHA-256 Crypto", "CLASSIC", "Round-trip hardware crypto integrity & throughput", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("sdc", "SDC / Mercurial Core Probe", "NOVEL", "DMR toggle, ABFT matrix & di/dt voltage-droop bursts", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("micro", "Branch & Pointer-Chase", "NOVEL", "Branch misprediction penalty & true DRAM latency", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("dvfs", "DVFS Step-Response", "NOVEL", "Idle→boost pulse ramp latency across clock states", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("latency", "Tail-Latency & Jitter", "NOVEL", "p50 / p95 / p99 micro-stutter & stall profiling", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("scale", "Multi-Core Scaling", "CLASSIC", "1-core vs all-core compute efficiency ratio", TestStatus.PENDING, "—", "Queued"),
            SubTestResult("stress", "Thermal Stress & Cooldown", "NOVEL", "${profile.stressDurationSec}s load + ${profile.cooldownDurationSec}s RC recovery & PMIC sag", TestStatus.PENDING, "—", "Queued")
        )
        testDefs.forEach { listener.onTestUpdated(it) }

        // 1. ALU & Integer Pipeline
        if (cancelled.get()) return null
        listener.onOverallProgress(4, "1/10 · Verifying ALU, rotate & integer-div pipelines…")
        listener.onTestUpdated(testDefs[0].copy(status = TestStatus.RUNNING, detail = "Running deterministic integer waves…"))
        val alu = runAluIntegrityTest(coreCount)
        results.add(alu)
        listener.onTestUpdated(alu)

        // 2. FPU & Kahan Precision
        if (cancelled.get()) return null
        listener.onOverallProgress(11, "2/10 · Checking FP64 & Kahan summation precision…")
        listener.onTestUpdated(testDefs[1].copy(status = TestStatus.RUNNING, detail = "Testing transcendental & drift tolerance…"))
        val fpu = runFpuPrecisionTest(coreCount)
        results.add(fpu)
        listener.onTestUpdated(fpu)

        // 3. March-C– Cache & DRAM Integrity
        if (cancelled.get()) return null
        listener.onOverallProgress(18, "3/10 · Sweeping L1/L2/DRAM with March & walking-bit patterns…")
        listener.onTestUpdated(testDefs[2].copy(status = TestStatus.RUNNING, detail = "Testing 32 KB / 2 MB / 24 MB tiers…"))
        val (memResult, memBandwidthMbps) = runMemoryIntegrityTest()
        results.add(memResult)
        listener.onTestUpdated(memResult)

        // 4. AES-256-GCM & SHA-256 Hardware Crypto Check
        if (cancelled.get()) return null
        listener.onOverallProgress(26, "4/10 · Verifying AES-256-GCM & SHA-256 crypto paths…")
        listener.onTestUpdated(testDefs[3].copy(status = TestStatus.RUNNING, detail = "Encrypt-decrypt round-trip verification…"))
        val (cryptoResult, cryptoMbps) = runCryptoIntegrityTest()
        results.add(cryptoResult)
        listener.onTestUpdated(cryptoResult)

        // 5. Novel SDC / "Mercurial Core" Detector (DMR + ABFT Matrix + di/dt bursts)
        if (cancelled.get()) return null
        listener.onOverallProgress(34, "5/10 · Running SDC / Mercurial Core & ABFT matrix probe…")
        listener.onTestUpdated(testDefs[4].copy(status = TestStatus.RUNNING, detail = "High-toggle di/dt bursts & DMR checks…"))
        val (sdcResult, sdcErrCount) = runSdcDetectorTest(coreCount, profile.sdcBurstCount)
        results.add(sdcResult)
        listener.onTestUpdated(sdcResult)

        // 6. Branch Predictor & Random Pointer-Chase Latency
        if (cancelled.get()) return null
        listener.onOverallProgress(42, "6/10 · Measuring branch penalty & pointer-chase latency…")
        listener.onTestUpdated(testDefs[5].copy(status = TestStatus.RUNNING, detail = "Bypassing prefetcher to probe DRAM latency…"))
        val (microResult, pointerChaseNs, branchPenalty) = runMicroarchProbe()
        results.add(microResult)
        listener.onTestUpdated(microResult)

        // 7. DVFS Transient Step-Response
        if (cancelled.get()) return null
        listener.onOverallProgress(49, "7/10 · Profiling DVFS idle→boost ramp response…")
        listener.onTestUpdated(testDefs[6].copy(status = TestStatus.RUNNING, detail = "Pulsing clock governor from idle…"))
        val (dvfsResult, dvfsRampRatio) = runDvfsStepResponseTest()
        results.add(dvfsResult)
        listener.onTestUpdated(dvfsResult)

        // 8. Tail-Latency & Micro-Stutter Profiling (p50/p95/p99/p99.9)
        if (cancelled.get()) return null
        listener.onOverallProgress(56, "8/10 · Profiling tail latency & micro-stutter jitter…")
        listener.onTestUpdated(testDefs[7].copy(status = TestStatus.RUNNING, detail = "Timing 360 fixed-work micro-tasks…"))
        val (latencyResult, latencyStats) = runTailLatencyTest()
        results.add(latencyResult)
        listener.onLatencyStats(latencyStats)
        listener.onTestUpdated(latencyResult)

        // 9. Multi-Core Scaling
        if (cancelled.get()) return null
        listener.onOverallProgress(63, "9/10 · Measuring 1-core vs $coreCount-core scaling…")
        listener.onTestUpdated(testDefs[8].copy(status = TestStatus.RUNNING, detail = "Benchmarking 1 thread vs $coreCount threads…"))
        val scaling = runScalingTest(coreCount)
        results.add(scaling.result)
        listener.onTestUpdated(scaling.result)

        // 10. Sustained Thermal Stress + Active Cooldown RC Recovery + PMIC Voltage Sag
        if (cancelled.get()) return null
        listener.onOverallProgress(70, "10/10 · Running ${profile.stressDurationSec}s stress + ${profile.cooldownDurationSec}s cooldown…")
        listener.onTestUpdated(testDefs[9].copy(status = TestStatus.RUNNING, detail = "Applying sustained multi-core load…"))

        val stressOutcome = runStressAndCooldownTest(
            coreCount = coreCount,
            stressDurationSec = profile.stressDurationSec,
            cooldownDurationSec = profile.cooldownDurationSec,
            idleVoltageMv = idleVoltageMv,
            idleCurrentUa = idleCurrentUa,
            onSample = { sample, frac ->
                samples.add(sample)
                listener.onStressSample(sample)
                val pct = 70 + (frac * 29f).roundToInt().coerceIn(0, 29)
                val tempLabel = sample.tempC?.let { "%.1f °C".format(it) } ?: "N/A"
                val phase = if (sample.isCooldownPhase) "Cooldown recovery" else "Stress load"
                listener.onOverallProgress(pct, "$phase · ${sample.elapsedSec.roundToInt()}s · $tempLabel")
                listener.onTestUpdated(
                    testDefs[9].copy(
                        status = TestStatus.RUNNING,
                        primaryMetric = if (sample.isCooldownPhase) "Cooling" else "%.0f Mops/s".format(sample.throughputMops),
                        detail = "$phase · Temp: $tempLabel · ${CpuTelemetry.thermalStatusName(sample.thermalStatusCode)}"
                    )
                )
            }
        )
        if (cancelled.get()) return null
        results.add(stressOutcome.result)
        listener.onTestUpdated(stressOutcome.result)

        listener.onOverallProgress(100, "Computing 6-dimension processor health index…")

        val totalErrors = results.sumOf { it.errorCount }
        val totalSdcErrors = sdcErrCount + stressOutcome.hotSdcErrors
        val maxTempC = samples.mapNotNull { it.tempC }.maxOrNull() ?: startTempC

        val scores = computeScores(
            totalErrors = totalErrors,
            scalingRatio = scaling.ratio,
            coreCount = coreCount,
            memoryBandwidthMbps = memBandwidthMbps,
            stabilityPct = stressOutcome.stabilityPct,
            throttleDropPct = stressOutcome.throttleDropPct,
            maxThermalStatus = stressOutcome.maxThermalStatus,
            cooldownRateCPerMin = stressOutcome.cooldownRateCPerMin,
            tailRatio = latencyStats.tailRatio,
            dvfsRampRatio = dvfsRampRatio,
            voltageSagMv = stressOutcome.voltageSagMv,
            batteryHealthLabel = batteryHealth,
            isCharging = initialTel?.isCharging == true,
            safetyAborted = stressOutcome.safetyAborted
        )

        val recommendations = buildRecommendations(
            totalErrors = totalErrors,
            totalSdcErrors = totalSdcErrors,
            stabilityPct = stressOutcome.stabilityPct,
            throttleDropPct = stressOutcome.throttleDropPct,
            scalingRatio = scaling.ratio,
            coreCount = coreCount,
            maxTempC = maxTempC,
            maxThermalStatus = stressOutcome.maxThermalStatus,
            cooldownRateCPerMin = stressOutcome.cooldownRateCPerMin,
            tailRatio = latencyStats.tailRatio,
            dvfsRampRatio = dvfsRampRatio,
            voltageSagMv = stressOutcome.voltageSagMv,
            batteryHealthLabel = batteryHealth,
            safetyAborted = stressOutcome.safetyAborted,
            isCharging = initialTel?.isCharging == true
        )

        return HealthReport(
            id = System.currentTimeMillis(),
            timestampMs = System.currentTimeMillis(),
            profile = profile,
            overallScore = scores.overall,
            verdict = scores.verdict,
            integrityScore = scores.integrity,
            thermalScore = scores.thermal,
            latencyScore = scores.latency,
            powerScore = scores.power,
            scalingScore = scores.scaling,
            bandwidthScore = scores.bandwidth,
            totalErrors = totalErrors,
            sdcErrors = totalSdcErrors,
            singleCoreMops = scaling.singleMops,
            multiCoreMops = scaling.multiMops,
            scalingRatio = scaling.ratio,
            memoryBandwidthMbps = memBandwidthMbps,
            pointerChaseNs = pointerChaseNs,
            branchPenaltyRatio = branchPenalty,
            cryptoMbps = cryptoMbps,
            peakStressMops = stressOutcome.peakMops,
            avgStressMops = stressOutcome.avgMops,
            minStressMops = stressOutcome.minMops,
            stabilityPct = stressOutcome.stabilityPct,
            throttleDropPct = stressOutcome.throttleDropPct,
            startTempC = startTempC,
            maxTempC = maxTempC,
            endCooldownTempC = stressOutcome.endCooldownTempC,
            cooldownRateCPerMin = stressOutcome.cooldownRateCPerMin,
            thermalHeadroomPeak = stressOutcome.maxThermalHeadroom,
            latencyP50Ms = latencyStats.p50Ms,
            latencyP95Ms = latencyStats.p95Ms,
            latencyP99Ms = latencyStats.p99Ms,
            latencyTailRatio = latencyStats.tailRatio,
            dvfsRampRatio = dvfsRampRatio,
            idleVoltageMv = idleVoltageMv,
            loadVoltageMv = stressOutcome.minLoadVoltageMv,
            voltageSagMv = stressOutcome.voltageSagMv,
            peakPowerWatts = stressOutcome.peakPowerWatts,
            impedanceMohm = stressOutcome.impedanceMohm,
            batteryHealthLabel = batteryHealth,
            safetyAborted = stressOutcome.safetyAborted,
            abortReason = stressOutcome.abortReason,
            tests = results,
            stressSamples = samples,
            latencySamplesMs = latencyStats.samplesMs,
            recommendations = recommendations,
            socLabel = specs.socName,
            deviceLabel = "${specs.manufacturer} ${specs.model}",
            coreCount = coreCount
        )
    }

    // ---------- 1. ALU & Integer Pipeline ----------
    internal fun computeAluChecksum(seed: Long, iterations: Int): Long {
        var x = seed xor 0x9E3779B97F4A7C15UL.toLong()
        var acc = 0x517CC1B727220A95UL.toLong()
        for (i in 0 until iterations) {
            x = x xor (x shl 13)
            x = x xor (x ushr 7)
            x = x xor (x shl 17)
            val rot = java.lang.Long.rotateLeft(x + i.toLong() * 0xBF58476D1CE4E5B9UL.toLong(), i and 31)
            // Exercise integer divider path every 64th cycle
            val divMix = if ((i and 63) == 0) (abs(rot) % 65521L) else 0L
            acc = (acc * 0x94D049BB133111EBUL.toLong()) xor rot xor divMix
        }
        return acc
    }

    internal fun runAluIntegrityTest(coreCount: Int): SubTestResult {
        val t0 = SystemClock.elapsedRealtime()
        val iterationsPerWave = 220_000
        val seeds = longArrayOf(0x123456789ABCDEF0L, 0x0FEDCBA987654321L)
        val golden = seeds.map { computeAluChecksum(it, iterationsPerWave) }

        val errors = AtomicInteger(0)
        val waveErrors = IntArray(seeds.size)
        val repeatErrors = AtomicInteger(0)
        val opsDone = AtomicLong(0L)
        val threads = (0 until coreCount).map { coreIdx ->
            Thread {
                for (wave in seeds.indices) {
                    if (cancelled.get()) return@Thread
                    val a = computeAluChecksum(seeds[wave], iterationsPerWave)
                    val b = computeAluChecksum(seeds[wave], iterationsPerWave)
                    if (a != golden[wave]) {
                        errors.incrementAndGet()
                        synchronized(waveErrors) { waveErrors[wave]++ }
                    }
                    if (b != a) {
                        errors.incrementAndGet()
                        repeatErrors.incrementAndGet()
                    }
                    opsDone.addAndGet(iterationsPerWave.toLong() * 2L)
                }
            }.apply { name = "ch-alu-$coreIdx"; start() }
        }
        threads.forEach { it.join() }

        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        val mops = (opsDone.get() / 1_000_000f) / (elapsedMs / 1000f)
        val err = errors.get()

        val subChecks = listOf(
            SubCheckDetail(
                id = "alu_wave1",
                name = "Seed Pattern A (Bitwise & Rotate)",
                status = if (waveErrors[0] == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (waveErrors[0] == 0) "Match" else "${waveErrors[0]} err",
                detail = "$coreCount cores × $iterationsPerWave iterations vs golden checksum",
                explanation = "Tests shifts, rotations, and mixing math with the first reference seed."
            ),
            SubCheckDetail(
                id = "alu_wave2",
                name = "Seed Pattern B (Multiply & Integer Div)",
                status = if (waveErrors[1] == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (waveErrors[1] == 0) "Match" else "${waveErrors[1]} err",
                detail = "$coreCount cores × $iterationsPerWave iterations incl. modulo division",
                explanation = "Exercises integer division paths, which are sensitive to weak logic gates."
            ),
            SubCheckDetail(
                id = "alu_dmr",
                name = "Back-to-Back Repeatability",
                status = if (repeatErrors.get() == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (repeatErrors.get() == 0) "100% Identical" else "${repeatErrors.get()} mismatch",
                detail = "Runs every calculation twice in a row to catch intermittent glitches",
                explanation = "If the same math gives two different answers, the CPU is unstable."
            )
        )
        val stats = listOf(
            StatPair("Throughput", "%.0f Mops/s".format(mops)),
            StatPair("Cores Tested", "$coreCount"),
            StatPair("Total Ops", "%.1fM".format(opsDone.get() / 1_000_000f)),
            StatPair("Errors", "$err")
        )

        return SubTestResult(
            id = "alu",
            title = "ALU & Integer Pipeline",
            category = "CLASSIC",
            subtitle = "Bitwise, rotate, multiply & integer-div golden check",
            status = if (err == 0) TestStatus.PASSED else TestStatus.FAILED,
            primaryMetric = if (err == 0) "0 Errors" else "$err Errors",
            detail = if (err == 0) {
                "${coreCount * seeds.size * 2} passes verified at %.0f Mops/s".format(mops)
            } else {
                "Detected $err ALU checksum mismatch(es)!"
            },
            durationMs = elapsedMs,
            errorCount = err,
            subChecks = subChecks,
            stats = stats
        )
    }

    // ---------- 2. FPU & Kahan Precision ----------
    internal fun computeFpuDigest(rounds: Int): Double {
        var sum = 0.0
        var c = 0.0
        for (i in 1..rounds) {
            val x = i * 0.00137
            val term = sin(x) * cos(x * 0.73) + sqrt(1.0 + x * 0.19) - 1.0
            val y = term - c
            val t = sum + y
            c = (t - sum) - y
            sum = t
        }
        return sum
    }

    internal fun runFpuPrecisionTest(coreCount: Int): SubTestResult {
        val t0 = SystemClock.elapsedRealtime()
        val rounds = 80_000
        val reference = computeFpuDigest(rounds)
        val errors = AtomicInteger(0)
        val nanCount = AtomicInteger(0)
        val driftErrCount = AtomicInteger(0)
        val maxDriftBits = AtomicLong(0L)

        val threads = (0 until coreCount).map { coreIdx ->
            Thread {
                val resA = computeFpuDigest(rounds)
                val resB = computeFpuDigest(rounds)
                val drift = maxOf(abs(resA - reference), abs(resB - reference))
                if (!resA.isFinite() || !resB.isFinite()) {
                    nanCount.incrementAndGet()
                    errors.incrementAndGet()
                } else if (drift > 1e-9) {
                    driftErrCount.incrementAndGet()
                    errors.incrementAndGet()
                }
                while (true) {
                    val prev = java.lang.Double.longBitsToDouble(maxDriftBits.get())
                    if (drift <= prev) break
                    if (maxDriftBits.compareAndSet(
                            java.lang.Double.doubleToRawLongBits(prev),
                            java.lang.Double.doubleToRawLongBits(drift)
                        )
                    ) break
                }
            }.apply { name = "ch-fpu-$coreIdx"; start() }
        }
        threads.forEach { it.join() }

        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        val err = errors.get()
        val maxDrift = java.lang.Double.longBitsToDouble(maxDriftBits.get())

        val subChecks = listOf(
            SubCheckDetail(
                id = "fpu_finite",
                name = "NaN / Infinity Guard",
                status = if (nanCount.get() == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (nanCount.get() == 0) "Clean" else "${nanCount.get()} fault(s)",
                detail = "Ensures trig and square-root results stay valid finite numbers",
                explanation = "Bad decimal math hardware can produce nonsense 'Not a Number' outputs."
            ),
            SubCheckDetail(
                id = "fpu_kahan",
                name = "Kahan Summation Drift Check",
                status = if (driftErrCount.get() == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = "%.2e".format(maxDrift),
                detail = "Allowed tolerance ≤ 1.00e-09 across $rounds FP64 steps",
                explanation = "Checks whether tiny rounding errors creep beyond safe mathematical limits."
            )
        )
        val stats = listOf(
            StatPair("Max Drift", "%.2e".format(maxDrift)),
            StatPair("Precision", "64-bit FP64"),
            StatPair("Rounds / Core", "$rounds"),
            StatPair("Cores Checked", "$coreCount")
        )

        return SubTestResult(
            id = "fpu",
            title = "FPU & Kahan Precision",
            category = "CLASSIC",
            subtitle = "FP64 trig/sqrt & compensated summation drift check",
            status = if (err == 0) TestStatus.PASSED else TestStatus.FAILED,
            primaryMetric = if (err == 0) "Exact" else "$err Drift",
            detail = if (err == 0) {
                "Verified across $coreCount cores (max drift %.2e)".format(maxDrift)
            } else {
                "FP64 drift/NaN detected (max drift %.2e)".format(maxDrift)
            },
            durationMs = elapsedMs,
            errorCount = err,
            subChecks = subChecks,
            stats = stats
        )
    }

    // ---------- 3. March-C– Cache & DRAM Pattern Integrity ----------
    internal fun runMemoryIntegrityTest(): Pair<SubTestResult, Float> {
        val t0 = SystemClock.elapsedRealtime()
        var errors = 0

        // Tiered working sets: L1 (32 KB), L2/L3 (2 MB), DRAM (dynamic)
        var l1Errors = 0
        var l2Errors = 0
        val tiers = listOf(8 * 1024, 512 * 1024)
        tiers.forEachIndexed { tierIdx, size ->
            if (cancelled.get()) return@forEachIndexed
            val buf = IntArray(size)
            for (bit in 0 until 32 step 8) {
                val w1 = 1 shl bit
                val w0 = w1.inv()
                for (i in buf.indices) buf[i] = w1
                for (i in buf.indices) {
                    if (buf[i] != w1) {
                        errors++
                        if (tierIdx == 0) l1Errors++ else l2Errors++
                    }
                    buf[i] = w0
                }
                for (i in buf.indices.reversed()) {
                    if (buf[i] != w0) {
                        errors++
                        if (tierIdx == 0) l1Errors++ else l2Errors++
                    }
                }
            }
        }

        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        val dramInts = when {
            maxHeapMb >= 256L -> 6 * 1024 * 1024 // 24 MB
            maxHeapMb >= 128L -> 3 * 1024 * 1024 // 12 MB
            else -> 1536 * 1024 // 6 MB
        }
        var dramMb = (dramInts * 4L) / (1024L * 1024L)
        var dramErrors = 0
        val patterns = intArrayOf(0x55AA55AA, 0xAA55AA55.toInt(), 0x33CC33CC)
        var bytesTransferred = 0L
        val bwStart = SystemClock.elapsedRealtime()
        try {
            val dram = IntArray(dramInts)
            for (p in patterns) {
                if (cancelled.get()) break
                for (i in dram.indices) dram[i] = p xor (i * 0x01010101)
                for (i in dram.indices) {
                    if (dram[i] != (p xor (i * 0x01010101))) {
                        errors++
                        dramErrors++
                    }
                }
                bytesTransferred += dramInts.toLong() * 4L * 2L
            }
        } catch (_: OutOfMemoryError) {
            val fallbackInts = 1024 * 1024 // 4 MB emergency fallback
            dramMb = 4L
            val dram = IntArray(fallbackInts)
            for (p in patterns) {
                if (cancelled.get()) break
                for (i in dram.indices) dram[i] = p xor (i * 0x01010101)
                for (i in dram.indices) {
                    if (dram[i] != (p xor (i * 0x01010101))) {
                        errors++
                        dramErrors++
                    }
                }
                bytesTransferred += fallbackInts.toLong() * 4L * 2L
            }
        }
        val bwElapsedMs = (SystemClock.elapsedRealtime() - bwStart).coerceAtLeast(1L)
        val bandwidthMbps = (bytesTransferred / (1024f * 1024f)) / (bwElapsedMs / 1000f)
        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)

        val status = when {
            errors > 0 -> TestStatus.FAILED
            bandwidthMbps < 1200f -> TestStatus.WARNING
            else -> TestStatus.PASSED
        }
        val subChecks = listOf(
            SubCheckDetail(
                id = "mem_l1",
                name = "L1 Cache Walking-Bit (32 KB)",
                status = if (l1Errors == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (l1Errors == 0) "0 flips" else "$l1Errors flips",
                detail = "Forward & reverse March-style bit inversion sweep",
                explanation = "Tests the tiny ultra-fast scratchpad built right next to each CPU core."
            ),
            SubCheckDetail(
                id = "mem_l2",
                name = "L2/L3 Cache Sweep (2 MB)",
                status = if (l2Errors == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (l2Errors == 0) "0 flips" else "$l2Errors flips",
                detail = "Walking-1 and complement transition check",
                explanation = "Verifies the shared cache memory that feeds apps quickly."
            ),
            SubCheckDetail(
                id = "mem_dram",
                name = "Main RAM Patterns ($dramMb MB)",
                status = if (dramErrors == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (dramErrors == 0) "0 flips" else "$dramErrors flips",
                detail = "3 checkerboard & PRBS-mixed write-read-verify passes",
                explanation = "Makes sure your phone's RAM remembers exact data without flipping bits."
            ),
            SubCheckDetail(
                id = "mem_bw",
                name = "Sustained Memory Bandwidth",
                status = if (bandwidthMbps >= 1200f) TestStatus.PASSED else TestStatus.WARNING,
                value = "%.0f MB/s".format(bandwidthMbps),
                detail = "Combined sequential write + read throughput",
                explanation = "Higher MB/s means smoother photo processing, multitasking, and app loads."
            )
        )
        val stats = listOf(
            StatPair("Bandwidth", "%.0f MB/s".format(bandwidthMbps)),
            StatPair("DRAM Buffer", "$dramMb MB"),
            StatPair("Total Verified", "%.0f MB".format(bytesTransferred / (1024f * 1024f))),
            StatPair("Bit Flips", "$errors")
        )
        val result = SubTestResult(
            id = "mem",
            title = "March-C– Cache & DRAM",
            category = "CLASSIC",
            subtitle = "Walking-bit, checkerboard & PRBS across L1/L2/DRAM",
            status = status,
            primaryMetric = if (errors == 0) "%.0f MB/s".format(bandwidthMbps) else "$errors Bit Err",
            detail = if (errors == 0) {
                "32 KB / 2 MB / $dramMb MB tiers clean · 0 bit flips"
            } else {
                "Detected $errors memory/cache bit error(s)!"
            },
            durationMs = elapsedMs,
            errorCount = errors,
            subChecks = subChecks,
            stats = stats
        )
        return result to bandwidthMbps
    }

    // ---------- 4. AES-256-GCM & SHA-256 Crypto Verification ----------
    private fun runCryptoIntegrityTest(): Pair<SubTestResult, Float> {
        val t0 = SystemClock.elapsedRealtime()
        var errors = 0
        var totalBytes = 0L

        runCatching {
            val payload = ByteArray(64 * 1024) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
            val md = MessageDigest.getInstance("SHA-256")
            val refHash = md.digest(payload)

            val keyBytes = ByteArray(32) { idx -> ((idx * 7 + 0x5A) and 0xFF).toByte() }
            val secretKey = SecretKeySpec(keyBytes, "AES")
            val iv = ByteArray(12) { idx -> (idx * 13 + 3).toByte() }

            val rounds = 24
            for (r in 0 until rounds) {
                if (cancelled.get()) break
                val enc = Cipher.getInstance("AES/GCM/NoPadding")
                enc.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
                val cipherText = enc.doFinal(payload)

                val dec = Cipher.getInstance("AES/GCM/NoPadding")
                dec.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
                val plainText = dec.doFinal(cipherText)

                val checkHash = md.digest(plainText)
                if (!checkHash.contentEquals(refHash)) errors++
                totalBytes += payload.size.toLong() * 2L // encrypt + decrypt
            }
        }.onFailure {
            errors++
        }

        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        val mbps = (totalBytes / (1024f * 1024f)) / (elapsedMs / 1000f)

        val subChecks = listOf(
            SubCheckDetail(
                id = "crypto_aes",
                name = "AES-256-GCM Encrypt & Decrypt",
                status = if (errors == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (errors == 0) "Verified" else "$errors err",
                detail = "24 full 64 KB round-trips with 128-bit GCM auth tag",
                explanation = "This is the same encryption protecting your locked phone, passwords, and banking apps."
            ),
            SubCheckDetail(
                id = "crypto_sha",
                name = "SHA-256 Fingerprint Verification",
                status = if (errors == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (errors == 0) "Byte-Exact" else "Mismatch",
                detail = "Compares hash of decrypted output against original reference",
                explanation = "Guarantees not a single bit changed during encryption or decryption."
            )
        )
        val stats = listOf(
            StatPair("Throughput", "%.0f MB/s".format(mbps)),
            StatPair("Cipher", "AES-256-GCM"),
            StatPair("Hash", "SHA-256"),
            StatPair("Data Tested", "%.1f MB".format(totalBytes / (1024f * 1024f)))
        )

        val result = SubTestResult(
            id = "crypto",
            title = "AES-256 & SHA-256 Crypto",
            category = "CLASSIC",
            subtitle = "Round-trip hardware crypto integrity & throughput",
            status = if (errors == 0) TestStatus.PASSED else TestStatus.FAILED,
            primaryMetric = if (errors == 0) "%.0f MB/s".format(mbps) else "$errors Auth Err",
            detail = if (errors == 0) {
                "AES-GCM + SHA-256 round-trips verified byte-exact"
            } else {
                "Detected $errors cryptographic integrity error(s)!"
            },
            durationMs = elapsedMs,
            errorCount = errors,
            subChecks = subChecks,
            stats = stats
        )
        return result to mbps
    }

    // ---------- 5. Novel SDC / "Mercurial Core" Detector ----------
    internal fun verifyAbftMatrixMultiply(n: Int): Boolean {
        val a = DoubleArray(n * n) { i -> ((i * 17 + 3) % 29 - 14).toDouble() }
        val b = DoubleArray(n * n) { i -> ((i * 13 + 7) % 23 - 11).toDouble() }
        val c = DoubleArray(n * n)

        // Compute C = A * B
        for (i in 0 until n) {
            val rowOff = i * n
            for (k in 0 until n) {
                val aik = a[rowOff + k]
                val bOff = k * n
                for (j in 0 until n) {
                    c[rowOff + j] += aik * b[bOff + j]
                }
            }
        }
        // Algorithm-Based Fault Tolerance (ABFT) checksum: verify A*(B*1) == C*1
        val bRowSum = DoubleArray(n)
        for (k in 0 until n) {
            val bOff = k * n
            var s = 0.0
            for (j in 0 until n) s += b[bOff + j]
            bRowSum[k] = s
        }
        for (i in 0 until n) {
            val rowOff = i * n
            var cSum = 0.0
            var expectedSum = 0.0
            for (j in 0 until n) {
                cSum += c[rowOff + j]
                expectedSum += a[rowOff + j] * bRowSum[j]
            }
            if (!cSum.isFinite() || abs(cSum - expectedSum) > 1e-6) return false
        }
        return true
    }

    private fun runSdcDetectorTest(coreCount: Int, burstCount: Int): Pair<SubTestResult, Int> {
        val t0 = SystemClock.elapsedRealtime()
        val sdcErrors = AtomicInteger(0)
        val abftErrors = AtomicInteger(0)
        val dmrErrors = AtomicInteger(0)

        // Phase A: ABFT Matrix Multiply across worker threads
        val matrixCount = minOf(coreCount, 4)
        val matrixThreads = (0 until matrixCount).map { idx ->
            Thread {
                if (!verifyAbftMatrixMultiply(64)) {
                    abftErrors.incrementAndGet()
                    sdcErrors.incrementAndGet()
                }
            }.apply { name = "ch-abft-$idx"; start() }
        }
        matrixThreads.forEach { it.join() }

        // Phase B: High-switching-activity DMR + di/dt idle→100%→idle pulse bursts (reusing pool)
        val goldenToggle = computeHighToggleDigest(18_000)
        val pool = Executors.newFixedThreadPool(coreCount)
        try {
            for (burst in 0 until burstCount) {
                if (cancelled.get()) break
                val latch = CountDownLatch(coreCount)
                for (c in 0 until coreCount) {
                    pool.submit {
                        try {
                            val r1 = computeHighToggleDigest(18_000)
                            val r2 = computeHighToggleDigest(18_000)
                            if (r1 != goldenToggle || r2 != r1) {
                                dmrErrors.incrementAndGet()
                                sdcErrors.incrementAndGet()
                            }
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                latch.await()
                Thread.sleep(30L)
            }
        } finally {
            pool.shutdownNow()
        }

        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        val err = sdcErrors.get()

        val subChecks = listOf(
            SubCheckDetail(
                id = "sdc_abft",
                name = "ABFT 64×64 Matrix Checksum",
                status = if (abftErrors.get() == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (abftErrors.get() == 0) "Clean" else "${abftErrors.get()} fault",
                detail = "$matrixCount parallel matrix multiplies checked via A×(B·1) = (A×B)·1",
                explanation = "Uses built-in math checksums (like AI & scientific chips) to catch silent wrong answers."
            ),
            SubCheckDetail(
                id = "sdc_dmr",
                name = "DMR High-Toggle Switching",
                status = if (dmrErrors.get() == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = if (dmrErrors.get() == 0) "0 mismatches" else "${dmrErrors.get()} fault",
                detail = "Alternates 0101… / 1010… bit patterns twice per core",
                explanation = "Maximum electrical toggling stresses aged transistors harder than normal math."
            ),
            SubCheckDetail(
                id = "sdc_didt",
                name = "di/dt Voltage-Droop Pulses",
                status = if (dmrErrors.get() == 0) TestStatus.PASSED else TestStatus.FAILED,
                value = "$burstCount bursts",
                detail = "Rapid idle → 100% load → idle spikes across $coreCount cores",
                explanation = "Sudden load jumps dip power voltage briefly to expose borderline worn cores."
            )
        )
        val stats = listOf(
            StatPair("SDC Errors", "$err"),
            StatPair("ABFT Threads", "$matrixCount"),
            StatPair("DMR Bursts", "$burstCount"),
            StatPair("Total Checks", "${burstCount * coreCount * 2}")
        )

        val result = SubTestResult(
            id = "sdc",
            title = "SDC / Mercurial Core Probe",
            category = "NOVEL",
            subtitle = "DMR toggle, ABFT matrix & di/dt voltage-droop bursts",
            status = if (err == 0) TestStatus.PASSED else TestStatus.FAILED,
            primaryMetric = if (err == 0) "0 SDC" else "$err SDC Err",
            detail = if (err == 0) {
                "ABFT 64×64 matrix + $burstCount di/dt DMR bursts clean"
            } else {
                "Silent Data Corruption detected ($err mismatch(es))!"
            },
            durationMs = elapsedMs,
            errorCount = err,
            subChecks = subChecks,
            stats = stats
        )
        return result to err
    }

    internal fun computeHighToggleDigest(rounds: Int): Long {
        var a = 0x5555555555555555L
        var b = 0xAAAAAAAAAAAAAAAAUL.toLong()
        var acc = 0L
        for (i in 0 until rounds) {
            a = a.inv() xor (i.toLong() * 0x9E3779B97F4A7C15UL.toLong())
            b = java.lang.Long.rotateRight(b.inv(), (i and 63))
            acc = acc xor ((a * 31L) + b)
            a = a xor (a ushr 11)
        }
        return acc
    }

    // ---------- 6. Branch Predictor & Random Pointer-Chase Latency ----------
    private fun runMicroarchProbe(): Triple<SubTestResult, Float, Float> {
        val t0 = SystemClock.elapsedRealtime()

        // A. Predictable vs pseudo-random branch penalty
        val size = 65_536
        val data = IntArray(size)
        var rng = 0x13579BDF
        for (i in 0 until size) {
            rng = rng xor (rng shl 13)
            rng = rng xor (rng ushr 17)
            rng = rng xor (rng shl 5)
            data[i] = rng and 0xFF
        }

        val tPredStart = System.nanoTime()
        var predSum = 0L
        repeat(80) {
            for (v in data) {
                if (v < 256) predSum += v // always taken / perfectly predictable
            }
        }
        val predNs = (System.nanoTime() - tPredStart).coerceAtLeast(1L)

        val tRandStart = System.nanoTime()
        var randSum = 0L
        repeat(80) {
            for (v in data) {
                if (v < 128) randSum += v // ~50% random / unpredictable
            }
        }
        val randNs = (System.nanoTime() - tRandStart).coerceAtLeast(1L)
        if (predSum == -1L && randSum == -1L) predSum = 0L
        val branchPenalty = (randNs.toFloat() / predNs.toFloat()).coerceIn(0.5f, 20f)

        // B. Single-cycle random pointer-chase (heap-aware sizing to avoid OOM on older devices)
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024L * 1024L)
        val chaseCount = when {
            maxHeapMb >= 256L -> 2 * 1024 * 1024 // 8 MB working set
            maxHeapMb >= 128L -> 1 * 1024 * 1024 // 4 MB
            else -> 512 * 1024 // 2 MB
        }
        val chaseMb = (chaseCount * 4) / (1024 * 1024)
        val ring = IntArray(chaseCount) { it }
        // Fisher-Yates shuffle to form a single giant cycle
        var s = 0x2468ACE1
        for (i in chaseCount - 1 downTo 1) {
            s = s * 1664525 + 1013904223
            val j = ((s ushr 1) % (i + 1)).coerceIn(0, i)
            val tmp = ring[i]
            ring[i] = ring[j]
            ring[j] = tmp
        }
        // Build cyclic pointer array
        val next = IntArray(chaseCount)
        for (i in 0 until chaseCount - 1) next[ring[i]] = ring[i + 1]
        next[ring[chaseCount - 1]] = ring[0]

        val hops = 1_500_000
        var idx = 0
        val tChaseStart = System.nanoTime()
        for (i in 0 until hops) {
            idx = next[idx]
        }
        val chaseNs = (System.nanoTime() - tChaseStart).coerceAtLeast(1L)
        if (idx == Int.MIN_VALUE) predSum = 1L
        val nsPerHop = chaseNs.toFloat() / hops.toFloat()

        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        val status = if (nsPerHop > 220f) TestStatus.WARNING else TestStatus.PASSED

        val subChecks = listOf(
            SubCheckDetail(
                id = "micro_branch",
                name = "Branch Misprediction Penalty",
                status = if (branchPenalty <= 4.5f) TestStatus.PASSED else TestStatus.WARNING,
                value = "%.2f×".format(branchPenalty),
                detail = "Predictable ${predNs / 1_000_000}ms vs random ${randNs / 1_000_000}ms",
                explanation = "Shows how fast the CPU recovers when it guesses an 'if' decision wrong."
            ),
            SubCheckDetail(
                id = "micro_chase",
                name = "Random Pointer-Chase Latency",
                status = status,
                value = "%.0f ns/hop".format(nsPerHop),
                detail = "1.5M unprefetchable hops across a $chaseMb MB shuffled ring",
                explanation = "Measures true memory wait time — lower ns/hop means snappier app logic."
            )
        )
        val stats = listOf(
            StatPair("Memory Latency", "%.1f ns/hop".format(nsPerHop)),
            StatPair("Branch Penalty", "%.2f×".format(branchPenalty)),
            StatPair("Working Set", "$chaseMb MB"),
            StatPair("Total Hops", "1.5M")
        )

        val result = SubTestResult(
            id = "micro",
            title = "Branch & Pointer-Chase",
            category = "NOVEL",
            subtitle = "Branch misprediction penalty & true DRAM latency",
            status = status,
            primaryMetric = "%.0f ns/hop".format(nsPerHop),
            detail = "Branch penalty %.2f× · $chaseMb MB random walk".format(branchPenalty),
            durationMs = elapsedMs,
            subChecks = subChecks,
            stats = stats
        )
        return Triple(result, nsPerHop, branchPenalty)
    }

    // ---------- 7. DVFS Transient Step-Response ----------
    private fun dvfsPulseWork(seed: Long, ops: Int): Long {
        var x = seed
        for (i in 0 until ops) {
            x = x xor (x shl 13)
            x = x xor (x ushr 7)
            x = x xor (x shl 17)
            x += 0x517CC1B727220A95UL.toLong()
        }
        return x
    }

    private fun runDvfsStepResponseTest(): Pair<SubTestResult, Float> {
        val t0 = SystemClock.elapsedRealtime()
        val pulseThroughput = mutableListOf<Float>()
        val ops = 350_000

        // Warm up ART JIT compiler so the 1st timed pulse measures DVFS clock ramp, not interpreter speed
        var sink = 0L
        repeat(6) { sink = sink xor dvfsPulseWork(0xCAFEBABEL + it, ops) }

        for (p in 0 until 8) {
            if (cancelled.get()) break
            // Brief idle gap lets DVFS governor settle down
            Thread.sleep(110L)
            val start = System.nanoTime()
            val out = dvfsPulseWork(0x9E3779B97F4A7C15UL.toLong() xor p.toLong(), ops)
            if (out == 0xDEADL && sink == 0xBEEFL) pulseThroughput.add(0f)
            val sec = ((System.nanoTime() - start).coerceAtLeast(1L)) / 1_000_000_000f
            pulseThroughput.add((ops / 1_000_000f) / sec)
        }

        val first = pulseThroughput.firstOrNull() ?: 1f
        val peak = pulseThroughput.maxOrNull() ?: 1f
        val avg = if (pulseThroughput.isNotEmpty()) pulseThroughput.average().toFloat() else 0f
        val min = pulseThroughput.minOrNull() ?: 0f
        val rampRatio = (first / peak.coerceAtLeast(0.01f)).coerceIn(0.1f, 1.0f)
        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)

        val status = when {
            rampRatio >= 0.70f -> TestStatus.PASSED
            rampRatio >= 0.45f -> TestStatus.WARNING
            else -> TestStatus.WARNING
        }

        val subChecks = listOf(
            SubCheckDetail(
                id = "dvfs_first",
                name = "Cold-to-Boost 1st Pulse",
                status = status,
                value = "%.0f Mops/s".format(first),
                detail = "Speed immediately after waking from 110ms idle",
                explanation = "Reflects how quickly your phone wakes up when you tap a button or open an app."
            ),
            SubCheckDetail(
                id = "dvfs_peak",
                name = "Peak Pulse Speed",
                status = TestStatus.PASSED,
                value = "%.0f Mops/s".format(peak),
                detail = "Fastest burst recorded across ${pulseThroughput.size} pulses",
                explanation = "Shows top short-burst speed once the clock governor has ramped up."
            ),
            SubCheckDetail(
                id = "dvfs_consistency",
                name = "Pulse-to-Pulse Consistency",
                status = if (peak > 0f && min / peak >= 0.65f) TestStatus.PASSED else TestStatus.WARNING,
                value = "%.0f%%".format(if (peak > 0f) (min / peak) * 100f else 0f),
                detail = "Lowest vs fastest burst (min %.0f · avg %.0f Mops/s)".format(min, avg),
                explanation = "Consistent pulses mean steady responsiveness without sluggish wake-ups."
            )
        )
        val stats = listOf(
            StatPair("Ramp Ratio", "%.0f%%".format(rampRatio * 100f)),
            StatPair("1st Pulse", "%.0f Mops/s".format(first)),
            StatPair("Peak Pulse", "%.0f Mops/s".format(peak)),
            StatPair("Average", "%.0f Mops/s".format(avg))
        )

        val result = SubTestResult(
            id = "dvfs",
            title = "DVFS Step-Response",
            category = "NOVEL",
            subtitle = "Idle→boost pulse ramp latency across clock states",
            status = status,
            primaryMetric = "%.0f%% Ramp".format(rampRatio * 100f),
            detail = "1st pulse %.0f vs peak %.0f Mops/s".format(first, peak),
            durationMs = elapsedMs,
            subChecks = subChecks,
            stats = stats
        )
        return result to rampRatio
    }

    // ---------- 8. Tail-Latency & Micro-Stutter Profiling ----------
    private fun runTailLatencyTest(): Pair<SubTestResult, LatencyStats> {
        val t0 = SystemClock.elapsedRealtime()
        val taskCount = 240
        val workIters = 100_000 // ~0.4–1.5 ms per task to avoid sub-tick timer noise
        val timesMs = ArrayList<Float>(taskCount)

        // Warm up ART JIT thoroughly before measuring tail latency
        repeat(25) { computeAluChecksum(0xABCDEFL + it, workIters) }

        for (i in 0 until taskCount) {
            if (cancelled.get()) break
            val start = System.nanoTime()
            val v = computeAluChecksum(0x424242L + i, workIters)
            val dtMs = ((System.nanoTime() - start).coerceAtLeast(1L)) / 1_000_000f
            if (v != Long.MIN_VALUE) timesMs.add(dtMs)
        }

        val stats = computeLatencyStats(timesMs)
        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)

        val status = when {
            stats.tailRatio <= 1.85f -> TestStatus.PASSED
            stats.tailRatio <= 2.9f -> TestStatus.WARNING
            else -> TestStatus.WARNING
        }

        val subChecks = listOf(
            SubCheckDetail(
                id = "lat_p50",
                name = "Median Response (p50)",
                status = TestStatus.PASSED,
                value = "%.2f ms".format(stats.p50Ms),
                detail = "Typical completion time for a fixed CPU task",
                explanation = "Half of all tasks finished faster than this number."
            ),
            SubCheckDetail(
                id = "lat_p95",
                name = "Heavy Load Tail (p95)",
                status = if (stats.p50Ms <= 0f || stats.p95Ms / stats.p50Ms <= 2.2f) TestStatus.PASSED else TestStatus.WARNING,
                value = "%.2f ms".format(stats.p95Ms),
                detail = "95% of tasks finished faster than this",
                explanation = "High p95 values hint at occasional slowdowns while multitasking."
            ),
            SubCheckDetail(
                id = "lat_p99",
                name = "Worst-Case Stutter (p99)",
                status = status,
                value = "%.2f ms".format(stats.p99Ms),
                detail = "Tail ratio %.2f× vs median (p99.9 %.2f ms · max %.2f ms)".format(stats.tailRatio, stats.p999Ms, stats.maxMs),
                explanation = "Spikes here are what you feel as micro-stutters while scrolling or gaming."
            )
        )
        val statPairs = listOf(
            StatPair("p50 (Median)", "%.2f ms".format(stats.p50Ms)),
            StatPair("p95", "%.2f ms".format(stats.p95Ms)),
            StatPair("p99", "%.2f ms".format(stats.p99Ms)),
            StatPair("p99.9 / Max", "%.2f / %.2f ms".format(stats.p999Ms, stats.maxMs)),
            StatPair("Tail Ratio", "%.2f×".format(stats.tailRatio)),
            StatPair("Jitter (CV)", "%.0f%%".format(stats.cvPct))
        )

        val result = SubTestResult(
            id = "latency",
            title = "Tail-Latency & Jitter",
            category = "NOVEL",
            subtitle = "p50 / p95 / p99 micro-stutter & stall profiling",
            status = status,
            primaryMetric = "%.2f× p99".format(stats.tailRatio),
            detail = "p50 %.2fms · p95 %.2fms · p99 %.2fms (CV %.0f%%)".format(
                stats.p50Ms, stats.p95Ms, stats.p99Ms, stats.cvPct
            ),
            durationMs = elapsedMs,
            subChecks = subChecks,
            stats = statPairs
        )
        return result to stats
    }

    internal fun computeLatencyStats(raw: List<Float>): LatencyStats {
        if (raw.isEmpty()) {
            return LatencyStats(emptyList(), 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        }
        val sorted = raw.sorted()
        fun pct(p: Float): Float {
            val idx = ((sorted.size - 1) * p).roundToInt().coerceIn(0, sorted.lastIndex)
            return sorted[idx]
        }
        val mean = sorted.average().toFloat()
        val variance = sorted.map { (it - mean) * (it - mean) }.average().toFloat()
        val std = sqrt(variance.coerceAtLeast(0f))
        val cvPct = if (mean > 0.0001f) (std / mean) * 100f else 0f

        // Stride-sample evenly across the full sorted distribution so p50, p95, p99 & max are preserved
        val targetCount = 120
        val sampled = if (sorted.size <= targetCount) {
            sorted
        } else {
            val step = (sorted.size - 1).toFloat() / (targetCount - 1).toFloat()
            (0 until targetCount).map { i -> sorted[(i * step).roundToInt().coerceIn(0, sorted.lastIndex)] }
        }

        return LatencyStats(
            samplesMs = sampled,
            p50Ms = pct(0.50f),
            p95Ms = pct(0.95f),
            p99Ms = pct(0.99f),
            p999Ms = pct(0.999f),
            maxMs = sorted.last(),
            meanMs = mean,
            cvPct = cvPct
        )
    }

    // ---------- 9. Multi-Core Scaling ----------
    private data class ScalingOutcome(
        val singleMops: Float,
        val multiMops: Float,
        val ratio: Float,
        val result: SubTestResult
    )

    private fun runScalingTest(coreCount: Int): ScalingOutcome {
        val t0 = SystemClock.elapsedRealtime()
        runWorkBurst(durationMs = 200L, threadCount = coreCount)
        val singleMops = runWorkBurst(durationMs = 1_100L, threadCount = 1)
        val multiMops = runWorkBurst(durationMs = 1_100L, threadCount = coreCount)
        val ratio = if (singleMops > 0f) multiMops / singleMops else 1f
        val elapsedMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)

        val idealMinHealthy = when {
            coreCount <= 2 -> 1.3f
            coreCount <= 4 -> 2.1f
            coreCount <= 6 -> 2.6f
            else -> 2.9f
        }
        val status = when {
            ratio >= idealMinHealthy -> TestStatus.PASSED
            ratio >= idealMinHealthy * 0.72f -> TestStatus.WARNING
            else -> TestStatus.FAILED
        }
        val efficiencyPct = ((ratio / coreCount.toFloat()) * 100f).coerceIn(0f, 150f)
        val subChecks = listOf(
            SubCheckDetail(
                id = "scale_1c",
                name = "Single-Core Baseline (1 Thread)",
                status = TestStatus.PASSED,
                value = "%.0f Mops/s".format(singleMops),
                detail = "Measures peak speed of one core working alone",
                explanation = "Determines how snappy everyday single-task actions feel."
            ),
            SubCheckDetail(
                id = "scale_mc",
                name = "All-Core Throughput ($coreCount Threads)",
                status = status,
                value = "%.0f Mops/s".format(multiMops),
                detail = "All cores running the identical workload simultaneously",
                explanation = "Determines speed during video exports, gaming, and heavy multitasking."
            ),
            SubCheckDetail(
                id = "scale_eff",
                name = "Parallel Scaling Ratio",
                status = status,
                value = "%.2f×".format(ratio),
                detail = "%.0f%% of linear $coreCount-core ideal (big.LITTLE typically 3–6×)".format(efficiencyPct),
                explanation = "A low ratio can mean background apps or heat are holding some cores back."
            )
        )
        val statPairs = listOf(
            StatPair("1-Core", "%.0f Mops/s".format(singleMops)),
            StatPair("$coreCount-Core", "%.0f Mops/s".format(multiMops)),
            StatPair("Speedup", "%.2f×".format(ratio)),
            StatPair("Linear Eff.", "%.0f%%".format(efficiencyPct))
        )
        val result = SubTestResult(
            id = "scale",
            title = "Multi-Core Scaling",
            category = "CLASSIC",
            subtitle = "1-core vs all-core compute efficiency ratio",
            status = status,
            primaryMetric = "%.2f×".format(ratio),
            detail = "1C: %.0f Mops/s · %dC: %.0f Mops/s".format(singleMops, coreCount, multiMops),
            durationMs = elapsedMs,
            subChecks = subChecks,
            stats = statPairs
        )
        return ScalingOutcome(singleMops, multiMops, ratio, result)
    }

    private fun runWorkBurst(durationMs: Long, threadCount: Int): Float {
        val stop = AtomicBoolean(false)
        val totalOps = AtomicLong(0L)
        val latch = CountDownLatch(threadCount)
        val t0 = SystemClock.elapsedRealtime()

        val workers = (0 until threadCount).map { idx ->
            Thread {
                var x = (0x9E3779B97F4A7C15UL.toLong() xor idx.toLong())
                var localOps = 0L
                while (!stop.get() && !cancelled.get()) {
                    var inner = 0
                    while (inner < 10_000) {
                        x = x xor (x shl 13)
                        x = x xor (x ushr 7)
                        x = x xor (x shl 17)
                        x += 0x517CC1B727220A95UL.toLong()
                        inner++
                    }
                    localOps += 10_000L
                }
                if (x == 0xDEADBEEFL) totalOps.addAndGet(1L)
                totalOps.addAndGet(localOps)
                latch.countDown()
            }.apply { name = "ch-burst-$idx"; start() }
        }
        while (SystemClock.elapsedRealtime() - t0 < durationMs && !cancelled.get()) {
            Thread.sleep(25L)
        }
        stop.set(true)
        latch.await()
        workers.forEach { it.join(500L) }

        val elapsedSec = ((SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)) / 1000f
        return (totalOps.get() / 1_000_000f) / elapsedSec
    }

    // ---------- 10. Sustained Thermal Stress + Cooldown RC Recovery + PMIC Sag ----------
    private data class StressOutcome(
        val peakMops: Float,
        val avgMops: Float,
        val minMops: Float,
        val stabilityPct: Float,
        val throttleDropPct: Float,
        val maxThermalStatus: Int,
        val maxThermalHeadroom: Float?,
        val endCooldownTempC: Float?,
        val cooldownRateCPerMin: Float?,
        val minLoadVoltageMv: Int,
        val voltageSagMv: Int,
        val peakPowerWatts: Float?,
        val impedanceMohm: Float?,
        val hotSdcErrors: Int,
        val safetyAborted: Boolean,
        val abortReason: String?,
        val result: SubTestResult
    )

    private fun runStressAndCooldownTest(
        coreCount: Int,
        stressDurationSec: Int,
        cooldownDurationSec: Int,
        idleVoltageMv: Int,
        idleCurrentUa: Int?,
        onSample: (StressSample, Float) -> Unit
    ): StressOutcome {
        val totalWindowSec = (stressDurationSec + cooldownDurationSec).toFloat().coerceAtLeast(1f)
        val tStart = SystemClock.elapsedRealtime()
        val stop = AtomicBoolean(false)
        val intervalOps = AtomicLong(0L)
        val hotSdcErrors = AtomicInteger(0)
        val executor = Executors.newFixedThreadPool(coreCount)

        for (coreIdx in 0 until coreCount) {
            executor.submit {
                var x = 0x2545F4914F6CDD1DUL.toLong() xor coreIdx.toLong()
                val verifySeed = 0x6A09E667F3BCC909L
                val expectedVerify = computeAluChecksum(verifySeed, 8_000)
                var chunkCount = 0
                while (!stop.get() && !cancelled.get()) {
                    var i = 0
                    while (i < 25_000) {
                        x = x xor (x shl 13)
                        x = x xor (x ushr 7)
                        x = x xor (x shl 17)
                        x = x * 0xBF58476D1CE4E5B9UL.toLong() + 0x94D049BB133111EBUL.toLong()
                        i++
                    }
                    intervalOps.addAndGet(25_000L)
                    chunkCount++
                    if (chunkCount % 45 == 0) {
                        if (computeAluChecksum(verifySeed, 8_000) != expectedVerify) {
                            hotSdcErrors.incrementAndGet()
                        }
                    }
                }
                if (x == 0x1337L) intervalOps.addAndGet(1L)
            }
        }

        val sampleIntervalMs = 500L
        val stressSamples = mutableListOf<StressSample>()
        var lastTick = tStart
        var maxThermalStatus = 0
        var maxHeadroom: Float? = null
        var minLoadVoltageMv = idleVoltageMv
        var maxCurrentMa = 0f
        var peakPowerWatts: Float? = null
        var safetyAborted = false
        var abortReason: String? = null

        // Phase A: Sustained load
        while (!cancelled.get()) {
            Thread.sleep(sampleIntervalMs)
            val now = SystemClock.elapsedRealtime()
            val dtSec = ((now - lastTick).coerceAtLeast(1L)) / 1000f
            lastTick = now

            val ops = intervalOps.getAndSet(0L)
            val mops = (ops / 1_000_000f) / dtSec
            val elapsedSec = (now - tStart) / 1000f
            val tel = telemetry?.sample()
            val tempC = tel?.cpuTempC ?: tel?.batteryTempC
            val thermalCode = tel?.thermalStatusCode ?: 0
            if (thermalCode > maxThermalStatus) maxThermalStatus = thermalCode
            tel?.thermalHeadroom?.let { hr ->
                if (maxHeadroom == null || hr > maxHeadroom!!) maxHeadroom = hr
            }

            val vMv = tel?.batteryVoltageMv ?: 0
            if (vMv > 2500 && (minLoadVoltageMv == 0 || vMv < minLoadVoltageMv)) {
                minLoadVoltageMv = vMv
            }
            val currUa = tel?.batteryCurrentUa
            if (currUa != null && vMv > 2500) {
                val currMa = abs(currUa) / if (abs(currUa) > 10_000) 1000f else 1f
                if (currMa > maxCurrentMa) maxCurrentMa = currMa
                val watts = (vMv / 1000f) * (currMa / 1000f)
                if (watts in 0.2f..35f && (peakPowerWatts == null || watts > peakPowerWatts!!)) {
                    peakPowerWatts = watts
                }
            }

            val validFreqs = tel?.coreFreqs?.mapNotNull { it.curKhz?.div(1000f) }.orEmpty()
            val avgFreqMhz = if (validFreqs.isNotEmpty()) validFreqs.average().toFloat() else null

            val s = StressSample(elapsedSec, mops, tempC, thermalCode, avgFreqMhz, vMv, isCooldownPhase = false)
            stressSamples.add(s)
            onSample(s, (elapsedSec / totalWindowSec).coerceIn(0f, 1f))

            if (thermalCode >= PowerManager.THERMAL_STATUS_CRITICAL) {
                safetyAborted = true
                abortReason = "Safety stop: Android reported ${CpuTelemetry.thermalStatusName(thermalCode)} thermal state."
                break
            }
            val battTemp = tel?.batteryTempC
            if (battTemp != null && battTemp >= 48.0f) {
                safetyAborted = true
                abortReason = "Safety stop: Battery reached %.1f °C (limit 48 °C).".format(battTemp)
                break
            }
            if (elapsedSec >= stressDurationSec) break
        }

        stop.set(true)
        executor.shutdownNow()

        // Phase B: Active Cooldown RC Recovery monitoring (only if not cancelled)
        val tempAtStressEnd = stressSamples.mapNotNull { it.tempC }.lastOrNull()
        val cooldownStart = SystemClock.elapsedRealtime()
        var endCooldownTempC: Float? = tempAtStressEnd

        while (!cancelled.get() && cooldownDurationSec > 0) {
            Thread.sleep(1000L)
            val now = SystemClock.elapsedRealtime()
            val cdElapsed = (now - cooldownStart) / 1000f
            val totalElapsed = (now - tStart) / 1000f
            val tel = telemetry?.sample()
            val tempC = tel?.cpuTempC ?: tel?.batteryTempC
            if (tempC != null) endCooldownTempC = tempC

            val s = StressSample(
                elapsedSec = totalElapsed,
                throughputMops = 0f,
                tempC = tempC,
                thermalStatusCode = tel?.thermalStatusCode ?: 0,
                avgFreqMhz = tel?.coreFreqs?.mapNotNull { it.curKhz?.div(1000f) }?.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
                voltageMv = tel?.batteryVoltageMv ?: 0,
                isCooldownPhase = true
            )
            onSample(s, (totalElapsed / totalWindowSec).coerceIn(0f, 1f))
            if (cdElapsed >= cooldownDurationSec) break
        }

        val cooldownRateCPerMin = if (tempAtStressEnd != null && endCooldownTempC != null && cooldownDurationSec > 0) {
            ((tempAtStressEnd - endCooldownTempC) / cooldownDurationSec.toFloat()) * 60f
        } else null

        val voltageSagMv = if (idleVoltageMv > 2500 && minLoadVoltageMv > 2500) {
            (idleVoltageMv - minLoadVoltageMv).coerceAtLeast(0)
        } else 0

        val idleMa = idleCurrentUa?.let { abs(it) / if (abs(it) > 10_000) 1000f else 1f } ?: 0f
        val deltaMa = (maxCurrentMa - idleMa).coerceAtLeast(0f)
        val impedanceMohm = if (voltageSagMv > 0 && deltaMa > 200f) {
            (voltageSagMv.toFloat() / (deltaMa / 1000f)).takeIf { it in 10f..1500f }
        } else null

        val validSamples = if (stressSamples.size > 2) stressSamples.drop(1) else stressSamples
        val throughputs = validSamples.map { it.throughputMops }.ifEmpty { listOf(0f) }
        val peakMops = throughputs.maxOrNull() ?: 0f
        val avgMops = throughputs.average().toFloat()
        val minMops = throughputs.minOrNull() ?: 0f

        val headCount = (throughputs.size / 4).coerceAtLeast(1)
        val earlyAvg = throughputs.take(headCount).average().toFloat().coerceAtLeast(0.01f)
        val lateAvg = throughputs.takeLast(headCount).average().toFloat()
        val throttleDropPct = (((earlyAvg - lateAvg) / earlyAvg) * 100f).coerceIn(0f, 100f)
        val stabilityPct = if (peakMops > 0f) ((avgMops / peakMops) * 100f).coerceIn(0f, 100f) else 0f

        val err = hotSdcErrors.get()
        val elapsedMs = (SystemClock.elapsedRealtime() - tStart).coerceAtLeast(1L)

        val status = when {
            err > 0 -> TestStatus.FAILED
            safetyAborted -> TestStatus.ABORTED
            stabilityPct >= 82f && throttleDropPct <= 18f && voltageSagMv < 250 -> TestStatus.PASSED
            else -> TestStatus.WARNING
        }

        val detail = buildString {
            append("%.0f%% stable · -%.0f%% throttle".format(stabilityPct, throttleDropPct))
            if (cooldownRateCPerMin != null) append(" · cool %.1f°/m".format(cooldownRateCPerMin))
            if (voltageSagMv > 0) append(" · sag ${voltageSagMv}mV")
            if (err > 0) append(" · $err hot SDC err!")
        }

        val maxTempSample = stressSamples.mapNotNull { it.tempC }.maxOrNull()
        val subChecks = buildList {
            add(
                SubCheckDetail(
                    id = "stress_sustained",
                    name = "Sustained Load Stability",
                    status = when {
                        stabilityPct >= 82f && throttleDropPct <= 18f -> TestStatus.PASSED
                        else -> TestStatus.WARNING
                    },
                    value = "%.0f%% stable".format(stabilityPct),
                    detail = "Peak %.0f · Avg %.0f · Min %.0f Mops/s (-%.0f%% drop)".format(peakMops, avgMops, minMops, throttleDropPct),
                    explanation = "Checks whether your phone stays fast or slows down when it heats up."
                )
            )
            add(
                SubCheckDetail(
                    id = "stress_hotsdc",
                    name = "Hot-Silicon SDC Re-Checks",
                    status = if (err == 0) TestStatus.PASSED else TestStatus.FAILED,
                    value = if (err == 0) "0 errors" else "$err errors",
                    detail = "Continuous checksum verification while cores are hot",
                    explanation = "Some failing chips only make math mistakes when warmed up under heavy load."
                )
            )
            add(
                SubCheckDetail(
                    id = "stress_cooldown",
                    name = "Passive Cooldown Recovery",
                    status = when {
                        cooldownRateCPerMin == null -> TestStatus.PASSED
                        cooldownRateCPerMin >= 1.5f -> TestStatus.PASSED
                        else -> TestStatus.WARNING
                    },
                    value = cooldownRateCPerMin?.let { "%.1f °C/min".format(it) } ?: "N/A",
                    detail = if (tempAtStressEnd != null && endCooldownTempC != null) {
                        "Dropped %.1f °C → %.1f °C over ${cooldownDurationSec}s idle".format(tempAtStressEnd, endCooldownTempC)
                    } else {
                        "Monitored ${cooldownDurationSec}s idle thermal recovery"
                    },
                    explanation = "Shows how efficiently your phone sheds heat once a heavy app or game closes."
                )
            )
            add(
                SubCheckDetail(
                    id = "stress_pmic",
                    name = "Battery / PMIC Voltage Sag",
                    status = when {
                        voltageSagMv >= 250 -> TestStatus.WARNING
                        else -> TestStatus.PASSED
                    },
                    value = if (voltageSagMv > 0) "−${voltageSagMv} mV" else "Steady",
                    detail = if (idleVoltageMv > 0) "Idle ${idleVoltageMv} mV → Load min ${minLoadVoltageMv} mV" else "Voltage sensor unavailable",
                    explanation = "An aging battery drops voltage under heavy load, forcing the CPU to slow down."
                )
            )
        }
        val statPairs = buildList {
            add(StatPair("Stability", "%.0f%%".format(stabilityPct)))
            add(StatPair("Throttle Drop", "%.0f%%".format(throttleDropPct)))
            add(StatPair("Peak / Avg", "%.0f / %.0f".format(peakMops, avgMops)))
            add(StatPair("Max Thermal", CpuTelemetry.thermalStatusName(maxThermalStatus)))
            maxTempSample?.let { add(StatPair("Peak Temp", "%.1f °C".format(it))) }
            cooldownRateCPerMin?.let { add(StatPair("Cooldown", "%.1f °C/min".format(it))) }
            maxHeadroom?.let { add(StatPair("Headroom Peak", "%.2f".format(it))) }
            if (voltageSagMv > 0) add(StatPair("Voltage Sag", "${voltageSagMv} mV"))
            peakPowerWatts?.let { add(StatPair("Est. Peak Power", "%.2f W".format(it))) }
            impedanceMohm?.let { add(StatPair("Impedance", "%.0f mΩ".format(it))) }
        }

        val result = SubTestResult(
            id = "stress",
            title = "Thermal Stress & Cooldown",
            category = "NOVEL",
            subtitle = "${stressDurationSec}s load + ${cooldownDurationSec}s RC recovery & PMIC sag",
            status = status,
            primaryMetric = if (err > 0) "$err SDC" else "%.0f%% Stable".format(stabilityPct),
            detail = detail,
            durationMs = elapsedMs,
            errorCount = err,
            subChecks = subChecks,
            stats = statPairs
        )

        return StressOutcome(
            peakMops = peakMops,
            avgMops = avgMops,
            minMops = minMops,
            stabilityPct = stabilityPct,
            throttleDropPct = throttleDropPct,
            maxThermalStatus = maxThermalStatus,
            maxThermalHeadroom = maxHeadroom,
            endCooldownTempC = endCooldownTempC,
            cooldownRateCPerMin = cooldownRateCPerMin,
            minLoadVoltageMv = minLoadVoltageMv,
            voltageSagMv = voltageSagMv,
            peakPowerWatts = peakPowerWatts,
            impedanceMohm = impedanceMohm,
            hotSdcErrors = err,
            safetyAborted = safetyAborted,
            abortReason = abortReason,
            result = result
        )
    }

    // ---------- 6-Dimension Health Scoring ----------
    data class ScoreBreakdown(
        val overall: Int,
        val integrity: Int,
        val thermal: Int,
        val latency: Int,
        val power: Int,
        val scaling: Int,
        val bandwidth: Int,
        val verdict: HealthVerdict
    )

    internal fun computeScores(
        totalErrors: Int,
        scalingRatio: Float,
        coreCount: Int,
        memoryBandwidthMbps: Float,
        stabilityPct: Float,
        throttleDropPct: Float,
        maxThermalStatus: Int,
        cooldownRateCPerMin: Float? = null,
        tailRatio: Float = 1.4f,
        dvfsRampRatio: Float = 0.85f,
        voltageSagMv: Int = 0,
        batteryHealthLabel: String = "Good",
        isCharging: Boolean = false,
        safetyAborted: Boolean = false
    ): ScoreBreakdown {
        val integrity = if (totalErrors == 0) 100 else (100 - totalErrors * 35).coerceIn(0, 40)

        val statusPenalty = when {
            maxThermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL -> 35
            maxThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE -> 18
            maxThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> 8
            else -> 0
        }
        val cooldownBonus = when {
            cooldownRateCPerMin == null -> 0
            cooldownRateCPerMin >= 8f -> 5
            cooldownRateCPerMin >= 3f -> 2
            cooldownRateCPerMin < 0f -> -6
            else -> 0
        }
        val thermal = (
            (stabilityPct * 0.65f + (100f - throttleDropPct) * 0.35f) -
                statusPenalty - (if (safetyAborted) 20 else 0) + cooldownBonus
            ).roundToInt().coerceIn(0, 100)

        val tailScore = when {
            tailRatio <= 1.35f -> 100
            tailRatio <= 1.85f -> 88
            tailRatio <= 2.5f -> 72
            tailRatio <= 3.5f -> 55
            else -> 38
        }
        val rampScore = (dvfsRampRatio * 100f).roundToInt().coerceIn(30, 100)
        val latency = (tailScore * 0.65f + rampScore * 0.35f).roundToInt().coerceIn(0, 100)

        val sagPenalty = when {
            voltageSagMv <= 80 -> 0
            voltageSagMv <= 180 -> 8
            voltageSagMv <= 300 -> 20
            else -> 35
        }
        val battPenalty = when (batteryHealthLabel) {
            "Overheat", "Dead", "Over-voltage" -> 25
            else -> 0
        }
        val power = (100 - sagPenalty - battPenalty - (if (isCharging) 4 else 0)).coerceIn(20, 100)

        val targetRatio = when {
            coreCount <= 2 -> 1.6f
            coreCount <= 4 -> 2.8f
            coreCount <= 6 -> 3.6f
            else -> 4.2f
        }
        val scaling = ((scalingRatio / targetRatio) * 100f).roundToInt().coerceIn(15, 100)
        val bandwidth = ((memoryBandwidthMbps / 6_000f) * 100f).roundToInt().coerceIn(25, 100)

        val overall = (
            integrity * 0.30f +
                thermal * 0.20f +
                latency * 0.15f +
                power * 0.10f +
                scaling * 0.15f +
                bandwidth * 0.10f
            ).roundToInt().coerceIn(0, 100)

        val verdict = when {
            totalErrors > 0 -> HealthVerdict.CRITICAL
            safetyAborted || overall < 55 || voltageSagMv > 350 -> HealthVerdict.ATTENTION
            overall < 80 || throttleDropPct > 22f -> HealthVerdict.FAIR
            else -> HealthVerdict.HEALTHY
        }

        return ScoreBreakdown(
            overall = overall,
            integrity = integrity,
            thermal = thermal,
            latency = latency,
            power = power,
            scaling = scaling,
            bandwidth = bandwidth,
            verdict = verdict
        )
    }

    internal fun buildRecommendations(
        totalErrors: Int,
        totalSdcErrors: Int,
        stabilityPct: Float,
        throttleDropPct: Float,
        scalingRatio: Float,
        coreCount: Int,
        maxTempC: Float?,
        maxThermalStatus: Int,
        cooldownRateCPerMin: Float?,
        tailRatio: Float,
        dvfsRampRatio: Float,
        voltageSagMv: Int,
        batteryHealthLabel: String,
        safetyAborted: Boolean,
        isCharging: Boolean
    ): List<String> {
        val tips = mutableListOf<String>()
        if (totalSdcErrors > 0) {
            tips.add("CRITICAL · Silent Data Corruption (SDC) detected ($totalSdcErrors error(s)). This mimics worn/mercurial core timing violations caused by BTI/HCI aging or voltage instability. Cool the phone, reboot, and re-test; persistent SDC indicates hardware fault.")
        } else if (totalErrors > 0) {
            tips.add("Hardware alert: deterministic ALU/FPU/memory/crypto checks reported $totalErrors error(s). Re-run after cooling and rebooting.")
        }
        if (safetyAborted) {
            tips.add("Thermal safety stop triggered. Allow the phone to cool down and remove thick cases or close runaway background apps before re-running.")
        }
        if (voltageSagMv >= 220) {
            tips.add("Battery/PMIC co-diagnosis: loaded voltage sag reached ${voltageSagMv} mV. High internal battery resistance can throttle peak CPU clocks or cause micro-stutters even when the silicon itself is healthy.")
        }
        if (batteryHealthLabel == "Overheat" || batteryHealthLabel == "Dead" || batteryHealthLabel == "Over-voltage") {
            tips.add("Android reports battery health as '$batteryHealthLabel'—battery degradation directly limits sustained SoC boost behavior.")
        }
        if (isCharging) {
            tips.add("Device was charging during the test. Charging introduces extra heat; unplug for the cleanest thermal & voltage-sag baseline.")
        }
        if (throttleDropPct > 20f || stabilityPct < 78f) {
            tips.add("Sustained throughput dropped %.0f%% under load. Removing a case or closing background services can significantly improve thermal stability.".format(throttleDropPct))
        }
        if (cooldownRateCPerMin != null && cooldownRateCPerMin < 1.5f && maxTempC != null && maxTempC >= 38f) {
            tips.add("Slow thermal recovery (%.1f °C/min cooldown). Thick cases, warm ambient air, or restricted heat dissipation trap heat against the SoC.".format(cooldownRateCPerMin))
        }
        if (tailRatio > 2.4f) {
            tips.add("Elevated tail-latency jitter (p99/p50 = %.2f×). Background tasks, memory pressure, or aggressive governor stepping may cause micro-stutters.".format(tailRatio))
        }
        if (dvfsRampRatio < 0.60f) {
            tips.add("Slow DVFS step-response (%.0f%% ramp). Check whether Battery Saver or a power-limiting profile is capping initial boost clocks.".format(dvfsRampRatio * 100f))
        }
        if (coreCount >= 4 && scalingRatio < 2.2f) {
            tips.add("Multi-core scaling was lower than expected (%.2f×). Cores may be parked by thermal policy or background load.".format(scalingRatio))
        }
        if (tips.isEmpty()) {
            tips.add("Processor health looks excellent across all 10 checks: zero SDC/integrity errors, crisp DVFS ramp, low p99 tail jitter, steady PMIC voltage, and strong thermal behavior. Re-run occasionally to track long-term aging drift.")
        }
        return tips
    }
}

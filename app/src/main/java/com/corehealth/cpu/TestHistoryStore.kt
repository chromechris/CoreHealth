package com.corehealth.cpu

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class TestHistoryStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadReports(): List<HealthReport> {
        val raw = prefs.getString(KEY_REPORTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                parseReport(arr.optJSONObject(idx) ?: return@mapNotNull null)
            }
        }.getOrDefault(emptyList())
    }

    fun saveReport(report: HealthReport) {
        val current = loadReports().toMutableList()
        current.add(0, report)
        val trimmed = current.take(MAX_REPORTS)
        val arr = JSONArray()
        trimmed.forEach { arr.put(serializeReport(it)) }
        prefs.edit().putString(KEY_REPORTS, arr.toString()).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_REPORTS).apply()
    }

    companion object {
        private const val PREFS_NAME = "corehealth_history"
        private const val KEY_REPORTS = "reports_v1"
        private const val MAX_REPORTS = 30

        fun computeAgingDrift(reports: List<HealthReport>): AgingDrift? {
            if (reports.size < 2) return null
            val latest = reports.first()
            val baseline = reports.last()
            val scoreDelta = latest.overallScore - baseline.overallScore
            val scDeltaPct = if (baseline.singleCoreMops > 1f) {
                ((latest.singleCoreMops - baseline.singleCoreMops) / baseline.singleCoreMops) * 100f
            } else null
            val stabilityDelta = latest.stabilityPct - baseline.stabilityPct
            val p99DeltaPct = if (baseline.latencyP99Ms > 0.01f && latest.latencyP99Ms > 0.01f) {
                ((latest.latencyP99Ms - baseline.latencyP99Ms) / baseline.latencyP99Ms) * 100f
            } else null
            val sagDelta = latest.voltageSagMv - baseline.voltageSagMv

            val summary = when {
                scoreDelta <= -12 || (scDeltaPct != null && scDeltaPct <= -15f) ->
                    "Noticeable decline vs baseline — check thermal paste/case, background load, or battery aging."
                sagDelta >= 80 ->
                    "Battery voltage sag increased vs baseline — PMIC headroom may be tightening."
                scoreDelta >= 5 ->
                    "Performance improved vs your initial baseline run."
                else ->
                    "Stable silicon aging profile — within normal run-to-run variance."
            }
            return AgingDrift(
                baselineTimestampMs = baseline.timestampMs,
                runCount = reports.size,
                scoreDelta = scoreDelta,
                singleCoreDeltaPct = scDeltaPct,
                stabilityDeltaPct = stabilityDelta,
                p99DeltaPct = p99DeltaPct,
                voltageSagDeltaMv = sagDelta,
                summary = summary
            )
        }

        internal fun serializeReport(r: HealthReport): JSONObject = JSONObject().apply {
            put("v", 2)
            put("id", r.id)
            put("timestampMs", r.timestampMs)
            put("profile", r.profile.name)
            put("overallScore", r.overallScore)
            put("verdict", r.verdict.name)
            put("integrityScore", r.integrityScore)
            put("thermalScore", r.thermalScore)
            put("latencyScore", r.latencyScore)
            put("powerScore", r.powerScore)
            put("scalingScore", r.scalingScore)
            put("bandwidthScore", r.bandwidthScore)
            put("totalErrors", r.totalErrors)
            put("sdcErrors", r.sdcErrors)
            put("singleCoreMops", r.singleCoreMops.toDouble())
            put("multiCoreMops", r.multiCoreMops.toDouble())
            put("scalingRatio", r.scalingRatio.toDouble())
            put("memoryBandwidthMbps", r.memoryBandwidthMbps.toDouble())
            put("pointerChaseNs", r.pointerChaseNs.toDouble())
            put("branchPenaltyRatio", r.branchPenaltyRatio.toDouble())
            put("cryptoMbps", r.cryptoMbps.toDouble())
            put("peakStressMops", r.peakStressMops.toDouble())
            put("avgStressMops", r.avgStressMops.toDouble())
            put("minStressMops", r.minStressMops.toDouble())
            put("stabilityPct", r.stabilityPct.toDouble())
            put("throttleDropPct", r.throttleDropPct.toDouble())
            put("startTempC", r.startTempC?.toDouble() ?: JSONObject.NULL)
            put("maxTempC", r.maxTempC?.toDouble() ?: JSONObject.NULL)
            put("endCooldownTempC", r.endCooldownTempC?.toDouble() ?: JSONObject.NULL)
            put("cooldownRateCPerMin", r.cooldownRateCPerMin?.toDouble() ?: JSONObject.NULL)
            put("thermalHeadroomPeak", r.thermalHeadroomPeak?.toDouble() ?: JSONObject.NULL)
            put("latencyP50Ms", r.latencyP50Ms.toDouble())
            put("latencyP95Ms", r.latencyP95Ms.toDouble())
            put("latencyP99Ms", r.latencyP99Ms.toDouble())
            put("latencyTailRatio", r.latencyTailRatio.toDouble())
            put("dvfsRampRatio", r.dvfsRampRatio.toDouble())
            put("idleVoltageMv", r.idleVoltageMv)
            put("loadVoltageMv", r.loadVoltageMv)
            put("voltageSagMv", r.voltageSagMv)
            put("peakPowerWatts", r.peakPowerWatts?.toDouble() ?: JSONObject.NULL)
            put("impedanceMohm", r.impedanceMohm?.toDouble() ?: JSONObject.NULL)
            put("batteryHealthLabel", r.batteryHealthLabel)
            put("safetyAborted", r.safetyAborted)
            put("abortReason", r.abortReason ?: JSONObject.NULL)
            put("socLabel", r.socLabel)
            put("deviceLabel", r.deviceLabel)
            put("coreCount", r.coreCount)

            val recs = JSONArray()
            r.recommendations.forEach { recs.put(it) }
            put("recommendations", recs)

            val latArr = JSONArray()
            r.latencySamplesMs.take(120).forEach { latArr.put(it.toDouble()) }
            put("latencySamplesMs", latArr)

            val testsArr = JSONArray()
            r.tests.forEach { t ->
                testsArr.put(
                    JSONObject().apply {
                        put("id", t.id)
                        put("title", t.title)
                        put("category", t.category)
                        put("subtitle", t.subtitle)
                        put("status", t.status.name)
                        put("primaryMetric", t.primaryMetric)
                        put("detail", t.detail)
                        put("durationMs", t.durationMs)
                        put("errorCount", t.errorCount)
                        val subArr = JSONArray()
                        t.subChecks.forEach { sc ->
                            subArr.put(
                                JSONObject().apply {
                                    put("id", sc.id)
                                    put("name", sc.name)
                                    put("status", sc.status.name)
                                    put("value", sc.value)
                                    put("detail", sc.detail)
                                    put("explanation", sc.explanation)
                                }
                            )
                        }
                        put("subChecks", subArr)
                        val statArr = JSONArray()
                        t.stats.forEach { sp ->
                            statArr.put(
                                JSONObject().apply {
                                    put("label", sp.label)
                                    put("value", sp.value)
                                }
                            )
                        }
                        put("stats", statArr)
                    }
                )
            }
            put("tests", testsArr)
        }

        internal fun parseReport(o: JSONObject): HealthReport? = runCatching {
            val profile = runCatching { TestProfile.valueOf(o.getString("profile")) }
                .getOrDefault(TestProfile.QUICK)
            val verdict = runCatching { HealthVerdict.valueOf(o.getString("verdict")) }
                .getOrDefault(HealthVerdict.FAIR)

            val recsArr = o.optJSONArray("recommendations") ?: JSONArray()
            val recs = (0 until recsArr.length()).map { recsArr.optString(it) }.filter { it.isNotBlank() }

            val latArr = o.optJSONArray("latencySamplesMs") ?: JSONArray()
            val latSamples = (0 until latArr.length()).map { latArr.optDouble(it).toFloat() }

            val testsArr = o.optJSONArray("tests") ?: JSONArray()
            val tests = (0 until testsArr.length()).mapNotNull { idx ->
                val t = testsArr.optJSONObject(idx) ?: return@mapNotNull null
                val subArr = t.optJSONArray("subChecks") ?: JSONArray()
                val subChecks = (0 until subArr.length()).mapNotNull { sIdx ->
                    val sc = subArr.optJSONObject(sIdx) ?: return@mapNotNull null
                    SubCheckDetail(
                        id = sc.optString("id"),
                        name = sc.optString("name"),
                        status = runCatching { TestStatus.valueOf(sc.optString("status")) }
                            .getOrDefault(TestStatus.PASSED),
                        value = sc.optString("value"),
                        detail = sc.optString("detail"),
                        explanation = sc.optString("explanation")
                    )
                }
                val statArr = t.optJSONArray("stats") ?: JSONArray()
                val stats = (0 until statArr.length()).mapNotNull { sIdx ->
                    val sp = statArr.optJSONObject(sIdx) ?: return@mapNotNull null
                    StatPair(
                        label = sp.optString("label"),
                        value = sp.optString("value")
                    )
                }
                SubTestResult(
                    id = t.optString("id"),
                    title = t.optString("title"),
                    category = t.optString("category", "CLASSIC"),
                    subtitle = t.optString("subtitle"),
                    status = runCatching { TestStatus.valueOf(t.optString("status")) }
                        .getOrDefault(TestStatus.PASSED),
                    primaryMetric = t.optString("primaryMetric"),
                    detail = t.optString("detail"),
                    durationMs = t.optLong("durationMs"),
                    errorCount = t.optInt("errorCount"),
                    subChecks = subChecks,
                    stats = stats
                )
            }

            fun optFloatOrNull(key: String): Float? =
                if (!o.has(key) || o.isNull(key)) null else o.optDouble(key).toFloat()

            HealthReport(
                id = o.getLong("id"),
                timestampMs = o.getLong("timestampMs"),
                profile = profile,
                overallScore = o.getInt("overallScore"),
                verdict = verdict,
                integrityScore = o.optInt("integrityScore", 100),
                thermalScore = o.optInt("thermalScore", 80),
                latencyScore = o.optInt("latencyScore", 80),
                powerScore = o.optInt("powerScore", 90),
                scalingScore = o.optInt("scalingScore", 80),
                bandwidthScore = o.optInt("bandwidthScore", 80),
                totalErrors = o.optInt("totalErrors", 0),
                sdcErrors = o.optInt("sdcErrors", 0),
                singleCoreMops = o.optDouble("singleCoreMops", 0.0).toFloat(),
                multiCoreMops = o.optDouble("multiCoreMops", 0.0).toFloat(),
                scalingRatio = o.optDouble("scalingRatio", 1.0).toFloat(),
                memoryBandwidthMbps = o.optDouble("memoryBandwidthMbps", 0.0).toFloat(),
                pointerChaseNs = o.optDouble("pointerChaseNs", 0.0).toFloat(),
                branchPenaltyRatio = o.optDouble("branchPenaltyRatio", 1.0).toFloat(),
                cryptoMbps = o.optDouble("cryptoMbps", 0.0).toFloat(),
                peakStressMops = o.optDouble("peakStressMops", 0.0).toFloat(),
                avgStressMops = o.optDouble("avgStressMops", 0.0).toFloat(),
                minStressMops = o.optDouble("minStressMops", 0.0).toFloat(),
                stabilityPct = o.optDouble("stabilityPct", 0.0).toFloat(),
                throttleDropPct = o.optDouble("throttleDropPct", 0.0).toFloat(),
                startTempC = optFloatOrNull("startTempC"),
                maxTempC = optFloatOrNull("maxTempC"),
                endCooldownTempC = optFloatOrNull("endCooldownTempC"),
                cooldownRateCPerMin = optFloatOrNull("cooldownRateCPerMin"),
                thermalHeadroomPeak = optFloatOrNull("thermalHeadroomPeak"),
                latencyP50Ms = o.optDouble("latencyP50Ms", 0.0).toFloat(),
                latencyP95Ms = o.optDouble("latencyP95Ms", 0.0).toFloat(),
                latencyP99Ms = o.optDouble("latencyP99Ms", 0.0).toFloat(),
                latencyTailRatio = o.optDouble("latencyTailRatio", 1.0).toFloat(),
                dvfsRampRatio = o.optDouble("dvfsRampRatio", 1.0).toFloat(),
                idleVoltageMv = o.optInt("idleVoltageMv", 0),
                loadVoltageMv = o.optInt("loadVoltageMv", 0),
                voltageSagMv = o.optInt("voltageSagMv", 0),
                peakPowerWatts = optFloatOrNull("peakPowerWatts"),
                impedanceMohm = optFloatOrNull("impedanceMohm"),
                batteryHealthLabel = o.optString("batteryHealthLabel", "Unknown"),
                safetyAborted = o.optBoolean("safetyAborted", false),
                abortReason = if (o.isNull("abortReason")) null else o.optString("abortReason"),
                tests = tests,
                stressSamples = emptyList(),
                latencySamplesMs = latSamples,
                recommendations = recs,
                socLabel = o.optString("socLabel", "Unknown SoC"),
                deviceLabel = o.optString("deviceLabel", "Android Device"),
                coreCount = o.optInt("coreCount", 0)
            )
        }.getOrNull()

        fun formatReportText(r: HealthReport): String {
            val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            return buildString {
                appendLine("=== CoreHealth v2.0 Processor Diagnostic Report ===")
                appendLine("Date: ${df.format(Date(r.timestampMs))}")
                appendLine("Device: ${r.deviceLabel}")
                appendLine("SoC: ${r.socLabel} (${r.coreCount} cores)")
                appendLine("Profile: ${r.profile.label}")
                appendLine()
                appendLine("OVERALL HEALTH SCORE: ${r.overallScore}/100 (${r.verdict.label})")
                appendLine("  • Silicon & SDC Integrity (30%): ${r.integrityScore}/100 (${r.totalErrors} err, ${r.sdcErrors} SDC)")
                appendLine("  • Thermal & Cooldown (20%):      ${r.thermalScore}/100 (${"%.0f".format(r.stabilityPct)}% stable, -${"%.0f".format(r.throttleDropPct)}% throttle)")
                appendLine("  • Latency & DVFS (15%):          ${r.latencyScore}/100 (p99/p50 ${"%.2f".format(r.latencyTailRatio)}x, ramp ${"%.0f".format(r.dvfsRampRatio * 100f)}%)")
                appendLine("  • Power / PMIC Stability (10%):  ${r.powerScore}/100 (sag ${r.voltageSagMv}mV, batt ${r.batteryHealthLabel})")
                appendLine("  • Multi-Core Scaling (15%):      ${r.scalingScore}/100 (${"%.2f".format(r.scalingRatio)}x)")
                appendLine("  • Memory & Microarch (10%):      ${r.bandwidthScore}/100 (${"%.0f".format(r.memoryBandwidthMbps)} MB/s, ${"%.0f".format(r.pointerChaseNs)} ns/hop)")
                appendLine()
                appendLine("ADVANCED TELEMETRY:")
                appendLine("  • Latency p50/p95/p99: ${"%.2f".format(r.latencyP50Ms)} / ${"%.2f".format(r.latencyP95Ms)} / ${"%.2f".format(r.latencyP99Ms)} ms")
                appendLine("  • Crypto AES+SHA:      ${"%.0f".format(r.cryptoMbps)} MB/s")
                appendLine("  • Branch Penalty:      ${"%.2f".format(r.branchPenaltyRatio)}x")
                appendLine("  • Pointer-Chase DRAM:  ${"%.0f".format(r.pointerChaseNs)} ns/hop")
                r.cooldownRateCPerMin?.let { appendLine("  • Cooldown Recovery:   ${"%.1f".format(it)} °C/min") }
                r.thermalHeadroomPeak?.let { appendLine("  • Peak Thermal Headrm: ${"%.2f".format(it)}") }
                if (r.idleVoltageMv > 0) {
                    appendLine("  • Battery V idle->load: ${r.idleVoltageMv} -> ${r.loadVoltageMv} mV (sag ${r.voltageSagMv} mV)")
                }
                r.peakPowerWatts?.let { appendLine("  • Est Peak Load Power: ${"%.2f".format(it)} W") }
                r.impedanceMohm?.let { appendLine("  • Impedance Proxy:     ${"%.0f".format(it)} mΩ") }
                appendLine()
                appendLine("DIAGNOSTIC CHECKS (10):")
                r.tests.forEach { t ->
                    appendLine("  [${t.category}][${t.status.name}] ${t.title}: ${t.primaryMetric} — ${t.detail}")
                }
                appendLine()
                appendLine("RECOMMENDATIONS:")
                r.recommendations.forEach { appendLine("  - $it") }
            }
        }
    }
}

package com.corehealth.cpu

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.corehealth.cpu.databinding.ActivityMainBinding
import com.corehealth.cpu.databinding.ItemHistoryEntryBinding
import com.corehealth.cpu.databinding.ItemTestResultBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var telemetry: CpuTelemetry
    private lateinit var historyStore: TestHistoryStore
    private lateinit var specs: CpuSpecs

    private val mainHandler = Handler(Looper.getMainLooper())
    private val testExecutor = Executors.newSingleThreadExecutor()
    private var activeEngine: CpuDiagnosticsEngine? = null
    private var isRunningTest = false
    private var selectedProfile = TestProfile.QUICK
    private var latestReport: HealthReport? = null

    private val testCardBindings = mutableMapOf<String, ItemTestResultBinding>()
    private val latestTestResults = mutableMapOf<String, SubTestResult>()
    private val dateFormat = SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.US)

    private val telemetryTicker = object : Runnable {
        override fun run() {
            updateLiveTelemetry()
            mainHandler.postDelayed(this, 1000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Proper edge-to-edge layout compatible across Android 8.0 (API 26) through Android 17 (API 37)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.isAppearanceLightStatusBars = false
        insetsController.isAppearanceLightNavigationBars = false

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applySystemBarInsets()

        telemetry = CpuTelemetry(this)
        historyStore = TestHistoryStore(this)
        specs = telemetry.readSpecs()

        setupSpecsDisplay()
        setupTestCards()
        setupNavigation()
        setupControls()

        val saved = historyStore.loadReports()
        if (saved.isNotEmpty()) {
            latestReport = saved.first()
            applyReportToTestCards(saved.first())
            renderLatestReportOnOverview(saved.first(), animate = false)
        } else {
            binding.healthGauge.setScore(null)
        }
        renderHistory(saved)
        updateLiveTelemetry()
    }

    override fun onResume() {
        super.onResume()
        mainHandler.post(telemetryTicker)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(telemetryTicker)
        super.onPause()
    }

    override fun onDestroy() {
        activeEngine?.cancel()
        testExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun applySystemBarInsets() {
        val baseHeaderStart = binding.headerBar.paddingStart
        val baseHeaderEnd = binding.headerBar.paddingEnd
        val baseHeaderTop = binding.headerBar.paddingTop
        val baseHeaderBottom = binding.headerBar.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            binding.headerBar.setPadding(
                baseHeaderStart + bars.left,
                baseHeaderTop + bars.top,
                baseHeaderEnd + bars.right,
                baseHeaderBottom
            )
            binding.bottomNavContainer.setPadding(
                bars.left,
                0,
                bars.right,
                bars.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    private fun setupNavigation() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            binding.tabOverview.visibility = if (item.itemId == R.id.nav_overview) View.VISIBLE else View.GONE
            binding.tabDiagnostics.visibility = if (item.itemId == R.id.nav_diagnostics) View.VISIBLE else View.GONE
            binding.tabHistory.visibility = if (item.itemId == R.id.nav_history) View.VISIBLE else View.GONE
            true
        }
    }

    private fun setupControls() {
        // Color-code stress chart legend dots to match emerald throughput & amber temperature curves
        val legend = SpannableString("● Mops/s   ● °C").apply {
            setSpan(ForegroundColorSpan(ContextCompat.getColor(this@MainActivity, R.color.accent_emerald)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(ContextCompat.getColor(this@MainActivity, R.color.accent_amber)), 11, 12, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        binding.tvChartLegend.text = legend

        // Crisp emerald selected state for profile toggle buttons
        val toggleBg = ContextCompat.getColorStateList(this, R.color.toggle_bg_colors)
        val toggleText = ContextCompat.getColorStateList(this, R.color.toggle_text_colors)
        listOf(binding.btnProfileQuick, binding.btnProfileStandard, binding.btnProfileEndurance).forEach { btn ->
            btn.backgroundTintList = toggleBg
            btn.setTextColor(toggleText)
        }

        binding.toggleProfile.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            selectedProfile = when (checkedId) {
                R.id.btnProfileStandard -> TestProfile.STANDARD
                R.id.btnProfileEndurance -> TestProfile.ENDURANCE
                else -> TestProfile.QUICK
            }
        }

        binding.btnQuickRun.setOnClickListener {
            binding.bottomNav.selectedItemId = R.id.nav_diagnostics
            if (!isRunningTest) {
                startDiagnostics()
            }
        }

        binding.btnStartStopTest.setOnClickListener {
            if (isRunningTest) {
                stopDiagnostics()
            } else {
                startDiagnostics()
            }
        }

        binding.btnShareOverview.setOnClickListener {
            latestReport?.let { shareReport(it) }
        }

        binding.btnClearHistory.setOnClickListener {
            if (historyStore.loadReports().isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Clear diagnostic history?")
                .setMessage("This removes all saved CPU health test results from this device.")
                .setPositiveButton("Clear") { _, _ ->
                    historyStore.clear()
                    renderHistory(emptyList())
                    latestReport = null
                    latestTestResults.clear()
                    setupTestCards()
                    binding.healthGauge.setScore(null)
                    binding.tvVerdictTitle.setText(R.string.verdict_untested)
                    binding.tvVerdictDesc.setText(R.string.verdict_untested_desc)
                    binding.tvLastTested.text = "No previous runs"
                    binding.cardScoreBreakdown.visibility = View.GONE
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun setupSpecsDisplay() {
        binding.tvHeaderSubtitle.text = "${specs.manufacturer} ${specs.model}"
        binding.tvSocName.text = "${specs.socName} (${specs.socVendor})"

        val clusterDesc = if (specs.clusters.size == 1 && specs.clusters.first().maxMhz == 0L) {
            "${specs.coreCount} cores · ${specs.abis.firstOrNull() ?: "ARM"} · ${(specs.totalRamMb / 1024f).let { "%.1f".format(it) }} GB RAM"
        } else {
            specs.clusters.joinToString(" + ") { c ->
                if (c.maxMhz > 0L) "${c.coreCount}× ${c.name} (${"%.2f".format(c.maxMhz / 1000f)} GHz)"
                else "${c.coreCount}× ${c.name}"
            }
        }
        binding.tvClusterSummary.text = clusterDesc

        val clusterSpecText = if (specs.clusters.size == 1 && specs.clusters.first().maxMhz == 0L) {
            "${specs.coreCount} cores (OS-managed)"
        } else {
            clusterDesc
        }
        binding.containerSpecs.removeAllViews()
        val rows = listOf(
            "Device Model" to "${specs.manufacturer} ${specs.model}",
            "SoC / Platform" to specs.socName,
            "SoC Vendor" to specs.socVendor,
            "Hardware / Board" to "${specs.hardware} / ${specs.board}",
            "CPU Cores" to "${specs.coreCount} logical cores",
            "Clusters" to clusterSpecText,
            "ABIs (ISA)" to specs.abis.joinToString(", "),
            "Total RAM" to "%.2f GB (%d MB)".format(specs.totalRamMb / 1024f, specs.totalRamMb),
            "Android Version" to "Android ${specs.androidVersion} (API ${specs.apiLevel})"
        )
        rows.forEach { (k, v) ->
            binding.containerSpecs.addView(createSpecRow(k, v))
        }
    }

    private fun createSpecRow(label: String, value: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(7), 0, dp(7))
        }
        val tvKey = TextView(this).apply {
            text = label
            setTextColor(ContextCompat.getColor(context, R.color.text_muted))
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.42f)
        }
        val tvVal = TextView(this).apply {
            text = value
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            textSize = 12f
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.58f)
        }
        row.addView(tvKey)
        row.addView(tvVal)
        return row
    }

    private fun setupTestCards() {
        binding.containerTestResults.removeAllViews()
        testCardBindings.clear()
        val defaults = listOf(
            SubTestResult("alu", "ALU & Integer Pipeline", "CLASSIC", "Bitwise, rotate, multiply & integer-div golden check", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("fpu", "FPU & Kahan Precision", "CLASSIC", "FP64 trig/sqrt & compensated summation drift check", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("mem", "March-C– Cache & DRAM", "CLASSIC", "Walking-bit, checkerboard & PRBS across L1/L2/DRAM", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("crypto", "AES-256 & SHA-256 Crypto", "CLASSIC", "Round-trip hardware crypto integrity & throughput", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("sdc", "SDC / Mercurial Core Probe", "NOVEL", "DMR toggle, ABFT matrix & di/dt voltage-droop bursts", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("micro", "Branch & Pointer-Chase", "NOVEL", "Branch misprediction penalty & true DRAM latency", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("dvfs", "DVFS Step-Response", "NOVEL", "Idle→boost pulse ramp latency across clock states", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("latency", "Tail-Latency & Jitter", "NOVEL", "p50 / p95 / p99 micro-stutter & stall profiling", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("scale", "Multi-Core Scaling", "CLASSIC", "1-core vs all-core compute efficiency ratio", TestStatus.PENDING, "—", "Ready"),
            SubTestResult("stress", "Thermal Stress & Cooldown", "NOVEL", "Sustained load + RC recovery & PMIC voltage sag", TestStatus.PENDING, "—", "Ready")
        )
        val inflater = LayoutInflater.from(this)
        defaults.forEach { res ->
            val card = ItemTestResultBinding.inflate(inflater, binding.containerTestResults, false)
            bindTestResultCard(card, res)
            testCardBindings[res.id] = card
            binding.containerTestResults.addView(card.root)
        }
    }

    private fun bindTestResultCard(card: ItemTestResultBinding, r: SubTestResult) {
        latestTestResults[r.id] = r
        card.tvTestTitle.text = r.title
        card.tvTestSubtitle.text = r.subtitle
        card.tvTestMetric.text = r.primaryMetric
        card.tvTestDetail.text = r.detail
        card.tvTestBadge.text = r.category
        if (r.category == "NOVEL") {
            card.tvTestBadge.setTextColor(ContextCompat.getColor(this, R.color.accent_violet))
            card.tvTestBadge.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2A2245"))
        } else {
            card.tvTestBadge.setTextColor(ContextCompat.getColor(this, R.color.accent_cyan))
            card.tvTestBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent_cyan_dim))
        }

        val colorRes = when (r.status) {
            TestStatus.PENDING -> R.color.text_muted
            TestStatus.RUNNING -> R.color.accent_cyan
            TestStatus.PASSED -> R.color.accent_emerald
            TestStatus.WARNING -> R.color.accent_amber
            TestStatus.ABORTED -> R.color.accent_amber
            TestStatus.FAILED -> R.color.accent_coral
        }
        val color = ContextCompat.getColor(this, colorRes)
        card.tvTestDot.setTextColor(color)
        card.tvTestMetric.setTextColor(
            if (r.status == TestStatus.PENDING) ContextCompat.getColor(this, R.color.text_secondary) else color
        )

        card.root.setOnClickListener {
            val current = latestTestResults[r.id] ?: r
            TestDetailSheet.showForTest(this, current)
        }
    }

    private fun applyReportToTestCards(report: HealthReport) {
        report.tests.forEach { res ->
            testCardBindings[res.id]?.let { bindTestResultCard(it, res) }
        }
    }

    private fun updateLiveTelemetry() {
        val tel = telemetry.sample()
        val isCpuSensor = tel.cpuTempC != null
        val displayTemp = tel.cpuTempC ?: tel.batteryTempC
        binding.tvTempTileLabel.text = if (isCpuSensor) "CPU Die Temp" else "Battery Temp"
        binding.tvLiveTemp.text = displayTemp?.let { "%.1f °C".format(it) } ?: "N/A"
        // Use physically accurate thresholds: CPU junction (~65/80 °C) vs battery/skin (~39/45 °C)
        val warnTemp = if (isCpuSensor) 65f else 39f
        val hotTemp = if (isCpuSensor) 80f else 45f
        binding.tvLiveTemp.setTextColor(
            when {
                displayTemp == null -> ContextCompat.getColor(this, R.color.text_primary)
                displayTemp >= hotTemp -> ContextCompat.getColor(this, R.color.accent_coral)
                displayTemp >= warnTemp -> ContextCompat.getColor(this, R.color.accent_amber)
                else -> ContextCompat.getColor(this, R.color.accent_emerald)
            }
        )

        binding.tvLiveThermal.text = tel.thermalStatusLabel
        val thermalColor = when {
            tel.thermalStatusCode >= PowerManager.THERMAL_STATUS_CRITICAL -> R.color.accent_coral
            tel.thermalStatusCode >= PowerManager.THERMAL_STATUS_MODERATE -> R.color.accent_amber
            else -> R.color.accent_emerald
        }
        val thermalDim = when {
            tel.thermalStatusCode >= PowerManager.THERMAL_STATUS_CRITICAL -> R.color.accent_coral_dim
            tel.thermalStatusCode >= PowerManager.THERMAL_STATUS_MODERATE -> R.color.accent_amber_dim
            else -> R.color.accent_emerald_dim
        }
        val tc = ContextCompat.getColor(this, thermalColor)
        binding.tvLiveThermal.setTextColor(tc)
        binding.tvThermalPill.text = "● ${tel.thermalStatusLabel.uppercase()}"
        binding.tvThermalPill.setTextColor(tc)
        binding.tvThermalPill.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, thermalDim))

        val availGb = tel.availRamMb / 1024f
        val totalGb = tel.totalRamMb / 1024f
        binding.tvLiveRam.text = "%.1f / %.1f GB".format(availGb, totalGb)

        val chg = if (tel.isCharging) " ⚡" else ""
        binding.tvLiveBattery.text = if (tel.batteryLevelPct >= 0) "${tel.batteryLevelPct}%$chg" else "N/A"

        val gov = tel.coreFreqs.firstOrNull { !it.governor.isNullOrBlank() }?.governor
        binding.tvGovernor.text = gov?.let { "gov: $it" } ?: ""
        binding.coreFreqBars.update(tel.coreFreqs, tel.freqAccessible)
    }

    private fun startDiagnostics() {
        isRunningTest = true
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding.stressChart.clear()
        binding.latencyHistogram.clear()
        binding.tvLatencySummary.text = "p50 · p95 · p99"
        binding.progressOverall.progress = 0
        binding.toggleProfile.isEnabled = false
        binding.btnProfileQuick.isEnabled = false
        binding.btnProfileStandard.isEnabled = false
        binding.btnProfileEndurance.isEnabled = false
        binding.btnStartStopTest.text = getString(R.string.action_stop)
        binding.btnStartStopTest.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.accent_coral)
        )
        binding.btnStartStopTest.setTextColor(ContextCompat.getColor(this, R.color.text_primary))

        val engine = CpuDiagnosticsEngine(telemetry)
        activeEngine = engine
        val profile = selectedProfile

        testExecutor.submit {
            val report = engine.runFullSuite(
                profile = profile,
                specs = specs,
                listener = object : CpuDiagnosticsEngine.Listener {
                    override fun onOverallProgress(progressPct: Int, stageLabel: String) {
                        mainHandler.post {
                            binding.progressOverall.setProgressCompat(progressPct, true)
                            binding.tvStageStatus.text = stageLabel
                        }
                    }

                    override fun onTestUpdated(result: SubTestResult) {
                        mainHandler.post {
                            testCardBindings[result.id]?.let { bindTestResultCard(it, result) }
                        }
                    }

                    override fun onStressSample(sample: StressSample) {
                        mainHandler.post {
                            binding.stressChart.addSample(sample)
                        }
                    }

                    override fun onLatencyStats(stats: LatencyStats) {
                        mainHandler.post {
                            binding.latencyHistogram.setData(stats.samplesMs, stats.p50Ms, stats.p95Ms, stats.p99Ms)
                            binding.tvLatencySummary.text = "p50 %.2f · p99 %.2fms".format(stats.p50Ms, stats.p99Ms)
                        }
                    }
                }
            )

            mainHandler.post {
                finishDiagnostics(report)
            }
        }
    }

    private fun stopDiagnostics() {
        activeEngine?.cancel()
        binding.tvStageStatus.text = "Stopping test safely…"
    }

    private fun finishDiagnostics(report: HealthReport?) {
        isRunningTest = false
        activeEngine = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding.toggleProfile.isEnabled = true
        binding.btnProfileQuick.isEnabled = true
        binding.btnProfileStandard.isEnabled = true
        binding.btnProfileEndurance.isEnabled = true
        binding.btnStartStopTest.text = getString(R.string.action_run_stress)
        binding.btnStartStopTest.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(this, R.color.accent_emerald)
        )
        binding.btnStartStopTest.setTextColor(ContextCompat.getColor(this, R.color.bg_root))

        if (report == null) {
            binding.tvStageStatus.text = "Diagnostic run cancelled."
            binding.progressOverall.setProgressCompat(0, true)
            return
        }

        historyStore.saveReport(report)
        latestReport = report
        binding.tvStageStatus.text = "Complete — Health Score: ${report.overallScore}/100 (${report.verdict.label})"
        renderLatestReportOnOverview(report, animate = true)
        renderHistory(historyStore.loadReports())
    }

    private fun renderLatestReportOnOverview(r: HealthReport, animate: Boolean) {
        binding.healthGauge.setScore(r.overallScore, r.verdict, animate = animate)
        binding.tvVerdictTitle.text = r.verdict.label
        binding.tvVerdictDesc.text = r.abortReason ?: r.verdict.summary
        binding.tvLastTested.text = "Tested ${dateFormat.format(Date(r.timestampMs))} · ${r.profile.label}"

        binding.cardScoreBreakdown.visibility = View.VISIBLE
        binding.containerBreakdownBars.removeAllViews()
        val coolMeta = r.cooldownRateCPerMin?.let { " · %.1f°/m".format(it) }.orEmpty()
        val sagMeta = if (r.voltageSagMv > 0) "sag ${r.voltageSagMv}mV" else r.batteryHealthLabel

        data class DimRow(val key: String, val title: String, val score: Int, val meta: String, val stats: List<StatPair>)

        val dims = listOf(
            DimRow(
                "integrity", "Silicon & SDC Integrity", r.integrityScore,
                "${r.totalErrors} err · ${r.sdcErrors} SDC",
                listOf(StatPair("Total Errors", "${r.totalErrors}"), StatPair("SDC Errors", "${r.sdcErrors}"))
            ),
            DimRow(
                "thermal", "Thermal & Cooldown", r.thermalScore,
                "${"%.0f".format(r.stabilityPct)}% · -${"%.0f".format(r.throttleDropPct)}%$coolMeta",
                buildList {
                    add(StatPair("Stability", "%.0f%%".format(r.stabilityPct)))
                    add(StatPair("Throttle Drop", "%.0f%%".format(r.throttleDropPct)))
                    r.maxTempC?.let { add(StatPair("Peak Temp", "%.1f °C".format(it))) }
                    r.cooldownRateCPerMin?.let { add(StatPair("Cooldown Rate", "%.1f °C/min".format(it))) }
                }
            ),
            DimRow(
                "latency", "Latency & DVFS", r.latencyScore,
                "p99 %.2f× · %.0f%% ramp".format(r.latencyTailRatio, r.dvfsRampRatio * 100f),
                listOf(
                    StatPair("p50 / p95", "%.2f / %.2f ms".format(r.latencyP50Ms, r.latencyP95Ms)),
                    StatPair("p99", "%.2f ms".format(r.latencyP99Ms)),
                    StatPair("Tail Ratio", "%.2f×".format(r.latencyTailRatio)),
                    StatPair("DVFS Ramp", "%.0f%%".format(r.dvfsRampRatio * 100f))
                )
            ),
            DimRow(
                "power", "Power / PMIC Stability", r.powerScore,
                sagMeta,
                buildList {
                    add(StatPair("Battery Health", r.batteryHealthLabel))
                    add(StatPair("Voltage Sag", "${r.voltageSagMv} mV"))
                    if (r.idleVoltageMv > 0) add(StatPair("Idle → Load", "${r.idleVoltageMv} → ${r.loadVoltageMv} mV"))
                    r.peakPowerWatts?.let { add(StatPair("Est. Peak Power", "%.2f W".format(it))) }
                    r.impedanceMohm?.let { add(StatPair("Impedance", "%.0f mΩ".format(it))) }
                }
            ),
            DimRow(
                "scaling", "Multi-Core Scaling", r.scalingScore,
                "${"%.2f".format(r.scalingRatio)}× speedup",
                listOf(
                    StatPair("Single-Core", "%.0f Mops/s".format(r.singleCoreMops)),
                    StatPair("${r.coreCount}-Core", "%.0f Mops/s".format(r.multiCoreMops)),
                    StatPair("Scaling Ratio", "%.2f×".format(r.scalingRatio))
                )
            ),
            DimRow(
                "bandwidth", "Memory & Microarch", r.bandwidthScore,
                "%.0f MB/s · %.0fns".format(r.memoryBandwidthMbps, r.pointerChaseNs),
                listOf(
                    StatPair("DRAM Bandwidth", "%.0f MB/s".format(r.memoryBandwidthMbps)),
                    StatPair("Pointer-Chase", "%.1f ns/hop".format(r.pointerChaseNs)),
                    StatPair("Branch Penalty", "%.2f×".format(r.branchPenaltyRatio)),
                    StatPair("Crypto Speed", "%.0f MB/s".format(r.cryptoMbps))
                )
            )
        )
        dims.forEach { d ->
            val barView = createBreakdownBar(d.title, d.score, d.meta)
            barView.setOnClickListener {
                TestDetailSheet.showForDimension(this, d.key, d.title, d.score, d.stats)
            }
            binding.containerBreakdownBars.addView(barView)
        }

        if (r.latencySamplesMs.size >= 4) {
            binding.latencyHistogram.setData(r.latencySamplesMs, r.latencyP50Ms, r.latencyP95Ms, r.latencyP99Ms)
            binding.tvLatencySummary.text = "p50 %.2f · p99 %.2fms".format(r.latencyP50Ms, r.latencyP99Ms)
        }

        binding.tvRecommendations.text = r.recommendations.joinToString("\n\n") { "• $it" }
    }

    private fun createBreakdownBar(title: String, score: Int, meta: String): View {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            val outVal = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outVal, true)
            setBackgroundResource(outVal.resourceId)
            setPadding(dp(2), dp(7), dp(2), dp(7))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val tvTitle = TextView(this).apply {
            text = "$title ›"
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            textSize = 12.5f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvMeta = TextView(this).apply {
            text = "$meta  ·  $score"
            setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
        }
        header.addView(tvTitle)
        header.addView(tvMeta)

        val barColor = when {
            score >= 80 -> Color.parseColor("#2EE6A6")
            score >= 60 -> Color.parseColor("#FFB020")
            else -> Color.parseColor("#FF5A5F")
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = score.coerceIn(0, 100)
            progressTintList = ColorStateList.valueOf(barColor)
            progressBackgroundTintList = ColorStateList.valueOf(Color.parseColor("#1D2634"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(6)
            ).apply { topMargin = dp(4) }
        }

        wrapper.addView(header)
        wrapper.addView(bar)
        return wrapper
    }

    private fun renderHistory(reports: List<HealthReport>) {
        val drift = TestHistoryStore.computeAgingDrift(reports)
        if (drift != null) {
            binding.cardAgingDrift.visibility = View.VISIBLE
            binding.tvAgingSummary.text = drift.summary
            val parts = mutableListOf<String>()
            parts.add("Runs: ${drift.runCount} · Score Δ: ${if (drift.scoreDelta >= 0) "+" else ""}${drift.scoreDelta}")
            drift.singleCoreDeltaPct?.let { parts.add("1C Δ: ${if (it >= 0) "+" else ""}${"%.1f".format(it)}%") }
            parts.add("Stability Δ: ${if (drift.stabilityDeltaPct >= 0) "+" else ""}${"%.1f".format(drift.stabilityDeltaPct)}%")
            drift.p99DeltaPct?.let { parts.add("p99 Δ: ${if (it >= 0) "+" else ""}${"%.1f".format(it)}%") }
            if (drift.voltageSagDeltaMv != 0) {
                parts.add("Sag Δ: ${if (drift.voltageSagDeltaMv >= 0) "+" else ""}${drift.voltageSagDeltaMv}mV")
            }
            binding.tvAgingMetrics.text = parts.joinToString("  ·  ")
        } else {
            binding.cardAgingDrift.visibility = View.GONE
        }

        binding.containerHistory.removeAllViews()
        binding.tvHistoryEmpty.visibility = if (reports.isEmpty()) View.VISIBLE else View.GONE
        binding.btnClearHistory.visibility = if (reports.isEmpty()) View.GONE else View.VISIBLE

        val inflater = LayoutInflater.from(this)
        reports.forEach { r ->
            val item = ItemHistoryEntryBinding.inflate(inflater, binding.containerHistory, false)
            item.tvHistScore.text = r.overallScore.toString()
            val scoreColor = when (r.verdict) {
                HealthVerdict.HEALTHY -> R.color.accent_emerald
                HealthVerdict.FAIR -> R.color.accent_amber
                HealthVerdict.ATTENTION -> R.color.accent_amber
                HealthVerdict.CRITICAL -> R.color.accent_coral
            }
            item.tvHistScore.setTextColor(ContextCompat.getColor(this, scoreColor))
            item.tvHistVerdict.text = "${r.verdict.label} · ${r.profile.label}"
            item.tvHistMetrics.text = "${r.totalErrors} err · ${"%.0f".format(r.stabilityPct)}% stable · ${"%.2f".format(r.scalingRatio)}×"
            item.tvHistDate.text = dateFormat.format(Date(r.timestampMs))
            item.btnHistShare.setOnClickListener { shareReport(r) }
            item.root.setOnClickListener {
                latestReport = r
                applyReportToTestCards(r)
                renderLatestReportOnOverview(r, animate = true)
                binding.bottomNav.selectedItemId = R.id.nav_overview
            }
            binding.containerHistory.addView(item.root)
        }
    }

    private fun shareReport(report: HealthReport) {
        val text = TestHistoryStore.formatReportText(report)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "CoreHealth CPU Report (${report.overallScore}/100)")
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(intent, "Share Processor Health Report"))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

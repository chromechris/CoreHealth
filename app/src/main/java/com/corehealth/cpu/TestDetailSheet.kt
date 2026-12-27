package com.corehealth.cpu

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.corehealth.cpu.databinding.ItemSubcheckBinding
import com.corehealth.cpu.databinding.SheetTestDetailBinding
import com.google.android.material.bottomsheet.BottomSheetDialog

object TestDetailSheet {

    fun showForTest(context: Context, result: SubTestResult) {
        val guide = TestEducationGuide.forTest(result.id)
        val dialog = BottomSheetDialog(context)
        val binding = SheetTestDetailBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)
        styleSheetContainer(dialog)

        binding.tvSheetTitle.text = result.title
        binding.tvSheetPlainTitle.text = "Plain English: ${guide.plainEnglishTitle}"
        binding.tvSheetCategory.text = result.category
        if (result.category == "NOVEL") {
            binding.tvSheetCategory.setTextColor(ContextCompat.getColor(context, R.color.accent_violet))
            binding.tvSheetCategory.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2A2245"))
        } else {
            binding.tvSheetCategory.setTextColor(ContextCompat.getColor(context, R.color.accent_cyan))
            binding.tvSheetCategory.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.accent_cyan_dim))
        }

        val statusColor = colorForStatus(context, result.status)
        binding.tvSheetStatusLabel.text = "● ${statusLabel(result.status)}"
        binding.tvSheetStatusLabel.setTextColor(statusColor)
        binding.tvSheetPrimaryMetric.text = if (result.status == TestStatus.PENDING) "Not Run Yet" else result.primaryMetric
        binding.tvSheetPrimaryMetric.setTextColor(
            if (result.status == TestStatus.PENDING) ContextCompat.getColor(context, R.color.text_secondary) else statusColor
        )

        val metaRight = buildString {
            if (result.durationMs > 0L) append("%.2fs".format(result.durationMs / 1000f))
            if (result.errorCount > 0) {
                if (isNotEmpty()) append("\n")
                append("${result.errorCount} error(s)")
            }
        }
        binding.tvSheetDuration.text = metaRight

        binding.tvSheetMeaning.text = when (result.status) {
            TestStatus.PASSED -> guide.passedMeaning
            TestStatus.WARNING -> guide.warningMeaning
            TestStatus.FAILED -> guide.failedMeaning
            TestStatus.ABORTED -> guide.abortedMeaning
            TestStatus.RUNNING -> "This test is currently running—tap again after it finishes to inspect your final numbers and sub-tests."
            TestStatus.PENDING -> "Run the diagnostic suite to measure this check on your device. Here's a preview of what will be tested and what it means."
        }

        // Stats grid (2 columns)
        if (result.stats.isEmpty()) {
            binding.tvStatsHeader.visibility = View.GONE
            binding.containerSheetStats.visibility = View.GONE
        } else {
            binding.tvStatsHeader.visibility = View.VISIBLE
            binding.containerSheetStats.visibility = View.VISIBLE
            populateStatsGrid(context, binding.containerSheetStats, result.stats)
        }

        // Sub-tests breakdown (real results when run; preview items before running)
        val checksToRender = if (result.subChecks.isNotEmpty()) {
            result.subChecks
        } else {
            val fallbackStatus = if (result.status == TestStatus.PENDING) TestStatus.PENDING else TestStatus.PASSED
            val fallbackLabel = if (result.status == TestStatus.PENDING) "Queued" else "Included"
            guide.previewSubChecks.mapIndexed { idx, (name, desc) ->
                SubCheckDetail(
                    id = "${result.id}_preview_$idx",
                    name = name,
                    status = fallbackStatus,
                    value = fallbackLabel,
                    detail = desc,
                    explanation = desc
                )
            }
        }

        if (checksToRender.isEmpty()) {
            binding.headerSubChecks.visibility = View.GONE
            binding.containerSubChecks.visibility = View.GONE
        } else {
            binding.headerSubChecks.visibility = View.VISIBLE
            binding.containerSubChecks.visibility = View.VISIBLE
            populateSubChecks(context, binding.containerSubChecks, checksToRender)
        }

        binding.tvSheetWhatItDoes.text = guide.whatItDoes
        binding.tvSheetWhyItMatters.text = guide.whyItMatters

        if (result.status == TestStatus.WARNING || result.status == TestStatus.FAILED || result.status == TestStatus.ABORTED) {
            binding.tvSheetTip.visibility = View.VISIBLE
            binding.tvSheetTip.text = "💡 Tip: ${guide.tipWhenIssues}"
        } else {
            binding.tvSheetTip.visibility = View.GONE
        }

        dialog.show()
    }

    fun showForDimension(
        context: Context,
        dimKey: String,
        title: String,
        score: Int,
        stats: List<StatPair>
    ) {
        val guide = TestEducationGuide.forDimension(dimKey)
        val dialog = BottomSheetDialog(context)
        val binding = SheetTestDetailBinding.inflate(LayoutInflater.from(context))
        dialog.setContentView(binding.root)
        styleSheetContainer(dialog)

        val status = when {
            score >= 80 -> TestStatus.PASSED
            score >= 55 -> TestStatus.WARNING
            else -> TestStatus.FAILED
        }
        val color = colorForStatus(context, status)

        binding.tvSheetTitle.text = title
        binding.tvSheetPlainTitle.text = guide.plainEnglishTitle
        binding.tvSheetCategory.text = "SCORE"
        binding.tvSheetCategory.setTextColor(ContextCompat.getColor(context, R.color.accent_emerald))
        binding.tvSheetCategory.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.accent_emerald_dim))

        binding.tvSheetStatusLabel.text = "● ${statusLabel(status)}"
        binding.tvSheetStatusLabel.setTextColor(color)
        binding.tvSheetPrimaryMetric.text = "$score / 100"
        binding.tvSheetPrimaryMetric.setTextColor(color)
        binding.tvSheetDuration.text = ""

        binding.tvSheetMeaning.text = when (status) {
            TestStatus.PASSED -> guide.passedMeaning
            TestStatus.WARNING -> guide.warningMeaning
            else -> guide.failedMeaning
        }

        if (stats.isEmpty()) {
            binding.tvStatsHeader.visibility = View.GONE
            binding.containerSheetStats.visibility = View.GONE
        } else {
            binding.tvStatsHeader.visibility = View.VISIBLE
            binding.containerSheetStats.visibility = View.VISIBLE
            populateStatsGrid(context, binding.containerSheetStats, stats)
        }

        binding.headerSubChecks.visibility = View.GONE
        binding.containerSubChecks.visibility = View.GONE

        binding.tvSheetWhatItDoes.text = guide.whatItDoes
        binding.tvSheetWhyItMatters.text = guide.whyItMatters

        if (status != TestStatus.PASSED) {
            binding.tvSheetTip.visibility = View.VISIBLE
            binding.tvSheetTip.text = "💡 Tip: ${guide.tipWhenIssues}"
        } else {
            binding.tvSheetTip.visibility = View.GONE
        }

        dialog.show()
    }

    private fun populateStatsGrid(context: Context, container: LinearLayout, stats: List<StatPair>) {
        container.removeAllViews()
        val density = context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        stats.chunked(2).forEach { pair ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            pair.forEachIndexed { col, sp ->
                val tile = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = ContextCompat.getDrawable(context, R.drawable.bg_metric_tile)
                    setPadding(dp(11), dp(9), dp(11), dp(9))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (col == 0 && pair.size > 1) marginEnd = dp(4)
                        if (col == 1) marginStart = dp(4)
                    }
                }
                val lbl = TextView(context).apply {
                    text = sp.label
                    setTextColor(ContextCompat.getColor(context, R.color.text_muted))
                    textSize = 10.5f
                }
                val valView = TextView(context).apply {
                    text = sp.value
                    setTextColor(ContextCompat.getColor(context, R.color.text_primary))
                    textSize = 13.5f
                    typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                    setPadding(0, dp(2), 0, 0)
                }
                tile.addView(lbl)
                tile.addView(valView)
                row.addView(tile)
            }
            if (pair.size == 1) {
                row.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(4) }
                })
            }
            container.addView(row)
        }
    }

    private fun populateSubChecks(
        context: Context,
        container: LinearLayout,
        checks: List<SubCheckDetail>
    ) {
        container.removeAllViews()
        val inflater = LayoutInflater.from(context)
        checks.forEach { sc ->
            val item = ItemSubcheckBinding.inflate(inflater, container, false)
            val color = colorForStatus(context, sc.status)
            item.tvSubDot.setTextColor(color)
            item.tvSubName.text = sc.name
            item.tvSubValue.text = sc.value
            item.tvSubValue.setTextColor(
                if (sc.status == TestStatus.PENDING) ContextCompat.getColor(context, R.color.text_secondary) else color
            )
            item.tvSubDetail.text = sc.detail
            val explanationText = sc.explanation.ifBlank { sc.detail }
            item.tvSubExplanation.text = explanationText

            // Auto-expand sub-tests that flagged a warning or error so users immediately see why
            var expanded = sc.status == TestStatus.WARNING || sc.status == TestStatus.FAILED
            item.tvSubExplanation.visibility = if (expanded) View.VISIBLE else View.GONE
            item.tvSubChevron.text = if (expanded) "▴" else "▾"

            item.root.setOnClickListener {
                expanded = !expanded
                item.tvSubExplanation.visibility = if (expanded) View.VISIBLE else View.GONE
                item.tvSubChevron.text = if (expanded) "▴" else "▾"
            }
            container.addView(item.root)
        }
    }

    private fun styleSheetContainer(dialog: BottomSheetDialog) {
        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            sheet?.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    private fun colorForStatus(context: Context, status: TestStatus): Int {
        val res = when (status) {
            TestStatus.PENDING -> R.color.text_muted
            TestStatus.RUNNING -> R.color.accent_cyan
            TestStatus.PASSED -> R.color.accent_emerald
            TestStatus.WARNING -> R.color.accent_amber
            TestStatus.ABORTED -> R.color.accent_amber
            TestStatus.FAILED -> R.color.accent_coral
        }
        return ContextCompat.getColor(context, res)
    }

    private fun statusLabel(status: TestStatus): String = when (status) {
        TestStatus.PENDING -> "READY"
        TestStatus.RUNNING -> "RUNNING"
        TestStatus.PASSED -> "PASSED"
        TestStatus.WARNING -> "WARNING"
        TestStatus.ABORTED -> "SAFETY STOP"
        TestStatus.FAILED -> "ERROR DETECTED"
    }
}

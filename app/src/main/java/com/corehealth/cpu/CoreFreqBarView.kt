package com.corehealth.cpu

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

class CoreFreqBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private var cores: List<CoreFreqInfo> = emptyList()
    private var accessible: Boolean = false

    private val barRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1D2634")
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9AA9BC")
        textSize = sp(10.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#DCE6F2")
        textSize = sp(9.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }

    private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7D8FA4")
        textSize = sp(12f)
        textAlign = Paint.Align.CENTER
    }

    fun update(coreFreqs: List<CoreFreqInfo>, isAccessible: Boolean) {
        cores = coreFreqs
        accessible = isAccessible
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cores.isEmpty()) return

        if (!accessible) {
            notePaint.color = Color.parseColor("#8A9CB2")
            canvas.drawText(
                "${cores.size} CPU cores online · Live clocks restricted by OS policy",
                width / 2f,
                height / 2f - 4f * density,
                notePaint
            )
            notePaint.textSize = sp(10.5f)
            notePaint.color = Color.parseColor("#5E6F85")
            canvas.drawText(
                "Run Diagnostics to measure real-world speed & throttling directly",
                width / 2f,
                height / 2f + 16f * density,
                notePaint
            )
            notePaint.textSize = sp(12f)
            return
        }

        val count = cores.size
        val gap = 8f * density
        val totalGap = gap * (count - 1)
        val colWidth = ((width - totalGap) / count).coerceAtLeast(10f)
        val barTop = 18f * density
        val barBottom = height - 20f * density
        val barHeight = (barBottom - barTop).coerceAtLeast(16f)
        val radius = 6f * density

        cores.forEachIndexed { idx, core ->
            val left = idx * (colWidth + gap)
            val right = left + colWidth
            val cx = (left + right) / 2f

            barRect.set(left, barTop, right, barBottom)
            canvas.drawRoundRect(barRect, radius, radius, trackPaint)

            val ratio = core.utilizationRatio
            val fillH = (barHeight * ratio).coerceAtLeast(6f * density)
            barPaint.color = when {
                ratio >= 0.80f -> Color.parseColor("#FFB020")
                ratio >= 0.45f -> Color.parseColor("#2EE6A6")
                else -> Color.parseColor("#4DA3FF")
            }
            barRect.set(left, barBottom - fillH, right, barBottom)
            canvas.drawRoundRect(barRect, radius, radius, barPaint)

            val ghzText = core.curKhz?.let { "%.1f".format(it / 1_000_000f) } ?: "—"
            canvas.drawText(ghzText, cx, barTop - 5f * density, valuePaint)
            canvas.drawText("C$idx", cx, height - 4f * density, labelPaint)
        }
    }
}

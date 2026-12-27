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
import kotlin.math.max

class LatencyHistogramView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private var samples: List<Float> = emptyList()
    private var p50 = 0f
    private var p95 = 0f
    private var p99 = 0f

    private val barRect = RectF()
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#253142")
        strokeWidth = 1f * density
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.6f * density
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8A9CB2")
        textSize = sp(9.5f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }
    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66768A")
        textSize = sp(11.5f)
        textAlign = Paint.Align.CENTER
    }

    fun setData(samplesMs: List<Float>, p50Ms: Float, p95Ms: Float, p99Ms: Float) {
        samples = samplesMs
        p50 = p50Ms
        p95 = p95Ms
        p99 = p99Ms
        invalidate()
    }

    fun clear() {
        samples = emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padL = 12f * density
        val padR = 12f * density
        val padT = 18f * density
        val padB = 22f * density
        val w = (width - padL - padR).coerceAtLeast(10f)
        val h = (height - padT - padB).coerceAtLeast(10f)

        canvas.drawLine(padL, padT + h, padL + w, padT + h, axisPaint)

        if (samples.size < 4) {
            canvas.drawText(
                "Tail-latency distribution (p50/p95/p99) appears during Diagnostics",
                padL + w / 2f,
                padT + h / 2f + 4f * density,
                emptyPaint
            )
            return
        }

        val minV = samples.minOrNull() ?: 0f
        val rawMax = samples.maxOrNull() ?: 1f
        // Cap visible axis near p99*1.4 so a single OS GC spike doesn't crush the whole histogram
        val displayMax = max(minV + 0.05f, if (p99 > minV) minOf(rawMax, p99 * 1.45f) else rawMax)
        val bucketCount = 24
        val buckets = IntArray(bucketCount)
        samples.forEach { v ->
            val clamped = v.coerceIn(minV, displayMax)
            val idx = (((clamped - minV) / (displayMax - minV)) * (bucketCount - 1)).toInt().coerceIn(0, bucketCount - 1)
            buckets[idx]++
        }
        val maxCount = max(1, buckets.maxOrNull() ?: 1)

        val gap = 2f * density
        val barW = ((w - gap * (bucketCount - 1)) / bucketCount).coerceAtLeast(2f)
        for (i in 0 until bucketCount) {
            val valCenter = minV + (displayMax - minV) * ((i + 0.5f) / bucketCount)
            val frac = buckets[i].toFloat() / maxCount.toFloat()
            val bh = (h * frac).coerceAtLeast(if (buckets[i] > 0) 3f * density else 0f)
            val left = padL + i * (barW + gap)
            barPaint.color = when {
                valCenter >= p99 -> Color.parseColor("#FF5A5F")
                valCenter >= p95 -> Color.parseColor("#FFB020")
                else -> Color.parseColor("#4DA3FF")
            }
            barRect.set(left, padT + h - bh, left + barW, padT + h)
            canvas.drawRoundRect(barRect, 2.5f * density, 2.5f * density, barPaint)
        }

        // Draw p50 & p99 markers
        fun drawMarker(value: Float, color: Int, text: String, alignRight: Boolean) {
            val fx = ((value - minV) / (displayMax - minV)).coerceIn(0f, 1f)
            val x = padL + fx * w
            markerPaint.color = color
            canvas.drawLine(x, padT - 2f * density, x, padT + h, markerPaint)
            labelPaint.color = color
            labelPaint.textAlign = if (alignRight) Paint.Align.RIGHT else Paint.Align.LEFT
            canvas.drawText(text, if (alignRight) x - 3f * density else x + 3f * density, padT - 5f * density, labelPaint)
        }
        drawMarker(p50, Color.parseColor("#2EE6A6"), "p50", false)
        drawMarker(p99, Color.parseColor("#FF5A5F"), "p99", true)

        labelPaint.color = Color.parseColor("#7D8FA4")
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("%.2fms".format(minV), padL, height - 4f * density, labelPaint)
        labelPaint.textAlign = Paint.Align.RIGHT
        val maxSuffix = if (rawMax > displayMax * 1.05f) " (max %.2f)".format(rawMax) else ""
        canvas.drawText("%.2fms%s".format(displayMax, maxSuffix), padL + w, height - 4f * density, labelPaint)
    }
}

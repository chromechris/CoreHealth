package com.corehealth.cpu

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import kotlin.math.max

class TelemetryChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private val samples = mutableListOf<StressSample>()

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#212C3B")
        strokeWidth = 1f * density
        pathEffect = DashPathEffect(floatArrayOf(6f * density, 5f * density), 0f)
    }

    private val cooldownBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1A4DA3FF")
        style = Paint.Style.FILL
    }

    private val cooldownLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#664DA3FF")
        strokeWidth = 1.2f * density
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 4f * density), 0f)
    }

    private val throughputLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2EE6A6")
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val throughputFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val tempLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#FFB020")
        strokeWidth = 2.0f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7D8FA4")
        textSize = sp(10f)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
    }

    private val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66768A")
        textSize = sp(11.5f)
        textAlign = Paint.Align.CENTER
    }

    private val linePath = Path()
    private val fillPath = Path()
    private val tempPath = Path()

    fun setSamples(newSamples: List<StressSample>) {
        samples.clear()
        samples.addAll(newSamples)
        invalidate()
    }

    fun addSample(sample: StressSample) {
        samples.add(sample)
        invalidate()
    }

    fun clear() {
        samples.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val padLeft = 40f * density
        val padRight = 38f * density
        val padTop = 20f * density
        val padBottom = 24f * density

        val chartW = (width - padLeft - padRight).coerceAtLeast(10f)
        val chartH = (height - padTop - padBottom).coerceAtLeast(10f)

        for (i in 0..3) {
            val y = padTop + chartH * (i / 3f)
            canvas.drawLine(padLeft, y, padLeft + chartW, y, gridPaint)
        }

        if (samples.size < 2) {
            canvas.drawText(
                "Stress throughput, thermal curve & cooldown shade appear here",
                padLeft + chartW / 2f,
                padTop + chartH / 2f + 4f * density,
                emptyPaint
            )
            return
        }

        val loadSamples = samples.filter { !it.isCooldownPhase }
        val maxMops = max(10f, (loadSamples.maxOfOrNull { it.throughputMops } ?: 10f) * 1.15f)
        val temps = samples.mapNotNull { it.tempC }
        val minTemp = if (temps.isNotEmpty()) (temps.minOrNull() ?: 25f) - 2f else 20f
        val maxTemp = if (temps.isNotEmpty()) max(minTemp + 8f, (temps.maxOrNull() ?: 45f) + 2f) else 60f

        // Shade cooldown recovery phase
        val cooldownIdx = samples.indexOfFirst { it.isCooldownPhase }
        if (cooldownIdx > 0) {
            val cdX = padLeft + chartW * (cooldownIdx.toFloat() / (samples.size - 1).toFloat())
            canvas.drawRect(cdX, padTop, padLeft + chartW, padTop + chartH, cooldownBgPaint)
            canvas.drawLine(cdX, padTop, cdX, padTop + chartH, cooldownLinePaint)
            labelPaint.color = Color.parseColor("#4DA3FF")
            labelPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText("COOL", padLeft + chartW - 4f * density, padTop + 12f * density, labelPaint)
        }

        labelPaint.textAlign = Paint.Align.RIGHT
        labelPaint.color = Color.parseColor("#2EE6A6")
        canvas.drawText("%.0f".format(maxMops), padLeft - 6f * density, padTop + 4f * density, labelPaint)
        canvas.drawText("%.0f".format(maxMops / 2f), padLeft - 6f * density, padTop + chartH / 2f + 4f * density, labelPaint)
        canvas.drawText("0", padLeft - 6f * density, padTop + chartH + 4f * density, labelPaint)

        if (temps.isNotEmpty()) {
            labelPaint.textAlign = Paint.Align.LEFT
            labelPaint.color = Color.parseColor("#FFB020")
            canvas.drawText("%.0f°".format(maxTemp), padLeft + chartW + 6f * density, padTop + 4f * density, labelPaint)
            canvas.drawText("%.0f°".format(minTemp), padLeft + chartW + 6f * density, padTop + chartH + 4f * density, labelPaint)
        }

        val totalSec = samples.last().elapsedSec
        labelPaint.textAlign = Paint.Align.RIGHT
        labelPaint.color = Color.parseColor("#7D8FA4")
        canvas.drawText("%.0fs".format(totalSec), padLeft + chartW, height - 4f * density, labelPaint)
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("0s", padLeft, height - 4f * density, labelPaint)

        // Throughput series (load phase only)
        if (loadSamples.size >= 2) {
            linePath.reset()
            fillPath.reset()
            var lastX = padLeft
            var lastY = padTop + chartH
            var started = false

            samples.forEachIndexed { idx, s ->
                if (s.isCooldownPhase) return@forEachIndexed
                val fx = idx.toFloat() / (samples.size - 1).toFloat()
                val x = padLeft + chartW * fx
                val fy = (s.throughputMops / maxMops).coerceIn(0f, 1f)
                val y = padTop + chartH * (1f - fy)
                if (!started) {
                    linePath.moveTo(x, y)
                    fillPath.moveTo(x, padTop + chartH)
                    fillPath.lineTo(x, y)
                    started = true
                } else {
                    linePath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
                lastX = x
                lastY = y
            }
            fillPath.lineTo(lastX, padTop + chartH)
            fillPath.close()

            throughputFillPaint.shader = LinearGradient(
                0f, padTop, 0f, padTop + chartH,
                Color.parseColor("#442EE6A6"),
                Color.parseColor("#002EE6A6"),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(fillPath, throughputFillPaint)
            canvas.drawPath(linePath, throughputLinePaint)

            dotPaint.color = Color.parseColor("#2EE6A6")
            canvas.drawCircle(lastX, lastY, 4f * density, dotPaint)
        }

        // Temperature curve across both load + cooldown phases
        if (temps.size >= 2) {
            tempPath.reset()
            var started = false
            var lastTx = padLeft
            var lastTy = padTop
            samples.forEachIndexed { idx, s ->
                val t = s.tempC ?: return@forEachIndexed
                val fx = idx.toFloat() / (samples.size - 1).toFloat()
                val x = padLeft + chartW * fx
                val fy = ((t - minTemp) / (maxTemp - minTemp)).coerceIn(0f, 1f)
                val y = padTop + chartH * (1f - fy)
                if (!started) {
                    tempPath.moveTo(x, y)
                    started = true
                } else {
                    tempPath.lineTo(x, y)
                }
                lastTx = x
                lastTy = y
            }
            if (started) {
                canvas.drawPath(tempPath, tempLinePaint)
                dotPaint.color = Color.parseColor("#FFB020")
                canvas.drawCircle(lastTx, lastTy, 3.5f * density, dotPaint)
            }
        }
    }
}

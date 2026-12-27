package com.corehealth.cpu

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class HealthGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var targetScore: Int = -1
    private var animatedProgress: Float = 0f
    private var statusColor: Int = Color.parseColor("#4DA3FF")
    private var subtitleText: String = "READY"

    private val arcRect = RectF()
    private val density = resources.displayMetrics.density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#1E2836")
        strokeWidth = 14f * density
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 22f * density
        alpha = 42
    }

    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 14f * density
    }

    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2f * density
        color = Color.parseColor("#2B394D")
    }

    private val scorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        color = Color.parseColor("#EEF3F8")
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 46f, resources.displayMetrics)
    }

    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        color = Color.parseColor("#7D8FA4")
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
        letterSpacing = 0.14f
    }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11.5f, resources.displayMetrics)
        letterSpacing = 0.08f
    }

    private var animator: ValueAnimator? = null

    fun setScore(score: Int?, verdict: HealthVerdict? = null, animate: Boolean = true) {
        animator?.cancel()
        if (score == null) {
            targetScore = -1
            animatedProgress = 0f
            statusColor = Color.parseColor("#4DA3FF")
            subtitleText = "NOT TESTED"
            invalidate()
            return
        }

        val clamped = score.coerceIn(0, 100)
        targetScore = clamped
        statusColor = when (verdict) {
            HealthVerdict.HEALTHY -> Color.parseColor("#2EE6A6")
            HealthVerdict.FAIR -> Color.parseColor("#FFB020")
            HealthVerdict.ATTENTION -> Color.parseColor("#FF8C42")
            HealthVerdict.CRITICAL -> Color.parseColor("#FF5A5F")
            null -> when {
                clamped >= 80 -> Color.parseColor("#2EE6A6")
                clamped >= 60 -> Color.parseColor("#FFB020")
                else -> Color.parseColor("#FF5A5F")
            }
        }
        subtitleText = (verdict?.label ?: "SCORE").uppercase()

        val end = clamped / 100f
        if (!animate) {
            animatedProgress = end
            invalidate()
            return
        }

        animator = ValueAnimator.ofFloat(animatedProgress, end).apply {
            duration = 680L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                animatedProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return

        val cx = width / 2f
        val cy = height / 2f + 4f * density
        val radius = size * 0.40f
        arcRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        val startAngle = 140f
        val totalSweep = 260f

        // Subtle outer dial ticks
        val tickOuter = radius + 16f * density
        val tickInner = radius + 11f * density
        val numTicks = 26
        for (i in 0..numTicks) {
            val angleRad = Math.toRadians((startAngle + totalSweep * (i.toFloat() / numTicks)).toDouble())
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            tickPaint.color = if (i.toFloat() / numTicks <= animatedProgress && targetScore >= 0) {
                statusColor
            } else {
                Color.parseColor("#253142")
            }
            tickPaint.alpha = if (i % 5 == 0) 220 else 115
            canvas.drawLine(
                cx + cosA * tickInner,
                cy + sinA * tickInner,
                cx + cosA * tickOuter,
                cy + sinA * tickOuter,
                tickPaint
            )
        }

        // Background track
        canvas.drawArc(arcRect, startAngle, totalSweep, false, trackPaint)

        // Active sweep with soft glow
        val sweep = totalSweep * animatedProgress
        if (sweep > 0.5f) {
            glowPaint.color = statusColor
            glowPaint.alpha = 45
            canvas.drawArc(arcRect, startAngle, sweep, false, glowPaint)

            progressPaint.color = statusColor
            canvas.drawArc(arcRect, startAngle, sweep, false, progressPaint)
        }

        // Center text
        val scoreStr = if (targetScore < 0) "—" else (animatedProgress * 100f).toInt().toString()
        canvas.drawText("HEALTH INDEX", cx, cy - 30f * density, unitPaint)
        canvas.drawText(scoreStr, cx, cy + 16f * density, scorePaint)
        badgePaint.color = statusColor
        canvas.drawText(subtitleText, cx, cy + 40f * density, badgePaint)
    }
}

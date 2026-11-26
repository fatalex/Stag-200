package com.stag200.gofast

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

class FuelMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    // 16 MAP bins from 0.20 bar to 1.00 bar (step 0.05 bar)
    private val binCount = 16
    private val mapMin = 0.20
    private val mapStep = 0.05

    private val petrolSum = DoubleArray(binCount)
    private val petrolCnt = IntArray(binCount)
    private val gasSum = DoubleArray(binCount)
    private val gasCnt = IntArray(binCount)

    private var curMap = 0.0
    private var curInj = 0.0
    private var curIsGas = false

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E293B")
        strokeWidth = 2f
    }
    private val petrolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val gasPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#34D399")
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 24f
    }

    fun addSample(mapBar: Double, petrolInjMs: Double, isGas: Boolean, rpm: Int) {
        curMap = mapBar
        curInj = petrolInjMs
        curIsGas = isGas

        // Collect map points only when engine is running cleanly (>500 RPM, >1.5 ms)
        if (rpm > 500 && petrolInjMs > 1.5 && mapBar >= mapMin && mapBar <= mapMin + binCount * mapStep) {
            val idx = ((mapBar - mapMin) / mapStep).toInt().coerceIn(0, binCount - 1)
            if (isGas) {
                gasSum[idx] += petrolInjMs
                gasCnt[idx]++
            } else {
                petrolSum[idx] += petrolInjMs
                petrolCnt[idx]++
            }
        }
        invalidate()
    }

    fun getDeviationSummary(): String {
        var diffSum = 0.0
        var matchedBins = 0
        for (i in 0 until binCount) {
            if (petrolCnt[i] >= 2 && gasCnt[i] >= 2) {
                val pAvg = petrolSum[i] / petrolCnt[i]
                val gAvg = gasSum[i] / gasCnt[i]
                if (pAvg > 0.5) {
                    diffSum += ((gAvg - pAvg) / pAvg) * 100.0
                    matchedBins++
                }
            }
        }
        val pBins = petrolCnt.count { it > 0 }
        val gBins = gasCnt.count { it > 0 }
        return if (matchedBins == 0) {
            "Собрано точек: Бенз $pBins/$binCount · Газ $gBins/$binCount"
        } else {
            val avgDev = diffSum / matchedBins
            val hint = when {
                avgDev > 5.0 -> "бедная смесь на газу"
                avgDev < -5.0 -> "богатая смесь на газу"
                else -> "смесь в норме"
            }
            "Отклонение: %+.1f%% (%s) · Бенз %d / Газ %d".format(avgDev, hint, pBins, gBins)
        }
    }

    fun clear() {
        petrolSum.fill(0.0)
        petrolCnt.fill(0)
        gasSum.fill(0.0)
        gasCnt.fill(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        val padL = 16f
        val padR = 16f
        val padT = 38f
        val padB = 28f
        val plotW = w - padL - padR
        val plotH = h - padT - padB
        val maxInj = 18.0

        // Grid
        for (i in 0..3) {
            val y = padT + plotH * (i / 3f)
            canvas.drawLine(padL, y, w - padR, y, gridPaint)
        }
        for (i in 0..4) {
            val x = padL + plotW * (i / 4f)
            canvas.drawLine(x, padT, x, h - padB, gridPaint)
        }

        // Draw Petrol curve (yellow) and Gas curve (green)
        drawCurve(canvas, petrolSum, petrolCnt, petrolPaint, padL, padT, plotW, plotH, maxInj)
        drawCurve(canvas, gasSum, gasCnt, gasPaint, padL, padT, plotW, plotH, maxInj)

        // Current live operating point
        if (curInj > 0.5 && curMap >= mapMin) {
            val normX = ((curMap - mapMin) / (binCount * mapStep)).coerceIn(0.0, 1.0).toFloat()
            val normY = (curInj / maxInj).coerceIn(0.0, 1.0).toFloat()
            val cx = padL + normX * plotW
            val cy = padT + plotH - normY * plotH
            dotPaint.color = if (curIsGas) Color.parseColor("#34D399") else Color.parseColor("#FBBF24")
            canvas.drawCircle(cx, cy, 9f, dotPaint)
        }

        // Legend & Axis labels
        canvas.drawText("● Бензин", padL, 24f, textPaint.apply { color = Color.parseColor("#FBBF24") })
        canvas.drawText("● Газ (впрыск бенз. от MAP)", padL + 140f, 24f, textPaint.apply { color = Color.parseColor("#34D399") })
        textPaint.color = Color.parseColor("#64748B")
        canvas.drawText("0.20 бар", padL, h - 6f, textPaint)
        canvas.drawText("0.60 бар", padL + plotW * 0.44f, h - 6f, textPaint)
        canvas.drawText("1.00 бар", w - padR - 105f, h - 6f, textPaint)
    }

    private fun drawCurve(
        canvas: Canvas,
        sums: DoubleArray,
        cnts: IntArray,
        paint: Paint,
        padL: Float,
        padT: Float,
        plotW: Float,
        plotH: Float,
        maxInj: Double
    ) {
        val path = Path()
        var started = false
        for (i in 0 until binCount) {
            if (cnts[i] > 0) {
                val avg = sums[i] / cnts[i]
                val x = padL + ((i + 0.5f) / binCount.toFloat()) * plotW
                val y = padT + plotH - ((avg / maxInj).coerceIn(0.0, 1.0).toFloat()) * plotH
                if (!started) {
                    path.moveTo(x, y)
                    started = true
                } else {
                    path.lineTo(x, y)
                }
                canvas.drawCircle(x, y, 5f, Paint(paint).apply { style = Paint.Style.FILL })
            }
        }
        if (started) canvas.drawPath(path, paint)
    }
}

package com.example.pooloverlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.View

class PoolLinesView(context: Context) : View(context) {

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 0, 255, 180)
        strokeWidth = 5f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(20f, 12f), 0f)
    }

    private val tablePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 255, 255, 255)
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }

    var tableRect = RectF(180f, 220f, 2100f, 1000f)
    var cuePos = PointF(650f, 610f)
    var aimDir = PointF(0.85f, -0.52f)
    var ballRadius = 26f
    var maxBounces = 3

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawRect(tableRect, tablePaint)
        drawBouncedRay(canvas)
    }

    private fun drawBouncedRay(canvas: Canvas) {
        var ox = cuePos.x
        var oy = cuePos.y
        val len = Math.hypot(aimDir.x.toDouble(), aimDir.y.toDouble()).toFloat().takeIf { it > 0 } ?: 1f
        var dx = aimDir.x / len
        var dy = aimDir.y / len

        val minX = tableRect.left + ballRadius
        val maxX = tableRect.right - ballRadius
        val minY = tableRect.top + ballRadius
        val maxY = tableRect.bottom - ballRadius

        repeat(maxBounces) {
            var bestT = Float.MAX_VALUE
            var hitX = false
            var hitY = false

            if (dx < 0) {
                val t = (minX - ox) / dx
                if (t > 0 && t < bestT) { bestT = t; hitX = true; hitY = false }
            } else if (dx > 0) {
                val t = (maxX - ox) / dx
                if (t > 0 && t < bestT) { bestT = t; hitX = true; hitY = false }
            }

            if (dy < 0) {
                val t = (minY - oy) / dy
                if (t > 0 && t < bestT) { bestT = t; hitX = false; hitY = true }
            } else if (dy > 0) {
                val t = (maxY - oy) / dy
                if (t > 0 && t < bestT) { bestT = t; hitX = false; hitY = true }
            }

            if (bestT == Float.MAX_VALUE) return

            val nx = ox + dx * bestT
            val ny = oy + dy * bestT

            canvas.drawLine(ox, oy, nx, ny, linePaint)

            ox = nx
            oy = ny
            if (hitX) dx = -dx
            if (hitY) dy = -dy
        }
    }
}

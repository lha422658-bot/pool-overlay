package com.example.pooloverlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

class PoolLinesView(context: Context) : View(context) {

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(225, 0, 255, 180)
        strokeWidth = 6f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(22f, 12f), 0f)
    }

    private val cuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(220, 0, 255, 180)
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(230, 255, 220, 60)
        style = Paint.Style.FILL
    }

    private val handleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    var editMode = false
        set(value) {
            field = value
            invalidate()
        }

    var tableRect = RectF(340f, 180f, 2060f, 940f)
    var cuePos = PointF(840f, 700f)
    var aimDir = PointF(0.95f, -0.22f)
    var ballRadius = 28f
    var maxBounces = 3

    private var dragTarget = DragTarget.NONE
    private val handleLength = 190f

    private enum class DragTarget {
        NONE, CUE, DIR
    }

    private fun aimHandlePos(): PointF {
        val len = hypot(aimDir.x.toDouble(), aimDir.y.toDouble()).toFloat().takeIf { it > 0f } ?: 1f
        return PointF(
            cuePos.x + (aimDir.x / len) * handleLength,
            cuePos.y + (aimDir.y / len) * handleLength
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawBouncedRay(canvas)

        if (editMode) {
            val handle = aimHandlePos()
            canvas.drawCircle(cuePos.x, cuePos.y, ballRadius * 1.4f, cuePaint)
            canvas.drawLine(cuePos.x, cuePos.y, handle.x, handle.y, cuePaint)
            canvas.drawCircle(handle.x, handle.y, 26f, handlePaint)
            canvas.drawCircle(handle.x, handle.y, 26f, handleBorderPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editMode) return false

        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val handle = aimHandlePos()
                dragTarget = when {
                    hypot((x - handle.x).toDouble(), (y - handle.y).toDouble()) <= 75.0 -> DragTarget.DIR
                    hypot((x - cuePos.x).toDouble(), (y - cuePos.y).toDouble()) <= 85.0 -> DragTarget.CUE
                    else -> DragTarget.NONE
                }
                return dragTarget != DragTarget.NONE
            }

            MotionEvent.ACTION_MOVE -> {
                when (dragTarget) {
                    DragTarget.CUE -> {
                        cuePos.set(x, y)
                        invalidate()
                        return true
                    }
                    DragTarget.DIR -> {
                        val dx = x - cuePos.x
                        val dy = y - cuePos.y
                        if (hypot(dx.toDouble(), dy.toDouble()) > 10.0) {
                            aimDir.set(dx, dy)
                            invalidate()
                        }
                        return true
                    }
                    DragTarget.NONE -> return false
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragTarget = DragTarget.NONE
                return true
            }
        }
        return false
    }

    private fun drawBouncedRay(canvas: Canvas) {
        var ox = cuePos.x
        var oy = cuePos.y
        val len = hypot(aimDir.x.toDouble(), aimDir.y.toDouble()).toFloat().takeIf { it > 0f } ?: 1f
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

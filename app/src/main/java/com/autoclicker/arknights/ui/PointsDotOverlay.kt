package com.autoclicker.arknights.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.autoclicker.arknights.data.ClickPoint
import com.autoclicker.arknights.data.OperationType

/**
 * 把当前所有点位以红点画在屏幕上的覆盖层
 */
class PointsDotOverlay(context: Context) : View(context) {
    
    private val redDotPaint = Paint().apply {
        color = Color.argb(200, 244, 67, 54)  // 半透明红色
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    
    private var points: List<ClickPoint> = emptyList()
    
    fun setPoints(points: List<ClickPoint>) {
        this.points = points
        invalidate()
    }
    
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (point in points) {
            if (point.x > 0 && point.y > 0) {
                when (point.type) {
                    OperationType.SWIPE, OperationType.LONG_PRESS_DRAG -> {
                        canvas.drawCircle(point.x, point.y, 6f, redDotPaint)
                        if (point.endX > 0 && point.endY > 0) {
                            canvas.drawCircle(point.endX, point.endY, 6f, redDotPaint)
                        }
                    }
                    else -> {
                        canvas.drawCircle(point.x, point.y, 6f, redDotPaint)
                    }
                }
            }
        }
    }
}

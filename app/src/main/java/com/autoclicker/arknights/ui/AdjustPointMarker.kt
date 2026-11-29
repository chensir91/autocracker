package com.autoclicker.arknights.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.autoclicker.arknights.data.ClickPoint

/**
 * 点位调整模式下的序号标记（绿色半透明圆 + 序号）
 */
class AdjustPointMarker(context: Context) : View(context) {
    
    private val fillPaint = Paint().apply {
        color = Color.argb(80, 76, 175, 80)  // 半透明淡绿色，和录制点位一致
        style = Paint.Style.FILL
        isAntiAlias = true
    }
    
    private val strokePaint = Paint().apply {
        color = Color.argb(180, 76, 175, 80)  // 绿色描边
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }
    
    private val textPaint = Paint().apply {
        color = Color.WHITE
        textSize = 24f
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }
    
    private var pointOrder: Int = 0
    private val radius = 25f
    
    fun setPoint(point: ClickPoint) {
        pointOrder = point.order
        invalidate()
    }
    
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = radius
        val cy = radius
        
        // 绘制红点
        canvas.drawCircle(cx, cy, radius, fillPaint)
        canvas.drawCircle(cx, cy, radius, strokePaint)
        
        // 绘制序号
        val textY = cy + 8f
        canvas.drawText(pointOrder.toString(), cx, textY, textPaint)
    }
    
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((radius * 2).toInt(), (radius * 2).toInt())
    }
}

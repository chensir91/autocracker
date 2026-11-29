package com.autoclicker.arknights.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowManager

class TestClickMarkerView(context: Context) : View(context) {
    
    private val circlePaint = Paint().apply {
        color = Color.parseColor("#F44336")  // 红色
        style = Paint.Style.FILL
        isAntiAlias = true
        alpha = 200
    }
    
    private val strokePaint = Paint().apply {
        color = Color.parseColor("#B71C1C")  // 深红色边框
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }
    
    private val handler = Handler(Looper.getMainLooper())
    private var hideRunnable: Runnable? = null
    
    private val circleRadius = 20f  // 40px直径
    private val markerSize = (circleRadius * 2 + 8).toInt()  // 固定尺寸，48px
    
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 绘制圆圈
        canvas.drawCircle(width / 2f, height / 2f, circleRadius, circlePaint)
        canvas.drawCircle(width / 2f, height / 2f, circleRadius, strokePaint)
    }
    
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(markerSize, markerSize)
    }
    
    fun showAt(x: Int, y: Int, wm: WindowManager, params: WindowManager.LayoutParams) {
        // 取消之前的隐藏任务
        hideRunnable?.let { handler.removeCallbacks(it) }
        
        // 设置位置（用固定尺寸居中偏移）
        params.x = x - markerSize / 2
        params.y = y - markerSize / 2
        
        try {
            wm.updateViewLayout(this, params)
        } catch (e: Exception) {
            Log.e("TestClickMarker", "Error updating layout", e)
        }
        
        // 500ms后自动隐藏
        val runnable = Runnable { hide(wm) }
        hideRunnable = runnable
        handler.postDelayed(runnable, 500)
        
        invalidate()
    }
    
    private fun hide(wm: WindowManager) {
        try {
            wm.removeView(this)
        } catch (e: Exception) {
            Log.w("TestClickMarker", "Error removing view", e)
        }
    }
}

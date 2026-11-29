package com.autoclicker.arknights.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import com.autoclicker.arknights.service.FloatingWindowService

/**
 * 点击反馈视图
 * 在点击位置显示绿色圆圈
 */
class ClickFeedbackView(context: Context) : View(context) {
    
    private val circlePaint = Paint().apply {
        color = Color.parseColor("#4CAF50")  // 绿色
        style = Paint.Style.FILL
        isAntiAlias = true
        alpha = 200
    }
    
    private val strokePaint = Paint().apply {
        color = Color.parseColor("#2E7D32")  // 深绿色边框
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }
    
    private val handler = Handler(Looper.getMainLooper())
    private var hideRunnable: Runnable? = null
    
    private val circleRadius = 30f
    
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 绘制圆圈
        canvas.drawCircle(width / 2f, height / 2f, circleRadius, circlePaint)
        canvas.drawCircle(width / 2f, height / 2f, circleRadius, strokePaint)
    }
    
    fun showAt(x: Int, y: Int) {
        // 取消之前的隐藏任务
        hideRunnable?.let { handler.removeCallbacks(it) }
        
        // 设置位置
        val params = layoutParams as? WindowManager.LayoutParams
        params?.let {
            it.x = x - 30
            it.y = y - 30
            it.width = 60
            it.height = 60
            if (context is FloatingWindowService) {
                try {
                    (context as FloatingWindowService).let { service ->
                        val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                        wm.updateViewLayout(this, it)
                    }
                } catch (e: Exception) {}
            }
        }
        
        // 3秒后自动隐藏
        val runnable = Runnable { hide() }
        hideRunnable = runnable
        handler.postDelayed(runnable, 300)
        
        invalidate()
    }
    
    private fun hide() {
        try {
            if (context is FloatingWindowService) {
                val service = context as FloatingWindowService
                val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                wm.removeView(this)
            }
        } catch (e: Exception) {}
    }
}

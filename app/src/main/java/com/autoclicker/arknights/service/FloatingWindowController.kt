package com.autoclicker.arknights.service

import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autoclicker.arknights.R
import com.autoclicker.arknights.data.AppSettings
import com.autoclicker.arknights.data.ClickPoint
import com.autoclicker.arknights.data.ClickScheme
import com.autoclicker.arknights.data.DailyRoutine
import com.autoclicker.arknights.data.DeviceConfig
import com.autoclicker.arknights.data.OperationType
import com.autoclicker.arknights.data.SettingsManager
import com.autoclicker.arknights.ui.AdjustPointMarker
import com.autoclicker.arknights.ui.ClickFeedbackView
import com.autoclicker.arknights.ui.DraggableFrameLayout
import com.autoclicker.arknights.ui.MainActivity
import com.autoclicker.arknights.ui.PointListAdapter
import com.autoclicker.arknights.ui.RecordingOverlayView
import com.autoclicker.arknights.ui.TestClickMarkerView
import com.autoclicker.arknights.util.ClickUtils
import kotlin.random.Random

/**
 * 悬浮窗管理：主悬浮窗与迷你窗的创建、最小化与恢复，以及点位覆盖层同步。
 * 从 FloatingWindowService 拆出，通过扩展函数访问服务内部状态。
 */

/**
 * 同步录制overlay的点位数据，确保小红点等显示与recordedPoints一致
 */
internal fun FloatingWindowService.syncOverlayPoints() {
    recordingOverlay?.setPoints(recordedPoints)
    updatePointsDotOverlay()
}


/**
 * 创建悬浮窗
 */
@SuppressLint("ClickableViewAccessibility", "InflateParams")
internal fun FloatingWindowService.createFloatingWindow() {
    floatingView = LayoutInflater.from(this).inflate(R.layout.layout_floating_window, null)
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    layoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 50
        y = 200
    }
    
    // 使用DraggableFrameLayout的拖动功能
    val draggableContainer = floatingView.findViewById<DraggableFrameLayout>(R.id.draggableContainer)
    draggableContainer.onDragStart = {
        // 拖动开始，不需要特殊处理
    }
    draggableContainer.onDrag = { dx, dy ->
        layoutParams.x += dx.toInt()
        layoutParams.y += dy.toInt()
        windowManager.updateViewLayout(floatingView, layoutParams)
    }
    draggableContainer.onDragEnd = {
        // 拖动结束
    }
    
    // 绑定按钮
    floatingView.findViewById<ImageButton>(R.id.btnRecord).setOnClickListener {
        toggleRecording()
    }
    
    floatingView.findViewById<ImageButton>(R.id.btnStartPause).setOnClickListener {
        toggleStartPause()
    }
    
    floatingView.findViewById<ImageButton>(R.id.btnStop).setOnClickListener {
        stop()
        // 测试/一键日常也要一起停（状态栏已改为穿透，停止只能从这里点）
        if (isTestRunning) {
            dailyRoutine?.stop()
            dailyRoutine = null
            isTestRunning = false
            hideTestStatusBar()
            hideTestClickMarker()
            Toast.makeText(this, "已停止", Toast.LENGTH_SHORT).show()
        }
    }
    

    
    floatingView.findViewById<ImageButton>(R.id.btnSettings).setOnClickListener {
        openSettings()
    }
    
    // 测试按钮
    floatingView.findViewById<ImageButton>(R.id.btnTest)?.setOnClickListener {
        if (isTestRunning) {
            Toast.makeText(this, "测试运行中，请先停止", Toast.LENGTH_SHORT).show()
        } else {
            showTestModulePanel()
        }
    }
    
    // 最小化按钮
    floatingView.findViewById<ImageButton>(R.id.btnMinimize)?.setOnClickListener {
        minimizeWindow()
    }
    
    // 列表按钮
    floatingView.findViewById<ImageButton>(R.id.btnPointList)?.setOnClickListener {
        if (isPointListVisible) {
            hidePointListPanel()
        } else {
            showPointListPanel()
        }
    }
    
    windowManager.addView(floatingView, layoutParams)
    updateButtonStates()
}


/**
 * 创建最小化悬浮窗（小圆点）
 */
@SuppressLint("ClickableViewAccessibility", "InflateParams")
internal fun FloatingWindowService.createMiniFloatingWindow() {
    miniFloatView = LayoutInflater.from(this).inflate(R.layout.layout_mini_floating, null)
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    miniLayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 100
        y = 300
    }
    
    // 使用DraggableFrameLayout的拖动功能
    val draggableContainer = miniFloatView.findViewById<DraggableFrameLayout>(R.id.draggableContainer)
    draggableContainer.onDragStart = {
        // 拖动开始
    }
    draggableContainer.onDrag = { dx, dy ->
        miniLayoutParams?.x = (miniLayoutParams?.x ?: 0) + dx.toInt()
        miniLayoutParams?.y = (miniLayoutParams?.y ?: 0) + dy.toInt()
        miniLayoutParams?.let { windowManager.updateViewLayout(miniFloatView, it) }
    }
    draggableContainer.onDragEnd = {
        // 检查是否拖到边缘隐藏
        miniLayoutParams?.let { params ->
            val screenWidth = resources.displayMetrics.widthPixels
            val miniX = params.x
            if (miniX < 50 || miniX > screenWidth - 50) {
                hideMiniWindow()
            }
        }
    }
    draggableContainer.onTap = {
        restoreWindow()
    }
}


/**
 * 隐藏最小化悬浮窗（拖到边缘时）
 */
internal fun FloatingWindowService.hideMiniWindow() {
    try {
        windowManager.removeView(miniFloatView)
    } catch (e: Exception) {
        Log.w(FloatingWindowService.TAG, "Mini view may already be removed", e)
    }
    isMiniHidden = true
}


/**
 * 如果最小化悬浮窗被隐藏则重新显示
 */
internal fun FloatingWindowService.showMiniWindowIfHidden() {
    if (isMiniHidden) {
        miniLayoutParams?.let { params ->
            params.x = 100  // 默认靠左位置
            try {
                windowManager.addView(miniFloatView, params)
                isMiniHidden = false
            } catch (e: Exception) {
                Log.e(FloatingWindowService.TAG, "Error showing mini window", e)
            }
        }
    }
}


/**
 * 最小化悬浮窗
 */
internal fun FloatingWindowService.minimizeWindow() {
    if (isRecording || isRunning) {
        Toast.makeText(this, "运行中无法最小化", Toast.LENGTH_SHORT).show()
        return
    }
    
    try {
        // 添加迷你悬浮窗到屏幕
        if (miniLayoutParams != null) {
            try {
                windowManager.addView(miniFloatView, miniLayoutParams)
            } catch (e: Exception) {
                // 可能已经添加过
                Log.w(FloatingWindowService.TAG, "Mini view may already be added", e)
            }
        }
        // 隐藏主悬浮窗
        floatingView.visibility = View.GONE
        isMinimized = true
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error minimizing window", e)
    }
}


/**
 * 恢复悬浮窗
 */
internal fun FloatingWindowService.restoreWindow() {
    try {
        // 如果最小化悬浮窗被隐藏到边缘，先重新显示
        if (isMiniHidden) {
            showMiniWindowIfHidden()
        }
        // 移除迷你悬浮窗
        try {
            windowManager.removeView(miniFloatView)
        } catch (e: Exception) {
            Log.w(FloatingWindowService.TAG, "Mini view may already be removed", e)
        }
        // 显示主悬浮窗
        floatingView.visibility = View.VISIBLE
        isMinimized = false
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error restoring window", e)
    }
}

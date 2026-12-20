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
 * 连点执行引擎：启停控制、循环调度、进度显示、点击反馈、按钮状态与回放时的覆盖层处理。
 * 从 FloatingWindowService 拆出，通过扩展函数访问服务内部状态。
 */

/**
 * 切换开始/暂停
 */
internal fun FloatingWindowService.toggleStartPause() {
    if (isRunning) {
        togglePause()
    } else {
        startClicking()
    }
}


/**
 * 开始连点
 */
internal fun FloatingWindowService.startClicking() {
    if (recordedPoints.isEmpty()) {
        Toast.makeText(this, getString(R.string.no_points_recorded), Toast.LENGTH_SHORT).show()
        return
    }
    
    if (isPaused) {
        // 继续
        isPaused = false
        isRunning = true
    } else {
        // 全新开始
        isRunning = true
        isPaused = false
        clickCountSinceLastPause = 0
        currentStep = 0
        totalSteps = recordedPoints.size
        totalCycles = 0
        // 计算下次停顿位置
        nextPauseAt = Random.nextInt(settings.pauseMinClicks, settings.pauseMaxClicks + 1)
    }
    
    updateButtonStates()
    onStateChanged?.invoke(FloatingWindowService.State.RUNNING)
    
    // 启动点击线程
    clickThread = Thread {
        runClickingLoop()
    }.apply {
        isDaemon = true
        start()
    }
}


/**
 * 更新进度显示
 */
internal fun FloatingWindowService.updateProgressDisplay() {
    handler.post {
        try {
            val tvProgress = floatingView.findViewById<TextView>(R.id.tvProgress)
            if (isRunning && !isMinimized) {
                tvProgress?.visibility = View.VISIBLE
                tvProgress?.text = "${currentStep}/${totalSteps}"
            } else {
                tvProgress?.visibility = View.GONE
            }
        } catch (e: Exception) {
            // View可能已被移除
        }
    }
}


/**
 * 显示点击反馈
 */
internal fun FloatingWindowService.showClickFeedback(x: Float, y: Float) {
    handler.post {
        if (clickFeedbackView == null) {
            clickFeedbackView = ClickFeedbackView(this)
            clickFeedbackParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                },
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            
            try {
                windowManager.addView(clickFeedbackView, clickFeedbackParams)
            } catch (e: Exception) {
                Log.e(FloatingWindowService.TAG, "Error adding click feedback view", e)
            }
        }
        
        clickFeedbackView?.showAt(x.toInt(), y.toInt())
    }
}


/**
 * 隐藏点击反馈
 */
internal fun FloatingWindowService.hideClickFeedback() {
    handler.post {
        clickFeedbackView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.e(FloatingWindowService.TAG, "Error removing click feedback", e)
            }
        }
        clickFeedbackView = null
    }
}


/**
 * 连点循环
 */
internal fun FloatingWindowService.runClickingLoop() {
    val self = this  // handler.post 的 lambda 内不能直接引用扩展接收者
    val service = AutoClickAccessibilityService.instance
    if (service == null) {
        Log.e(FloatingWindowService.TAG, "AccessibilityService not available")
        handler.post {
            Toast.makeText(self, "无障碍服务未启动", Toast.LENGTH_SHORT).show()
            stopClicking()
        }
        return
    }
    
    var loopIndex = 0
    var totalClicks = 0
    
    while (isRunning) {
        if (isPaused) {
            try {
                Thread.sleep(100)
            } catch (e: InterruptedException) {
                break
            }
            continue
        }
        
        // 检查循环次数
        if (settings.loopCount > 0 && loopIndex >= settings.loopCount) {
            val completedCycles = loopIndex
            handler.post {
                Toast.makeText(this, "已完成 ${settings.loopCount} 次循环", Toast.LENGTH_SHORT).show()
                sendCompletionNotification(completedCycles)
                stopClicking()
            }
            break
        }
        
        for ((index, point) in recordedPoints.withIndex()) {
            if (!isRunning || isPaused) break
            
            // 更新当前步骤
            currentStep = index + 1
            updateProgressDisplay()
            
            // 处理不同操作类型
            when (point.type) {
                OperationType.CLICK -> {
                    // 显示点击反馈
                    showClickFeedback(point.x, point.y)
                    // 普通点击，可能需要偏移
                    ClickUtils.click(
                        service = service,
                        x = point.x,
                        y = point.y,
                        offsetRange = settings.offsetRange
                    )
                    totalClicks++
                    clickCountSinceLastPause++
                }
                OperationType.LONG_PRESS -> {
                    // 长按
                    showClickFeedback(point.x, point.y)
                    ClickUtils.longPress(
                        service = service,
                        x = point.x,
                        y = point.y,
                        duration = point.duration,
                        offsetRange = settings.offsetRange
                    )
                    totalClicks++
                    clickCountSinceLastPause++
                }
                OperationType.WAIT -> {
                    // 等待
                    try {
                        Thread.sleep(point.duration)
                    } catch (e: InterruptedException) {
                        break
                    }
                }
                OperationType.SWIPE -> {
                    // 滑动
                    showClickFeedback(point.x, point.y)
                    ClickUtils.swipe(
                        service = service,
                        startX = point.x,
                        startY = point.y,
                        endX = point.endX,
                        endY = point.endY,
                        duration = point.duration
                    )
                    totalClicks++
                    clickCountSinceLastPause++
                }
                OperationType.LONG_PRESS_DRAG -> {
                    // 长按拖动
                    showClickFeedback(point.x, point.y)
                    ClickUtils.longPressDrag(
                        service = service,
                        startX = point.x,
                        startY = point.y,
                        endX = point.endX,
                        endY = point.endY,
                        holdDuration = point.duration
                    )
                    totalClicks++
                    clickCountSinceLastPause++
                }
                OperationType.WAIT_PIXEL, OperationType.MULTI_CLICK -> {
                    // 暂不支持，跳过
                }
            }
            
            // 检查是否需要微停顿
            if (clickCountSinceLastPause >= nextPauseAt) {
                val pauseDuration = Random.nextInt(settings.pauseMinDuration, settings.pauseMaxDuration + 1)
                Log.d(FloatingWindowService.TAG, "Micro pause for $pauseDuration ms at $totalClicks total clicks")
                try {
                    Thread.sleep(pauseDuration.toLong())
                } catch (e: InterruptedException) {
                    break
                }
                clickCountSinceLastPause = 0
                nextPauseAt = Random.nextInt(settings.pauseMinClicks, settings.pauseMaxClicks + 1)
            }
            
            // 随机间隔
            val interval = Random.nextInt(settings.minIntervalMs, settings.maxIntervalMs + 1)
            try {
                Thread.sleep(interval.toLong())
            } catch (e: InterruptedException) {
                break
            }
        }
        
        loopIndex++
        totalCycles = loopIndex
    }
}


/**
 * 切换暂停
 */
internal fun FloatingWindowService.togglePause() {
    isPaused = !isPaused
    updateButtonStates()
    onStateChanged?.invoke(if (isPaused) FloatingWindowService.State.PAUSED else FloatingWindowService.State.RUNNING)
    Toast.makeText(
        this,
        if (isPaused) getString(R.string.status_paused) else getString(R.string.status_running),
        Toast.LENGTH_SHORT
    ).show()
    
    // 隐藏进度显示
    if (isPaused) {
        handler.post {
            try {
                val tvProgress = floatingView.findViewById<TextView>(R.id.tvProgress)
                tvProgress?.visibility = View.GONE
            } catch (e: Exception) {}
        }
    }
}


/**
 * 停止连点
 */
internal fun FloatingWindowService.stop() {
    stopClicking()
    // 测试/一键日常跑的是 DailyRoutine，也要一起停
    if (isTestRunning) {
        dailyRoutine?.stop()
        dailyRoutine = null
        isTestRunning = false
        if (fullDailyRunUsesBar) {
            fullDailyRunUsesBar = false
            resetFullDailyBarToIdle()
        } else {
            hideTestStatusBar()
        }
        hideTestClickMarker()
        updateButtonStates()
    }
    Toast.makeText(this, getString(R.string.btn_stop), Toast.LENGTH_SHORT).show()
}


/**
 * 停止连点
 */
internal fun FloatingWindowService.stopClicking() {
    isRunning = false
    isPaused = false
    currentStep = 0
    clickThread?.interrupt()
    clickThread = null
    
    // 隐藏进度显示
    handler.post {
        try {
            val tvProgress = floatingView.findViewById<TextView>(R.id.tvProgress)
            tvProgress?.visibility = View.GONE
        } catch (e: Exception) {}
    }
    
    updateButtonStates()
    onStateChanged?.invoke(FloatingWindowService.State.IDLE)
}


/**
 * 更新按钮状态
 */
internal fun FloatingWindowService.updateButtonStates() {
    if (!isFloatingViewReady()) return
    
    val btnRecord = floatingView.findViewById<ImageButton>(R.id.btnRecord)
    val btnStartPause = floatingView.findViewById<ImageButton>(R.id.btnStartPause)
    val btnStop = floatingView.findViewById<ImageButton>(R.id.btnStop)
    val btnSettings = floatingView.findViewById<ImageButton>(R.id.btnSettings)
    val tvStartPauseLabel = floatingView.findViewById<TextView>(R.id.tvStartPauseLabel)
    val tvRecordLabel = floatingView.findViewById<TextView>(R.id.tvRecordLabel)
    
    handler.post {
        when {
            isRecording -> {
                btnRecord?.setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
                btnRecord?.setColorFilter(getColor(R.color.status_recording))
                btnRecord?.isEnabled = true
                btnStartPause?.isEnabled = false
                btnStop?.isEnabled = false
                btnSettings?.isEnabled = false
                tvStartPauseLabel?.text = "开始"
                tvRecordLabel?.text = "停止"
            }
            isRunning -> {
                btnRecord?.isEnabled = false
                btnStartPause?.setImageResource(android.R.drawable.ic_media_pause)
                btnStartPause?.isEnabled = true
                btnStop?.isEnabled = true
                btnSettings?.isEnabled = false
                tvStartPauseLabel?.text = "暂停"
            }
            isPaused -> {
                btnRecord?.isEnabled = false
                btnStartPause?.setImageResource(android.R.drawable.ic_media_play)
                btnStartPause?.isEnabled = true
                btnStop?.isEnabled = true
                btnSettings?.isEnabled = false
                tvStartPauseLabel?.text = "继续"
            }
            isTestRunning -> {
                // 测试/一键日常运行中：连点引擎自身是空闲的，但必须让「停止」可点
                btnRecord?.isEnabled = false
                btnStartPause?.isEnabled = false
                btnStop?.isEnabled = true
                btnSettings?.isEnabled = false
                tvStartPauseLabel?.text = "运行中"
                tvRecordLabel?.text = "录制"
            }
            else -> {
                btnRecord?.isEnabled = true
                btnRecord?.setImageResource(android.R.drawable.ic_menu_edit)
                btnRecord?.setColorFilter(getColor(R.color.text_secondary))
                btnStartPause?.setImageResource(android.R.drawable.ic_media_play)
                btnStartPause?.isEnabled = recordedPoints.isNotEmpty()
                btnStop?.isEnabled = false
                btnSettings?.isEnabled = true
                tvStartPauseLabel?.text = "开始"
                tvRecordLabel?.text = "录制"
            }
        }
    }
}


/**
 * MIUI兼容方案：临时隐藏覆盖层来派发手势
 * 在MIUI上FLAG_NOT_TOUCHABLE可能不生效，覆盖层仍然会拦截触摸
 * 所以改为：removeView → dispatchGesture → 重新addView
 */
internal fun FloatingWindowService.temporarilyHideOverlayForPlayback(x: Float, y: Float, type: OperationType, duration: Long, endX: Float, endY: Float) {
    val overlay = recordingOverlay ?: return
    val params = overlayParams ?: return
    
    // 1. 先从WindowManager移除覆盖层
    try {
        windowManager.removeView(overlay)
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error removing overlay for playback", e)
        // 移除失败，尝试FLAG_NOT_TOUCHABLE作为备选
        makeOverlayNotTouchable()
    }
    
    // 2. 延迟派发手势（等覆盖层完全移除）
    val gestureDelay = 50L
    handler.postDelayed({
        val service = AutoClickAccessibilityService.instance
        if (service != null) {
            when (type) {
                OperationType.CLICK -> ClickUtils.click(service, x, y, duration = 1)
                OperationType.LONG_PRESS -> ClickUtils.longPress(service, x, y, duration = duration)
                OperationType.SWIPE -> ClickUtils.swipe(service, x, y, endX, endY, duration = duration)
                OperationType.LONG_PRESS_DRAG -> ClickUtils.longPressDrag(service, x, y, endX, endY, holdDuration = duration)
                OperationType.WAIT -> { }
                OperationType.WAIT_PIXEL, OperationType.MULTI_CLICK -> { }
            }
        } else {
            // fallback到input命令
            when (type) {
                OperationType.CLICK -> ClickUtils.clickByInput(x, y)
                OperationType.SWIPE -> ClickUtils.swipeByInput(x, y, endX, endY, duration)
                else -> {}
            }
        }
        
        // 3. 手势执行后延迟重新添加覆盖层
        val restoreDelay = when (type) {
            OperationType.CLICK -> 50L
            OperationType.LONG_PRESS -> duration + 50L
            OperationType.SWIPE -> duration + 50L
            OperationType.LONG_PRESS_DRAG -> duration + 100L
            OperationType.WAIT -> 0L
            OperationType.WAIT_PIXEL, OperationType.MULTI_CLICK -> 50L
        }
        handler.postDelayed({
            // 重新添加覆盖层
            if (isRecording && recordingOverlay != null) {
                try {
                    windowManager.addView(recordingOverlay, overlayParams)
                } catch (e: Exception) {
                    Log.e(FloatingWindowService.TAG, "Error re-adding overlay after playback", e)
                }
            }
        }, restoreDelay)
    }, 50L)
}


/**
 * 让录制覆盖层暂时不可触摸（手势穿透到下层）
 * 用于回放时避免覆盖层捕获模拟的触摸事件
 */
internal fun FloatingWindowService.makeOverlayNotTouchable() {
    // 取消待执行的恢复操作，防止竞争条件
    overlayRestoreRunnable?.let { handler.removeCallbacks(it) }
    overlayRestoreRunnable = null
    
    recordingOverlay?.let {
        if (!it.isAttachedToWindow) return
        try {
            val params = overlayParams?.apply {
                flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } ?: return
            overlayParams = params
            windowManager.updateViewLayout(it, params)
        } catch (e: Exception) {
            Log.e(FloatingWindowService.TAG, "Error making overlay not touchable", e)
        }
    }
}


/**
 * 恢复录制覆盖层为可触摸
 */
internal fun FloatingWindowService.makeOverlayTouchable() {
    overlayRestoreRunnable = null
    recordingOverlay?.let {
        if (!it.isAttachedToWindow) return
        try {
            val params = overlayParams?.apply {
                flags = flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } ?: return
            overlayParams = params
            windowManager.updateViewLayout(it, params)
        } catch (e: Exception) {
            Log.e(FloatingWindowService.TAG, "Error making overlay touchable", e)
        }
    }
}

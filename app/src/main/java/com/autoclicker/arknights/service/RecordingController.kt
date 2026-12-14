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
import com.autoclicker.arknights.ui.ClickFeedbackView
import com.autoclicker.arknights.ui.DraggableFrameLayout
import com.autoclicker.arknights.ui.MainActivity
import com.autoclicker.arknights.ui.PointListAdapter
import com.autoclicker.arknights.ui.RecordingOverlayView
import com.autoclicker.arknights.ui.TestClickMarkerView
import com.autoclicker.arknights.util.ClickUtils
import kotlin.random.Random

/**
 * 录制相关逻辑：进入/退出录制、点位增删、撤回、录制覆盖层与录制迷你窗。
 * 从 FloatingWindowService 拆出，通过扩展函数访问服务内部状态。
 */
internal fun FloatingWindowService.toggleRecording() {
    isRecording = !isRecording
    if (isRecording) {
        // 检查无障碍服务
        if (AutoClickAccessibilityService.instance == null) {
            Toast.makeText(this, "无障碍服务未连接，录制时无法回放操作到游戏", Toast.LENGTH_LONG).show()
        }
        // 开始录制前先停止连点
        stopClicking()
        recordedPoints.clear()
        onRecordingPoint?.invoke(ClickPoint(0f, 0f, -1)) // 发送清空信号
        // 显示录制覆盖层
        showRecordingOverlay()
        // 【优化5】录制时缩小悬浮窗为只显示停止按钮
        showRecordingMiniWindow()
    } else {
        // 【v3.49】按停止键那一下和它前面的等待不要留在方案里
        stripStopButtonTail()
        // 【优化5】停止录制时恢复正常悬浮窗
        hideRecordingMiniWindow()
        // 隐藏录制覆盖层
        hideRecordingOverlay()
    }
    updateButtonStates()
    onStateChanged?.invoke(if (isRecording) FloatingWindowService.State.RECORDING else FloatingWindowService.State.IDLE)
    onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
    Toast.makeText(
        this,
        if (isRecording) getString(R.string.status_recording) else getString(R.string.status_idle),
        Toast.LENGTH_SHORT
    ).show()
}

internal fun FloatingWindowService.addRecordedPoint(x: Float, y: Float, type: OperationType = OperationType.CLICK, duration: Long = 0) {
    if (isRecording) {
        val point = ClickPoint(x, y, recordedPoints.size + 1, type, duration)
        recordedPoints.add(point)
        onRecordingPoint?.invoke(point)
        onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
    }
}

internal fun FloatingWindowService.undoLastAction() {
    if (actionHistory.isEmpty()) {
        Toast.makeText(this, "没有可撤销的操作", Toast.LENGTH_SHORT).show()
        return
    }
    
    when (val action = actionHistory.removeAt(actionHistory.size - 1)) {
        is FloatingWindowService.PointAction.Deleted -> {
            // 恢复被删除的点位
            val insertPos = action.position.coerceAtMost(recordedPoints.size)
            recordedPoints.add(insertPos, action.point)
            // 重新编号
            for (i in recordedPoints.indices) {
                recordedPoints[i] = recordedPoints[i].copy(order = i + 1)
            }
            onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
            pointListAdapter?.updatePoints(recordedPoints)
            Toast.makeText(this, "已恢复删除的点位 #${action.point.order}", Toast.LENGTH_SHORT).show()
        }
        is FloatingWindowService.PointAction.Modified -> {
            // 恢复修改前的点位
            if (action.position in 0 until recordedPoints.size) {
                recordedPoints[action.position] = action.oldPoint
                onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
                pointListAdapter?.updatePoints(recordedPoints)
                Toast.makeText(this, "已恢复点位 #${action.oldPoint.order} 的修改", Toast.LENGTH_SHORT).show()
            }
        }
        is FloatingWindowService.PointAction.Added -> {
            // 撤销添加的点位（录制时的撤回）
            if (recordedPoints.isNotEmpty()) {
                recordedPoints.removeAt(recordedPoints.size - 1)
                onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
                pointListAdapter?.updatePoints(recordedPoints)
                Toast.makeText(this, "已撤销添加的点位", Toast.LENGTH_SHORT).show()
            }
        }
    }
    recordingOverlay?.setPoints(recordedPoints)
    // 更新列表面板的空提示
    pointListPanel?.let { panel ->
        val tvEmpty = panel.findViewById<TextView>(R.id.tvPointListEmpty)
        val rvList = panel.findViewById<RecyclerView>(R.id.rvPointList)
        tvEmpty?.visibility = if (recordedPoints.isEmpty()) View.VISIBLE else View.GONE
        rvList?.visibility = if (recordedPoints.isEmpty()) View.GONE else View.VISIBLE
    }
}

internal fun FloatingWindowService.undoLastPoint() {
    if (recordedPoints.isNotEmpty()) {
        recordedPoints.removeAt(recordedPoints.size - 1)
        onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
        Toast.makeText(this, "已撤销最后一个点位", Toast.LENGTH_SHORT).show()
        
        // 更新录制覆盖层
        recordingOverlay?.setPoints(recordedPoints)
    } else {
        Toast.makeText(this, "没有可撤销的点位", Toast.LENGTH_SHORT).show()
    }
}

internal fun FloatingWindowService.addWaitStep(durationMs: Long = -1L) {
    val waitMs = if (durationMs < 0) settings.waitDuration.toLong() else durationMs
    if (isRecording) {
        val point = ClickPoint(0f, 0f, recordedPoints.size + 1, OperationType.WAIT, waitMs)
        recordedPoints.add(point)
        onRecordingPoint?.invoke(point)
        onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
        Toast.makeText(this, "已添加等待 ${waitMs}ms", Toast.LENGTH_SHORT).show()
    }
}

internal fun FloatingWindowService.addLongPressPoint(x: Float, y: Float, durationMs: Long = -1L) {
    val pressMs = if (durationMs < 0) settings.longPressDuration.toLong() else durationMs
    if (isRecording) {
        val point = ClickPoint(x, y, recordedPoints.size + 1, OperationType.LONG_PRESS, pressMs)
        recordedPoints.add(point)
        onRecordingPoint?.invoke(point)
        onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
    }
}

internal fun FloatingWindowService.finishRecording() {
    isRecording = false
    makeOverlayTouchable()
    hideRecordingOverlay()
    updateButtonStates()
    onStateChanged?.invoke(FloatingWindowService.State.IDLE)
    Toast.makeText(
        this,
        getString(R.string.point_recorded, recordedPoints.size),
        Toast.LENGTH_SHORT
    ).show()
}

internal fun FloatingWindowService.showRecordingOverlay() {
    if (recordingOverlay != null) return
    
    recordingOverlay = RecordingOverlayView(this).apply {
        onPointRecorded = { point ->
            recordedPoints.add(point)
            onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
        }
        onPlaybackNeeded = lambda@{ x, y, type, duration, endX, endY ->
            // WAIT 类型不需要回放，直接返回
            if (type == OperationType.WAIT) return@lambda
            
            // MIUI兼容方案：直接隐藏覆盖层→派发手势→重新显示覆盖层
            // FLAG_NOT_TOUCHABLE在MIUI上可能不生效，覆盖层仍然拦截触摸
            temporarilyHideOverlayForPlayback(x, y, type, duration, endX, endY)
        }
        onUndoPoint = {
            if (recordedPoints.isNotEmpty()) {
                recordedPoints.removeAt(recordedPoints.size - 1)
                onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
            }
        }
        onFinishRecording = {
            finishRecording()
        }
    }
    
    overlayParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        },
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }
    windowManager.addView(recordingOverlay, overlayParams)
}

internal fun FloatingWindowService.hideRecordingOverlay() {
    recordingOverlay?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {
            Log.e(FloatingWindowService.TAG, "Error removing recording overlay", e)
        }
        recordingOverlay = null
    }
}

internal fun FloatingWindowService.showRecordingMiniWindow() {
    if (recordingMiniView != null) return
    
    val view = LayoutInflater.from(this).inflate(R.layout.layout_recording_mini, null)
    if (view == null) return
    recordingMiniView = view
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    recordingMiniParams = WindowManager.LayoutParams(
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
    val draggableContainer = view.findViewById<DraggableFrameLayout>(R.id.draggableContainer) ?: return
    draggableContainer.onDrag = { dx, dy ->
        recordingMiniParams?.x = (recordingMiniParams?.x ?: 0) + dx.toInt()
        recordingMiniParams?.y = (recordingMiniParams?.y ?: 0) + dy.toInt()
        recordingMiniParams?.let { windowManager.updateViewLayout(view, it) }
        updateRecordingIgnoreRect()
    }
    
    // 停止按钮点击事件
    view.findViewById<ImageButton>(R.id.btnStopRecording)?.setOnClickListener {
        // 停止录制
        toggleRecording()
    }
    
    // 隐藏主悬浮窗
    floatingView.visibility = View.GONE
    isRecordingMinimized = true
    
    // 显示录制缩小视图
    try {
        windowManager.addView(view, recordingMiniParams)
        view.post { updateRecordingIgnoreRect() }
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing recording mini window", e)
    }
}

/** 把录制迷你窗（停止按钮）的屏幕范围告诉录制覆盖层，落在这里的触摸不记录 */
internal fun FloatingWindowService.updateRecordingIgnoreRect() {
    val view = recordingMiniView
    val params = recordingMiniParams
    val overlay = recordingOverlay
    if (view == null || params == null || overlay == null) {
        overlay?.ignoreScreenRect = null
        return
    }
    overlay.ignoreScreenRect = android.graphics.RectF(
        params.x.toFloat(),
        params.y.toFloat(),
        (params.x + view.width).toFloat(),
        (params.y + view.height).toFloat()
    )
}

/**
 * 兜底清理：如果方案末尾还是录进了「停止按钮那一下」，把它和紧挨着的等待一起删掉。
 * （正常情况已被忽略区域拦住，这里防止旧路径或者拖动后残留）
 */
internal fun FloatingWindowService.stripStopButtonTail() {
    val rect = recordingOverlay?.ignoreScreenRect ?: return
    var changed = false

    // 末尾如果是等待先去掉
    while (recordedPoints.isNotEmpty() && recordedPoints.last().type == OperationType.WAIT) {
        recordedPoints.removeAt(recordedPoints.size - 1)
        changed = true
    }
    // 末尾那一下如果落在停止按钮范围里，也去掉
    val last = recordedPoints.lastOrNull()
    if (last != null &&
        (last.type == OperationType.CLICK || last.type == OperationType.LONG_PRESS) &&
        rect.contains(last.x, last.y)) {
        recordedPoints.removeAt(recordedPoints.size - 1)
        changed = true
        // 它前面紧挨的等待也一起去掉
        while (recordedPoints.isNotEmpty() && recordedPoints.last().type == OperationType.WAIT) {
            recordedPoints.removeAt(recordedPoints.size - 1)
        }
    }
    if (changed) {
        for (i in recordedPoints.indices) {
            recordedPoints[i] = recordedPoints[i].copy(order = i + 1)
        }
        onPointsChanged?.invoke(recordedPoints.size)
        syncOverlayPoints()
    }
}

internal fun FloatingWindowService.hideRecordingMiniWindow() {
    recordingOverlay?.ignoreScreenRect = null
    recordingMiniView?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {
            Log.w(FloatingWindowService.TAG, "Recording mini view may already be removed", e)
        }
        recordingMiniView = null
    }
    recordingMiniParams = null
    isRecordingMinimized = false
    
    // 恢复主悬浮窗
    floatingView.visibility = View.VISIBLE
}

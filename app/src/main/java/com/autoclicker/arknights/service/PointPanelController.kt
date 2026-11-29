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
import com.autoclicker.arknights.ui.PointsDotOverlay
import com.autoclicker.arknights.ui.RecordingOverlayView
import com.autoclicker.arknights.ui.TestClickMarkerView
import com.autoclicker.arknights.util.ClickUtils
import kotlin.random.Random

/**
 * 点位面板相关：点位列表、单个点位标记、调整模式标记与确认按钮、全点位红点覆盖层。
 * 从 FloatingWindowService 拆出，通过扩展函数访问服务内部状态。
 */

/**
 * 显示点列表面板
 */
@SuppressLint("InflateParams")
internal fun FloatingWindowService.showPointListPanel() {
    if (pointListPanel != null) return
    
    try {
        // Service没有Activity主题，用ContextThemeWrapper包装以确保?attr/可解析
        val ctx = android.view.ContextThemeWrapper(this, R.style.Theme_ArknightsAutoClicker)
        val panelView = LayoutInflater.from(ctx).inflate(R.layout.layout_point_list_panel, null) ?: return
        
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        
        pointListParams = WindowManager.LayoutParams(
            280 * resources.displayMetrics.density.toInt(),
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.TOP
            x = 0
            y = 0
        }
        
        // 设置适配器
        pointListAdapter = PointListAdapter(
            points = recordedPoints,
            onItemClick = { position: Int, point: ClickPoint ->
                // 点击item切换选中：选中显示绿点，取消选中隐藏绿点
                if (position >= 0) {
                    showPointMarker(point)
                } else {
                    hidePointMarker()
                }
            },
            onShowClick = { position: Int, point: ClickPoint ->
                // 切换高亮点位显示：在屏幕上显示/隐藏绿点标记
                pointListAdapter?.highlightedPosition = position
                pointListAdapter?.notifyDataSetChanged()
                showPointMarker(point)
            },
            onEditClick = { position: Int, point: ClickPoint ->
                // 进入调整模式
                hidePointListPanel()
                showAdjustMarker(position, point)
            },
            onDeleteClick = { position: Int ->
                // 删除点位
                if (position in 0 until recordedPoints.size) {
                    val deletedPoint = recordedPoints[position]
                    actionHistory.add(FloatingWindowService.PointAction.Deleted(deletedPoint, position))
                    recordedPoints.removeAt(position)
                    // 重新编号，使用copy()创建新实例
                    for (i in recordedPoints.indices) {
                        recordedPoints[i] = recordedPoints[i].copy(order = i + 1)
                    }
                    pointListAdapter?.removePoint(position)
                    hidePointMarker()
                    onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
                }
            },
            onWaitDurationChange = { position: Int, point: ClickPoint, newDuration: Long ->
                // 修改等待时长
                if (position in 0 until recordedPoints.size) {
                    actionHistory.add(FloatingWindowService.PointAction.Modified(recordedPoints[position], position))
                    recordedPoints[position] = point.copy(duration = newDuration)
                    pointListAdapter?.updatePointDuration(position, newDuration)
                }
            }
        )
        
        val rvPointList = panelView.findViewById<RecyclerView>(R.id.rvPointList) ?: return
        rvPointList.layoutManager = LinearLayoutManager(this)
        rvPointList.adapter = pointListAdapter
        
        // 恢复上次滚动位置
        if (savedScrollPosition > 0) {
            (rvPointList.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(savedScrollPosition, 0)
        }
        
        // 空提示
        val tvEmpty = panelView.findViewById<TextView>(R.id.tvPointListEmpty)
        tvEmpty?.visibility = if (recordedPoints.isEmpty()) View.VISIBLE else View.GONE
        rvPointList.visibility = if (recordedPoints.isEmpty()) View.GONE else View.VISIBLE
        
        // 关闭按钮
        panelView.findViewById<ImageButton>(R.id.btnClosePointList)?.setOnClickListener {
            hidePointListPanel()
        }
        
        // 撤回按钮
        panelView.findViewById<ImageButton>(R.id.btnUndoPoint)?.setOnClickListener {
            undoLastAction()
        }
        
        // 设置DraggableFrameLayout拖动支持
        val draggablePanel = panelView.findViewById<DraggableFrameLayout>(R.id.pointListPanel)
        draggablePanel?.onDrag = { dx, dy ->
            pointListParams?.let { params ->
                params.x -= dx.toInt()
                params.y += dy.toInt()
                windowManager.updateViewLayout(panelView, params)
            }
        }
        
        windowManager.addView(panelView, pointListParams)
        pointListPanel = panelView
        isPointListVisible = true
        showPointsDotOverlay()  // 显示所有红点
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing point list panel", e)
    }
}


/**
 * 隐藏点列表面板
 */
internal fun FloatingWindowService.hidePointListPanel() {
    // 保存滚动位置
    pointListPanel?.let {
        val rvList = it.findViewById<RecyclerView>(R.id.rvPointList)
        savedScrollPosition = (rvList?.layoutManager as? LinearLayoutManager)?.findFirstVisibleItemPosition() ?: 0
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {
            Log.w(FloatingWindowService.TAG, "Error removing point list panel", e)
        }
    }
    pointListPanel = null
    pointListParams = null
    isPointListVisible = false
    // 关闭面板时也隐藏点位标记和红点覆盖层
    hidePointMarker()
    hidePointsDotOverlay()
    // 重置选中状态
    pointListAdapter?.highlightedPosition = -1
}


/**
 * 在屏幕上显示点位绿点标记（不可拖动）
 * 再次点击同一个点位则隐藏
 */
internal fun FloatingWindowService.showPointMarker(point: ClickPoint) {
    if (point.x <= 0 && point.y <= 0) {
        hidePointMarker()
        return
    }
    
    // 如果已经有标记在显示同一个位置，则隐藏
    if (pointMarker != null) {
        hidePointMarker()
        return
    }
    
    val marker = AdjustPointMarker(this).apply {
        setPoint(point)
    }
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    pointMarkerParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = point.x.toInt() - 25
        y = point.y.toInt() - 25
    }
    
    try {
        windowManager.addView(marker, pointMarkerParams)
        pointMarker = marker
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing point marker", e)
    }
}


/**
 * 隐藏点位标记
 */
internal fun FloatingWindowService.hidePointMarker() {
    pointMarker?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {}
    }
    pointMarker = null
    pointMarkerParams = null
}


/**
 * 显示点位调整标记
 * 拖动绿点到新位置后点确认按钮
 */
@SuppressLint("ClickableViewAccessibility")
internal fun FloatingWindowService.showAdjustMarker(position: Int, point: ClickPoint) {
    if (point.x <= 0 && point.y <= 0) {
        Toast.makeText(this, "该点位无法调整", Toast.LENGTH_SHORT).show()
        return
    }
    
    isAdjustingPoint = true
    adjustingPointPosition = position
    
    adjustMarker = AdjustPointMarker(this).apply {
        setPoint(point)
    }
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    adjustMarkerParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = point.x.toInt() - 25
        y = point.y.toInt() - 25
    }
    
    // 触摸拖动，松手不确认，等点确认按钮
    adjustMarker?.setOnTouchListener { view, event ->
        when (event.action) {
            MotionEvent.ACTION_MOVE -> {
                adjustMarkerParams?.let { params ->
                    params.x = event.rawX.toInt() - 25
                    params.y = event.rawY.toInt() - 25
                    try {
                        windowManager.updateViewLayout(adjustMarker, params)
                    } catch (e: Exception) {}
                }
            }
        }
        true
    }
    
    try {
        windowManager.addView(adjustMarker, adjustMarkerParams)
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing adjust marker", e)
        isAdjustingPoint = false
        return
    }
    
    // 显示确认按钮
    showAdjustConfirmButton(windowType)
    
    Toast.makeText(this, "拖动绿点到新位置后点确定", Toast.LENGTH_LONG).show()
}


@SuppressLint("ClickableViewAccessibility")
internal fun FloatingWindowService.showAdjustConfirmButton(windowType: Int) {
    val service = this
    // 创建确认按钮布局
    val btnLayout = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setBackgroundColor(android.graphics.Color.argb(200, 76, 175, 80))
        setPadding(24, 16, 24, 16)
    }
    
    val confirmBtn = android.widget.TextView(this).apply {
        text = "✓ 确定"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 16f
        setPadding(16, 12, 16, 12)
        setBackgroundColor(android.graphics.Color.argb(180, 56, 142, 60))
    }
    
    val cancelBtn = android.widget.TextView(this).apply {
        text = "✕ 取消"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 14f
        setPadding(16, 8, 16, 8)
        setBackgroundColor(android.graphics.Color.argb(120, 158, 158, 158))
    }
    
    btnLayout.addView(confirmBtn)
    btnLayout.addView(cancelBtn)
    
    adjustConfirmParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        y = 200
    }
    
    confirmBtn.setOnClickListener {
        // 确认：读取绿点当前位置，更新点位坐标
        adjustMarkerParams?.let { params ->
            val newX = params.x + 25f
            val newY = params.y + 25f
            if (adjustingPointPosition in 0 until recordedPoints.size) {
                val oldPoint = recordedPoints[adjustingPointPosition]
                actionHistory.add(FloatingWindowService.PointAction.Modified(oldPoint, adjustingPointPosition))
                recordedPoints[adjustingPointPosition] = recordedPoints[adjustingPointPosition].copy(x = newX, y = newY)
                onPointsChanged?.invoke(recordedPoints.size)
    syncOverlayPoints()
                Toast.makeText(service, "坐标已更新", Toast.LENGTH_SHORT).show()
            }
        }
        hideAdjustMarker()
    }
    
    cancelBtn.setOnClickListener {
        hideAdjustMarker()
    }
    
    try {
        windowManager.addView(btnLayout, adjustConfirmParams)
        adjustConfirmView = btnLayout
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing confirm button", e)
    }
}


internal fun FloatingWindowService.hideAdjustConfirmButton() {
    adjustConfirmView?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {}
    }
    adjustConfirmView = null
    adjustConfirmParams = null
}


/**
 * 隐藏点位调整标记
 */
internal fun FloatingWindowService.hideAdjustMarker() {
    adjustMarker?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {}
    }
    adjustMarker = null
    adjustMarkerParams = null
    isAdjustingPoint = false
    adjustingPointPosition = -1
    hideAdjustConfirmButton()
}


/**
 * 显示所有点位红点覆盖层
 */
internal fun FloatingWindowService.showPointsDotOverlay() {
    if (pointsDotOverlay != null) {
        // 已存在则更新
        (pointsDotOverlay as? PointsDotOverlay)?.setPoints(recordedPoints)
        return
    }
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    val overlay = PointsDotOverlay(this)
    overlay.setPoints(recordedPoints)
    
    pointsDotOverlayParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }
    
    try {
        windowManager.addView(overlay, pointsDotOverlayParams)
        pointsDotOverlay = overlay
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing points dot overlay", e)
    }
}


/**
 * 更新红点覆盖层数据
 */
internal fun FloatingWindowService.updatePointsDotOverlay() {
    if (pointsDotOverlay != null) {
        (pointsDotOverlay as? PointsDotOverlay)?.setPoints(recordedPoints)
    }
}


/**
 * 隐藏所有点位红点覆盖层
 */
internal fun FloatingWindowService.hidePointsDotOverlay() {
    pointsDotOverlay?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {}
    }
    pointsDotOverlay = null
    pointsDotOverlayParams = null
}

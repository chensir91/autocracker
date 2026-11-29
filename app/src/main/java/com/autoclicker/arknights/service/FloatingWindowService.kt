package com.autoclicker.arknights.service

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
import android.accessibilityservice.GestureDescription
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
import com.autoclicker.arknights.data.DailyRoutine
import com.autoclicker.arknights.data.DeviceConfig
import kotlin.random.Random

/**
 * 悬浮窗服务 v1.3.0
 * 提供悬浮窗UI和控制连点器的核心逻辑
 * 移除定时功能（Android 14闪退修复）
 */
class FloatingWindowService : Service() {
    
    internal lateinit var windowManager: WindowManager
    internal lateinit var floatingView: View
    internal lateinit var miniFloatView: View  // 最小化视图
    internal var recordingMiniView: View? = null  // 录制缩小视图
    internal lateinit var layoutParams: WindowManager.LayoutParams
    internal var miniLayoutParams: WindowManager.LayoutParams? = null
    internal var recordingMiniParams: WindowManager.LayoutParams? = null  // 录制缩小布局参数
    internal var recordingOverlay: RecordingOverlayView? = null
    internal var overlayParams: WindowManager.LayoutParams? = null
    internal var overlayRestoreRunnable: Runnable? = null  // 用于取消pending的覆盖层恢复
    
    // 是否处于录制缩小模式
    internal var isRecordingMinimized = false
    
    // 点击反馈视图
    internal var clickFeedbackView: ClickFeedbackView? = null
    internal var clickFeedbackParams: WindowManager.LayoutParams? = null
    
    // 点列表面板
    internal var pointListPanel: View? = null
    internal var pointListParams: WindowManager.LayoutParams? = null
    internal var pointListAdapter: PointListAdapter? = null
    internal var isPointListVisible = false
    internal var savedScrollPosition = 0  // 保存列表滚动位置
    // 点位调整模式
    internal var isAdjustingPoint = false
    internal var adjustingPointPosition = -1
    internal var adjustMarker: AdjustPointMarker? = null
    internal var adjustMarkerParams: WindowManager.LayoutParams? = null
    internal var pointMarker: View? = null  // 显示点位标记（不可拖动）
    internal var pointMarkerParams: WindowManager.LayoutParams? = null
    internal var pointsDotOverlay: View? = null  // 所有点位红点覆盖层
    internal var pointsDotOverlayParams: WindowManager.LayoutParams? = null
    
    // ============ 测试模块相关 ============
    internal var testModulePanel: View? = null  // 模块选择面板
    internal var testModulePanelParams: WindowManager.LayoutParams? = null
    internal var testStatusBar: View? = null  // 测试状态栏
    internal var testStatusBarParams: WindowManager.LayoutParams? = null
    internal var testClickMarker: View? = null  // 红色点击标记
    internal var testClickMarkerParams: WindowManager.LayoutParams? = null
    internal var dailyRoutine: DailyRoutine? = null  // 当前的测试运行实例
    internal var isTestRunning = false  // 是否正在测试
    
    internal val binder = LocalBinder()
    internal val handler = Handler(Looper.getMainLooper())
    internal lateinit var settingsManager: SettingsManager
    
    // 连点器状态
    internal var isRecording = false
    internal var isRunning = false
    internal var isPaused = false
    internal var isMinimized = false
    internal var isMiniHidden = false  // 最小化悬浮窗是否被隐藏到边缘
    internal val recordedPoints = mutableListOf<ClickPoint>()
    
    // 操作历史栈，用于撤回操作
    internal sealed class PointAction {
        data class Added(val point: ClickPoint) : PointAction()
        data class Deleted(val point: ClickPoint, val position: Int) : PointAction()
        data class Modified(val oldPoint: ClickPoint, val position: Int) : PointAction()
    }
    internal val actionHistory = mutableListOf<PointAction>()
    internal var clickThread: Thread? = null
    
    // 设置
    internal var settings: AppSettings = AppSettings()
    
    // 微停顿相关
    internal var clickCountSinceLastPause = 0
    internal var nextPauseAt = 0
    
    // 当前进度
    internal var currentStep = 0
    internal var totalSteps = 0
    internal var totalCycles = 0
    
    // 回调接口
    var onStateChanged: ((State) -> Unit)? = null
    var onPointsChanged: ((Int) -> Unit)? = null
    
    /**
     * 同步录制overlay的点位数据，确保小红点等显示与recordedPoints一致
     */
    internal fun syncOverlayPoints() {
        recordingOverlay?.setPoints(recordedPoints)
        updatePointsDotOverlay()
    }
    var onRecordingPoint: ((ClickPoint) -> Unit)? = null
    
    
    // 状态枚举
    enum class State {
        IDLE, RECORDING, RUNNING, PAUSED
    }
    
    inner class LocalBinder : Binder() {
        fun getService(): FloatingWindowService = this@FloatingWindowService
    }
    
    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        settingsManager = SettingsManager.getInstance(this)
        settings = settingsManager.getSettings()
        createNotificationChannel()
        createCompletionNotificationChannel()
        try {
            createFloatingWindow()
            createMiniFloatingWindow()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create floating window", e)
            stopSelf()
            return
        }
        Log.d(TAG, "FloatingWindowService created")
    }
    
    override fun onBind(intent: Intent?): IBinder {
        return binder
    }
    
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, createNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, createNotification())
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start foreground", e)
            stopSelf()
        }
        return START_STICKY
    }
    
    override fun onDestroy() {
        super.onDestroy()
        stopClicking()
        hideRecordingOverlay()
        hideRecordingMiniWindow()  // 清理录制缩小视图
        hideClickFeedback()
        hidePointListPanel()  // 清理点列表面板
        hideAdjustMarker()  // 清理调整标记
        hidePointMarker()   // 清理点位标记
        hidePointsDotOverlay()  // 清理红点覆盖层
        // 清理测试相关视图
        hideTestModulePanel()
        hideTestStatusBar()
        hideTestClickMarker()
        try {
            windowManager.removeView(floatingView)
        } catch (e: Exception) {
            Log.e(TAG, "Error removing floating view", e)
        }
        try {
            if (isMinimized || isMiniHidden) {
                windowManager.removeView(miniFloatView)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error removing mini floating view", e)
        }
        Log.d(TAG, "FloatingWindowService destroyed")
    }
    
    /**
     * 创建通知渠道
     */
    internal fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }
    
    /**
     * 创建前台通知
     */
    internal fun createNotification(): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        
        val statusText = when {
            isRunning -> getString(R.string.status_running)
            isPaused -> getString(R.string.status_paused)
            isRecording -> getString(R.string.status_recording)
            else -> getString(R.string.notification_content)
        }
        
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_menu_edit)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
    
    /**
     * 发送任务完成通知
     */
    internal fun sendCompletionNotification(cycleCount: Int) {
        val notificationManager = getSystemService(NotificationManager::class.java)
        
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE
        )
        
        val notification = NotificationCompat.Builder(this, COMPLETION_CHANNEL_ID)
            .setContentTitle("连点器任务完成")
            .setContentText("共执行 ${cycleCount} 次循环")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        
        try {
            notificationManager.notify(COMPLETION_NOTIFICATION_ID, notification)
        } catch (e: Exception) {
            Log.e(TAG, "Error sending completion notification", e)
        }
    }
    
    /**
     * 创建完成通知渠道
     */
    internal fun createCompletionNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                COMPLETION_CHANNEL_ID,
                "任务完成通知",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "连点器任务完成时的通知"
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }
    
    /**
     * 创建悬浮窗
     */
    @SuppressLint("ClickableViewAccessibility", "InflateParams")
    internal fun createFloatingWindow() {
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
    internal fun createMiniFloatingWindow() {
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
    internal fun hideMiniWindow() {
        try {
            windowManager.removeView(miniFloatView)
        } catch (e: Exception) {
            Log.w(TAG, "Mini view may already be removed", e)
        }
        isMiniHidden = true
    }
    
    /**
     * 如果最小化悬浮窗被隐藏则重新显示
     */
    fun showMiniWindowIfHidden() {
        if (isMiniHidden) {
            miniLayoutParams?.let { params ->
                params.x = 100  // 默认靠左位置
                try {
                    windowManager.addView(miniFloatView, params)
                    isMiniHidden = false
                } catch (e: Exception) {
                    Log.e(TAG, "Error showing mini window", e)
                }
            }
        }
    }
    
    /**
     * 最小化悬浮窗
     */
    internal fun minimizeWindow() {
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
                    Log.w(TAG, "Mini view may already be added", e)
                }
            }
            // 隐藏主悬浮窗
            floatingView.visibility = View.GONE
            isMinimized = true
        } catch (e: Exception) {
            Log.e(TAG, "Error minimizing window", e)
        }
    }
    
    /**
     * 恢复悬浮窗
     */
    internal fun restoreWindow() {
        try {
            // 如果最小化悬浮窗被隐藏到边缘，先重新显示
            if (isMiniHidden) {
                showMiniWindowIfHidden()
            }
            // 移除迷你悬浮窗
            try {
                windowManager.removeView(miniFloatView)
            } catch (e: Exception) {
                Log.w(TAG, "Mini view may already be removed", e)
            }
            // 显示主悬浮窗
            floatingView.visibility = View.VISIBLE
            isMinimized = false
        } catch (e: Exception) {
            Log.e(TAG, "Error restoring window", e)
        }
    }
    
    /**
     * 切换开始/暂停
     */
    fun toggleStartPause() {
        if (isRunning) {
            togglePause()
        } else {
            startClicking()
        }
    }
    
    /**
     * 开始连点
     */
    fun startClicking() {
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
        onStateChanged?.invoke(State.RUNNING)
        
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
    internal fun updateProgressDisplay() {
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
    internal fun showClickFeedback(x: Float, y: Float) {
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
                    Log.e(TAG, "Error adding click feedback view", e)
                }
            }
            
            clickFeedbackView?.showAt(x.toInt(), y.toInt())
        }
    }
    
    /**
     * 隐藏点击反馈
     */
    internal fun hideClickFeedback() {
        handler.post {
            clickFeedbackView?.let {
                try {
                    windowManager.removeView(it)
                } catch (e: Exception) {
                    Log.e(TAG, "Error removing click feedback", e)
                }
            }
            clickFeedbackView = null
        }
    }
    
    /**
     * 连点循环
     */
    internal fun runClickingLoop() {
        val service = AutoClickAccessibilityService.instance
        if (service == null) {
            Log.e(TAG, "AccessibilityService not available")
            handler.post {
                Toast.makeText(this@FloatingWindowService, "无障碍服务未启动", Toast.LENGTH_SHORT).show()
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
                    Log.d(TAG, "Micro pause for $pauseDuration ms at $totalClicks total clicks")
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
    fun togglePause() {
        isPaused = !isPaused
        updateButtonStates()
        onStateChanged?.invoke(if (isPaused) State.PAUSED else State.RUNNING)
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
    fun stop() {
        stopClicking()
        Toast.makeText(this, getString(R.string.btn_stop), Toast.LENGTH_SHORT).show()
    }
    
    /**
     * 停止连点
     */
    internal fun stopClicking() {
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
        onStateChanged?.invoke(State.IDLE)
    }
    
    /**
     * 获取当前状态
     */
    fun getState(): State {
        return when {
            isRecording -> State.RECORDING
            isRunning && isPaused -> State.PAUSED
            isRunning -> State.RUNNING
            else -> State.IDLE
        }
    }
    
    /**
     * 获取录制的点位
     */
    fun getRecordedPoints(): List<ClickPoint> = recordedPoints.toList()
    
    /**
     * 更新按钮状态
     */
    internal fun updateButtonStates() {
        if (!::floatingView.isInitialized) return
        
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
    internal fun temporarilyHideOverlayForPlayback(x: Float, y: Float, type: OperationType, duration: Long, endX: Float, endY: Float) {
        val overlay = recordingOverlay ?: return
        val params = overlayParams ?: return
        
        // 1. 先从WindowManager移除覆盖层
        try {
            windowManager.removeView(overlay)
        } catch (e: Exception) {
            Log.e(TAG, "Error removing overlay for playback", e)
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
                        Log.e(TAG, "Error re-adding overlay after playback", e)
                    }
                }
            }, restoreDelay)
        }, 50L)
    }
    
    /**
     * 让录制覆盖层暂时不可触摸（手势穿透到下层）
     * 用于回放时避免覆盖层捕获模拟的触摸事件
     */
    internal fun makeOverlayNotTouchable() {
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
                Log.e(TAG, "Error making overlay not touchable", e)
            }
        }
    }
    
    /**
     * 恢复录制覆盖层为可触摸
     */
    internal fun makeOverlayTouchable() {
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
                Log.e(TAG, "Error making overlay touchable", e)
            }
        }
    }
            
    /**
     * 刷新设置
     */
    fun refreshSettings() {
        settings = settingsManager.getSettings()
    }
    
    /**
     * 加载方案
     */
    fun loadScheme(scheme: ClickScheme) {
        recordedPoints.clear()
        recordedPoints.addAll(scheme.points)
        onPointsChanged?.invoke(recordedPoints.size)
        syncOverlayPoints()
        Toast.makeText(this, "已加载方案: ${scheme.name}", Toast.LENGTH_SHORT).show()
    }
    
    /**
     * 打开设置页面
     */
    internal fun openSettings() {
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra("open_settings", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
    }
    
    companion object {
        internal const val TAG = "FloatingWindowService"
        private const val CHANNEL_ID = "autoclicker_channel"
        private const val COMPLETION_CHANNEL_ID = "completion_channel"
        private const val NOTIFICATION_ID = 1
        private const val COMPLETION_NOTIFICATION_ID = 2
        
        /**
         * 启动服务
         */
        fun start(context: Context) {
            val intent = Intent(context, FloatingWindowService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
    
    /**
     * 显示调整确认按钮
     */
    internal var adjustConfirmView: View? = null
    internal var adjustConfirmParams: WindowManager.LayoutParams? = null
}

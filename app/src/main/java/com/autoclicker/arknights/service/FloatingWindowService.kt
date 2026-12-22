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

    /** 点击时临时移除覆盖层的标记（MIUI 上 FLAG_NOT_TOUCHABLE 不可靠） */
    internal var floatRemovedForTap = false
    internal var barRemovedForTap = false
    
    /** 当前阶段名，用于单行状态栏拼接 */
    internal var currentStageText: String? = null
    
    /** 供扩展函数判断悬浮窗是否已创建（扩展里访问不到 lateinit 的后端字段） */
    internal fun isFloatingViewReady(): Boolean = this::floatingView.isInitialized
    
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
    internal var fullDailyBar: View? = null  // 完整日常悬浮条（未启动时带「启动」）
    internal var fullDailyBarParams: WindowManager.LayoutParams? = null
    internal var fullDailyRunUsesBar = false  // 当前这轮完整日常是不是从这个悬浮条启动的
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
        instance = this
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
        if (instance === this) instance = null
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
        /** 供积木工坊试跑时获取当前服务实例（v3.61） */
        @Volatile
        var instance: FloatingWindowService? = null
            private set

        internal const val TAG = "FloatingWindowService"
        internal const val CHANNEL_ID = "autoclicker_channel"
        internal const val COMPLETION_CHANNEL_ID = "completion_channel"
        internal const val NOTIFICATION_ID = 1
        internal const val COMPLETION_NOTIFICATION_ID = 2
        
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

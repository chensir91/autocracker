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
 * 测试模块相关：模块选择面板、测试状态栏、测试点击标记，以及模块执行入口。
 * 从 FloatingWindowService 拆出，通过扩展函数访问服务内部状态。
 */

/**
 * 所有点位红点覆盖层
 * 全屏透明View，在所有有坐标的点位中心画小红点
 */

/**
 * 点位调整标记视图
 * 显示可拖动的红点标记
 */
// 测试模块功能
// ============================================================================

/**
 * 显示测试模块选择面板
 * 居中显示，宽度约300dp，可拖动
 */
@SuppressLint("InflateParams")
internal fun FloatingWindowService.showTestModulePanel() {
    if (testModulePanel != null) return
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    // 创建面板容器
    val panelContainer = DraggableFrameLayout(this).apply {
        setBackgroundColor(android.graphics.Color.argb(240, 50, 50, 50))
        setPadding(16, 16, 16, 16)
    }
    
    // 创建内容布局
    val contentLayout = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
    }
    
    // 标题栏
    val titleBar = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, 12)
    }
    
    val titleText = android.widget.TextView(this).apply {
        text = "选择测试模块"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 18f
        layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    
    val closeBtn = android.widget.TextView(this).apply {
        text = "✕"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 20f
        setPadding(16, 8, 8, 8)
    }
    closeBtn.setOnClickListener { hideTestModulePanel() }
    
    titleBar.addView(titleText)
    titleBar.addView(closeBtn)
    contentLayout.addView(titleBar)
    
    // 模块按钮列表
    val modules = listOf(
        "进游戏" to DailyRoutine.TestModule.ENTER_GAME,
        "关弹窗" to DailyRoutine.TestModule.CLEAR_POPUPS,
        "清基建" to DailyRoutine.TestModule.BASE_COLLECT,
        "好友线索交流" to DailyRoutine.TestModule.FRIEND_VISIT,
        "公招" to DailyRoutine.TestModule.RECRUIT,
        "信用商店" to DailyRoutine.TestModule.CREDIT_SHOP,
        "刷1-7" to DailyRoutine.TestModule.BATTLE_1_7,
        "清任务" to DailyRoutine.TestModule.MISSION
    )
    
    for ((name, module) in modules) {
        val btn = android.widget.TextView(this).apply {
            text = name
            setTextColor(android.graphics.Color.WHITE)
            textSize = 16f
            setPadding(16, 14, 16, 14)
            setBackgroundColor(android.graphics.Color.argb(180, 76, 175, 80))
            gravity = android.view.Gravity.CENTER
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 8
            }
        }
        btn.setOnClickListener {
            hideTestModulePanel()
            startTestModule(module)
        }
        contentLayout.addView(btn)
    }
    
    panelContainer.addView(contentLayout)
    
    // 设置拖动支持
    panelContainer.onDrag = { dx, dy ->
        testModulePanelParams?.let { params ->
            params.x += dx.toInt()
            params.y += dy.toInt()
            windowManager.updateViewLayout(panelContainer, params)
        }
    }
    
    // 计算位置（居中）
    val displayMetrics = resources.displayMetrics
    val panelWidth = (300 * displayMetrics.density).toInt()
    val panelHeight = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    val screenWidth = displayMetrics.widthPixels
    val screenHeight = displayMetrics.heightPixels
    
    testModulePanelParams = WindowManager.LayoutParams(
        panelWidth,
        panelHeight,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.CENTER
        x = 0
        y = -screenHeight / 4  // 稍微偏上
    }
    
    try {
        windowManager.addView(panelContainer, testModulePanelParams)
        testModulePanel = panelContainer
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing test module panel", e)
    }
}


/**
 * 隐藏测试模块选择面板
 */
internal fun FloatingWindowService.hideTestModulePanel() {
    testModulePanel?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {
            Log.w(FloatingWindowService.TAG, "Error removing test module panel", e)
        }
    }
    testModulePanel = null
    testModulePanelParams = null
}


/**
 * 启动测试模块
 */
internal fun FloatingWindowService.startTestModule(module: DailyRoutine.TestModule) {
    val service = AutoClickAccessibilityService.instance
    if (service == null) {
        Toast.makeText(this, "无障碍服务未启动", Toast.LENGTH_SHORT).show()
        return
    }
    
    isTestRunning = true
    
    // 获取屏幕尺寸
    val displayMetrics = resources.displayMetrics
    val screenWidth = displayMetrics.widthPixels
    val screenHeight = displayMetrics.heightPixels
    
    // 创建DailyRoutine实例
    dailyRoutine = DailyRoutine(service, screenWidth, screenHeight)

    // v3.22: 显示版本号 + 错误Toast带版本前缀
    val versionName = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "未知"
    } catch (e: Exception) { "未知" }
    Toast.makeText(this, "丛雨工具箱 v$versionName 启动", Toast.LENGTH_SHORT).show()
    dailyRoutine?.onError = { msg ->
        Toast.makeText(this, "[v$versionName] $msg", Toast.LENGTH_LONG).show()
    }
    
    // 设置回调
    dailyRoutine?.onAction = { action ->
        handler.post {
            when (action) {
                is DailyRoutine.TestAction.Click -> {
                    // 更新状态栏显示
                    updateTestStatusBar(action.x, action.y, null)
                    // 显示红色点击标记
                    showTestClickMarker(action.x, action.y)
                }
                is DailyRoutine.TestAction.Wait -> {
                    updateTestStatusBar(null, null, "等待 ${action.seconds}秒")
                }
                is DailyRoutine.TestAction.Recognize -> {
                    updateTestStatusBar(null, null, "识别: ${action.stateName}")
                }
                is DailyRoutine.TestAction.StateChanged -> {
                    updateTestStatusBar(null, null, null, action.state.name)
                }
                is DailyRoutine.TestAction.ModuleDone -> {
                    Toast.makeText(this, "模块完成: ${action.module}", Toast.LENGTH_SHORT).show()
                    hideTestStatusBar()
                    hideTestClickMarker()
                    isTestRunning = false
                    dailyRoutine = null
                }
                is DailyRoutine.TestAction.Error -> {
                    Toast.makeText(this, "错误: ${action.msg}", Toast.LENGTH_LONG).show()
                    hideTestStatusBar()
                    hideTestClickMarker()
                    isTestRunning = false
                    dailyRoutine = null
                }
            }
        }
    }
    
    dailyRoutine?.onDone = {
        handler.post {
            hideTestStatusBar()
            hideTestClickMarker()
            isTestRunning = false
            dailyRoutine = null
        }
    }
    
    // 显示测试状态栏
    showTestStatusBar(module.name)
    
    // 启动模块
    dailyRoutine?.startModule(module)
}


/**
 * 显示测试状态栏
 * 位置: 屏幕顶部
 * 内容: 左侧行为、中间状态、右侧"正在测试"+停止按钮
 */
@SuppressLint("InflateParams")
internal fun FloatingWindowService.showTestStatusBar(moduleName: String) {
    if (testStatusBar != null) return
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    val displayMetrics = resources.displayMetrics
    val screenWidth = displayMetrics.widthPixels
    
    // 创建状态栏布局
    val statusBar = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(android.graphics.Color.argb(200, 30, 30, 30))
        setPadding(16, 12, 16, 12)
    }
    
    // 左侧行为文字
    val actionText = android.widget.TextView(this).apply {
        id = android.R.id.text1
        text = "准备中..."
        setTextColor(android.graphics.Color.WHITE)
        textSize = 14f
        layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    
    // 中间状态文字
    val stateText = android.widget.TextView(this).apply {
        id = android.R.id.text2
        text = moduleName
        setTextColor(android.graphics.Color.argb(200, 200, 200, 200))
        textSize = 12f
        gravity = android.view.Gravity.CENTER
        layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    
    // 右侧"正在测试"+停止按钮
    val rightContainer = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        layoutParams = android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    
    val testingText = android.widget.TextView(this).apply {
        text = "正在测试"
        setTextColor(android.graphics.Color.argb(200, 200, 200, 200))
        textSize = 12f
    }
    
    val stopBtn = android.widget.TextView(this).apply {
        text = "■ 停止"
        setTextColor(android.graphics.Color.RED)
        textSize = 14f
        setPadding(16, 4, 8, 4)
        setBackgroundColor(android.graphics.Color.argb(100, 255, 100, 100))
    }
    stopBtn.setOnClickListener {
        dailyRoutine?.stop()
        hideTestStatusBar()
        hideTestClickMarker()
        isTestRunning = false
        dailyRoutine = null
    }
    
    rightContainer.addView(testingText)
    rightContainer.addView(stopBtn)
    
    statusBar.addView(actionText)
    statusBar.addView(stateText)
    statusBar.addView(rightContainer)
    
    testStatusBarParams = WindowManager.LayoutParams(
        screenWidth,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
    }
    
    try {
        windowManager.addView(statusBar, testStatusBarParams)
        testStatusBar = statusBar
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing test status bar", e)
    }
}


/**
 * 更新测试状态栏
 */
internal fun FloatingWindowService.updateTestStatusBar(
    clickX: Int?,
    clickY: Int?,
    actionText: String?,
    stateName: String? = null
) {
    testStatusBar?.let { bar ->
        val actionTv = bar.findViewById<TextView>(android.R.id.text1)
        val stateTv = bar.findViewById<TextView>(android.R.id.text2)
        
        when {
            clickX != null && clickY != null -> {
                actionTv?.text = "点击($clickX, $clickY)"
            }
            actionText != null -> {
                actionTv?.text = actionText
            }
        }
        
        if (stateName != null) {
            stateTv?.text = stateName
        }
    }
}


/**
 * 隐藏测试状态栏
 */
internal fun FloatingWindowService.hideTestStatusBar() {
    testStatusBar?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {
            Log.w(FloatingWindowService.TAG, "Error removing test status bar", e)
        }
    }
    testStatusBar = null
    testStatusBarParams = null
}


/**
 * 红色点击标记视图
 * 在点击位置显示红色圆圈
 */

/**
 * 显示红色点击标记
 */
@SuppressLint("InflateParams")
internal fun FloatingWindowService.showTestClickMarker(x: Int, y: Int) {
    // 每次点击都创建新的标记视图
    hideTestClickMarker()
    
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    
    val marker = TestClickMarkerView(this)
    
    testClickMarkerParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }
    
    try {
        windowManager.addView(marker, testClickMarkerParams)
        testClickMarker = marker
        marker.showAt(x, y, windowManager, testClickMarkerParams!!)
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing test click marker", e)
    }
}


/**
 * 隐藏红色点击标记
 */
internal fun FloatingWindowService.hideTestClickMarker() {
    testClickMarker?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {
            Log.w(FloatingWindowService.TAG, "Error removing test click marker", e)
        }
    }
    testClickMarker = null
    testClickMarkerParams = null
}

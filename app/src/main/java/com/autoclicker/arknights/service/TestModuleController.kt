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
import com.autoclicker.arknights.util.ScreenUtils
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
    
    // 一键日常：跑完整状态机流程（不是单模块测试）
    val fullDailyBtn = android.widget.TextView(this).apply {
        text = "▶ 一键日常（完整流程）"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 16f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(16, 16, 16, 16)
        setBackgroundColor(android.graphics.Color.argb(220, 33, 150, 243))
        gravity = android.view.Gravity.CENTER
        layoutParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = 8
            bottomMargin = 4
        }
    }
    fullDailyBtn.setOnClickListener {
        hideTestModulePanel()
        startFullDaily()
    }
    contentLayout.addView(fullDailyBtn)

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
    val routine = setupDailyRoutine(module.name) ?: return
    showTestStatusBar(module.name)
    routine.startModule(module)
}


/**
 * 一键日常：从「等待开始界面」一路跑到「任务领取完成」
 * 这是 DailyRoutine 的完整状态机流程，不是单模块测试
 */
internal fun FloatingWindowService.startFullDaily() {
    if (isTestRunning) {
        Toast.makeText(this, "已有流程在跑，请先停止", Toast.LENGTH_SHORT).show()
        return
    }
    val routine = setupDailyRoutine("完整日常") ?: return
    showTestStatusBar("完整日常")
    Toast.makeText(this, "开始执行完整日常", Toast.LENGTH_SHORT).show()
    routine.start()
}


/**
 * 创建 DailyRoutine 并绑定回调，供单模块测试与一键日常共用
 * @return 创建成功的实例，失败返回 null（已弹 Toast）
 */
private fun FloatingWindowService.setupDailyRoutine(label: String): DailyRoutine? {
    val service = AutoClickAccessibilityService.instance
    if (service == null) {
        Toast.makeText(this, "无障碍服务未启动", Toast.LENGTH_SHORT).show()
        return null
    }

    isTestRunning = true

    // 用真实物理分辨率（displayMetrics 会被系统显示缩放影响）
    val (screenWidth, screenHeight) = ScreenUtils.realSize(this)

    val routine = DailyRoutine(service, screenWidth, screenHeight)
    dailyRoutine = routine

    val versionName = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "未知"
    } catch (e: Exception) { "未知" }
    Toast.makeText(this, "丛雨工具箱 v$versionName · $label", Toast.LENGTH_SHORT).show()

    routine.onError = { msg ->
        Toast.makeText(this, "[v$versionName] $msg", Toast.LENGTH_LONG).show()
    }

    // 截图时把覆盖层藏起来（否则会挡住顶部的 X 按钮等），点击时按落点临时移除
    routine.onBeforeCapture = {
        setOverlaysVisible(false)
        try { Thread.sleep(60) } catch (_: InterruptedException) {}
    }
    routine.onAfterCapture = { setOverlaysVisible(true) }
    routine.onBeforeTap = { x, y -> hideOverlaysForTap(x, y) }
    routine.onAfterTap = { _, _ -> restoreOverlaysAfterTap() }

    // 把日志直接显示在状态栏第一行，随时能看到"这一步在干嘛"
    routine.onLog = { msg ->
        handler.post { updateTestStatusBar(null, null, msg) }
    }

    routine.onAction = { action ->
        handler.post {
            when (action) {
                is DailyRoutine.TestAction.Click -> {
                    updateTestStatusBar(action.x, action.y, null)
                    showTestClickMarker(action.x, action.y)
                }
                is DailyRoutine.TestAction.Wait -> {
                    updateTestStatusBar(null, null, "等待 ${action.seconds}秒")
                }
                is DailyRoutine.TestAction.Recognize -> {
                    updateTestStatusBar(null, null, "识别: ${action.stateName}")
                }
                is DailyRoutine.TestAction.StateChanged -> {
                    updateTestStatusBar(null, null, null, stateLabel(action.state))
                }
                is DailyRoutine.TestAction.ModuleDone -> {
                    Toast.makeText(this, "模块完成: ${action.module}", Toast.LENGTH_SHORT).show()
                    finishDailyRun("✅ 模块完成：${action.module}")
                }
                is DailyRoutine.TestAction.Error -> {
                    Toast.makeText(this, "错误: ${action.msg}", Toast.LENGTH_LONG).show()
                    finishDailyRun("❌ ${action.msg}")
                }
            }
        }
    }

    routine.onDone = {
        handler.post {
            Toast.makeText(this, "✅ 完整日常已完成", Toast.LENGTH_LONG).show()
            finishDailyRun("✅ 完整日常已完成")
        }
    }

    return routine
}


/**
 * 收尾：先把结果显示在状态栏上停 2.5 秒，再隐藏
 * （之前是立刻隐藏，出错时用户根本看不清发生了什么）
 */
private fun FloatingWindowService.finishDailyRun(finalText: String = "已结束") {
    updateTestStatusBar(null, null, finalText)
    isTestRunning = false
    forceRestoreOverlays()
    updateButtonStates()
    dailyRoutine = null
    handler.postDelayed({
        hideTestStatusBar()
        hideTestClickMarker()
    }, 2500)
}


/** 状态机状态 → 中文显示 */
private fun stateLabel(state: DailyRoutine.DailyState): String = when (state) {
    DailyRoutine.DailyState.WAIT_START -> "等待开始界面"
    DailyRoutine.DailyState.WAIT_WAKE -> "开始唤醒"
    DailyRoutine.DailyState.CLEAR_POPUPS -> "清理弹窗"
    DailyRoutine.DailyState.BASE_COLLECT -> "基建收取"
    DailyRoutine.DailyState.CLUE_EXCHANGE -> "线索交流"
    DailyRoutine.DailyState.FRIEND_VISIT -> "好友访问"
    DailyRoutine.DailyState.RECRUIT -> "公开招募"
    DailyRoutine.DailyState.CREDIT_SHOP -> "信用商店"
    DailyRoutine.DailyState.BATTLE_1_7 -> "刷1-7"
    DailyRoutine.DailyState.MISSION -> "领取任务"
    DailyRoutine.DailyState.DONE -> "已完成"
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
    
    val screenWidth = ScreenUtils.realSize(this).first
    
    // 单行紧凑状态栏：高度约 40px，尽量减少对游戏画面的遮挡
    val statusBar = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(android.graphics.Color.argb(160, 20, 20, 20))
        setPadding(12, 8, 12, 8)
    }
    
    val textView = android.widget.TextView(this).apply {
        id = android.R.id.text1
        text = moduleName
        setTextColor(android.graphics.Color.WHITE)
        textSize = 13f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    statusBar.addView(textView, android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    ))
    
    testStatusBarParams = WindowManager.LayoutParams(
        screenWidth,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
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
    if (stateName != null) currentStageText = stateName
    
    testStatusBar?.let { bar ->
        val tv = bar.findViewById<android.widget.TextView>(android.R.id.text1) ?: return@let
        val action = when {
            clickX != null && clickY != null -> "点击($clickX, $clickY)"
            actionText != null -> actionText
            else -> null
        }
        val stage = currentStageText
        tv.text = when {
            action != null && stage != null -> "【$stage】$action"
            action != null -> action
            stage != null -> stage
            else -> tv.text
        }
    }
}


/**
 * 截图/点击时控制覆盖层可见性
 *
 * MIUI 上 FLAG_NOT_TOUCHABLE 不可靠，覆盖层会拦截派发的手势；
 * 截图时覆盖层也会污染画面（挡住顶部 X 按钮等）。
 */
internal fun FloatingWindowService.setOverlaysVisible(visible: Boolean) {
    val alpha = if (visible) 1f else 0f
    try {
        if (isFloatingViewReady() && !floatRemovedForTap) {
            layoutParams.alpha = alpha
            windowManager.updateViewLayout(floatingView, layoutParams)
        }
    } catch (_: Exception) {}
    try {
        val bar = testStatusBar
        val params = testStatusBarParams
        if (bar != null && params != null && !barRemovedForTap) {
            params.alpha = alpha
            windowManager.updateViewLayout(bar, params)
        }
    } catch (_: Exception) {}
}


/** 在主线程执行并等待完成，超时继续（避免卡死） */
private fun FloatingWindowService.runOnMainSync(timeoutMs: Long = 300, block: () -> Unit) {
    val latch = java.util.concurrent.CountDownLatch(1)
    handler.post {
        try { block() } catch (_: Exception) {} finally { latch.countDown() }
    }
    try {
        latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {}
}


/**
 * 点击前：落点若被状态栏/悬浮窗盖住，就临时移除该窗口
 * （MIUI 上只有移除窗口，手势才能真正落到游戏上）
 */
internal fun FloatingWindowService.hideOverlaysForTap(x: Int, y: Int) {
    var removed = false
    runOnMainSync {
        val loc = IntArray(2)
        
        testStatusBar?.let { bar ->
            bar.getLocationOnScreen(loc)
            if (x >= loc[0] - 20 && x <= loc[0] + bar.width + 20 &&
                y >= loc[1] - 20 && y <= loc[1] + bar.height + 20) {
                try {
                    windowManager.removeView(bar)
                    barRemovedForTap = true
                    removed = true
                    Log.d(FloatingWindowService.TAG, "点击前移除状态栏 ($x,$y)")
                } catch (_: Exception) {}
            }
        }
        
        if (isFloatingViewReady()) {
            floatingView.getLocationOnScreen(loc)
            if (x >= loc[0] - 20 && x <= loc[0] + floatingView.width + 20 &&
                y >= loc[1] - 20 && y <= loc[1] + floatingView.height + 20) {
                try {
                    windowManager.removeView(floatingView)
                    floatRemovedForTap = true
                    removed = true
                    Log.d(FloatingWindowService.TAG, "点击前移除悬浮窗 ($x,$y)")
                } catch (_: Exception) {}
            }
        }
    }
    if (removed) {
        try { Thread.sleep(80) } catch (_: InterruptedException) {}
    }
}


/** 点击后：把临时移除的窗口加回来 */
internal fun FloatingWindowService.restoreOverlaysAfterTap() {
    if (!floatRemovedForTap && !barRemovedForTap) return
    try { Thread.sleep(120) } catch (_: InterruptedException) {}
    forceRestoreOverlays()
}


/** 收尾/停止时强制恢复被移除的覆盖层 */
internal fun FloatingWindowService.forceRestoreOverlays() {
    runOnMainSync {
        if (floatRemovedForTap) {
            try { windowManager.addView(floatingView, layoutParams) } catch (_: Exception) {}
            floatRemovedForTap = false
        }
        if (barRemovedForTap) {
            val bar = testStatusBar
            val params = testStatusBarParams
            if (bar != null && params != null) {
                try { windowManager.addView(bar, params) } catch (_: Exception) {}
            }
            barRemovedForTap = false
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

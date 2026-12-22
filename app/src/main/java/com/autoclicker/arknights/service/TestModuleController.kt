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
    
    // 创建内容布局（放进 ScrollView，横屏时高度不够可以滚动）
    val contentLayout = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        layoutParams = android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
        )
    }

    // 根布局：标题栏固定在上面（作为拖动把手），下面是可滚动的模块列表
    val rootLayout = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
    }
    val scrollView = android.widget.ScrollView(this).apply {
        layoutParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
            android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
        )
        addView(contentLayout)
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
    rootLayout.addView(titleBar)
    rootLayout.addView(scrollView)
    
    // 模块按钮列表
    val modules = listOf(
        "进游戏" to DailyRoutine.TestModule.ENTER_GAME,
        "关弹窗" to DailyRoutine.TestModule.CLEAR_POPUPS,
        "清基建" to DailyRoutine.TestModule.BASE_COLLECT,
        "线索收集" to DailyRoutine.TestModule.CLUE_COLLECT,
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
    
    panelContainer.addView(rootLayout, android.widget.FrameLayout.LayoutParams(
        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
        android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
    ))
    // v3.58: 只有从标题栏按下才能拖动，内容区留给 ScrollView 滚动
    panelContainer.dragHandle = titleBar
    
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
    
    val isLandscape = displayMetrics.widthPixels > displayMetrics.heightPixels
    testModulePanelParams = WindowManager.LayoutParams(
        panelWidth,
        panelHeight,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.CENTER
        x = 0
        // v3.58: 横屏面板会占满可用高度，不再上移，避免标题被顶出屏幕
        y = if (isLandscape) 0 else -screenHeight / 4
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
    if (isTestRunning) {
        Toast.makeText(this, "已有流程在跑，请先停止", Toast.LENGTH_SHORT).show()
        return
    }
    // 空闲的完整日常悬浮条先收起来，避免两条框叠着
    if (fullDailyBar != null) hideFullDailyBar()
    val routine = setupDailyRoutine(module.name) ?: return
    fullDailyRunUsesBar = false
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
    if (fullDailyBar != null) hideFullDailyBar()
    val routine = setupDailyRoutine("完整日常") ?: return
    fullDailyRunUsesBar = false
    showTestStatusBar("完整日常")
    Toast.makeText(this, "开始执行完整日常", Toast.LENGTH_SHORT).show()
    routine.start()
}

/**
 * 显示「完整日常」悬浮条（未启动状态）。
 * 点「启动」开始完整日常，按钮变「停止」；点「隐藏」移除这条框，流程继续。
 */
@SuppressLint("InflateParams")
internal fun FloatingWindowService.showFullDailyBar() {
    if (fullDailyBar != null) return
    if (isTestRunning) {
        Toast.makeText(this, "已有流程在跑，请先停止", Toast.LENGTH_SHORT).show()
        return
    }
    val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }
    val screenWidth = ScreenUtils.realSize(this).first
    val screenHeight = ScreenUtils.realSize(this).second

    val bar = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setBackgroundColor(android.graphics.Color.argb(200, 25, 25, 25))
        setPadding(16, 8, 16, 8)
    }
    val actionText = android.widget.TextView(this).apply {
        id = android.R.id.text1
        text = "完整日常"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 14f
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    bar.addView(actionText, android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    ))

    val bottomRow = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        setPadding(0, 4, 0, 0)
    }
    val stateText = android.widget.TextView(this).apply {
        id = android.R.id.text2
        text = "请在明日方舟进入界面启动"
        setTextColor(android.graphics.Color.argb(220, 120, 220, 120))
        textSize = 12f
        layoutParams = android.widget.LinearLayout.LayoutParams(
            0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        )
    }
    val mainBtn = android.widget.TextView(this).apply {
        id = android.R.id.button1
        text = "■ 启动"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 13f
        setPadding(24, 6, 24, 6)
        setBackgroundColor(android.graphics.Color.argb(230, 60, 160, 80))
    }
    mainBtn.setOnClickListener {
        if (isTestRunning) stop() else startFullDailyFromBar()
    }
    val hideBtn = android.widget.TextView(this).apply {
        text = "隐藏"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 13f
        setPadding(18, 6, 18, 6)
        setBackgroundColor(android.graphics.Color.argb(230, 95, 95, 95))
    }
    hideBtn.setOnClickListener { hideFullDailyBar() }

    bottomRow.addView(stateText)
    bottomRow.addView(mainBtn)
    bottomRow.addView(hideBtn, android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { leftMargin = (10 * resources.displayMetrics.density).toInt() })
    bar.addView(bottomRow)

    val barWidth = (screenWidth * 0.62f).toInt()
    val params = WindowManager.LayoutParams(
        barWidth,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
    }

    // 拖动：按住框体空白处移动，限制在屏幕内
    var downRawX = 0f
    var downRawY = 0f
    var startX = 0
    var startY = 0
    bar.setOnTouchListener { _, event ->
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y
                true
            }
            MotionEvent.ACTION_MOVE -> {
                val maxX = (screenWidth - barWidth).coerceAtLeast(0)
                val maxY = (screenHeight - bar.height).coerceAtLeast(0)
                params.x = (startX + (event.rawX - downRawX).toInt()).coerceIn(0, maxX)
                params.y = (startY + (event.rawY - downRawY).toInt()).coerceIn(0, maxY)
                try {
                    windowManager.updateViewLayout(bar, params)
                } catch (_: Exception) {}
                true
            }
            else -> false
        }
    }

    try {
        windowManager.addView(bar, params)
        fullDailyBar = bar
        fullDailyBarParams = params
    } catch (e: Exception) {
        Log.e(FloatingWindowService.TAG, "Error showing full daily bar", e)
    }
}

/** 完整日常悬浮条上的「启动」：开始完整日常并把按钮变「停止」 */
private fun FloatingWindowService.startFullDailyFromBar() {
    if (isTestRunning) return
    val routine = setupDailyRoutine("完整日常") ?: return
    fullDailyRunUsesBar = true
    setFullDailyBarRunning(true)
    Toast.makeText(this, "开始执行完整日常", Toast.LENGTH_SHORT).show()
    routine.start()
}

/** 切换悬浮条按钮显示：false=启动(绿) / true=停止(红) */
internal fun FloatingWindowService.setFullDailyBarRunning(running: Boolean) {
    val btn = fullDailyBar?.findViewById<android.widget.TextView>(android.R.id.button1) ?: return
    if (running) {
        btn.text = "■ 停止"
        btn.setBackgroundColor(android.graphics.Color.argb(230, 200, 50, 50))
    } else {
        btn.text = "■ 启动"
        btn.setBackgroundColor(android.graphics.Color.argb(230, 60, 160, 80))
    }
}

/** 一轮完整日常结束后，悬浮条回到未启动状态（框还在就重置，隐藏了就不管） */
internal fun FloatingWindowService.resetFullDailyBarToIdle() {
    val bar = fullDailyBar ?: return
    bar.findViewById<android.widget.TextView>(android.R.id.text1)?.text = "完整日常"
    bar.findViewById<android.widget.TextView>(android.R.id.text2)?.text = "请在明日方舟进入界面启动"
    setFullDailyBarRunning(false)
}

/** 隐藏完整日常悬浮条（只移除这条框，不停止流程） */
internal fun FloatingWindowService.hideFullDailyBar() {
    fullDailyBar?.let {
        try {
            windowManager.removeView(it)
        } catch (e: Exception) {
            Log.w(FloatingWindowService.TAG, "Error removing full daily bar", e)
        }
    }
    fullDailyBar = null
    fullDailyBarParams = null
}


/**
 * 创建 DailyRoutine 并绑定回调，供单模块测试与一键日常共用
 * @return 创建成功的实例，失败返回 null（已弹 Toast）
 */
internal fun FloatingWindowService.setupDailyRoutine(label: String): DailyRoutine? {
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
    updateButtonStates()
    dailyRoutine = null
    handler.postDelayed({
        if (fullDailyRunUsesBar) {
            fullDailyRunUsesBar = false
            resetFullDailyBarToIdle()
        } else {
            hideTestStatusBar()
        }
        hideTestClickMarker()
    }, 2500)
}


/** 状态机状态 → 中文显示 */
private fun stateLabel(state: DailyRoutine.DailyState): String = when (state) {
    DailyRoutine.DailyState.WAIT_START -> "等待开始界面"
    DailyRoutine.DailyState.WAIT_WAKE -> "开始唤醒"
    DailyRoutine.DailyState.CLEAR_POPUPS -> "清理弹窗"
    DailyRoutine.DailyState.BASE_COLLECT -> "基建收取"
    DailyRoutine.DailyState.CLUE_COLLECT -> "线索收集"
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
    
    // 两行布局：第一行动作，第二行阶段 + 停止按钮；整条框可拖动
    val statusBar = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.VERTICAL
        setBackgroundColor(android.graphics.Color.argb(200, 25, 25, 25))
        setPadding(16, 8, 16, 8)
    }
    
    val actionText = android.widget.TextView(this).apply {
        id = android.R.id.text1
        text = "准备中…"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 14f
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    statusBar.addView(actionText, android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    ))
    
    val bottomRow = android.widget.LinearLayout(this).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        setPadding(0, 4, 0, 0)
    }
    
    val stateText = android.widget.TextView(this).apply {
        id = android.R.id.text2
        text = moduleName
        setTextColor(android.graphics.Color.argb(220, 120, 220, 120))
        textSize = 12f
        layoutParams = android.widget.LinearLayout.LayoutParams(
            0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
        )
    }
    
    val stopBtn = android.widget.TextView(this).apply {
        text = "■ 停止"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 13f
        setPadding(24, 6, 24, 6)
        setBackgroundColor(android.graphics.Color.argb(230, 200, 50, 50))
    }
    stopBtn.setOnClickListener {
        stop()   // 内部会停掉 DailyRoutine 并清理，见 ClickEngine
    }

    // v3.60: 隐藏按钮 —— 只移除这条框，流程继续跑（停止用主悬浮窗/主界面）
    val hideBtn = android.widget.TextView(this).apply {
        text = "隐藏"
        setTextColor(android.graphics.Color.WHITE)
        textSize = 13f
        setPadding(18, 6, 18, 6)
        setBackgroundColor(android.graphics.Color.argb(230, 95, 95, 95))
    }
    hideBtn.setOnClickListener { hideTestStatusBar() }
    
    bottomRow.addView(stateText)
    bottomRow.addView(stopBtn)
    bottomRow.addView(hideBtn, android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { leftMargin = (10 * resources.displayMetrics.density).toInt() })
    statusBar.addView(bottomRow)
    
    val screenHeight = ScreenUtils.realSize(this).second
    val barWidth = (screenWidth * 0.62f).toInt()
    
    val params = WindowManager.LayoutParams(
        barWidth,
        android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
        windowType,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = 0
        y = 0
    }
    testStatusBarParams = params
    
    // ---- 拖动：按住框体任意空白处即可移动 ----
    var downRawX = 0f
    var downRawY = 0f
    var startX = 0
    var startY = 0
    statusBar.setOnTouchListener { _, event ->
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y
                true
            }
            MotionEvent.ACTION_MOVE -> {
                // 限制在屏幕内，避免拖动后按钮被推出可视区域
                val maxX = (screenWidth - barWidth).coerceAtLeast(0)
                val maxY = (screenHeight - statusBar.height).coerceAtLeast(0)
                params.x = (startX + (event.rawX - downRawX).toInt()).coerceIn(0, maxX)
                params.y = (startY + (event.rawY - downRawY).toInt()).coerceIn(0, maxY)
                try {
                    windowManager.updateViewLayout(statusBar, params)
                } catch (_: Exception) {}
                true
            }
            else -> false
        }
    }
    
    try {
        windowManager.addView(statusBar, params)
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
    updateStatusBarTexts(testStatusBar, clickX, clickY, actionText, stateName)
    // 完整日常走的是自己的悬浮条，同一套回调也更新它
    updateStatusBarTexts(fullDailyBar, clickX, clickY, actionText, stateName)
}

private fun updateStatusBarTexts(
    bar: View?,
    clickX: Int?,
    clickY: Int?,
    actionText: String?,
    stateName: String?
) {
    bar?.let {
        val actionTv = bar.findViewById<android.widget.TextView>(android.R.id.text1)
        val stateTv = bar.findViewById<android.widget.TextView>(android.R.id.text2)

        when {
            clickX != null && clickY != null -> actionTv?.text = "点击($clickX, $clickY)"
            actionText != null -> actionTv?.text = actionText
        }
        if (stateName != null) stateTv?.text = stateName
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

package com.autoclicker.arknights.data

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.os.Build
import android.util.Log
import android.view.Display
import com.autoclicker.arknights.util.ClickUtils
import com.autoclicker.arknights.util.OcrHelper
import com.autoclicker.arknights.util.ScreenshotHelper

/**
 * 一键肝舟 v2 - 状态机日常 Runner
 *
 * 核心思路: 点击 → 截图 → 识色/OCR确认 → 下一步
 * 每个状态有: 验证条件(是否到了这个状态) + 操作(点哪里) + 下一状态
 *
 * v3.13 完整流程:
 * 进游戏 → 清弹窗 → 基建(铃铛→可收获→会客室) → 线索交流→好友 →
 * 好友访问 → 小房子→公开招募 → 公招 → 箭头→信用商店 →
 * 信用商店 → 箭头→终端 → 刷1-7循环 → 小房子→首页→任务 → 领任务 → 结束
 */
class DailyRoutine(
    private val service: AccessibilityService,
    screenWidth: Int,
    screenHeight: Int
) {
    // ⚠️ displayMetrics 可能返回竖屏分辨率，但游戏横屏运行
    // 首次截图时用bitmap实际尺寸+display rotation综合校准，确保百分比坐标准确
    @Volatile private var screenWidth: Int = screenWidth
    @Volatile private var screenHeight: Int = screenHeight
    @Volatile private var screenDimVerified: Boolean = false
    // 截图bitmap是否需要坐标变换（bitmap竖屏但屏幕横屏时）
    @Volatile private var bitmapNeedsTransform: Boolean = false
    companion object {
        private const val TAG = "DailyRoutine"
        private const val MAX_FRIEND_VISITS = 12
        private const val FRIEND_VISIT_TARGET = 11   // 每次固定访问 11 位
        private const val VISIT_LOAD_WAIT_MS = 5000L  // 点击后固定等 5s 让页面加载
        private const val MAX_RECRUIT_SLOTS = 4
        private const val MAX_CREDIT_BUYS = 6
        private const val MAX_POPUP_CLOSES = 10
        private const val BATTLE_WAIT_SEC = 70       // 战斗开始后等待秒数
        private const val BATTLE_CHECK_INTERVAL = 5000L  // 检查战斗结束的间隔(ms)
        private const val DEFAULT_BATTLE_COUNT = 1    // 默认刷1-7次数
    }
    
    // ============ 状态定义 ============
    
    enum class DailyState {
        WAIT_START,       // 等START黄字出现
        WAIT_WAKE,        // 等开始唤醒灰按钮出现
        CLEAR_POPUPS,     // 清活动弹窗（中间偏右上找X）
        BASE_COLLECT,     // 基建收取（铃铛→可收获→会客室）
        CLUE_EXCHANGE,    // 线索交流（简化版，最后点好友进访问）
        FRIEND_VISIT,     // 好友访问（访问下位循环→小房子→公开招募）
        RECRUIT,          // 公招（处理槽位→箭头回主界面→信用商店）
        CREDIT_SHOP,      // 信用商店（购买→箭头回主界面→终端）
        BATTLE_1_7,       // 刷1-7（终端→主题曲→黑暗时代下→1-7循环→小房子→首页）
        MISSION,          // 领任务（日常×2→周常×2→箭头返回）
        DONE              // 完成
    }
    
    // ============ 测试模块定义 ============
    
    enum class TestModule {
        ENTER_GAME,       // 进游戏
        CLEAR_POPUPS,     // 关弹窗
        BASE_COLLECT,     // 清基建
        CLUE_EXCHANGE,    // 线索交流(简化)
        FRIEND_VISIT,     // 好友访问
        RECRUIT,          // 公招
        CREDIT_SHOP,      // 信用商店
        BATTLE_1_7,       // 刷1-7
        MISSION           // 领任务
    }
    
    // ============ 测试动作回调 ============
    
    sealed class TestAction {
        data class Click(val x: Int, val y: Int) : TestAction()
        data class Wait(val seconds: Float) : TestAction()
        data class Recognize(val stateName: String) : TestAction()
        data class StateChanged(val state: DailyState) : TestAction()
        data class ModuleDone(val module: TestModule) : TestAction()
        data class Error(val msg: String) : TestAction()
    }
    
    // ============ 运行状态 ============
    
    @Volatile var isRunning = false
        private set
    @Volatile var isPaused = false
        private set
    @Volatile var currentState: DailyState = DailyState.WAIT_START
        private set
    
    /** 用户点了停止 — 所有阻塞点立刻抛出中断退出 */
    @Volatile private var cancelled = false
    
    /** 刷1-7次数（可外部设置） */
    @Volatile var battleCount: Int = DEFAULT_BATTLE_COUNT
    
    private var runnerThread: Thread? = null
    
    // 回调
    var onStateChanged: ((DailyState) -> Unit)? = null
    var onLog: ((String) -> Unit)? = null
    var onDone: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onAction: ((TestAction) -> Unit)? = null
    
    // ============ 工具方法 ============
    
    private fun Pct2Abs(coord: DeviceConfig.PctCoord): Pair<Int, Int> {
        return coord.toAbs(screenWidth, screenHeight)
    }
    
    private fun Pct2Abs(rect: DeviceConfig.PctRect): android.graphics.Rect {
        return rect.toAbs(screenWidth, screenHeight)
    }
    
    private fun screenshot(): Bitmap? {
        val bmp = ScreenshotHelper.captureScreen(service)
        if (bmp == null) {
            Log.w(TAG, "截图返回null，可能缺少截图权限")
            return null
        }
        // 首次截图：综合校准屏幕尺寸
        if (!screenDimVerified) {
            val bmpW = bmp.width
            val bmpH = bmp.height
            
            // 方法1: 用display.getRealSize获取真实屏幕尺寸（当前方向）
            var realW = 0
            var realH = 0
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val display = service.display
                    if (display != null) {
                        val point = Point()
                        display.getRealSize(point)
                        realW = point.x
                        realH = point.y
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "getRealSize失败: ${e.message}")
            }
            
            // 确定最终尺寸: 优先用getRealSize，否则用bitmap尺寸，确保宽>高(横屏游戏)
            val finalW: Int
            val finalH: Int
            if (realW > 0 && realH > 0) {
                // getRealSize成功，直接用（已经是当前方向的真实尺寸）
                finalW = realW
                finalH = realH
                Log.d(TAG, "📐 使用getRealSize: ${realW}×${realH}")
            } else {
                // fallback: 用bitmap尺寸，但确保宽>高（游戏横屏）
                finalW = maxOf(bmpW, bmpH)
                finalH = minOf(bmpW, bmpH)
                Log.d(TAG, "📐 使用bitmap尺寸(确保横屏): ${bmpW}×${bmpH} → ${finalW}×${finalH}")
            }
            
            // 检查bitmap是否需要坐标变换（bitmap竖屏但屏幕横屏）
            bitmapNeedsTransform = (bmpW < bmpH) && (finalW > finalH)
            
            if (finalW != screenWidth || finalH != screenHeight) {
                Log.w(TAG, "⚠️ 屏幕尺寸校准: displayMetrics(${screenWidth}×${screenHeight}) → 实际(${finalW}×${finalH})")
                log("📐 屏幕尺寸校准: ${screenWidth}×${screenHeight} → ${finalW}×${finalH}")
            }
            screenWidth = finalW
            screenHeight = finalH
            
            if (bitmapNeedsTransform) {
                Log.d(TAG, "⚠️ bitmap需要坐标变换(竖屏截图→横屏点击)")
                log("📐 检测到截图竖屏，点击坐标将自动变换")
            }
            
            Log.d(TAG, "✅ 最终屏幕尺寸: ${screenWidth}×${screenHeight}, bitmap: ${bmpW}×${bmpH}, 需变换: $bitmapNeedsTransform")
            screenDimVerified = true
        }
        return bmp
    }
    
    /** 将bitmap坐标转换为屏幕坐标（处理竖屏截图→横屏点击的情况） */
    private fun bmpToScreen(bmpX: Int, bmpY: Int, bmp: Bitmap): Pair<Int, Int> {
        if (!bitmapNeedsTransform) return bmpX to bmpY
        // bitmap竖屏(1080x2400) → 屏幕横屏(2400x1080)
        // 典型旋转90°(ROTATION_90): screen_x = bmp_y, screen_y = bmp_width - bmp_x
        val screenX = bmpY
        val screenY = bmp.width - bmpX
        return screenX to screenY
    }
    
    /** 将屏幕百分比搜索区域转换为bitmap搜索区域 */
    private fun screenToBmpRect(rect: DeviceConfig.PctRect, bmp: Bitmap): android.graphics.Rect {
        if (!bitmapNeedsTransform) return Pct2Abs(rect)
        // 屏幕横屏(2400x1080) → bitmap竖屏(1080x2400)
        // 逆变换: bmp_x = bmp_width - screen_y, bmp_y = screen_x
        val screenRect = Pct2Abs(rect)
        // 屏幕区域 (left,top,right,bottom) → bitmap区域
        val bmpLeft = bmp.width - screenRect.bottom
        val bmpTop = screenRect.left
        val bmpRight = bmp.width - screenRect.top
        val bmpBottom = screenRect.right
        return android.graphics.Rect(bmpLeft, bmpTop, bmpRight, bmpBottom)
    }
    
    private fun click(coord: DeviceConfig.PctCoord) {
        val (x, y) = Pct2Abs(coord)
        log("点击 (${coord.xPct}%, ${coord.yPct}%) → ($x, $y)")
        onAction?.invoke(TestAction.Click(x, y))
        ClickUtils.click(service, x.toFloat(), y.toFloat())
    }
    
    private fun clickAbs(x: Int, y: Int) {
        log("点击 ($x, $y)")
        onAction?.invoke(TestAction.Click(x, y))
        ClickUtils.click(service, x.toFloat(), y.toFloat())
    }
    
    private fun delay(ms: Long) {
        if (cancelled) throw InterruptedException("用户已停止")
        if (ms >= 1000) {
            onAction?.invoke(TestAction.Wait(ms / 1000f))
        }
        // 不再吞掉中断异常：停止时直接抛到外层收尾，避免"点了停止还在跑"
        Thread.sleep(ms)
    }
    
    private fun checkPaused() {
        while (isPaused && isRunning) {
            if (cancelled) throw InterruptedException("用户已停止")
            Thread.sleep(200)
        }
        if (cancelled) throw InterruptedException("用户已停止")
    }
    
    private fun checkColor(bmp: Bitmap, coord: DeviceConfig.PctCoord, rule: DeviceConfig.ColorRule): Boolean {
        val (x, y) = Pct2Abs(coord)
        return ScreenshotHelper.checkPixelRange(bmp, x, y, rule.checkR, rule.checkG, rule.checkB)
    }
    
    /** 区域搜索满足颜色规则的像素（返回第一个匹配，自动处理坐标变换） */
    private fun searchColor(bmp: Bitmap, rect: DeviceConfig.PctRect, rule: DeviceConfig.ColorRule): Pair<Int, Int>? {
        val absRect = screenToBmpRect(rect, bmp)
        val found = ScreenshotHelper.searchPixel(
            bmp, absRect.left, absRect.top, absRect.right, absRect.bottom,
            rule.checkR, rule.checkG, rule.checkB
        )
        return found?.let { bmpToScreen(it.first, it.second, bmp) }
    }
    
    /** 区域搜索满足颜色规则的像素质心（自动处理坐标变换） */
    private fun searchColorCentroid(bmp: Bitmap, rect: DeviceConfig.PctRect, rule: DeviceConfig.ColorRule): Pair<Int, Int>? {
        val absRect = screenToBmpRect(rect, bmp)
        val found = ScreenshotHelper.searchPixelCentroid(
            bmp, absRect.left, absRect.top, absRect.right, absRect.bottom,
            rule.checkR, rule.checkG, rule.checkB
        )
        return found?.let { bmpToScreen(it.first, it.second, bmp) }
    }
    
    /**
     * 区域搜索色块（密集匹配），而非散点
     * 解决：背景渐变中散点灰色像素导致质心偏移的问题
     * 原理：按钮/色块区域匹配像素密度高(>30%)，背景散点密度低(<10%)
     * 算法：先搜第一个匹配→检查局部密度→密度足够才返回质心
     */
    private fun searchColorDense(
        bmp: Bitmap,
        rect: DeviceConfig.PctRect,
        rule: DeviceConfig.ColorRule,
        minDensity: Float = 0.15f,
        localRadius: Int = 50,
        step: Int = 3,
        excludeArea: DeviceConfig.PctRect? = null  // v3.23: 排除区域(如源石/+号)
    ): Pair<Int, Int>? {
        val absRect = screenToBmpRect(rect, bmp)
        val absExclude = excludeArea?.let { screenToBmpRect(it, bmp) }
        
        // 搜索所有匹配点，按密度筛选
        var bestCenter: Pair<Int, Int>? = null
        var bestDensity = 0f
        var bestCount = 0
        var searchAttempts = 0
        
        for (y in absRect.top until absRect.bottom step (step * 4)) {
            for (x in absRect.left until absRect.right step (step * 4)) {
                if (x < 0 || x >= bmp.width || y < 0 || y >= bmp.height) continue
                // v3.23: 跳过排除区域内的像素(源石/+号等干扰UI)
                if (absExclude != null && x in absExclude.left..absExclude.right && y in absExclude.top..absExclude.bottom) continue
                searchAttempts++
                val pixel = bmp.getPixel(x, y)
                val r = Color.red(pixel)
                val g = Color.green(pixel)
                val b = Color.blue(pixel)
                if (!rule.check(r, g, b)) continue
                
                // 找到匹配像素，检查局部密度
                val cl = maxOf(0, x - localRadius)
                val ct = maxOf(0, y - localRadius)
                val cr = minOf(bmp.width, x + localRadius)
                val cb = minOf(bmp.height, y + localRadius)
                
                var matchCount = 0
                var totalCount = 0
                var sumX = 0L
                var sumY = 0L
                
                for (ly in ct until cb step step) {
                    for (lx in cl until cr step step) {
                        // v3.23: 密度计算也排除源石/+区域
                        if (absExclude != null && lx in absExclude.left..absExclude.right && ly in absExclude.top..absExclude.bottom) {
                            totalCount++
                            continue
                        }
                        val lp = bmp.getPixel(lx, ly)
                        val lr = Color.red(lp)
                        val lg = Color.green(lp)
                        val lb = Color.blue(lp)
                        if (rule.check(lr, lg, lb)) {
                            matchCount++
                            sumX += lx
                            sumY += ly
                        }
                        totalCount++
                    }
                }
                
                val density = if (totalCount > 0) matchCount.toFloat() / totalCount else 0f
                
                if (density >= minDensity && matchCount > bestCount) {
                    bestDensity = density
                    bestCount = matchCount
                    val cx = (sumX / matchCount).toInt()
                    val cy = (sumY / matchCount).toInt()
                    bestCenter = bmpToScreen(cx, cy, bmp)
                }
            }
        }
        
        if (bestCenter != null) {
            Log.d(TAG, "✅ searchColorDense: 密度${"%.0f".format(bestDensity * 100)}%, ${bestCount}px, 屏幕坐标(${bestCenter.first},${bestCenter.second})")
        }
        return bestCenter
    }
    
    /** 在区域内搜索颜色（轮询截图直到找到），返回质心坐标或null */
    private fun waitForColorInArea(
        area: DeviceConfig.PctRect,
        rule: DeviceConfig.ColorRule,
        timeoutMs: Long = 30000,
        intervalMs: Long = 500
    ): Pair<Int, Int>? {
        val startTime = System.currentTimeMillis()
        var screenshotAttempts = 0
        var screenshotFails = 0
        while (System.currentTimeMillis() - startTime < timeoutMs && isRunning) {
            checkPaused()
            screenshotAttempts++
            val bmp = screenshot()
            if (bmp == null) {
                screenshotFails++
                if (screenshotFails <= 3) {
                    log("⚠️ 截图失败 (#$screenshotFails)")
                } else if (screenshotFails % 10 == 0) {
                    log("⚠️ 截图持续失败 ($screenshotFails/$screenshotAttempts)")
                }
                delay(intervalMs)
                continue
            }
            val quickFound = searchColor(bmp, area, rule)
            if (quickFound != null) {
                val centroid = searchColorCentroid(bmp, area, rule)
                bmp.recycle()
                val result = centroid ?: quickFound
                log("✅ ${rule.name} 区域搜索成功 → 质心(${result.first}, ${result.second})")
                onAction?.invoke(TestAction.Recognize(rule.name))
                return result
            }
            bmp.recycle()
            delay(intervalMs)
        }
        log("❌ ${rule.name} 区域搜索超时 ${timeoutMs}ms")
        return null
    }
    
    /** 单次截图检查区域颜色，返回质心坐标或null（自动处理坐标变换） */
    private fun checkColorInArea(area: DeviceConfig.PctRect, rule: DeviceConfig.ColorRule): Pair<Int, Int>? {
        val bmp = screenshot() ?: return null
        val result = searchColorCentroid(bmp, area, rule)
        bmp.recycle()
        return result
    }
    
    /** 单次截图检查区域颜色密度（用于按钮搜索），返回密集色块质心或null */
    private fun checkColorDense(area: DeviceConfig.PctRect, rule: DeviceConfig.ColorRule, minDensity: Float = 0.15f): Pair<Int, Int>? {
        val bmp = screenshot() ?: return null
        val result = searchColorDense(bmp, area, rule, minDensity)
        bmp.recycle()
        return result
    }
    
    // ============ OCR文字识别方法 ============
    
    /** 单次截图OCR识别指定文字，返回文字正中心屏幕坐标 */
    private fun checkOcrText(
        targetText: String,
        searchArea: DeviceConfig.PctRect? = null
    ): Pair<Int, Int>? {
        val bmp = screenshot() ?: return null
        val bmpSearchArea = if (searchArea != null) screenToBmpRect(searchArea, bmp) else null
        val found = OcrHelper.findTextCenter(bmp, targetText, bmpSearchArea)
        val screenCoord = if (found != null) bmpToScreen(found.first, found.second, bmp) else null
        bmp.recycle()
        return screenCoord
    }
    
    /** 等待OCR识别到指定文字（轮询截图），返回文字正中心屏幕坐标 */
    private fun waitForOcrText(
        targetText: String,
        searchArea: DeviceConfig.PctRect? = null,
        timeoutMs: Long = 30000,
        intervalMs: Long = 500
    ): Pair<Int, Int>? {
        val startTime = System.currentTimeMillis()
        var ocrAttempts = 0
        var ocrFails = 0
        while (System.currentTimeMillis() - startTime < timeoutMs && isRunning) {
            checkPaused()
            ocrAttempts++
            val bmp = screenshot()
            if (bmp == null) {
                ocrFails++
                if (ocrFails <= 3) log("⚠️ OCR截图失败 (#$ocrFails)")
                delay(intervalMs)
                continue
            }
            
            val bmpSearchArea = if (searchArea != null) screenToBmpRect(searchArea, bmp) else null
            val found = OcrHelper.findTextCenter(bmp, targetText, bmpSearchArea)
            
            // 坐标变换必须在recycle之前！bmpToScreen需要bmp.width
            val screenCoord = if (found != null) bmpToScreen(found.first, found.second, bmp) else null
            bmp.recycle()
            
            if (screenCoord != null) {
                log("✅ OCR识别到'$targetText' → 屏幕坐标(${screenCoord.first}, ${screenCoord.second})")
                onAction?.invoke(TestAction.Recognize("OCR:$targetText"))
                return screenCoord
            }
            delay(intervalMs)
        }
        log("❌ OCR识别'$targetText'超时 ${timeoutMs}ms")
        return null
    }
    
    /**
     * 把当前画面 OCR 到的文字打出来，方便排查"为什么没找到目标文字"
     */
    private fun logOcrSnapshot(reason: String) {
        val bmp = screenshot() ?: run { log("[OCR] $reason，截图失败"); return }
        val texts = OcrHelper.recognizeText(bmp).map { it.text }.distinct().take(20)
        bmp.recycle()
        log("[OCR] $reason，识别到: ${texts.joinToString(" | ")}")
    }

    /** 在区域内找出所有包含目标文字的位置（屏幕坐标，按从上到下、从左到右排序） */
    private fun ocrFindAll(targetText: String, area: DeviceConfig.PctRect): List<Pair<Int, Int>> {
        val bmp = screenshot() ?: return emptyList()
        val absArea = screenToBmpRect(area, bmp)
        val hits = OcrHelper.recognizeText(bmp).filter {
            it.text.replace(" ", "").contains(targetText) &&
                android.graphics.Rect.intersects(it.boundingBox, absArea)
        }.map {
            val cx = it.boundingBox.left + it.boundingBox.width() / 2
            val cy = it.boundingBox.top + it.boundingBox.height() / 2
            bmpToScreen(cx, cy, bmp)
        }.sortedWith(compareBy({ p -> p.second }, { p -> p.first }))
        bmp.recycle()
        return hits
    }

    /**
     * 在 5 个标签里找「必出 4★ 以上」的特殊标签，按 DeviceConfig.RECRUIT_SPECIAL_TAGS 的顺序取最稀有的
     * @return 标签中心屏幕坐标，没有特殊标签返回 null
     */
    private fun findSpecialTag(): Pair<Int, Int>? {
        val bmp = screenshot() ?: return null
        val absArea = screenToBmpRect(DeviceConfig.RECRUIT_TAG_OCR_AREA, bmp)
        val blocks = OcrHelper.recognizeText(bmp).filter {
            android.graphics.Rect.intersects(it.boundingBox, absArea)
        }

        var found: Pair<Int, Int>? = null
        for (tag in DeviceConfig.RECRUIT_SPECIAL_TAGS) {
            val hit = blocks.firstOrNull { it.text.replace(" ", "").contains(tag) }
            if (hit != null) {
                val cx = hit.boundingBox.left + hit.boundingBox.width() / 2
                val cy = hit.boundingBox.top + hit.boundingBox.height() / 2
                found = bmpToScreen(cx, cy, bmp)
                log("🎯 命中特殊标签「$tag」→ (${found.first}, ${found.second})")
                break
            }
        }
        if (found == null) {
            log("本轮标签: ${blocks.joinToString(" / ") { it.text }}")
        }
        bmp.recycle()
        return found
    }

    /**
     * 刷新标签是否可用：蓝色「点击刷新标签」= 可刷；「人脉资源联络中」= 次数已用尽
     * @return 点击了刷新返回 true
     */
    private fun clickRefreshIfAvailable(): Boolean {
        val bmp = screenshot() ?: return false
        val absArea = screenToBmpRect(DeviceConfig.RECRUIT_REFRESH_OCR_AREA, bmp)
        val blocks = OcrHelper.recognizeText(bmp).filter {
            android.graphics.Rect.intersects(it.boundingBox, absArea)
        }
        val exhausted = blocks.any { it.text.contains("人脉") || it.text.contains("联络中") }
        val canRefresh = blocks.any { it.text.contains("刷新标签") }
        bmp.recycle()

        return if (canRefresh && !exhausted) {
            log("🔄 刷新标签（联络次数可用）")
            click(DeviceConfig.RECRUIT_REFRESH_BTN)
            true
        } else {
            log("⛔ 无刷新次数（人脉资源联络中）")
            false
        }
    }

    /** 等待识色条件满足（单点轮询） */
    private fun waitForColor(
        coord: DeviceConfig.PctCoord,
        rule: DeviceConfig.ColorRule,
        timeoutMs: Long = 30000,
        intervalMs: Long = 500
    ): Boolean {
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs && isRunning) {
            checkPaused()
            val bmp = screenshot() ?: continue
            val matched = checkColor(bmp, coord, rule)
            bmp.recycle()
            if (matched) {
                log("✅ ${rule.name} 识别成功")
                onAction?.invoke(TestAction.Recognize(rule.name))
                return true
            }
            delay(intervalMs)
        }
        log("❌ ${rule.name} 等待超时 ${timeoutMs}ms")
        return false
    }
    
    /** 等待密集色块出现（轮询截图），用于按钮搜索，避免散点误匹配 */
    private fun waitForDenseColor(
        area: DeviceConfig.PctRect,
        rule: DeviceConfig.ColorRule,
        minDensity: Float = 0.15f,
        timeoutMs: Long = 30000,
        intervalMs: Long = 500
    ): Pair<Int, Int>? {
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs && isRunning) {
            checkPaused()
            val found = checkColorDense(area, rule, minDensity)
            if (found != null) {
                log("✅ ${rule.name} 密集色块搜索成功 → (${found.first}, ${found.second})")
                onAction?.invoke(TestAction.Recognize(rule.name))
                return found
            }
            delay(intervalMs)
        }
        log("❌ ${rule.name} 密集色块搜索超时 ${timeoutMs}ms")
        return null
    }
    
    private fun log(msg: String) {
        Log.d(TAG, msg)
        onLog?.invoke(msg)
        writeLogFile(msg)
    }

    /** 把日志追加到手机文件，出问题可以直接发给我 */
    private fun writeLogFile(msg: String) {
        try {
            val dir = java.io.File("/sdcard/Download/DSH-Go")
            if (!dir.exists()) dir.mkdirs()
            val f = java.io.File(dir, "autocracker-log.txt")
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            f.appendText("[$ts] $msg\n")
        } catch (_: Exception) {
            // 没存储权限就算了，不能影响主流程
        }
    }
    
    // ============ 状态处理 ============
    
    /**
     * ① 等待START黄字 → 点击 → 下一状态: WAIT_WAKE
     */
    private fun handleWaitStart(): DailyState {
        log("=== 等待START界面 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.WAIT_START))
        
        val startFound = waitForColorInArea(DeviceConfig.START_SEARCH_AREA, DeviceConfig.COLOR_START_YELLOW, timeoutMs = 60000)
        if (startFound == null) {
            onError?.invoke("等待START超时，请确认游戏已启动")
            return DailyState.DONE
        }
        delay(300)
        clickAbs(startFound.first, startFound.second)
        delay(2000)
        return DailyState.WAIT_WAKE
    }
    
    /**
     * ② 等待开始唤醒 → OCR识别"开始唤醒"文字 → 点击文字正中心 → 下一状态: CLEAR_POPUPS
     * v3.19改进: 从识色改为OCR文字识别，直接找到"开始唤醒"四个字的边界框，
     * 点击文字正中心，彻底避免识色偏移和误匹配问题
     */
    private fun handleWaitWake(): DailyState {
        log("=== 等待开始唤醒 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.WAIT_WAKE))
        
        // 使用OCR识别"开始唤醒"文字，点击文字正中心
        val wakeFound = waitForOcrText(
            "开始唤醒", DeviceConfig.WAKE_SEARCH_AREA,
            timeoutMs = 25000, intervalMs = 500
        )
        if (wakeFound != null) {
            log("✅ OCR找到'开始唤醒'，点击文字正中心")
            delay(300)
            clickAbs(wakeFound.first, wakeFound.second)
        } else {
            log("⚠️ OCR未识别到'开始唤醒'，兜底点击")
            click(DeviceConfig.WAKE_CLICK)
        }
        delay(2000)
        return DailyState.CLEAR_POPUPS
    }
    
    /**
     * ③ 清弹窗(v3.19) — 简化四步流程:
     * 1. OCR识别"今日配给" → 点击确认按钮领取
     * 2. 密度识色找X按钮 → 点击关闭签到弹窗
     * 3. 重复点X最多3次(关闭后续弹窗)
     * 4. OCR识别"基建" → 点击文字正中心进入基建
     * → 下一状态: BASE_COLLECT (已在基建内，跳过进入步骤)
     */
    private fun handleClearPopups(): DailyState {
        log("=== 清理活动弹窗 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.CLEAR_POPUPS))
        
        delay(2000) // 等弹窗完全加载
        
        // Step 1: OCR等待"今日配给"弹窗出现 → 点击确认按钮领取
        // 没识别到就一直等，不跳下一步（进游戏后必有此弹窗）
        val dailyRation = waitForOcrText("今日配给", timeoutMs = 60000, intervalMs = 800)
        if (dailyRation != null) {
            log("✅ OCR识别到'今日配给' → 点击确认按钮领取")
            val confirmFound = searchConfirmButton()
            if (confirmFound != null) {
                clickAbs(confirmFound.first, confirmFound.second)
            } else {
                click(DeviceConfig.POPUP_CONFIRM_FALLBACK)
            }
            delay(1500)
        } else {
            log("⚠️ 等待'今日配给'超时，尝试继续")
        }
        
        // Step 2: 智能清弹窗 — 每轮先OCR检查是否已在主界面
        // v3.24: 涤墨作战图标和X长得像易误触，检测到"基建"文字即终止清弹窗
        var popupRound = 0
        while (isRunning && popupRound < 8) {
            popupRound++
            checkPaused()
            
            // 先检查右下角是否有"基建"文字 → 有=已在主界面，直接进基建
            val baseText = checkOcrText("基建", DeviceConfig.MAIN_BASE_SEARCH_AREA)
            if (baseText != null) {
                log("✅ 第${popupRound}轮检测到'基建'文字 → 已在主界面，直接进入基建")
                clickAbs(baseText.first, baseText.second)
                delay(2000)
                return DailyState.BASE_COLLECT
            }
            
            // 不在主界面 → 搜索X按钮并点击
            val xPositions = searchAllPopupX()
            if (xPositions.isEmpty()) {
                if (popupRound >= 3) {
                    log("⚠️ 连续3轮无X且未找到基建，兜底点击基建位置")
                    click(DeviceConfig.MAIN_BASE)
                    delay(2000)
                    return DailyState.BASE_COLLECT
                }
                delay(800)
                continue
            }
            
            for ((idx, xFound) in xPositions.withIndex()) {
                log("✅ 第${popupRound}轮找到X(${idx+1}) → 点击 (${xFound.first}, ${xFound.second})")
                clickAbs(xFound.first, xFound.second)
                delay(1000)
            }
        }
        
        // 兜底：循环结束还没返回，强制点基建
        log("⚠️ 清弹窗${popupRound}轮结束，兜底点击基建")
        click(DeviceConfig.MAIN_BASE)
        delay(2000)
        return DailyState.BASE_COLLECT

    }
    
    /**
     * 搜索弹窗确认按钮 — 今日配给等弹窗底部的确认按钮
     * 确认按钮特征：黑色圆形中白色对勾，在底部中心区域(35-65%, 82-95%)
     * 搜索白色密集色块(RGB>220)，质心即为按钮中心
     */
    private fun searchConfirmButton(): Pair<Int, Int>? {
        val bmp = screenshot() ?: return null
        val result = searchColorDense(bmp, DeviceConfig.POPUP_CONFIRM_SEARCH_AREA, DeviceConfig.COLOR_CONFIRM_WHITE, minDensity = 0.05f)
        bmp.recycle()
        
        if (result != null) {
            log("  ✅ 确认按钮搜索成功 (${result.first}, ${result.second})")
        } else {
            log("  ❌ 确认按钮未找到")
        }
        return result
    }
    
    /**
     * 搜索所有弹窗X按钮 — 在3个固定位置用密度匹配
     * v3.23: 排除源石/+号区域，避免误匹配右上角资源栏
     * 返回所有找到的X按钮坐标列表
     */
    private fun searchAllPopupX(): List<Pair<Int, Int>> {
        val bmp = screenshot() ?: return emptyList()
        val results = mutableListOf<Pair<Int, Int>>()
        
        for ((idx, area) in DeviceConfig.POPUP_X_AREAS.withIndex()) {
            val xCoord = searchColorDense(bmp, area, DeviceConfig.COLOR_POPUP_X, 
                minDensity = 0.08f, excludeArea = DeviceConfig.ORIGIN_STONE_EXCLUDE)
            if (xCoord != null) {
                log("  ✅ X位置${idx+1}密度匹配成功 (${xCoord.first}, ${xCoord.second})")
                results.add(xCoord)
            }
        }
        
        bmp.recycle()
        
        if (results.isEmpty()) {
            log("  ❌ 3个X位置均未找到X按钮")
        }
        return results
    }
    
    /**
     * 搜索单个弹窗X按钮（兼容旧调用）
     */
    private fun searchPopupX(): Pair<Int, Int>? {
        return searchAllPopupX().firstOrNull()
    }
    
    /**
     * ④ 基建收取 — 识蓝底铃铛→点→识"可收获"→5连点→点会客室
     * → 下一状态: CLUE_EXCHANGE
     */
    /**
     * ④ 基建收取 — 点铃铛展开底部栏→依次点5项(可收获/订单交付/干员信赖/队列轮换/干员疲劳)→点会客室
     * v3.24: 从只点可收获扩展为底部快捷栏全部5项，OCR识别文字后点击文字正中心
     * → 下一状态: CLUE_EXCHANGE
     */
    private fun handleBaseCollect(): DailyState {
        log("=== 基建收取 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.BASE_COLLECT))
        
        delay(1000)
        
        // Step 1: 点击右上角蓝底铃铛 → 展开底部快捷栏
        // v3.24修复: 点击后验证底部栏是否出现，未出现则重试
        var bellOk = false
        for (attempt in 1..3) {
            if (!isRunning) return DailyState.DONE
            checkPaused()
            
            val bellFound = checkColorInArea(DeviceConfig.BASE_BELL_AREA, DeviceConfig.COLOR_BASE_BELL)
            if (bellFound != null) {
                log("✅ 找到蓝底铃铛(第${attempt}次) → 点击 (${bellFound.first}, ${bellFound.second})")
                clickAbs(bellFound.first, bellFound.second)
            } else {
                log("⚠️ 未识别到蓝底铃铛，固定位置点击")
                val centerX = (DeviceConfig.BASE_BELL_AREA.leftPct + DeviceConfig.BASE_BELL_AREA.rightPct) / 2
                val centerY = (DeviceConfig.BASE_BELL_AREA.topPct + DeviceConfig.BASE_BELL_AREA.bottomPct) / 2
                click(DeviceConfig.PctCoord(centerX, centerY))
            }
            delay(1500)
            
            // 验证：底部是否出现蓝底按钮栏（颜色识别，比OCR可靠）
            val barVisible = checkColorDense(DeviceConfig.BASE_BOTTOM_BAR_AREA, DeviceConfig.COLOR_BASE_BELL, minDensity = 0.08f)
            if (barVisible != null) {
                log("✅ 底部快捷栏已展开（蓝底颜色验证）")
                bellOk = true
                break
            }
            log("⚠️ 底部栏未出现，重试(${attempt}/3)")
        }
        if (!bellOk) {
            log("⚠️ 铃铛点击3次仍未展开底部栏，继续尝试后续步骤")
        }
        
        // Step 2: 连点「可收获」位置 5 次
        // v3.33: 点掉一个后下一个按钮会顶上这个位置，所以坐标不变、点 5 次即可
        for (i in 1..5) {
            if (!isRunning) return DailyState.DONE
            checkPaused()
            log("✅ 底部栏第 $i/5 次点击 (${DeviceConfig.BASE_BAR_FIRST_ITEM.xPct}%, ${DeviceConfig.BASE_BAR_FIRST_ITEM.yPct}%)")
            click(DeviceConfig.BASE_BAR_FIRST_ITEM)
            delay(1500)
        }
        delay(1000)
        val meetingFound = checkOcrText("会客室", DeviceConfig.BASE_MEETING_ROOM_OCR_AREA)
        if (meetingFound != null) {
            log("✅ 找到'会客室' → 点击 (${meetingFound.first}, ${meetingFound.second})")
            clickAbs(meetingFound.first, meetingFound.second)
        } else {
            log("⚠️ OCR未找到'会客室'，兜底点击固定位置")
            click(DeviceConfig.BASE_MEETING_ROOM)
        }
        delay(2000)
        
        return DailyState.CLUE_EXCHANGE
    }
    
    /**
     * ⑤ 好友线索交流 — v3.30 真机实测重写
     * 会客室左下「好友」→「好友列表」→ 第一行右侧倒数第二个按钮 → 进入对方基建
     * → 下一状态: FRIEND_VISIT（在对方基建里循环点「访问下位」）
     */
    private fun handleClueExchange(): DailyState {
        log("=== 好友线索交流 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.CLUE_EXCHANGE))
        delay(800)

        // Step 1: 会客室左下角「好友」
        val entry = waitForOcrText(
            "好友", DeviceConfig.FRIEND_ENTRY_OCR_AREA, timeoutMs = 8000, intervalMs = 500
        )
        if (entry != null) {
            log("✅ OCR找到「好友」→ 点击 (${entry.first}, ${entry.second})")
            clickAbs(entry.first, entry.second)
        } else {
            log("⚠️ 未识别到「好友」→ 固定坐标兜底")
            click(DeviceConfig.FRIEND_ENTRY)
        }
        delay(1000)

        // Step 2: 「好友列表」
        val list = waitForOcrText(
            "好友列表", DeviceConfig.FRIEND_LIST_OCR_AREA, timeoutMs = 8000, intervalMs = 500
        )
        if (list != null) {
            log("✅ OCR找到「好友列表」→ 点击 (${list.first}, ${list.second})")
            clickAbs(list.first, list.second)
        } else {
            log("⚠️ 未识别到「好友列表」→ 固定坐标兜底")
            click(DeviceConfig.FRIEND_LIST)
        }
        delay(2500)

        // Step 3: 第一行右侧倒数第二个按钮（图标无文字，只能按坐标）
        log("点击第一行右侧「倒数第二个」按钮 → 进入对方基建")
        click(DeviceConfig.FRIEND_ROW1_MORE)
        delay(3000)

        return DailyState.FRIEND_VISIT
    }

    /**
     * ⑥ 好友访问 — 在对方基建里循环点「访问下位」，直到按钮不再出现或达到上限
     * v3.30: 改为 OCR 识别文字（按钮位置随主题/分辨率变化），坐标作兜底
     */
    private fun handleFriendVisit(): DailyState {
        log("=== 好友访问 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.FRIEND_VISIT))

        val visits = doFriendVisits()

        // 离开前确认页面已加载完成（「访问下位」再出现一次）
        if (isRunning) waitVisitPageReady()

        // 点左上角小房子 → 打开导航栏
        log("点小房子打开导航栏")
        val homeTab = checkOcrText("首页", DeviceConfig.NAV_HOME_TAB_AREA)
        if (homeTab != null) {
            clickAbs(homeTab.first, homeTab.second)
        } else {
            click(DeviceConfig.NAV_HOME_TAB)
        }
        delay(1500)

        // 导航栏「公开招募」
        openRecruitFromNav()

        log("✅ 好友访问完成，共访问 $visits 位好友")
        return DailyState.RECRUIT
    }

    /**
     * 访问下位循环：识「访问下位」→ 点击 → 等 1s → 再等下一次出现
     * 按钮消失或达到次数上限即退出
     * @return 实际访问次数
     */
    private fun doFriendVisits(): Int {
        var visits = 0

        // 第 1 位：进入对方基建后页面已加载，直接识别点击
        val first = waitForOcrText(
            "访问下位", DeviceConfig.VISIT_NEXT_OCR_AREA,
            timeoutMs = 10000, intervalMs = 1000
        )
        if (first == null) {
            val byColor = checkColorInArea(DeviceConfig.VISIT_NEXT_AREA, DeviceConfig.COLOR_VISIT_NEXT)
            if (byColor == null) {
                log("⚠️ 未找到「访问下位」，跳过好友访问")
                return 0
            }
            clickAbs(byColor.first, byColor.second)
        } else {
            clickAbs(first.first, first.second)
        }
        visits++
        log("✅ 已访问第 $visits 位")

        // 之后每次：点完固定等 5s，再每 1s 识别一次，识别到就点
        while (isRunning && visits < FRIEND_VISIT_TARGET) {
            checkPaused()
            delay(VISIT_LOAD_WAIT_MS)

            var pos = waitForOcrText(
                "访问下位", DeviceConfig.VISIT_NEXT_OCR_AREA,
                timeoutMs = 6000, intervalMs = 1000
            )
            if (pos == null) {
                // OCR 没命中 → 用橙色按钮兜底
                val byColor = checkColorInArea(DeviceConfig.VISIT_NEXT_AREA, DeviceConfig.COLOR_VISIT_NEXT)
                if (byColor != null) {
                    log("⚠️ OCR未命中「访问下位」→ 颜色兜底")
                    pos = byColor
                }
            }
            if (pos == null) {
                // 页面可能还在加载，再给一次机会
                delay(3000)
                pos = checkColorInArea(DeviceConfig.VISIT_NEXT_AREA, DeviceConfig.COLOR_VISIT_NEXT)
            }
            if (pos == null) {
                log("✅ 「访问下位」未再出现，访问结束（共 $visits 位）")
                break
            }
            clickAbs(pos.first, pos.second)
            visits++
            log("✅ 已访问第 $visits/$FRIEND_VISIT_TARGET 位")
        }
        return visits
    }

    /**
     * 离开好友基建前，等页面真正加载完（「访问下位」能再次识别到）
     * 避免加载中就去点小房子导致点空
     */
    private fun waitVisitPageReady(): Boolean {
        log("⏳ 等待页面加载完成…")
        val ready = waitForOcrText(
            "访问下位", DeviceConfig.VISIT_NEXT_OCR_AREA,
            timeoutMs = 15000, intervalMs = 1000
        )
        if (ready != null) {
            log("✅ 页面已加载完成")
            return true
        }
        log("⚠️ 等待加载超时，仍尝试离开")
        return false
    }

    /** 从导航栏进入公开招募 */
    private fun openRecruitFromNav() {
        val recruit = waitForOcrText(
            "公开招募", DeviceConfig.NAV_RECRUIT_OCR_AREA, timeoutMs = 8000, intervalMs = 500
        )
        if (recruit != null) {
            log("✅ OCR找到「公开招募」→ 点击 (${recruit.first}, ${recruit.second})")
            clickAbs(recruit.first, recruit.second)
        } else {
            log("⚠️ 未识别到「公开招募」→ 固定坐标兜底")
            click(DeviceConfig.NAV_RECRUIT)
        }
        delay(2000)
    }

    /**
     * ⑦ 公招 — v3.32 按真机实测重写
     * 第一步：领取 4 个已完成的招募（聘用候选人 → SKIP → 等3s → 点中间关闭）×4
     * 第二步：4 个空位各开一次招募：选最稀有特殊标签 → 9 小时 → 确认
     * → 下一状态: CREDIT_SHOP
     */
    private fun handleRecruit(): DailyState {
        log("=== 公招 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.RECRUIT))
        delay(800)

        collectRecruitCandidates()

        for (i in 1..4) {
            if (!isRunning) return DailyState.DONE
            checkPaused()
            log("--- 开始招募第 $i/4 位 ---")
            recruitOneSlot(i)
        }

        // 返回主界面 → 采购中心
        log("点箭头回主界面")
        click(DeviceConfig.NAV_BACK)
        delay(1500)
        log("点采购中心")
        click(DeviceConfig.MAIN_SHOP)
        delay(2000)

        return DailyState.CREDIT_SHOP
    }

    /** 领取已完成的招募结果（最多 4 个） */
    private fun collectRecruitCandidates() {
        for (round in 1..4) {
            if (!isRunning) return
            checkPaused()

            val candidates = ocrFindAll("聘用候选人", DeviceConfig.RECRUIT_LIST_OCR_AREA)
            val target: Pair<Int, Int>
            if (candidates.isNotEmpty()) {
                target = candidates.first()
            } else {
                // OCR 没认出来 → 按固定槽位逐个处理（列表永远 4 个位）
                logOcrSnapshot("未找到「聘用候选人」，改用第 $round 个固定槽位")
                val coord = DeviceConfig.RECRUIT_HIRE_BUTTONS[round - 1]
                target = Pct2Abs(coord)
            }
            log("✅ 点击「聘用候选人」(${target.first}, ${target.second})")
            clickAbs(target.first, target.second)
            delay(2500)

            // 结算动画 → 右上角 SKIP
            val skip = waitForOcrText("SKIP", DeviceConfig.RECRUIT_SKIP_AREA, timeoutMs = 5000, intervalMs = 300)
            if (skip != null) {
                clickAbs(skip.first, skip.second)
            } else {
                log("⚠️ 未识别到 SKIP → 固定坐标兜底")
                click(DeviceConfig.RECRUIT_SKIP_BTN)
            }
            delay(3000)
            click(DeviceConfig.RECRUIT_RESULT_CENTER)
            delay(1500)
        }
    }

    /** 开一个空位的招募：选标签 → 刷到特殊标签或次数用尽 → 设 9 小时 → 确认 */
    private fun recruitOneSlot(index: Int): Boolean {
        val starts = ocrFindAll("开始招募干员", DeviceConfig.RECRUIT_LIST_OCR_AREA)
        val target: Pair<Int, Int>
        if (starts.isNotEmpty()) {
            target = starts.first()
        } else {
            // OCR 没认出来 → 用与本次序号对应的固定槽位
            logOcrSnapshot("未找到「开始招募干员」，改用第 $index 个固定槽位")
            target = Pct2Abs(DeviceConfig.RECRUIT_SLOT_BUTTONS[(index - 1).coerceIn(0, 3)])
        }
        log("✅ 第 $index 位：点击「开始招募干员」(${target.first}, ${target.second})")
        clickAbs(target.first, target.second)
        delay(1500)

        // 标签循环：有特殊标签就选，否则刷新，最多刷 3 次
        var refreshUsed = 0
        while (isRunning) {
            checkPaused()
            val tag = findSpecialTag()
            if (tag != null) {
                clickAbs(tag.first, tag.second)
                delay(400)
                break
            }
            if (refreshUsed >= 3) {
                log("刷新次数已达上限，直接 9 小时开募")
                break
            }
            if (!clickRefreshIfAvailable()) break
            refreshUsed++
            delay(600)
        }

        // 招募时限：点「01」下方下箭头 → 直接跳到 09:00:00
        click(DeviceConfig.RECRUIT_HOUR_DOWN)
        delay(600)
        // 右下角蓝色带勾确认
        click(DeviceConfig.RECRUIT_CONFIRM_BTN)
        delay(1500)

        log("✅ 第 $index 位招募已开始")
        return true
    }

    /**
     * ⑧ 信用商店 — 收信用→购买物品→箭头回主界面→点终端
     * → 下一状态: BATTLE_1_7
     */
    private fun handleCreditShop(): DailyState {
        log("=== 信用商店 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.CREDIT_SHOP))
        
        // 搜索"收取信用"橙色按钮
        val collectFound = checkColorInArea(DeviceConfig.CREDIT_COLLECT_AREA, DeviceConfig.COLOR_CREDIT_COLLECT)
        if (collectFound != null) {
            log("✅ 找到收取信用按钮 → 点击")
            clickAbs(collectFound.first, collectFound.second)
            delay(1500)
        } else {
            log("⚠️ 未找到收取信用按钮，可能已收取")
        }
        
        // 购买物品（上排4个 + 下排2个）
        var buyCount = 0
        val allItems = DeviceConfig.CREDIT_ITEMS + DeviceConfig.CREDIT_ITEMS_ROW2
        
        for (itemCoord in allItems) {
            if (!isRunning) return DailyState.DONE
            checkPaused()
            if (buyCount >= MAX_CREDIT_BUYS) break
            
            click(itemCoord)
            delay(800)
            
            val buyFound = checkColorInArea(DeviceConfig.CREDIT_BUY_AREA, DeviceConfig.COLOR_CREDIT_BUY)
            if (buyFound != null) {
                log("✅ 购买确认 → 点击")
                clickAbs(buyFound.first, buyFound.second)
                buyCount++
                delay(1000)
            } else {
                log("⚠️ 未找到购买确认，可能已售罄")
                // 关闭可能的弹窗
                click(DeviceConfig.NAV_BACK)
                delay(500)
            }
        }
        
        log("✅ 信用商店完成，购买 $buyCount 件物品")
        
        // 点左上角箭头回主界面
        log("点箭头回主界面")
        click(DeviceConfig.NAV_BACK)
        delay(1500)
        
        // 点右上角终端
        log("点终端进1-7")
        click(DeviceConfig.MAIN_TERMINAL)
        delay(2000)
        
        return DailyState.BATTLE_1_7
    }
    
    /**
     * ⑨ 刷1-7 — 终端→主题曲→黑暗时代下→前往章节→[循环]→小房子→首页
     * 循环: 点1-7→开始行动蓝→开始行动橙→等70s→每5s检查行动结束→点继续→回到地图
     * → 下一状态: MISSION
     */
    private fun handleBattle17(): DailyState {
        log("=== 刷1-7 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.BATTLE_1_7))
        
        // 终端界面：点击左下角第二个按钮（主题曲tab）
        log("点击主题曲tab")
        click(DeviceConfig.TERM_THEME_TAB)
        delay(2000)
        
        // 点击偏右的"黑暗时代下"卡片
        log("点击黑暗时代下")
        click(DeviceConfig.DARK_AGE_BELOW)
        delay(2000)
        
        // 点击右下角"前往章节"
        log("点击前往章节")
        click(DeviceConfig.GO_TO_CHAPTER)
        delay(2000)
        
        // ===== 刷1-7循环 =====
        for (battle in 1..battleCount) {
            if (!isRunning) return DailyState.DONE
            checkPaused()
            
            log("--- 刷1-7 第 $battle/$battleCount 次 ---")
            
            // 点屏幕正中1-7关卡节点
            click(DeviceConfig.STAGE_1_7)
            delay(1500)
            
            // 点右下角"开始行动"蓝按钮
            val startBlue = waitForColorInArea(
                DeviceConfig.BATTLE_START_BLUE_AREA,
                DeviceConfig.COLOR_BATTLE_START_BLUE,
                timeoutMs = 10000
            )
            if (startBlue != null) {
                log("✅ 找到开始行动(蓝) → 点击")
                clickAbs(startBlue.first, startBlue.second)
            } else {
                log("⚠️ 未找到开始行动蓝，尝试固定位置")
                click(DeviceConfig.BATTLE_START_BLUE_AREA.let {
                    DeviceConfig.PctCoord((it.leftPct + it.rightPct) / 2, (it.topPct + it.bottomPct) / 2)
                })
            }
            delay(2000)
            
            // 点中偏右下"开始行动"橙按钮（编队界面）
            val startOrange = waitForColorInArea(
                DeviceConfig.BATTLE_START_ORANGE_AREA,
                DeviceConfig.COLOR_BATTLE_START_ORANGE,
                timeoutMs = 10000
            )
            if (startOrange != null) {
                log("✅ 找到开始行动(橙) → 点击")
                clickAbs(startOrange.first, startOrange.second)
            } else {
                log("⚠️ 未找到开始行动橙，尝试固定位置")
                click(DeviceConfig.BATTLE_START_ORANGE_AREA.let {
                    DeviceConfig.PctCoord((it.leftPct + it.rightPct) / 2, (it.topPct + it.bottomPct) / 2)
                })
            }
            delay(2000)
            
            // 等待战斗开始后等70秒
            log("等待战斗进行 ${BATTLE_WAIT_SEC}s...")
            delay(BATTLE_WAIT_SEC * 1000L)
            
            // 每隔5s识别左上方"行动结束"白字
            var battleEnded = false
            val battleTimeout = 300000L // 最长等5分钟
            val battleStart = System.currentTimeMillis()
            
            while (System.currentTimeMillis() - battleStart < battleTimeout && isRunning) {
                checkPaused()
                val endFound = checkColorInArea(DeviceConfig.BATTLE_END_AREA, DeviceConfig.COLOR_BATTLE_END_WHITE)
                if (endFound != null) {
                    log("✅ 检测到行动结束")
                    battleEnded = true
                    break
                }
                delay(BATTLE_CHECK_INTERVAL)
            }
            
            if (battleEnded) {
                delay(1000)
                // 点屏幕正中继续
                click(DeviceConfig.BATTLE_CONTINUE)
                delay(2000)
            } else {
                log("⚠️ 等待战斗结算超时，尝试继续")
                click(DeviceConfig.BATTLE_CONTINUE)
                delay(2000)
            }
            
            // 回到关卡地图，准备下一次
            if (battle < battleCount) {
                delay(1000)
            }
        }
        
        // 退出：点左上角小房子
        log("点小房子回导航")
        click(DeviceConfig.NAV_HOME)
        delay(1500)
        
        // 点首页回主界面
        log("点首页回主页")
        click(DeviceConfig.NAV_HOME)
        delay(1500)
        
        return DailyState.MISSION
    }
    
    /**
     * ⑩ 领任务 — 识中下方任务→点→日常收集×2→周常→收集×2→箭头返回
     * → 下一状态: DONE
     */
    private fun handleMission(): DailyState {
        log("=== 领任务 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.MISSION))
        
        // 识别主界面中下方任务模块并点击
        log("点击任务模块")
        click(DeviceConfig.MISSION_MODULE)
        delay(2000)
        
        // 日常任务页 — 点右上方"收集全部"2下（间隔1s）
        val collectFound1 = checkColorInArea(DeviceConfig.COLLECT_ALL_AREA, DeviceConfig.COLOR_MISSION_BLUE)
        if (collectFound1 != null) {
            log("✅ 日常-找到收集全部 → 点击")
            clickAbs(collectFound1.first, collectFound1.second)
            delay(1000)
            // 第二下
            clickAbs(collectFound1.first, collectFound1.second)
            delay(1500)
        } else {
            log("⚠️ 日常-未找到收集全部")
        }
        
        // 切换到周常任务tab
        log("切换到周常任务")
        click(DeviceConfig.WEEKLY_TAB)
        delay(1500)
        
        // 周常任务页 — 点右上方"收集全部"2下（间隔1s）
        val collectFound2 = checkColorInArea(DeviceConfig.COLLECT_ALL_AREA, DeviceConfig.COLOR_MISSION_BLUE)
        if (collectFound2 != null) {
            log("✅ 周常-找到收集全部 → 点击")
            clickAbs(collectFound2.first, collectFound2.second)
            delay(1000)
            clickAbs(collectFound2.first, collectFound2.second)
            delay(1500)
        } else {
            log("⚠️ 周常-未找到收集全部")
        }
        
        // 点左上角箭头返回主界面
        log("点箭头返回主页")
        click(DeviceConfig.NAV_BACK)
        delay(1000)
        
        log("✅ 任务模块完成")
        return DailyState.DONE
    }
    
    // ============ 公开接口 ============
    
    fun start() {
        if (isRunning) return
        
        if (!ScreenshotHelper.isSupported) {
            onError?.invoke("当前系统版本不支持截图（需Android 11+）")
            return
        }
        
        cancelled = false
        isRunning = true
        isPaused = false
        currentState = DailyState.WAIT_START
        
        runnerThread = Thread({
            log("🚀 一键肝舟启动！")
            
            // 截图权限预检
            log("📷 预检截图权限...")
            val testBmp = screenshot()
            if (testBmp == null) {
                val detail = ScreenshotHelper.lastError ?: "未知"
                val diag = ScreenshotHelper.lastDiagnostic ?: ""
                log("❌ 截图失败: $detail | $diag")
                val userMsg = when {
                    detail.contains("err=4") || detail.contains("请重开无障碍") -> "[v${ScreenshotHelper.VERSION}] 截图权限未生效，请关闭再重新开启无障碍服务"
                    else -> "[v${ScreenshotHelper.VERSION}] $detail"
                }
                onError?.invoke(userMsg)
                isRunning = false
                return@Thread
            } else {
                log("✅ 截图成功 (${testBmp.width}x${testBmp.height})")
                testBmp.recycle()
            }
            
            onStateChanged?.invoke(currentState)
            
            try {
                while (isRunning && currentState != DailyState.DONE) {
                    checkPaused()
                    
                    val nextState = when (currentState) {
                        DailyState.WAIT_START -> handleWaitStart()
                        DailyState.WAIT_WAKE -> handleWaitWake()
                        DailyState.CLEAR_POPUPS -> handleClearPopups()
                        DailyState.BASE_COLLECT -> handleBaseCollect()
                        DailyState.CLUE_EXCHANGE -> handleClueExchange()
                        DailyState.FRIEND_VISIT -> handleFriendVisit()
                        DailyState.RECRUIT -> handleRecruit()
                        DailyState.CREDIT_SHOP -> handleCreditShop()
                        DailyState.BATTLE_1_7 -> handleBattle17()
                        DailyState.MISSION -> handleMission()
                        DailyState.DONE -> DailyState.DONE
                    }
                    
                    currentState = nextState
                    onStateChanged?.invoke(currentState)
                }
                
                if (currentState == DailyState.DONE) {
                    log("🏁 一键肝舟完成！")
                    onDone?.invoke()
                }
            } catch (e: InterruptedException) {
                log("⛔ 一键肝舟被中断")
            } catch (e: Exception) {
                Log.e(TAG, "DailyRoutine error", e)
                onError?.invoke("运行出错: ${e.message}")
                onAction?.invoke(TestAction.Error("运行出错: ${e.message}"))
            } finally {
                isRunning = false
            }
        }, "DailyRoutine")
        
        runnerThread?.start()
    }
    
    fun startModule(module: TestModule) {
        if (isRunning) return
        
        if (!ScreenshotHelper.isSupported) {
            onError?.invoke("当前系统版本不支持截图（需Android 11+）")
            onAction?.invoke(TestAction.Error("当前系统版本不支持截图（需Android 11+）"))
            return
        }
        
        cancelled = false
        isRunning = true
        isPaused = false
        
        runnerThread = Thread({
            log("🚀 测试模块启动: $module")
            
            log("📷 预检截图权限...")
            val testBmp = screenshot()
            if (testBmp == null) {
                val detail = ScreenshotHelper.lastError ?: "未知"
                val userMsg = when {
                    detail.contains("err=4") || detail.contains("请重开无障碍") -> "[v${ScreenshotHelper.VERSION}] 截图权限未生效，请关闭再重新开启无障碍服务"
                    else -> "[v${ScreenshotHelper.VERSION}] $detail"
                }
                onError?.invoke(userMsg)
                onAction?.invoke(TestAction.Error(userMsg))
                onAction?.invoke(TestAction.ModuleDone(module))
                isRunning = false
                return@Thread
            } else {
                log("✅ 截图成功 (${testBmp.width}x${testBmp.height})")
                testBmp.recycle()
            }
            
            try {
                when (module) {
                    TestModule.ENTER_GAME -> runEnterGameModule()
                    TestModule.CLEAR_POPUPS -> runClearPopupsModule()
                    TestModule.BASE_COLLECT -> runBaseCollectModule()
                    TestModule.CLUE_EXCHANGE -> runClueExchangeModule()
                    TestModule.FRIEND_VISIT -> runFriendVisitModule()
                    TestModule.RECRUIT -> runRecruitModule()
                    TestModule.CREDIT_SHOP -> runCreditShopModule()
                    TestModule.BATTLE_1_7 -> runBattle17Module()
                    TestModule.MISSION -> runMissionModule()
                }
            } catch (e: InterruptedException) {
                log("⛔ 测试模块被中断: $module")
            } catch (e: Exception) {
                Log.e(TAG, "TestModule error: $module", e)
                onError?.invoke("运行出错: ${e.message}")
                onAction?.invoke(TestAction.Error("运行出错: ${e.message}"))
            } finally {
                isRunning = false
                log("🏁 测试模块完成: $module")
            }
        }, "TestModule-$module")
        
        runnerThread?.start()
    }
    
    // ============ 测试模块实现 ============
    
    private fun runEnterGameModule() {
        currentState = DailyState.WAIT_START
        onAction?.invoke(TestAction.StateChanged(currentState))
        
        log("=== [测试] 等待START界面 ===")
        val startCoord = waitForColorInArea(DeviceConfig.START_SEARCH_AREA, DeviceConfig.COLOR_START_YELLOW, timeoutMs = 60000)
        if (startCoord == null) {
            onError?.invoke("等待START超时")
            onAction?.invoke(TestAction.ModuleDone(TestModule.ENTER_GAME))
            return
        }
        delay(300)
        clickAbs(startCoord.first, startCoord.second)
        delay(2000)
        
        currentState = DailyState.WAIT_WAKE
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 等待开始唤醒 ===")
        
        val wakeCoord = waitForOcrText(
            "开始唤醒", DeviceConfig.WAKE_SEARCH_AREA,
            timeoutMs = 25000, intervalMs = 500
        )
        if (wakeCoord != null) {
            delay(300)
            clickAbs(wakeCoord.first, wakeCoord.second)
        } else {
            click(DeviceConfig.WAKE_CLICK)
        }
        delay(2000)
        
        log("✅ 进游戏模块完成")
        onAction?.invoke(TestAction.ModuleDone(TestModule.ENTER_GAME))
    }
    
    private fun runClearPopupsModule() {
        currentState = DailyState.CLEAR_POPUPS
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 清理活动弹窗 ===")
        
        delay(1000)
        
        // Step 1: OCR等待"今日配给"弹窗出现 → 点击确认按钮领取
        // 没识别到就一直等，不跳下一步（进游戏后必有此弹窗）
        val dailyRation = waitForOcrText("今日配给", timeoutMs = 60000, intervalMs = 800)
        if (dailyRation != null) {
            log("✅ OCR识别到'今日配给' → 点击确认按钮领取")
            val confirmFound = searchConfirmButton()
            if (confirmFound != null) {
                clickAbs(confirmFound.first, confirmFound.second)
            } else {
                click(DeviceConfig.POPUP_CONFIRM_FALLBACK)
            }
            delay(1500)
        } else {
            log("⚠️ 等待'今日配给'超时，尝试继续")
        }
        
        // Step 2: 在3个固定X位置用密度搜索并点击，重复3轮
        for (round in 1..3) {
            if (!isRunning) break
            checkPaused()
            val xPositions = searchAllPopupX()
            if (xPositions.isEmpty()) {
                log("✅ 第${round}轮无X按钮，弹窗已清完")
                break
            }
            for ((idx, xFound) in xPositions.withIndex()) {
                log("✅ 第${round}轮找到X(${idx+1}) → 点击")
                clickAbs(xFound.first, xFound.second)
                delay(1000)
            }
        }
        
        // Step 3: 验证3个X位置确保无残留X
        var verifyRound = 0
        while (isRunning) {
            checkPaused()
            verifyRound++
            val remainingX = searchAllPopupX()
            if (remainingX.isEmpty()) {
                log("✅ 验证完成，无残留X按钮")
                break
            }
            if (verifyRound > 10) {
                log("⚠️ 验证X超过10轮，强制继续")
                break
            }
            for ((idx, xFound) in remainingX.withIndex()) {
                log("✅ 验证轮${verifyRound}发现残留X(${idx+1}) → 点击")
                clickAbs(xFound.first, xFound.second)
                delay(1000)
            }
        }
        
        // Step 4: OCR识别"基建" → 点击文字正中心
        delay(500)
        val baseFound = checkOcrText("基建", DeviceConfig.MAIN_BASE_SEARCH_AREA)
        if (baseFound != null) {
            log("✅ OCR找到'基建' → 点击文字正中心")
            clickAbs(baseFound.first, baseFound.second)
        } else {
            log("⚠️ OCR未找到'基建'，兜底点击")
            click(DeviceConfig.MAIN_BASE)
        }
        
        log("✅ 关弹窗模块完成")
        onAction?.invoke(TestAction.ModuleDone(TestModule.CLEAR_POPUPS))
    }
    
    private fun runBaseCollectModule() {
        currentState = DailyState.BASE_COLLECT
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 基建收取（请已在基建界面） ===")
        
        delay(1000)
        
        // Step 1: 点击右上角蓝底铃铛 → 展开底部快捷栏
        var bellOk = false
        for (attempt in 1..3) {
            if (!isRunning) break
            checkPaused()
            
            val bellFound = checkColorInArea(DeviceConfig.BASE_BELL_AREA, DeviceConfig.COLOR_BASE_BELL)
            if (bellFound != null) {
                log("✅ 找到蓝底铃铛(第${attempt}次) → 点击 (${bellFound.first}, ${bellFound.second})")
                clickAbs(bellFound.first, bellFound.second)
            } else {
                log("⚠️ 未识别到蓝底铃铛，固定位置点击")
                val centerX = (DeviceConfig.BASE_BELL_AREA.leftPct + DeviceConfig.BASE_BELL_AREA.rightPct) / 2
                val centerY = (DeviceConfig.BASE_BELL_AREA.topPct + DeviceConfig.BASE_BELL_AREA.bottomPct) / 2
                click(DeviceConfig.PctCoord(centerX, centerY))
            }
            delay(1500)
            
            // 验证：底部是否出现蓝底按钮栏（颜色识别，比OCR可靠）
            val barVisible = checkColorDense(DeviceConfig.BASE_BOTTOM_BAR_AREA, DeviceConfig.COLOR_BASE_BELL, minDensity = 0.08f)
            if (barVisible != null) {
                log("✅ 底部快捷栏已展开（蓝底颜色验证）")
                bellOk = true
                break
            }
            log("⚠️ 底部栏未出现，重试(${attempt}/3)")
        }
        if (!bellOk) {
            log("⚠️ 铃铛点击3次仍未展开底部栏，继续尝试后续步骤")
        }
        
        // Step 2: 依次点击底部快捷栏5个蓝底按钮
        // v3.26: 改用颜色等分点击，避免OCR误识别到其他区域
        val barArea = DeviceConfig.BASE_BOTTOM_BAR_AREA
        // v3.33: 同一点连点 5 次（点掉一个，下一个按钮会顶上来）
        for (i in 1..5) {
            if (!isRunning) break
            checkPaused()
            log("✅ 底部栏第 $i/5 次点击 (${DeviceConfig.BASE_BAR_FIRST_ITEM.xPct}%, ${DeviceConfig.BASE_BAR_FIRST_ITEM.yPct}%)")
            click(DeviceConfig.BASE_BAR_FIRST_ITEM)
            delay(1500)
        }
        
        // Step 3: 识别并点击会客室
        delay(1000)
        val meetingFound = checkOcrText("会客室", DeviceConfig.BASE_MEETING_ROOM_OCR_AREA)
        if (meetingFound != null) {
            log("✅ 找到'会客室' → 点击 (${meetingFound.first}, ${meetingFound.second})")
            clickAbs(meetingFound.first, meetingFound.second)
        } else {
            log("⚠️ OCR未找到'会客室'，兜底点击固定位置")
            click(DeviceConfig.BASE_MEETING_ROOM)
        }
        delay(2000)
        
        log("✅ 基建收取模块完成")
        onAction?.invoke(TestAction.ModuleDone(TestModule.BASE_COLLECT))
    }
    
    private fun runClueExchangeModule() {
        currentState = DailyState.CLUE_EXCHANGE
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 线索交流-简化版（请在会客室界面） ===")
        
        delay(1000)
        click(DeviceConfig.MEETING_FRIEND)
        delay(2000)
        
        log("✅ 线索交流模块完成(简化版)")
        onAction?.invoke(TestAction.ModuleDone(TestModule.CLUE_EXCHANGE))
    }
    
    private fun runFriendVisitModule() {
        currentState = DailyState.CLUE_EXCHANGE
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 好友线索交流（从会客室开始） ===")

        handleClueExchange()
        if (!isRunning) {
            onAction?.invoke(TestAction.ModuleDone(TestModule.FRIEND_VISIT))
            return
        }

        currentState = DailyState.FRIEND_VISIT
        onAction?.invoke(TestAction.StateChanged(currentState))

        val visits = doFriendVisits()

        log("✅ 好友线索交流完成，共访问 $visits 位")
        onAction?.invoke(TestAction.ModuleDone(TestModule.FRIEND_VISIT))
    }

    private fun runRecruitModule() {
        currentState = DailyState.RECRUIT
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 公招（请在公招列表界面） ===")

        collectRecruitCandidates()

        for (i in 1..4) {
            if (!isRunning) break
            checkPaused()
            recruitOneSlot(i)
        }

        log("✅ 公招模块完成")
        onAction?.invoke(TestAction.ModuleDone(TestModule.RECRUIT))
    }

    private fun runCreditShopModule() {
        currentState = DailyState.CREDIT_SHOP
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 信用商店（请在信用商店界面） ===")
        
        val collectFound = checkColorInArea(DeviceConfig.CREDIT_COLLECT_AREA, DeviceConfig.COLOR_CREDIT_COLLECT)
        if (collectFound != null) {
            log("收取信用 → 点击")
            clickAbs(collectFound.first, collectFound.second)
            delay(1500)
        }
        
        var buyCount = 0
        val allItems = DeviceConfig.CREDIT_ITEMS + DeviceConfig.CREDIT_ITEMS_ROW2
        for (itemCoord in allItems) {
            if (!isRunning) break
            if (buyCount >= MAX_CREDIT_BUYS) break
            
            click(itemCoord)
            delay(800)
            
            val buyFound = checkColorInArea(DeviceConfig.CREDIT_BUY_AREA, DeviceConfig.COLOR_CREDIT_BUY)
            if (buyFound != null) {
                log("购买确认 → 点击")
                clickAbs(buyFound.first, buyFound.second)
                buyCount++
                delay(1000)
            } else {
                click(DeviceConfig.NAV_BACK)
                delay(500)
            }
        }
        
        log("✅ 信用商店完成，购买 $buyCount 件")
        
        click(DeviceConfig.NAV_BACK)
        delay(1500)
        click(DeviceConfig.MAIN_TERMINAL)
        delay(2000)
        
        log("✅ 信用商店模块完成")
        onAction?.invoke(TestAction.ModuleDone(TestModule.CREDIT_SHOP))
    }
    
    private fun runBattle17Module() {
        currentState = DailyState.BATTLE_1_7
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 刷1-7（请在终端界面） ===")
        
        click(DeviceConfig.TERM_THEME_TAB)
        delay(2000)
        click(DeviceConfig.DARK_AGE_BELOW)
        delay(2000)
        click(DeviceConfig.GO_TO_CHAPTER)
        delay(2000)
        
        // 单次战斗
        click(DeviceConfig.STAGE_1_7)
        delay(1500)
        
        val startBlue = waitForColorInArea(
            DeviceConfig.BATTLE_START_BLUE_AREA, DeviceConfig.COLOR_BATTLE_START_BLUE, timeoutMs = 10000)
        if (startBlue != null) {
            clickAbs(startBlue.first, startBlue.second)
        } else {
            click(DeviceConfig.BATTLE_START_BLUE_AREA.let {
                DeviceConfig.PctCoord((it.leftPct + it.rightPct) / 2, (it.topPct + it.bottomPct) / 2)
            })
        }
        delay(2000)
        
        val startOrange = waitForColorInArea(
            DeviceConfig.BATTLE_START_ORANGE_AREA, DeviceConfig.COLOR_BATTLE_START_ORANGE, timeoutMs = 10000)
        if (startOrange != null) {
            clickAbs(startOrange.first, startOrange.second)
        } else {
            click(DeviceConfig.BATTLE_START_ORANGE_AREA.let {
                DeviceConfig.PctCoord((it.leftPct + it.rightPct) / 2, (it.topPct + it.bottomPct) / 2)
            })
        }
        delay(2000)
        
        log("等待战斗结束...")
        delay(BATTLE_WAIT_SEC * 1000L)
        
        val battleStart = System.currentTimeMillis()
        while (System.currentTimeMillis() - battleStart < 300000 && isRunning) {
            checkPaused()
            val endFound = checkColorInArea(DeviceConfig.BATTLE_END_AREA, DeviceConfig.COLOR_BATTLE_END_WHITE)
            if (endFound != null) {
                log("✅ 战斗结束")
                delay(1000)
                click(DeviceConfig.BATTLE_CONTINUE)
                delay(2000)
                break
            }
            delay(BATTLE_CHECK_INTERVAL)
        }
        
        log("✅ 刷1-7模块完成")
        onAction?.invoke(TestAction.ModuleDone(TestModule.BATTLE_1_7))
    }
    
    private fun runMissionModule() {
        currentState = DailyState.MISSION
        onAction?.invoke(TestAction.StateChanged(currentState))
        log("=== [测试] 领任务（请在主界面） ===")
        
        click(DeviceConfig.MISSION_MODULE)
        delay(2000)
        
        // 日常收集×2
        val collect1 = checkColorInArea(DeviceConfig.COLLECT_ALL_AREA, DeviceConfig.COLOR_MISSION_BLUE)
        if (collect1 != null) {
            log("日常收集全部 → 点击2下")
            clickAbs(collect1.first, collect1.second)
            delay(1000)
            clickAbs(collect1.first, collect1.second)
            delay(1500)
        }
        
        // 切周常
        click(DeviceConfig.WEEKLY_TAB)
        delay(1500)
        
        // 周常收集×2
        val collect2 = checkColorInArea(DeviceConfig.COLLECT_ALL_AREA, DeviceConfig.COLOR_MISSION_BLUE)
        if (collect2 != null) {
            log("周常收集全部 → 点击2下")
            clickAbs(collect2.first, collect2.second)
            delay(1000)
            clickAbs(collect2.first, collect2.second)
            delay(1500)
        }
        
        click(DeviceConfig.NAV_BACK)
        delay(1000)
        
        log("✅ 任务模块完成")
        onAction?.invoke(TestAction.ModuleDone(TestModule.MISSION))
    }
    
    fun stop() {
        cancelled = true
        isRunning = false
        isPaused = false
        runnerThread?.interrupt()
        runnerThread = null
        log("⛔ 已停止")
    }
    
    fun togglePause() {
        isPaused = !isPaused
        log(if (isPaused) "⏸️ 已暂停" else "▶️ 已继续")
    }
}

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
 * 好友访问 → 小房子→公开招募 → 公招 → 信用商店(小房子→采购中心→信用交易所) →
 * 刷1-7(代理指挥×10) → 小房子→首页→任务 → 领任务 → 结束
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
        private const val MAX_POPUP_CLOSES = 10
    }
    
    // ============ 状态定义 ============
    
    enum class DailyState {
        WAIT_START,       // 等START黄字出现
        WAIT_WAKE,        // 等开始唤醒灰按钮出现
        CLEAR_POPUPS,     // 清活动弹窗（中间偏右上找X）
        BASE_COLLECT,     // 基建收取（铃铛→可收获→会客室）
        CLUE_COLLECT,     // 线索收集（会客室收集中→线索面板→领取/收取/置入/解锁）
        CLUE_EXCHANGE,    // 线索交流（简化版，最后点好友进访问）
        FRIEND_VISIT,     // 好友访问（访问下位循环→小房子→公开招募）
        RECRUIT,          // 公招（处理槽位）
        CREDIT_SHOP,      // 信用商店（小房子→采购中心→信用交易所→购买）
        BATTLE_1_7,       // 刷1-7（终端→主题曲→黑暗时代下→1-7循环→小房子→首页）
        MISSION,          // 领任务（日常×2→周常×2→箭头返回）
        DONE              // 完成
    }
    
    // ============ 测试模块定义 ============
    
    enum class TestModule {
        ENTER_GAME,       // 进游戏
        CLEAR_POPUPS,     // 关弹窗
        BASE_COLLECT,     // 清基建
        CLUE_COLLECT,     // 线索收集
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
    
    /** 最近一次截图是否失败（失败时禁止用固定坐标盲点） */
    @Volatile private var captureFailed = false
    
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
        // 截图偶发失败，重试 3 次；仍失败则标记，避免上层用固定坐标盲点
        var bmp: Bitmap? = null
        for (attempt in 1..3) {
            bmp = ScreenshotHelper.captureScreen(service)
            if (bmp != null) break
            if (attempt < 3) {
                try { Thread.sleep(300) } catch (_: InterruptedException) {}
            }
        }
        if (bmp == null) {
            captureFailed = true
            Log.w(TAG, "截图连续失败3次，可能缺少截图权限")
            return null
        }
        captureFailed = false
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
    
    /**
     * OCR 常见错字归一（ML Kit 会把「候」认成「侯」、「干」认成「千」、「治」认成「冶」…）
     */
    private fun normOcr(s: String): String = s
        .replace(" ", "")
        .replace("侯", "候")
        .replace("千", "干")
        .replace("冶", "治")
        .replace("伅", "位")
        .replace("己", "已")
    
    /** 编辑距离（只用于较短的字符串） */
    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            prev = cur
        }
        return prev[b.length]
    }
    
    /**
     * 判断 OCR 文本是否包含目标文字
     * 先做错字归一，目标长度≥3 时再允许 1 个字误差
     */
    private fun ocrMatch(text: String, target: String): Boolean {
        val t = normOcr(text)
        val g = normOcr(target)
        if (t.contains(g)) return true
        if (g.length < 3 || t.length < g.length) return false
        for (i in 0..(t.length - g.length)) {
            if (editDistance(t.substring(i, i + g.length), g) <= 1) return true
        }
        return false
    }
    
    /**
     * 从 OCR 结果里挑最合适的一个块
     *
     * ML Kit 同时返回「行级块」和「元素级块」。导航栏那种一整行会被识别成一个块，
     * 用 contains 取到行块中心就会点到隔壁图标（公开招募 → 干员寻访）。
     * 规则：中心点落在搜索区域内优先 → 文本完全相同 > 文本最短 > 面积最小
     */
    private fun pickBestOcrMatch(
        blocks: List<OcrHelper.TextBlock>,
        target: String,
        centerArea: android.graphics.Rect? = null
    ): OcrHelper.TextBlock? {
        val candidates = blocks.filter { ocrMatch(it.text, target) }
        if (candidates.isEmpty()) return null
        
        val targetNorm = normOcr(target)
        
        fun inArea(b: OcrHelper.TextBlock): Boolean {
            if (centerArea == null) return true
            val cx = b.boundingBox.centerX()
            val cy = b.boundingBox.centerY()
            return centerArea.contains(cx, cy)
        }
        
        return candidates
            .sortedWith(
                compareByDescending<OcrHelper.TextBlock> { inArea(it) }
                    .thenBy { if (normOcr(it.text) == targetNorm) 0 else 1 }
                    .thenBy { it.text.length }
                    .thenBy { it.boundingBox.width() * it.boundingBox.height() }
            )
            .firstOrNull()
    }

    /** 把当前画面 OCR 到的文字打出来，方便排查"为什么没找到目标文字" */
    private fun logOcrSnapshot(reason: String) {
        val bmp = screenshot()
        if (bmp == null) {
            log("[OCR] $reason，截图失败")
            return
        }
        val texts = OcrHelper.recognizeText(bmp).map { it.text }.distinct().take(20)
        bmp.recycle()
        log("[OCR] $reason，识别到: ${texts.joinToString(" | ")}")
    }
    
    /** 单次截图OCR识别指定文字，返回文字正中心屏幕坐标 */
    private fun checkOcrText(
        targetText: String,
        searchArea: DeviceConfig.PctRect? = null
    ): Pair<Int, Int>? {
        val bmp = screenshot() ?: return null
        val absArea = searchArea?.let { screenToBmpRect(it, bmp) }
        val blocks = OcrHelper.recognizeText(bmp).filter {
            absArea == null || android.graphics.Rect.intersects(it.boundingBox, absArea)
        }
        val hit = pickBestOcrMatch(blocks, targetText, absArea)
        val screenCoord = hit?.let {
            val cx = it.boundingBox.left + it.boundingBox.width() / 2
            val cy = it.boundingBox.top + it.boundingBox.height() / 2
            bmpToScreen(cx, cy, bmp)
        }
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
        var fails = 0
        while (System.currentTimeMillis() - startTime < timeoutMs && isRunning) {
            checkPaused()
            val found = checkOcrText(targetText, searchArea)
            if (found != null) {
                log("✅ OCR识别到'$targetText' → 屏幕坐标(${found.first}, ${found.second})")
                onAction?.invoke(TestAction.Recognize("OCR:$targetText"))
                return found
            }
            fails++
            if (fails % 5 == 1) log("⏳ 等待 OCR '$targetText' ($fails)")
            delay(intervalMs)
        }
        log("❌ OCR识别'$targetText'超时 ${timeoutMs}ms")
        return null
    }

    /** 在区域内找出所有包含目标文字的位置（屏幕坐标，按从上到下、从左到右排序） */
    private fun ocrFindAll(targetText: String, area: DeviceConfig.PctRect): List<Pair<Int, Int>> {
        val bmp = screenshot() ?: return emptyList()
        val absArea = screenToBmpRect(area, bmp)
        val blocks = OcrHelper.recognizeText(bmp).filter {
            ocrMatch(it.text, targetText) &&
                android.graphics.Rect.intersects(it.boundingBox, absArea)
        }
        // 先按「中心在区域内」的块挑，避免行级大块的中心偏到隔壁
        val preferred = blocks.filter { absArea.contains(it.boundingBox.centerX(), it.boundingBox.centerY()) }
            .ifEmpty { blocks }
        val hits = preferred.map {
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
        val rawBlocks = OcrHelper.recognizeText(bmp).filter {
            android.graphics.Rect.intersects(it.boundingBox, absArea)
        }
        // 行级和元素级会重复，按文字去重（保留面积最大的那个）
        val blocks = rawBlocks.groupBy { it.text }.map { (_, v) ->
            v.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }!!
        }

        var found: Pair<Int, Int>? = null
        for (tag in DeviceConfig.RECRUIT_SPECIAL_TAGS) {
            // 标签多为 2-4 字，短标签也允许 1 个字误差（削弱/位移/召唤 等被认错时仍能命中）
            val hit = blocks.firstOrNull { b ->
                ocrMatch(b.text, tag) || run {
                    val t = normOcr(b.text)
                    val g = normOcr(tag)
                    g.length == 2 && t.length == 2 && editDistance(t, g) <= 1
                }
            }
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
        } else {
            log("本轮全部标签: ${blocks.joinToString(" / ") { it.text }}")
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
        val exhausted = blocks.any { ocrMatch(it.text, "人脉") || ocrMatch(it.text, "联络中") }
        val canRefresh = blocks.any { ocrMatch(it.text, "刷新标签") }
        bmp.recycle()

        return if (canRefresh && !exhausted) {
            log("🔄 刷新标签（联络次数可用）")
            click(DeviceConfig.RECRUIT_REFRESH_BTN)
            // 弹出「是否消耗1次联络机会？」→ 点右侧红色 ✓
            delay(600)
            val dialog = waitForOcrText("是否消耗", null, timeoutMs = 3000, intervalMs = 500)
            if (dialog != null) {
                log("✅ 确认消耗联络机会")
                click(DeviceConfig.RECRUIT_REFRESH_CONFIRM)
                delay(800)
            } else {
                log("⚠️ 未出现确认弹窗（可能已直接刷新）")
            }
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
        moduleFlowOverride("ENTER_GAME")?.let { return runModuleFlow(it, "ENTER_GAME") }
        
        val startFound = waitForColorInArea(DeviceConfig.START_SEARCH_AREA, DeviceConfig.COLOR_START_YELLOW, timeoutMs = 60000)
        if (startFound == null) {
            onError?.invoke("等待START超时，请确认游戏已启动")
            return DailyState.DONE
        }
        delay(300)
        clickAbs(startFound.first, startFound.second)
        delay(5000)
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
        delay(20000)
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
        moduleFlowOverride("CLEAR_POPUPS")?.let { return runModuleFlow(it, "CLEAR_POPUPS") }
        
        delay(500) // 等弹窗完全加载

        // v3.58: 若还在游戏加载画面，先等加载完，避免把加载文字误认成弹窗
        waitWhileLoading(90000)

        // v3.53: 右侧「任务」/「基建」卡片可见 = 已在主界面，不再清弹窗
        if (checkMainScreen()) {
            log("✅ 检测到主界面卡片（任务/基建）→ 已在主界面，停止清弹窗")
            enterBase()
            return DailyState.BASE_COLLECT
        }
        
        // Step 1: OCR等待"今日配给"弹窗出现 → 点击确认按钮领取
        // 没识别到就一直等，不跳下一步（进游戏后必有此弹窗）
        val dailyRation = waitForOcrText("今日配给", DeviceConfig.DAILY_RATION_OCR_AREA, timeoutMs = 60000, intervalMs = 800)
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
            checkPaused()

            // v3.58: 加载画面期间不计轮次、不找 X（避免兜底盲点）
            if (isLoadingScreen()) {
                if (!waitWhileLoading(90000)) {
                    log("⚠️ 加载画面等待超时，停止清弹窗")
                    if (isRunning) onError?.invoke("清弹窗：等待加载超时")
                    return DailyState.DONE
                }
                continue
            }
            popupRound++

            // v3.53: 右侧「任务」/「基建」卡片可见 = 已在主界面，直接停止清弹窗
            if (checkMainScreen()) {
                log("✅ 第${popupRound}轮检测到主界面卡片（任务/基建）→ 已在主界面，停止清弹窗")
                enterBase()
                return DailyState.BASE_COLLECT
            }
            
            // 先检查右下角是否有"基建"文字 → 有=已在主界面，直接进基建
            val baseText = checkOcrText("基建", DeviceConfig.MAIN_BASE_SEARCH_AREA)
            if (baseText != null) {
                log("✅ 第${popupRound}轮检测到'基建'文字 → 已在主界面，直接进入基建")
                clickAbs(baseText.first, baseText.second)
                delay(2000)
                return DailyState.BASE_COLLECT
            }
            
            // 不在主界面 → 搜索X按钮并点击
            var xPositions = searchAllPopupX()
            if (xPositions.isEmpty()) {
                // 连续 3 轮识别不到 X → 按固定坐标逐个点一遍（颜色检测失效时的兜底）
                if (popupRound >= 3) {
                    log("⚠️ 连续3轮识别不到X → 改用固定坐标兜底")
                    for ((i, area) in DeviceConfig.POPUP_X_AREAS.withIndex()) {
                        // v3.60: 每次点 X 前先检测主界面（高优先级）
                        if (checkMainScreen()) {
                            log("✅ 点X前检测到主界面 → 点基建进入基建")
                            enterBase()
                            return DailyState.BASE_COLLECT
                        }
                        val cx = (area.leftPct + area.rightPct) / 2f
                        val cy = (area.topPct + area.bottomPct) / 2f
                        log("  → 兜底点击X位置${i + 1} (${"%.1f".format(cx)}%, ${"%.1f".format(cy)}%)")
                        click(DeviceConfig.PctCoord(cx, cy))
                        delay(1200)
                    }
                    delay(1000)
                    // 兜底点完再看一眼是否已到主界面
                    if (checkOcrText("基建", DeviceConfig.MAIN_BASE_SEARCH_AREA) != null) {
                        log("✅ 兜底后已回到主界面")
                        enterBase()
                        return DailyState.BASE_COLLECT
                    }
                    if (popupRound >= 5) {
                        log("⚠️ 兜底多轮无果，按主界面处理")
                        click(DeviceConfig.MAIN_BASE)
                        delay(2000)
                        return DailyState.BASE_COLLECT
                    }
                    continue
                }
                delay(800)
                continue
            }
            
            for ((idx, xFound) in xPositions.withIndex()) {
                // v3.60: 每次点 X 前先检测主界面（高优先级），是则点基建进基建模块
                if (checkMainScreen()) {
                    log("✅ 点X前检测到主界面 → 点基建进入基建")
                    enterBase()
                    return DailyState.BASE_COLLECT
                }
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
    
    /** 清弹窗收尾：OCR 识别「基建」并点击进入基建界面 */
    private fun enterBase() {
        val base = checkOcrText("基建", DeviceConfig.MAIN_BASE_SEARCH_AREA)
        if (base != null) {
            log("✅ 识别到「基建」→ 点击 (${base.first}, ${base.second})")
            clickAbs(base.first, base.second)
        } else {
            log("⚠️ 未识别到「基建」→ 固定坐标兜底")
            click(DeviceConfig.MAIN_BASE)
        }
        delay(6000)
    }

    /** 是否在游戏加载画面（底部「正在尝试…取得神经连接」） */
    private fun isLoadingScreen(): Boolean {
        return ocrBlocksCropped(DeviceConfig.LOADING_OCR_AREA).any {
            ocrMatch(it.first, "正在尝试") || ocrMatch(it.first, "取得神经连接")
        }
    }

    /** 等加载画面结束；超时返回 false */
    private fun waitWhileLoading(timeoutMs: Long): Boolean {
        var logged = false
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            if (!isLoadingScreen()) return true
            if (!logged) {
                log("⏳ 游戏加载中，等待加载完成…")
                logged = true
            }
            delay(1000)
        }
        return !isLoadingScreen()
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
        moduleFlowOverride("BASE_COLLECT")?.let { return runModuleFlow(it, "BASE_COLLECT") }
        
        delay(500)
        
        // Step 1: 点击右上角蓝底铃铛 → 展开底部快捷栏
        // v3.24修复: 点击后验证底部栏是否出现，未出现则重试
        var bellOk = false
        for (attempt in 1..3) {
            if (!isRunning) return DailyState.DONE
            checkPaused()
            
            var bellFound = checkColorInArea(DeviceConfig.BASE_BELL_AREA, DeviceConfig.COLOR_BASE_BELL)
            if (bellFound == null) {
                // 可能界面刚加载完，等 3 秒再看一次
                delay(3000)
                bellFound = checkColorInArea(DeviceConfig.BASE_BELL_AREA, DeviceConfig.COLOR_BASE_BELL)
            }
            if (bellFound != null) {
                log("✅ 找到蓝底铃铛(第${attempt}次) → 点击 (${bellFound.first}, ${bellFound.second})")
                clickAbs(bellFound.first, bellFound.second)
            } else {
                log("⚠️ 未识别到蓝底铃铛，固定位置点击")
                val centerX = (DeviceConfig.BASE_BELL_AREA.leftPct + DeviceConfig.BASE_BELL_AREA.rightPct) / 2
                val centerY = (DeviceConfig.BASE_BELL_AREA.topPct + DeviceConfig.BASE_BELL_AREA.bottomPct) / 2
                click(DeviceConfig.PctCoord(centerX, centerY))
            }
            delay(500)
            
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
        
        // Step 2: 按名字逐个识别底部栏按钮再点（不再靠固定间隔，网卡也不会漏点）
        // 顺序：可收获 → 订单交付 → 干员信赖 → 材料产出 → 队列轮换 → 干员休整
        // 「材料产出」每 48h 才出现一次，识别不到自动跳过；
        // 点它之后会弹「获得物资」，需要多点一次关闭，所以正常共 7 次点击
        var clicked = 0
        for (name in DeviceConfig.BASE_BAR_ITEMS) {
            if (!isRunning) return DailyState.DONE
            checkPaused()

            // 只在底栏第一格识别（点掉一个，下一个会滑进这一格）
            val pos = waitForOcrText(name, DeviceConfig.BASE_BAR_FIRST_SLOT_AREA, timeoutMs = 6000, intervalMs = 500)
            if (pos == null) {
                log("⏭「$name」未出现，跳过")
                continue
            }
            // 等缩进动画结束再点，否则会点到动画中途的位置
            delay(500)
            click(DeviceConfig.BASE_BAR_FIRST_ITEM)
            clicked++
            log("✅ 底部栏[$clicked] 点击「$name」")
            delay(1000)

            // 材料产出会弹「获得物资」，点底部栏原位置关闭
            if (name == "材料产出") {
                delay(500)
                log("📦 关闭「获得物资」弹窗")
                click(DeviceConfig.BASE_BAR_FIRST_ITEM)
                clicked++
                delay(1000)
            }
        }
        log("✅ 底部栏共点击 $clicked 次")

        // 最后在底部栏位置识别「线索」，识别到即可
        val clue = checkOcrText("线索", DeviceConfig.BASE_BOTTOM_BAR_AREA)
        if (clue != null) {
            log("✅ 识别到底部「线索」入口")
        } else {
            log("⚠️ 未识别到底部「线索」")
        }

        delay(500)
        val meetingFound = checkOcrText("会客室", DeviceConfig.BASE_MEETING_ROOM_OCR_AREA)
        if (meetingFound != null) {
            log("✅ 找到'会客室' → 点击 (${meetingFound.first}, ${meetingFound.second})")
            clickAbs(meetingFound.first, meetingFound.second)
        } else {
            log("⚠️ OCR未找到'会客室'，兜底点击固定位置")
            click(DeviceConfig.BASE_MEETING_ROOM)
        }
        delay(1000)
        
        return DailyState.CLUE_COLLECT
    }

    /**
     * ⑤ 线索收集 — v3.55 按截图实现
     * 起点: 会客室房间（图1）
     * 收集中 →（可能图2 线索交流活动→点<）→ 图3 线索面板
     * → 上面按钮(带NEW): 图4 领取 → 回图3
     * → 中间按钮(带NEW): 图5 全部收取 → 回图3
     * → 快捷置入(橙色才点) → 解锁线索(亮才点；不亮点<)
     * → 回会客室，继续好友线索交流
     *
     * → 下一状态: CLUE_EXCHANGE
     */
    private fun handleClueCollect(): DailyState {
        log("=== 线索收集 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.CLUE_COLLECT))
        moduleFlowOverride("CLUE_COLLECT")?.let { return runModuleFlow(it, "CLUE_COLLECT") }
        delay(300)

        // 0) 确认在会客室房间（图1）
        if (!ensureClueScreen("会客室房间", 1000,
                "收集中" to DeviceConfig.CLUE_ROOM_COLLECT_AREA,
                "会客室" to DeviceConfig.CLUE_ROOM_TITLE_AREA)) return DailyState.DONE

        // 1) 点左下角「收集中」
        log("点左下角收集中")
        delay(200)
        click(DeviceConfig.CLUE_ROOM_COLLECT_BTN)
        delay(1500)

        // 2) 可能进图2（线索交流活动）或直接进图3（线索面板）
        var onBoard = false
        val deadline = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            if (checkClueEvent()) {
                log("识别到线索交流活动页 → 点左上角<")
                delay(200)
                click(DeviceConfig.NAV_BACK)
                delay(1500)
                onBoard = ensureClueScreen("线索面板(图3)", 5000,
                        "解锁线索" to DeviceConfig.CLUE_BOARD_UNLOCK_AREA,
                        "快捷置入" to DeviceConfig.CLUE_BOARD_QUICK_AREA)
                break
            }
            if (checkClueBoard()) { onBoard = true; break }
            delay(400)
        }
        if (!onBoard) {
            log("❌ 没识别到线索面板，已停止")
            if (isRunning) onError?.invoke("线索收集：没识别到线索面板")
            return DailyState.DONE
        }
        log("✅ 界面确认：线索面板")

        // 3) 上面按钮：有 NEW 才点 → 图4 → 点领取 → 自动回图3
        if (hasNewBadge(DeviceConfig.CLUE_TOP_NEW_AREA)) {
            log("上面按钮有 NEW → 点它进图4")
            delay(200)
            click(DeviceConfig.CLUE_TOP_BTN)
            if (!ensureClueScreen("线索领取弹窗(图4)", 5000,
                    "领取" to DeviceConfig.CLUE_RECEIVE_AREA)) return DailyState.DONE
            delay(200)
            clickOcrConfirmed("领取", DeviceConfig.CLUE_RECEIVE_AREA, DeviceConfig.CLUE_RECEIVE_BTN, timeoutMs = 3000)
            delay(1500)
            if (!ensureClueScreen("线索面板(图3)", 5000,
                    "解锁线索" to DeviceConfig.CLUE_BOARD_UNLOCK_AREA,
                    "快捷置入" to DeviceConfig.CLUE_BOARD_QUICK_AREA)) return DailyState.DONE
        } else {
            log("上面按钮没有 NEW，跳过")
        }

        // 4) 中间按钮：有 NEW 才点 → 图5 → 点全部收取 → 自动回图3
        if (hasNewBadge(DeviceConfig.CLUE_MIDDLE_NEW_AREA)) {
            log("中间按钮有 NEW → 点它进图5")
            delay(200)
            click(DeviceConfig.CLUE_MIDDLE_BTN)
            if (!ensureClueScreen("接收线索页(图5)", 5000,
                    "接收线索" to DeviceConfig.CLUE_RECEIVE_PAGE_AREA,
                    "全部收取" to DeviceConfig.CLUE_TAKE_ALL_AREA)) return DailyState.DONE
            delay(200)
            clickOcrConfirmed("全部收取", DeviceConfig.CLUE_TAKE_ALL_AREA, DeviceConfig.CLUE_TAKE_ALL_BTN, timeoutMs = 3000)
            delay(1500)
            // v3.60: 全部收取后先点屏幕中心返回，再回图3
            log("点屏幕中心返回")
            delay(200)
            click(DeviceConfig.CLUE_RETURN_CENTER)
            delay(1500)
            if (!ensureClueScreen("线索面板(图3)", 5000,
                    "解锁线索" to DeviceConfig.CLUE_BOARD_UNLOCK_AREA,
                    "快捷置入" to DeviceConfig.CLUE_BOARD_QUICK_AREA)) return DailyState.DONE
        } else {
            log("中间按钮没有 NEW，跳过")
        }

        // 5) 快捷置入：橙色才点
        if (isOrangeInArea(DeviceConfig.CLUE_QUICK_INSERT_AREA)) {
            log("快捷置入是橙色 → 点击")
            delay(200)
            click(DeviceConfig.CLUE_QUICK_INSERT_BTN)
            delay(1500)
        } else {
            log("快捷置入是灰色（已置入过），跳过")
        }

        // 6) 解锁线索：亮白才点；不亮则点左上角<
        if (averageBrightnessInArea(DeviceConfig.CLUE_UNLOCK_LIT_AREA) > 170) {
            log("解锁线索亮着 → 点击")
            delay(200)
            click(DeviceConfig.CLUE_UNLOCK_BTN)
            delay(1500)
        } else {
            log("解锁线索不亮 → 点左上角<返回")
            delay(200)
            click(DeviceConfig.NAV_BACK)
            delay(1500)
        }
        if (!ensureClueScreen("会客室房间(图1)", 5000,
                "收集中" to DeviceConfig.CLUE_ROOM_COLLECT_AREA,
                "会客室" to DeviceConfig.CLUE_ROOM_TITLE_AREA)) return DailyState.DONE

        log("✅ 线索收集完成")
        return DailyState.CLUE_EXCHANGE
    }

    /** 点之前确认界面（线索收集专用提示语）；识别不到继续识别最多 30 秒 */
    private fun ensureClueScreen(desc: String, timeoutMs: Long, vararg features: Pair<String, DeviceConfig.PctRect>): Boolean {
        if (waitForFeature(maxOf(timeoutMs, 30000L), *features)) {
            log("✅ 界面确认：$desc")
            return true
        }
        log("❌ 未检测到「$desc」界面，已停止（不盲点）")
        if (isRunning) onError?.invoke("线索收集：未检测到「$desc」界面，已停止")
        return false
    }

    /** 是否在线索面板（图3）：中下方「解锁线索」或右下「快捷置入」 */
    private fun checkClueBoard(): Boolean {
        delay(200)
        return checkOcrText("解锁线索", DeviceConfig.CLUE_BOARD_UNLOCK_AREA) != null ||
            checkOcrText("快捷置入", DeviceConfig.CLUE_BOARD_QUICK_AREA) != null
    }

    /** 是否在线索交流活动页（图2） */
    private fun checkClueEvent(): Boolean {
        delay(200)
        return checkOcrText("线索交流活动", DeviceConfig.CLUE_EVENT_AREA) != null ||
            checkOcrText("访问人数", DeviceConfig.CLUE_EVENT_AREA) != null
    }

    /** 区域里某类颜色的像素占比（截图一次） */
    private fun colorRatioInArea(area: DeviceConfig.PctRect, pred: (Int, Int, Int) -> Boolean): Float {
        delay(200)
        val bmp = screenshot() ?: return 0f
        val abs = screenToBmpRect(area, bmp)
        var hit = 0
        var total = 0
        var y = abs.top.coerceAtLeast(0)
        val bottom = abs.bottom.coerceAtMost(bmp.height)
        while (y < bottom) {
            var x = abs.left.coerceAtLeast(0)
            val right = abs.right.coerceAtMost(bmp.width)
            while (x < right) {
                val c = bmp.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (pred(r, g, b)) hit++
                total++
                x += 3
            }
            y += 3
        }
        bmp.recycle()
        return if (total > 0) hit.toFloat() / total else 0f
    }

    /** 区域平均亮度（解锁线索亮/暗判定） */
    private fun averageBrightnessInArea(area: DeviceConfig.PctRect): Int {
        delay(200)
        val bmp = screenshot() ?: return 0
        val abs = screenToBmpRect(area, bmp)
        var sum = 0L
        var total = 0
        var y = abs.top.coerceAtLeast(0)
        val bottom = abs.bottom.coerceAtMost(bmp.height)
        while (y < bottom) {
            var x = abs.left.coerceAtLeast(0)
            val right = abs.right.coerceAtMost(bmp.width)
            while (x < right) {
                val c = bmp.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                sum += (r + g + b) / 3
                total++
                x += 3
            }
            y += 3
        }
        bmp.recycle()
        return if (total > 0) (sum / total).toInt() else 0
    }

    /** NEW 标是深红色，区域内红色占比超过 20% 即认为带 NEW */
    private fun hasNewBadge(area: DeviceConfig.PctRect): Boolean =
        colorRatioInArea(area) { r, g, b -> r in 80..180 && g < 60 && b < 90 && r > g + 50 } > 0.2f

    /** 快捷置入按钮是否为橙色 */
    private fun isOrangeInArea(area: DeviceConfig.PctRect): Boolean =
        colorRatioInArea(area) { r, g, b -> r > 170 && g in 60..160 && b < 80 } > 0.25f
    
    /**
     * ⑤ 好友线索交流 — v3.30 真机实测重写
     * 会客室左下「好友」→「好友列表」→ 第一行右侧倒数第二个按钮 → 进入对方基建
     * → 下一状态: FRIEND_VISIT（在对方基建里循环点「访问下位」）
     */
    private fun handleClueExchange(): DailyState {
        log("=== 好友线索交流 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.CLUE_EXCHANGE))
        moduleFlowOverride("CLUE_EXCHANGE")?.let { return runModuleFlow(it, "CLUE_EXCHANGE") }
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
        moduleFlowOverride("FRIEND_VISIT")?.let { return runModuleFlow(it, "FRIEND_VISIT") }

        val visits = doFriendVisits()

        finishFriendVisitNav()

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

    /**
     * 好友访问收尾（状态机与测试模块共用）：
     * 确认页面加载完成 → 点小房子 → 导航栏点公开招募
     */
    private fun finishFriendVisitNav() {
        if (!isRunning) return
        // 第 11 次点击后页面还在加载，先等 5 秒，否则会在加载中点小房子
        delay(5000)
        waitVisitPageReady()
        if (!isRunning) return

        log("点小房子打开导航栏")
        val homeTab = checkOcrText("首页", DeviceConfig.NAV_HOME_TAB_AREA)
        if (homeTab != null) {
            clickAbs(homeTab.first, homeTab.second)
        } else {
            click(DeviceConfig.NAV_HOME_TAB)
        }
        delay(1500)

        openRecruitFromNav()
    }

    /** 从导航栏进入公开招募 */
    private fun openRecruitFromNav() {
        clickOcrConfirmed("公开招募", DeviceConfig.NAV_RECRUIT_OCR_AREA, DeviceConfig.NAV_RECRUIT, timeoutMs = 30000)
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
        moduleFlowOverride("RECRUIT")?.let { return runModuleFlow(it, "RECRUIT") }
        delay(800)

        doRecruit()
        if (!isRunning) return DailyState.DONE

        // 不再自己点返回/采购中心：交给信用商店模块从公招页导航过去
        // （v3.49 起 handleCreditShop 从公招列表页起跑）
        log("公招完成，进入信用商店（由下一个模块点击小房子）")

        return DailyState.CREDIT_SHOP
    }

    /** 公招核心流程：领取已完成 + 4 个空位各招一次（状态机与测试模块共用） */
    private fun doRecruit() {
        // 先确认在公招列表界面，避免在别的界面盲点
        if (!waitRecruitScreen()) {
            log("❌ 未检测到公开招募界面，已中止（请先进入公招列表）")
            onError?.invoke("请先进入公开招募界面")
            return
        }
        collectRecruitCandidates()

        for (i in 1..4) {
            if (!isRunning) return
            checkPaused()
            log("--- 开始招募第 $i/4 位 ---")
            recruitOneSlot(i)
        }
    }

    /**
     * 确认当前在公开招募列表界面（标题「公开招募」或「开始招募干员/聘用候选人」）
     * 最多等 5 秒，找不到就返回 false
     */
    private fun waitRecruitScreen(): Boolean {
        // v3.59: 进公招时页面可能还在加载，不急着中止，最多等 30 秒
        val deadline = System.currentTimeMillis() + 30000
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            // 只认列表页独有的特征，避免顶部导航栏的「公开招募」误判
            if (checkOcrText("聘用候选人", DeviceConfig.RECRUIT_SCREEN_OCR_AREA) != null) {
                log("✅ 已确认在公招列表界面（找到「聘用候选人」）")
                return true
            }
            if (checkOcrText("开始招募干员", DeviceConfig.RECRUIT_SCREEN_OCR_AREA) != null) {
                log("✅ 已确认在公招列表界面（找到「开始招募干员」）")
                return true
            }
            delay(800)
        }
        return false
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
            } else if (captureFailed) {
                log("❌ 截图失败，无法识别「聘用候选人」，中止公招")
                onError?.invoke("截图失败，已中止公招")
                return
            } else {
                // OCR 没认出来 → 按固定槽位逐个处理（列表永远 4 个位）
                logOcrSnapshot("未找到「聘用候选人」，改用第 $round 个固定槽位")
                val coord = DeviceConfig.RECRUIT_HIRE_BUTTONS[round - 1]
                target = Pct2Abs(coord)
            }
            log("✅ 点击「聘用候选人」(${target.first}, ${target.second})")
            clickAbs(target.first, target.second)
            delay(500)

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
            delay(500)
        }
    }

    /** 开一个空位的招募：选标签 → 刷到特殊标签或次数用尽 → 设 9 小时 → 确认 */
    private fun recruitOneSlot(index: Int): Boolean {
        val starts = ocrFindAll("开始招募干员", DeviceConfig.RECRUIT_LIST_OCR_AREA)
        val target: Pair<Int, Int>
        if (starts.isNotEmpty()) {
            target = starts.first()
        } else if (captureFailed) {
            log("❌ 截图失败，无法识别「开始招募干员」，中止公招")
            onError?.invoke("截图失败，已中止公招")
            return false
        } else {
            // OCR 没认出来 → 用与本次序号对应的固定槽位
            logOcrSnapshot("未找到「开始招募干员」，改用第 $index 个固定槽位")
            target = Pct2Abs(DeviceConfig.RECRUIT_SLOT_BUTTONS[(index - 1).coerceIn(0, 3)])
        }
        log("✅ 第 $index 位：点击「开始招募干员」(${target.first}, ${target.second})")
        clickAbs(target.first, target.second)
        delay(500)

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
        delay(500)
        // 右下角蓝色带勾确认
        click(DeviceConfig.RECRUIT_CONFIRM_BTN)
        delay(500)

        log("✅ 第 $index 位招募已开始")
        return true
    }

    /**
     * ⑧ 信用商店 — v3.49 按真机录制重做
     *
     * 起点：公招列表页
     * 小房子 → 采购中心 → 信用交易所 → 收取信用
     * → 上排 5 格从右到左全买（信用够，不看价格）
     * → 下排 5 格从左到右：商品价 ≤ 信用才买，不够就结束
     *
     * → 下一状态: BATTLE_1_7（一键日常里接刷 1-7；单模块测试忽略）
     */
    private fun handleCreditShop(): DailyState {
        log("=== 信用商店 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.CREDIT_SHOP))
        moduleFlowOverride("CREDIT_SHOP")?.let { return runModuleFlow(it, "CREDIT_SHOP") }

        if (!enterCreditShop()) {
            if (isRunning) onError?.invoke("未进入信用交易所，请先站在公开招募列表页")
            return DailyState.DONE
        }
        if (!isRunning) return DailyState.DONE

        collectCredit()
        if (!isRunning) return DailyState.DONE

        var bought = 0

        // 上排 5 格：从右到左全买（用户确认信用够买完上排，不看价格）
        for (col in 4 downTo 0) {
            if (!isRunning) return DailyState.DONE
            checkPaused()
            when (buyCard(1, col, null)) {
                BuyResult.BOUGHT -> bought++
                BuyResult.SOLD_OUT -> log("⚠️ 上排第 ${col + 1} 格已售罄，跳过")
                BuyResult.TOO_EXPENSIVE -> log("⚠️ 上排第 ${col + 1} 格信用不够，跳过")
                BuyResult.NO_DIALOG -> log("⚠️ 上排第 ${col + 1} 格没弹出详情，跳过")
                BuyResult.FAILED -> log("⚠️ 上排第 ${col + 1} 格未确认买到")
            }
        }

        // 下排 5 格：从左到右，价格 ≤ 信用才买，不够就结束
        for (col in 0..4) {
            if (!isRunning) return DailyState.DONE
            checkPaused()

            val credit = readCreditAmount()
            if (credit == null) {
                log("⚠️ 信用数读不出来，跳过卡片预检，改由弹窗售价判断")
            } else {
                val cardPrice = readCardPrice(2, col)
                if (cardPrice != null) {
                    log("下排第 ${col + 1} 格：价格 $cardPrice，信用 $credit")
                    if (cardPrice > credit) {
                        log("💤 信用不够（$credit < $cardPrice），结束信用商店")
                        break
                    }
                }
            }

            when (buyCard(2, col, credit)) {
                BuyResult.BOUGHT -> bought++
                BuyResult.SOLD_OUT -> log("⚠️ 下排第 ${col + 1} 格已售罄，跳过")
                BuyResult.TOO_EXPENSIVE -> {
                    log("💤 信用不够（弹窗售价超了），结束信用商店")
                    break
                }
                BuyResult.NO_DIALOG -> log("⚠️ 下排第 ${col + 1} 格没弹出详情，跳过")
                BuyResult.FAILED -> log("⚠️ 下排第 ${col + 1} 格未确认买到")
            }
        }

        log("✅ 信用商店完成，共买 $bought 件物品")
        return DailyState.BATTLE_1_7
    }

    /** 单格购买结果 */
    private enum class BuyResult { BOUGHT, SOLD_OUT, TOO_EXPENSIVE, NO_DIALOG, FAILED }

    /**
     * 从公招页进信用交易所：小房子 → 采购中心 → 信用交易所
     * @return 是否成功到达信用交易所
     */
    private fun enterCreditShop(): Boolean {
        log("点公招页小房子打开导航栏")
        click(DeviceConfig.CREDIT_HOME_BTN)
        delay(1800)

        clickOcrConfirmed("采购中心", DeviceConfig.CREDIT_NAV_OCR_AREA, DeviceConfig.CREDIT_NAV_SHOP, timeoutMs = 5000)
        delay(1600)

        clickOcrConfirmed("信用交易所", DeviceConfig.CREDIT_TAB_OCR_AREA, DeviceConfig.CREDIT_TAB, timeoutMs = 5000)
        delay(1500)

        if (!waitCreditShopScreen()) {
            log("❌ 未检测到信用交易所界面，已中止")
            return false
        }
        return true
    }

    /** 等信用交易所界面出现（右下角「库存更新倒计时」或左下角「干员解锁进度」） */
    private fun waitCreditShopScreen(timeoutMs: Long = 30000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            if (checkOcrText("库存更新倒计时", DeviceConfig.CREDIT_SCREEN_OCR_AREA) != null ||
                checkOcrText("干员解锁进度", DeviceConfig.CREDIT_SCREEN_OCR_AREA_LEFT) != null) {
                return true
            }
            delay(400)
        }
        return false
    }

    /** 点「收取信用」，再点掉「获得信用」弹窗 */
    private fun collectCredit() {
        val btn = checkOcrText("收取信用", DeviceConfig.CREDIT_COLLECT_OCR_AREA)
        if (btn != null) {
            log("✅ 找到「收取信用」→ 点击")
            clickAbs(btn.first, btn.second)
        } else {
            log("⚠️ 未识别到「收取信用」→ 固定坐标兜底")
            click(DeviceConfig.CREDIT_COLLECT_BTN)
        }
        delay(1000)

        if (waitAndDismissObtainPopup(3000)) {
            log("✅ 已点掉获得信用弹窗")
        } else {
            log("⚠️ 未见获得信用弹窗（可能没有可收取的信用）")
        }
    }

    /**
     * 买一格商品：点卡片 → 等详情弹窗 →（按需看售价）→ 点「购买物品」→ 点掉获得物资弹窗
     * @param row 1=上排 2=下排
     * @param limitCredit 当前信用；不为 null 时弹窗售价 > 信用就关弹窗返回 TOO_EXPENSIVE
     */
    private fun buyCard(row: Int, col: Int, limitCredit: Int?): BuyResult {
        val card = if (row == 1) DeviceConfig.CREDIT_CARD_ROW1[col] else DeviceConfig.CREDIT_CARD_ROW2[col]
        log("点第 $row 排第 ${col + 1} 格")
        click(card)
        delay(700)

        // 等详情弹窗：OCR 到「售价」才算弹出来
        val priceHit = waitForOcrText("售价", DeviceConfig.CREDIT_DIALOG_PRICE_AREA, timeoutMs = 2500, intervalMs = 300)
        if (priceHit == null) {
            log("⚠️ 没弹出商品详情（可能已售罄）")
            return BuyResult.NO_DIALOG
        }

        if (limitCredit != null) {
            val price = readDialogPrice()
            if (price == null) {
                log("⚠️ 弹窗售价读不出来，继续尝试购买")
            } else if (price > limitCredit) {
                log("💤 售价 $price > 信用 $limitCredit，不买")
                pressBack()
                delay(400)
                return BuyResult.TOO_EXPENSIVE
            } else {
                log("售价 $price ≤ 信用 $limitCredit，买")
            }
        }

        // 购买按钮：橙色校验（售罄时按钮变灰），OCR 定位点击
        val buyEnabled = checkColorInArea(DeviceConfig.CREDIT_BUY_AREA, DeviceConfig.COLOR_CREDIT_BUY) != null
        if (!buyEnabled) {
            log("⚠️ 购买按钮不是橙色（已售罄/不可买）")
            pressBack()
            delay(400)
            return BuyResult.SOLD_OUT
        }
        val buyBtn = checkOcrText("购买物品", DeviceConfig.CREDIT_BUY_AREA)
        if (buyBtn != null) {
            clickAbs(buyBtn.first, buyBtn.second)
        } else {
            log("⚠️ 未识别到「购买物品」→ 固定坐标兜底")
            click(DeviceConfig.CREDIT_BUY_BTN)
        }
        delay(1200)

        if (waitAndDismissObtainPopup(3000)) {
            log("✅ 购买成功")
            return BuyResult.BOUGHT
        }
        log("⚠️ 未见「获得物资」弹窗（可能信用不足）")
        return BuyResult.FAILED
    }

    /** 等「获得物资/获得信用」弹窗出现，出现了就点底部打勾 */
    private fun waitAndDismissObtainPopup(timeoutMs: Long = 3000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            val bmp = screenshot()
            if (bmp != null) {
                val absArea = screenToBmpRect(DeviceConfig.CREDIT_OBTAIN_TITLE_AREA, bmp)
                val hit = OcrHelper.recognizeText(bmp).any {
                    absArea.contains(it.boundingBox.centerX(), it.boundingBox.centerY()) &&
                        (ocrMatch(it.text, "获得物资") || ocrMatch(it.text, "获得信用"))
                }
                bmp.recycle()
                if (hit) {
                    click(DeviceConfig.CREDIT_OBTAIN_OK)
                    delay(700)
                    return true
                }
            }
            delay(300)
        }
        return false
    }

    /** 系统返回键（关商品详情弹窗用） */
    private fun pressBack() {
        try {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            log("🔙 返回键关闭弹窗")
        } catch (e: Exception) {
            log("⚠️ 返回键失败: ${e.message}")
        }
    }

    /** 读右上角信用数（499/300 → 499） */
    private fun readCreditAmount(): Int? {
        for ((text, _, _) in ocrBlocksIn(DeviceConfig.CREDIT_AMOUNT_AREA)) {
            val n = firstNumber(text)
            if (n != null) return n
        }
        return null
    }

    /**
     * 读卡片下方价格条。
     * 打折商品是「划线原价 + 现价」两个数字（如 160 40），OCR 容易粘成 "16040"。
     * 单块且超过 3 位、或读不出数字 → 返回 null，交给弹窗「售价」判定。
     */
    private fun readCardPrice(row: Int, col: Int): Int? {
        val area = if (row == 1) DeviceConfig.CREDIT_PRICE_ROW1[col] else DeviceConfig.CREDIT_PRICE_ROW2[col]
        val blocks = ocrBlocksIn(area).filter { firstNumber(it.first) != null }
        if (blocks.isEmpty()) return null
        // 多块时最右边那块是现价
        val target = if (blocks.size == 1) blocks[0] else blocks.maxByOrNull { it.second } ?: return null
        val digits = target.first.filter { it in '0'..'9' }
        return if (digits.length in 1..3) digits.toIntOrNull() else null
    }

    /** 读详情弹窗里的「售价」数字 */
    private fun readDialogPrice(): Int? {
        for ((text, _, _) in ocrBlocksIn(DeviceConfig.CREDIT_DIALOG_PRICE_AREA)) {
            val n = firstNumber(text)
            if (n != null) return n
        }
        return null
    }

    /** 取字符串里第一段连续数字 */
    private fun firstNumber(s: String): Int? {
        val sb = StringBuilder()
        for (c in s) {
            if (c in '0'..'9') {
                sb.append(c)
            } else if (sb.isNotEmpty()) {
                break
            }
        }
        return sb.toString().toIntOrNull()
    }

    /** 识别区域内的文字块，返回 (文本, 屏幕中心 x, 屏幕中心 y)，按 x 从左到右排序 */
    private fun ocrBlocksIn(area: DeviceConfig.PctRect): List<Triple<String, Int, Int>> {
        val bmp = screenshot() ?: return emptyList()
        val absArea = screenToBmpRect(area, bmp)
        val blocks = OcrHelper.recognizeText(bmp)
            .filter { absArea.contains(it.boundingBox.centerX(), it.boundingBox.centerY()) }
            .map {
                val (sx, sy) = bmpToScreen(it.boundingBox.centerX(), it.boundingBox.centerY(), bmp)
                Triple(it.text, sx, sy)
            }
            .sortedBy { it.second }
        bmp.recycle()
        return blocks
    }

    /**
     * 裁图后只识别指定区域里的文字。
     * 解决「整行导航栏被认成一个块」导致点击中心歪到隔壁（通病）。
     * 返回 (文本, 屏幕中心 x, 屏幕中心 y)，按 x 从左到右排序。
     */
    private fun ocrBlocksCropped(area: DeviceConfig.PctRect): List<Triple<String, Int, Int>> {
        val bmp = screenshot() ?: return emptyList()
        val abs = screenToBmpRect(area, bmp)
        val left = abs.left.coerceAtLeast(0)
        val top = abs.top.coerceAtLeast(0)
        val right = abs.right.coerceAtMost(bmp.width)
        val bottom = abs.bottom.coerceAtMost(bmp.height)
        if (right - left <= 4 || bottom - top <= 4) {
            bmp.recycle()
            return emptyList()
        }
        val crop = Bitmap.createBitmap(bmp, left, top, right - left, bottom - top)
        val blocks = OcrHelper.recognizeText(crop)
            .map {
                val (sx, sy) = bmpToScreen(it.boundingBox.centerX() + left, it.boundingBox.centerY() + top, bmp)
                Triple(it.text, sx, sy)
            }
            .sortedBy { it.second }
        crop.recycle()
        bmp.recycle()
        return blocks
    }

    /**
     * 点 OCR 目标：裁图识别 + 连续两帧位置一致才点（避开导航栏展开动画），
     * 超时则用录制验证过的固定点兜底。
     */
    private fun clickOcrItem(
        label: String,
        area: DeviceConfig.PctRect,
        fallback: DeviceConfig.PctCoord,
        timeoutMs: Long = 4000
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last: Triple<String, Int, Int>? = null
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            val hit = ocrBlocksCropped(area).firstOrNull { ocrMatch(it.first, label) }
            if (hit != null) {
                if (last != null &&
                    kotlin.math.abs(last.second - hit.second) <= 20 &&
                    kotlin.math.abs(last.third - hit.third) <= 20) {
                    log("✅ 识别到「$label」→ 点击 (${hit.second}, ${hit.third})")
                    clickAbs(hit.second, hit.third)
                    return true
                }
                last = hit
            } else {
                last = null
            }
            delay(300)
        }
        log("⚠️ 未识别到「$label」→ 固定坐标兜底")
        click(fallback)
        return false
    }

    /** 是否在主界面：右侧「任务」或「基建」卡片任一可见（裁图 OCR，弹窗盖住时看不到） */
    private fun checkMainScreen(): Boolean {
        val bmp = screenshot() ?: return false
        val hit = ocrMatchInCrop(bmp, "任务", DeviceConfig.MAIN_MISSION_CARD_AREA) ||
            ocrMatchInCrop(bmp, "基建", DeviceConfig.MAIN_BASE_CARD_AREA)
        bmp.recycle()
        return hit
    }

    /** 在已截好的图里，裁剪到指定区域再 OCR，看是否包含目标文字（避免整行被认成一块） */
    private fun ocrMatchInCrop(bmp: Bitmap, label: String, area: DeviceConfig.PctRect): Boolean {
        val abs = screenToBmpRect(area, bmp)
        val left = abs.left.coerceAtLeast(0)
        val top = abs.top.coerceAtLeast(0)
        val right = abs.right.coerceAtMost(bmp.width)
        val bottom = abs.bottom.coerceAtMost(bmp.height)
        if (right - left <= 4 || bottom - top <= 4) return false
        val crop = Bitmap.createBitmap(bmp, left, top, right - left, bottom - top)
        val hit = OcrHelper.recognizeText(crop).any { ocrMatch(it.text, label) }
        crop.recycle()
        return hit
    }

    /**
     * 等界面特征出现：任一 (文字, 区域) 命中即返回 true。
     * 一次截图，按特征区域逐块裁剪后再 OCR，避免「整行认成一块」把文字中心带偏。
     */
    private fun waitForFeature(timeoutMs: Long, vararg features: Pair<String, DeviceConfig.PctRect>): Boolean {
        // 点完立刻识别容易截到动画中间帧，识别前先等 0.2s
        delay(200)
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            val bmp = screenshot()
            if (bmp != null) {
                val matched = features.any { (label, area) -> ocrMatchInCrop(bmp, label, area) }
                bmp.recycle()
                if (matched) return true
            }
            delay(400)
        }
        return false
    }

    /** 点之前确认当前界面；看不到特征不马上中止，继续识别最多 30 秒 */
    private fun ensureScreen(desc: String, timeoutMs: Long, vararg features: Pair<String, DeviceConfig.PctRect>): Boolean {
        if (waitForFeature(maxOf(timeoutMs, 30000L), *features)) {
            log("✅ 界面确认：$desc")
            return true
        }
        log("❌ 未检测到「$desc」界面，已停止（不盲点）")
        if (isRunning) onError?.invoke("刷1-7：未检测到「$desc」界面，已停止")
        return false
    }

    /** 等主界面出现（右侧「任务」/「基建」卡片可见） */
    private fun waitForMainScreen(timeoutMs: Long = 4000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            if (checkMainScreen()) return true
            delay(300)
        }
        return false
    }

    /**
     * 确认裁剪区域里有目标文字后，点录制验证过的固定坐标（不用 OCR 中心，杜绝点歪）。
     * @return 超时没等到文字返回 false
     */
    private fun clickOcrConfirmed(label: String, area: DeviceConfig.PctRect, coord: DeviceConfig.PctCoord, timeoutMs: Long = 5000): Boolean {
        if (!waitForFeature(timeoutMs, label to area)) {
            log("❌ 未识别到「$label」，不点击")
            return false
        }
        log("✅ 确认「$label」在界面 → 点击固定坐标 (${coord.xPct}%, ${coord.yPct}%)")
        click(coord)
        return true
    }
    
    /**
     * ⑨ 刷1-7 — v3.51 每步点击前先确认界面（代理指挥 ×10，游戏自己打）
     *
     * 起点：信用商店页
     * 小房子 → 导航栏终端 → 主题曲 → 黑暗时代下 → 前往章节 → 1-7
     * → 开始行动(蓝) → 编队页开始行动(橙) → 等「行动结束」
     * → 点右方继续 → 等回关卡 → 小房子 → 导航栏首页 → 主界面
     *
     * 每一步都先 ensureScreen 确认特征，认不出就报错停住，不盲点。
     * → 下一状态: MISSION（一键日常里接领任务）
     */
    private fun handleBattle17(): DailyState {
        log("=== 刷1-7 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.BATTLE_1_7))
        moduleFlowOverride("BATTLE_1_7")?.let { return runModuleFlow(it, "BATTLE_1_7") }

        // 0) 起点必须在信用商店界面
        if (!ensureScreen("信用商店", 3000,
                "库存更新倒计时" to DeviceConfig.CREDIT_SCREEN_OCR_AREA,
                "干员解锁进度" to DeviceConfig.CREDIT_SCREEN_OCR_AREA_LEFT)) return DailyState.DONE

        // 1) 小房子 → 导航栏 → 终端
        log("点小房子打开导航栏")
        delay(200)
        click(DeviceConfig.CREDIT_HOME_BTN)
        if (!ensureScreen("导航栏", 5000, "首页" to DeviceConfig.NAV_BAR_HOME_OCR_AREA)) return DailyState.DONE
        // 测试时 App 顶栏会遮住「终端」文字，OCR 认不到；用「首页」确认导航已展开后点录制坐标
        log("点导航栏「终端」")
        delay(200)
        click(DeviceConfig.BATTLE_NAV_TERMINAL)

        // 2) 终端首页 → 底部主题曲 tab
        if (!ensureScreen("终端首页", 6000,
                "终端" to DeviceConfig.BATTLE_TERMINAL_TAB_AREA)) return DailyState.DONE
        log("点主题曲tab")
        delay(200)
        click(DeviceConfig.TERM_THEME_TAB)

        // 3) 主题曲列表 → 黑暗时代下
        if (!ensureScreen("主题曲列表", 6000,
                "主题曲" to DeviceConfig.BATTLE_THEME_TITLE_AREA,
                "为了明日" to DeviceConfig.BATTLE_THEME_TITLE_AREA)) return DailyState.DONE
        log("点黑暗时代下")
        delay(200)
        click(DeviceConfig.DARK_AGE_BELOW)

        // 4) 章节页 → 前往章节
        if (!ensureScreen("黑暗时代下章节页", 6000,
                "前往章节" to DeviceConfig.BATTLE_CHAPTER_OCR_AREA)) return DailyState.DONE
        log("点前往章节")
        delay(200)
        click(DeviceConfig.GO_TO_CHAPTER)

        // 5) 关卡地图 → 1-7
        if (!ensureScreen("关卡地图", 6000,
                "当前进度" to DeviceConfig.BATTLE_MAP_OCR_AREA,
                "EPISODE" to DeviceConfig.BATTLE_MAP_OCR_AREA,
                "TR-9" to DeviceConfig.BATTLE_MAP_NODE_AREA)) return DailyState.DONE
        log("点1-7关卡")
        delay(200)
        click(DeviceConfig.STAGE_1_7)

        // 6) 关卡详情 → 开始行动（蓝）
        if (!ensureScreen("关卡详情", 6000,
                "代理指挥" to DeviceConfig.BATTLE_DETAIL_OCR_AREA)) return DailyState.DONE
        val startBlue = checkOcrText("开始行动", DeviceConfig.BATTLE_START_BLUE_AREA)
        if (startBlue != null) {
            log("✅ OCR找到开始行动(蓝) → 点击")
            delay(200)
            clickAbs(startBlue.first, startBlue.second)
        } else {
            log("⚠️ 未识别到开始行动(蓝) → 固定坐标兜底")
            delay(200)
            click(DeviceConfig.BATTLE_START_BLUE_BTN)
        }

        // 7) 编队页 → 开始行动（橙，代理指挥 ×10 不动）
        // 按钮文字是竖排两行，OCR 会拆成「开始」「行动」，所以只匹配「开始」
        if (!ensureScreen("编队界面", 6000,
                "快捷编队" to DeviceConfig.BATTLE_SQUAD_TOP_AREA,
                "本次行动配置不可更改" to DeviceConfig.BATTLE_SQUAD_BOTTOM_AREA)) return DailyState.DONE
        val startOrange = checkOcrText("开始", DeviceConfig.BATTLE_SQUAD_START_AREA)
        if (startOrange != null) {
            log("✅ OCR找到开始行动(橙) → 点击")
            delay(200)
            clickAbs(startOrange.first, startOrange.second)
        } else {
            log("⚠️ 未识别到开始行动(橙) → 固定坐标兜底")
            delay(200)
            click(DeviceConfig.BATTLE_SQUAD_START_BTN)
        }

        // 8) 等「行动结束」画面（代理指挥 ×10 自己打完，上限 2 分钟）
        if (!waitForBattleEnd(2 * 60 * 1000L)) {
            log("❌ 等待「行动结束」超时（2分钟）")
            if (isRunning) onError?.invoke("刷1-7 等待行动结束超时")
            return DailyState.DONE
        }
        if (!isRunning) return DailyState.DONE

        // 9) 行动结束画面点右方继续
        log("点右方继续")
        delay(200)
        click(DeviceConfig.BATTLE_RESULT_CONTINUE)

        // 10) 等回到关卡界面：地图（有当前进度/EPISODE）或详情面板还开着（有代理指挥）
        if (!ensureScreen("战后关卡界面", 15000,
                "当前进度" to DeviceConfig.BATTLE_MAP_OCR_AREA,
                "EPISODE" to DeviceConfig.BATTLE_MAP_OCR_AREA,
                "代理指挥" to DeviceConfig.BATTLE_DETAIL_OCR_AREA)) return DailyState.DONE
        if (!isRunning) return DailyState.DONE

        // 11) 小房子 → 导航栏 → 首页
        log("点小房子打开导航栏")
        delay(200)
        click(DeviceConfig.BATTLE_MAP_HOME_BTN)
        if (!ensureScreen("导航栏", 5000, "首页" to DeviceConfig.NAV_BAR_HOME_OCR_AREA)) return DailyState.DONE
        delay(200)
        clickOcrConfirmed("首页", DeviceConfig.NAV_BAR_HOME_OCR_AREA, DeviceConfig.NAV_BAR_HOME, timeoutMs = 2000)

        // 12) 确认回到主界面
        if (!waitForMainScreen(4000)) {
            log("⚠️ 没识别到主界面卡片（可能还在切界面）")
        }
        log("✅ 刷1-7 完成，已回主界面")
        return DailyState.MISSION
    }

    /** 等「行动结束」画面出现（左上角「行动结束 / MISSION RESULTS」） */
    private fun waitForBattleEnd(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            if (checkOcrText("行动结束", DeviceConfig.BATTLE_END_OCR_AREA) != null ||
                checkOcrText("MISSION RESULTS", DeviceConfig.BATTLE_END_OCR_AREA) != null) {
                log("✅ 检测到「行动结束」")
                return true
            }
            delay(3000)
        }
        return false
    }
    
    /**
     * ⑩ 领任务 — v3.54 按真机录制重做
     * 主界面「任务」卡 → 日常「收集全部」→ 点掉奖励弹窗
     * → 「周常任务」tab → 「收集全部」→ 点掉弹窗 → 停在任务页
     *
     * 每步先确认界面；「收集全部」变灰（非蓝）就跳过，不盲点。
     */
    private fun handleMission(): DailyState {
        log("=== 领任务 ===")
        onAction?.invoke(TestAction.StateChanged(DailyState.MISSION))
        moduleFlowOverride("MISSION")?.let { return runModuleFlow(it, "MISSION") }

        // 0) 起点必须在主界面
        if (!ensureScreen("主界面", 3000,
                "任务" to DeviceConfig.MAIN_MISSION_CARD_AREA,
                "基建" to DeviceConfig.MAIN_BASE_CARD_AREA)) return DailyState.DONE

        // 1) 点「任务」卡片进任务页
        log("点任务卡片")
        delay(200)
        click(DeviceConfig.MISSION_CARD)
        if (!ensureScreen("任务页", 6000,
                "日常任务" to DeviceConfig.MISSION_TAB_OCR_AREA,
                "周常任务" to DeviceConfig.MISSION_TAB_OCR_AREA,
                "收集全部" to DeviceConfig.MISSION_COLLECT_OCR_AREA)) return DailyState.DONE

        // 2) 日常任务：收集全部 → 点掉弹窗
        collectMissionTab("日常")

        // 3) 切到周常任务 tab
        log("切到周常任务")
        delay(200)
        if (!clickOcrConfirmed("周常任务", DeviceConfig.MISSION_TAB_OCR_AREA, DeviceConfig.MISSION_WEEKLY_TAB, timeoutMs = 30000)) {
            log("❌ 没找到「周常任务」tab，已停止")
            if (isRunning) onError?.invoke("领任务：没找到周常任务 tab")
            return DailyState.DONE
        }
        delay(1500)
        if (!ensureScreen("周常任务页", 5000,
                "周常任务" to DeviceConfig.MISSION_TAB_OCR_AREA,
                "收集全部" to DeviceConfig.MISSION_COLLECT_OCR_AREA)) return DailyState.DONE

        // 4) 周常任务：收集全部 → 点掉弹窗
        collectMissionTab("周常")

        log("✅ 任务模块完成（停在任务页）")
        return DailyState.DONE
    }

    /**
     * 在当前任务 tab 上点「收集全部」并点掉奖励弹窗。
     * 按钮 OCR 到「收集全部」且是蓝色才点；变灰/没有可领的就跳过。
     * 收集后等待「获得物资」弹窗，点底部勾，最多处理 3 个弹窗。
     */
    private fun collectMissionTab(label: String) {
        delay(200)
        val btn = checkOcrText("收集全部", DeviceConfig.MISSION_COLLECT_OCR_AREA)
        val blue = btn != null && checkColorInArea(DeviceConfig.MISSION_COLLECT_OCR_AREA, DeviceConfig.COLOR_MISSION_BLUE) != null
        if (btn == null) {
            log("⚠️ $label-没识别到「收集全部」，跳过")
            return
        }
        if (!blue) {
            log("⚠️ $label-「收集全部」不是蓝色（无可领取），跳过")
            return
        }
        log("✅ $label-收集全部是蓝色 → 点击")
        click(DeviceConfig.MISSION_COLLECT_BTN)
        delay(1200)

        // 点掉奖励弹窗：识别「获得物资」后点底部勾，最多 3 个
        var dismissed = 0
        while (dismissed < 3 && isRunning) {
            checkPaused()
            if (!waitAndDismissObtainPopup(2500)) break
            dismissed++
            log("✅ 已点掉第 $dismissed 个奖励弹窗")
        }
        if (dismissed == 0) log("⚠️ $label-未见奖励弹窗（可能无可领取）")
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
        trialProcedures = null
        proceduresCache = null
        procFrames.clear()
        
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
                        DailyState.CLUE_COLLECT -> handleClueCollect()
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
        startModuleInternal(module, null, null, module.name)
    }

    /** 积木工坊模块试跑（v3.69）：用画布里的积木直接跑，不保存 */
    fun startModuleTrial(
        module: TestModule,
        blocks: List<FlowBlock>,
        label: String,
        procedures: List<FlowProcedure>?
    ) {
        startModuleInternal(module, blocks, procedures, label)
    }

    private fun startModuleInternal(
        module: TestModule,
        trialBlocks: List<FlowBlock>?,
        trialProcs: List<FlowProcedure>?,
        label: String
    ) {
        if (isRunning) return
        
        if (!ScreenshotHelper.isSupported) {
            onError?.invoke("当前系统版本不支持截图（需Android 11+）")
            onAction?.invoke(TestAction.Error("当前系统版本不支持截图（需Android 11+）"))
            return
        }
        
        cancelled = false
        isRunning = true
        isPaused = false
        trialProcedures = trialProcs
        proceduresCache = null
        procFrames.clear()
        
        runnerThread = Thread({
            log(if (trialBlocks != null) "🚀 试跑模块: $label" else "🚀 测试模块启动: $module")
            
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
                val overrideBlocks = trialBlocks ?: moduleFlowOverride(module.name)
                val hasOverride = overrideBlocks != null ||
                    (module == TestModule.FRIEND_VISIT && moduleFlowOverride("CLUE_EXCHANGE") != null)
                if (hasOverride) {
                    if (module == TestModule.FRIEND_VISIT) {
                        runFlowBlocks(moduleFlowOverride("CLUE_EXCHANGE") ?: FlowDefaults.blocks("CLUE_EXCHANGE"))
                        if (isRunning) {
                            runFlowBlocks(
                                trialBlocks ?: moduleFlowOverride("FRIEND_VISIT")
                                    ?: FlowDefaults.blocks("FRIEND_VISIT")
                            )
                        }
                    } else {
                        runFlowBlocks(overrideBlocks ?: FlowDefaults.blocks(module.name))
                    }
                    onAction?.invoke(TestAction.ModuleDone(module))
                } else {
                    when (module) {
                        TestModule.ENTER_GAME -> runEnterGameModule()
                        TestModule.CLEAR_POPUPS -> runClearPopupsModule()
                        TestModule.BASE_COLLECT -> runBaseCollectModule()
                        TestModule.CLUE_COLLECT -> runClueCollectModule()
                        TestModule.CLUE_EXCHANGE -> runClueExchangeModule()
                        TestModule.FRIEND_VISIT -> runFriendVisitModule()
                        TestModule.RECRUIT -> runRecruitModule()
                        TestModule.CREDIT_SHOP -> runCreditShopModule()
                        TestModule.BATTLE_1_7 -> runBattle17Module()
                        TestModule.MISSION -> runMissionModule()
                    }
                }
            } catch (e: InterruptedException) {
                log("⛔ 测试模块被中断: $module")
            } catch (e: Exception) {
                Log.e(TAG, "TestModule error: $module", e)
                onError?.invoke("运行出错: ${e.message}")
                onAction?.invoke(TestAction.Error("运行出错: ${e.message}"))
            } finally {
                isRunning = false
                trialProcedures = null
                proceduresCache = null
                procFrames.clear()
                log("🏁 测试模块完成: $label")
            }
        }, "TestModule-$label")
        
        runnerThread?.start()
    }
    
    // ============ 测试模块实现 ============
    //
    // 注意：这里不再复制一份点击逻辑，全部复用上面的状态机处理函数。
    // 之前两套代码各写一遍，改了一边忘了另一边（例如基建五连点），
    // 所以现在单模块测试 = 直接跑状态机的同一段逻辑。
    
    private fun runEnterGameModule() {
        log("=== [测试] 进游戏 ===")
        handleWaitStart()
        if (isRunning) handleWaitWake()
        onAction?.invoke(TestAction.ModuleDone(TestModule.ENTER_GAME))
    }
    
    private fun runClearPopupsModule() {
        log("=== [测试] 关弹窗 ===")
        handleClearPopups()
        onAction?.invoke(TestAction.ModuleDone(TestModule.CLEAR_POPUPS))
    }
    
    private fun runBaseCollectModule() {
        log("=== [测试] 清基建（请已在基建界面） ===")
        handleBaseCollect()
        onAction?.invoke(TestAction.ModuleDone(TestModule.BASE_COLLECT))
    }
    
    private fun runClueCollectModule() {
        log("=== [测试] 线索收集（请在会客室） ===")
        handleClueCollect()
        onAction?.invoke(TestAction.ModuleDone(TestModule.CLUE_COLLECT))
    }
    
    private fun runClueExchangeModule() {
        log("=== [测试] 线索交流（请已在会客室） ===")
        handleClueExchange()
        onAction?.invoke(TestAction.ModuleDone(TestModule.CLUE_EXCHANGE))
    }
    
    private fun runFriendVisitModule() {
        log("=== [测试] 好友线索交流（请已在会客室） ===")
        handleClueExchange()
        if (isRunning) {
            doFriendVisits()
            finishFriendVisitNav()
        }
        onAction?.invoke(TestAction.ModuleDone(TestModule.FRIEND_VISIT))
    }
    
    private fun runRecruitModule() {
        log("=== [测试] 公招（请在公招列表界面） ===")
        doRecruit()
        onAction?.invoke(TestAction.ModuleDone(TestModule.RECRUIT))
    }
    
    private fun runCreditShopModule() {
        log("=== [测试] 信用商店（请在信用商店界面） ===")
        handleCreditShop()
        onAction?.invoke(TestAction.ModuleDone(TestModule.CREDIT_SHOP))
    }
    
    private fun runBattle17Module() {
        log("=== [测试] 刷1-7（请在信用商店界面） ===")
        handleBattle17()
        onAction?.invoke(TestAction.ModuleDone(TestModule.BATTLE_1_7))
    }
    
    private fun runMissionModule() {
        log("=== [测试] 领任务（请在主界面） ===")
        handleMission()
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

    // ==================== 积木流程执行（v3.61） ====================
    //
    // 阶段积木（ac_*）把原有模块逻辑拆成可执行的积木步骤；
    // 用户没有保存模块覆盖时走原来的 handleXxx（默认逻辑不变），
    // 用户在积木工坊保存后，handleXxx 会优先执行覆盖流程。

    private class FlowBreak : RuntimeException()
    private class FlowStop : RuntimeException()
    private class FlowModuleEnd : RuntimeException()

    /** 循环当前轮次（1 起，嵌套时取最内层） */
    private val flowRounds = ArrayDeque<Int>()

    private var flowRunning = false
    private var flowAborted = false
    private var flowAbortMessage: String? = null

    // ===== v3.69 全局定义积木 =====
    private sealed class ProcVal {
        data class Num(val value: Float) : ProcVal()
        data class Text(val value: String) : ProcVal()
        data class Coord(val x: Float, val y: Float) : ProcVal()
        data class Area(val area: DeviceConfig.PctRect) : ProcVal()
        data class Color(val value: String) : ProcVal()
    }

    private val procFrames = ArrayDeque<Map<String, ProcVal>>()
    /** 试跑时画布上的定义（不保存）；null 时用全局保存的定义 */
    private var trialProcedures: List<FlowProcedure>? = null
    private var proceduresCache: List<FlowProcedure>? = null

    private fun currentProcedures(): List<FlowProcedure> {
        trialProcedures?.let { return it }
        proceduresCache?.let { return it }
        val loaded = SettingsManager.getInstance(service).getAllProcedures()
        proceduresCache = loaded
        return loaded
    }

    private fun procedureById(id: String): FlowProcedure? =
        if (id.isBlank()) null else currentProcedures().firstOrNull { it.id == id }

    private fun procValue(name: String): ProcVal? = procFrames.lastOrNull()?.get(name)

    private fun colorValueFromNode(node: FlowCondition?): String? {
        if (node == null) return null
        return when (node.type) {
            FlowTypes.V_COLOR -> node.str("color").ifBlank { node.str("value") }
            FlowTypes.V_PARAM -> (procValue(node.str("name")) as? ProcVal.Color)?.value
            else -> null
        }
    }

    private fun textFromNode(node: FlowCondition?): String? {
        if (node == null) return null
        return when (node.type) {
            FlowTypes.V_TEXT -> node.str("text")
            FlowTypes.V_PARAM -> (procValue(node.str("name")) as? ProcVal.Text)?.value
            else -> null
        }
    }

    private fun blockText(block: FlowBlock, inputName: String = "TEXT", fieldName: String = "text"): String {
        textFromNode(block.inputs?.get(inputName))?.let { return it }
        return block.str(fieldName)
    }

    private fun condText(c: FlowCondition, inputName: String = "TEXT", fieldName: String = "text"): String {
        textFromNode(c.inputs?.get(inputName))?.let { return it }
        return c.str(fieldName)
    }

    private fun procArgValue(type: String, node: FlowCondition?): ProcVal? = when (type) {
        "number" -> evalNumExpr(node)?.let { ProcVal.Num(it) }
        "text" -> textFromNode(node)?.let { ProcVal.Text(it) }
        "coord" -> coordFromNode(node)?.let { ProcVal.Coord(it.first, it.second) }
        "area" -> areaFromNode(node)?.let { ProcVal.Area(it) }
        "color" -> colorValueFromNode(node)?.let { ProcVal.Color(it) }
        else -> null
    }

    private fun callProcedure(block: FlowBlock) {
        val id = block.str("proc")
        val def = procedureById(id)
        if (def == null) {
            failStep("未找到定义积木（${id.ifBlank { "空" }}）")
            return
        }
        val frame = HashMap<String, ProcVal>()
        var missing: String? = null
        def.params.forEachIndexed { index, p ->
            val node = block.inputs?.get("ARG_$index")
            val v = procArgValue(p.type, node)
            if (v == null) {
                if (missing == null) missing = p.name.ifBlank { "参数${index + 1}" }
            } else {
                frame[p.name.ifBlank { "参数${index + 1}" }] = v
            }
        }
        if (missing != null) {
            failStep("调用「${def.name}」缺少参数：$missing")
            return
        }
        if (procFrames.size >= 20) {
            failStep("定义积木调用嵌套太深（>20 层）")
            return
        }
        if (procFrames.isEmpty()) log("🧩 调用定义积木：${def.name}")
        procFrames.addLast(frame)
        try {
            execBlockList(def.blocks)
        } catch (_: FlowModuleEnd) {
            // 定义里提前「结束本模块」：只结束这次调用
        } catch (_: FlowBreak) {
            // 定义里的「跳出循环」不打断外层流程
        } finally {
            procFrames.removeLast()
        }
    }

    private fun abortFlow(msg: String) {
        if (!flowAborted) {
            flowAborted = true
            flowAbortMessage = msg
        }
        throw FlowStop()
    }

    private fun failStep(msg: String) {
        log("❌ $msg")
        onError?.invoke(msg)
        abortFlow(msg)
    }

    private fun moduleFlowOverride(module: String): List<FlowBlock>? {
        return try {
            SettingsManager.getInstance(service).getModuleFlow(module)?.blocks
        } catch (e: Exception) {
            null
        }
    }

    private fun moduleNextState(module: String): DailyState = when (module) {
        "ENTER_GAME" -> DailyState.CLEAR_POPUPS
        "CLEAR_POPUPS" -> DailyState.BASE_COLLECT
        "BASE_COLLECT" -> DailyState.CLUE_COLLECT
        "CLUE_COLLECT" -> DailyState.CLUE_EXCHANGE
        "CLUE_EXCHANGE" -> DailyState.FRIEND_VISIT
        "FRIEND_VISIT" -> DailyState.RECRUIT
        "RECRUIT" -> DailyState.CREDIT_SHOP
        "CREDIT_SHOP" -> DailyState.BATTLE_1_7
        "BATTLE_1_7" -> DailyState.MISSION
        "MISSION" -> DailyState.DONE
        else -> DailyState.DONE
    }

    private fun runModuleFlow(blocks: List<FlowBlock>, module: String): DailyState {
        val ok = runFlowBlocks(blocks)
        return if (ok && isRunning) moduleNextState(module) else DailyState.DONE
    }

    /** 运行一段积木流程；返回是否正常跑完 */
    private fun runFlowBlocks(blocks: List<FlowBlock>): Boolean {
        flowRunning = true
        flowAborted = false
        flowAbortMessage = null
        return try {
            execBlockList(blocks)
            !flowAborted
        } catch (e: FlowModuleEnd) {
            // 模块正常提前结束（ac_end_module）：继续下一步
            !flowAborted
        } catch (e: FlowStop) {
            false
        } catch (e: InterruptedException) {
            throw e
        } finally {
            flowRunning = false
        }
    }

    private fun execBlockList(blocks: List<FlowBlock>) {
        for (block in blocks) {
            if (!isRunning) throw FlowStop()
            checkPaused()
            if (block.disabled) continue
            execBlock(block)
        }
    }

    private fun areaOf(s: String): DeviceConfig.PctRect? {
        val parts = s.split(",").map { it.trim() }
        if (parts.size != 4) return null
        val l = parts[0].toFloatOrNull() ?: return null
        val t = parts[1].toFloatOrNull() ?: return null
        val r = parts[2].toFloatOrNull() ?: return null
        val b = parts[3].toFloatOrNull() ?: return null
        return DeviceConfig.PctRect(l, t, r, b)
    }

    private fun colorRuleOf(name: String): DeviceConfig.ColorRule? = when (name) {
        "START黄字" -> DeviceConfig.COLOR_START_YELLOW
        "开始唤醒灰" -> DeviceConfig.COLOR_WAKE_GRAY
        "今日配给黄" -> DeviceConfig.COLOR_DAILY_RATION_YELLOW
        "弹窗X灰圆" -> DeviceConfig.COLOR_POPUP_X
        "确认按钮白" -> DeviceConfig.COLOR_CONFIRM_WHITE
        "蓝底铃铛" -> DeviceConfig.COLOR_BASE_BELL
        "橙色收取" -> DeviceConfig.COLOR_COLLECT_ORANGE
        "已收灰" -> DeviceConfig.COLOR_COLLECT_GRAY
        "访问下位橙" -> DeviceConfig.COLOR_VISIT_NEXT
        "公招空槽蓝" -> DeviceConfig.COLOR_RECRUIT_EMPTY
        "公招确认蓝" -> DeviceConfig.COLOR_RECRUIT_CONFIRM
        "购买物品橙" -> DeviceConfig.COLOR_CREDIT_BUY
        "任务收集蓝" -> DeviceConfig.COLOR_MISSION_BLUE
        "NEW红" -> DeviceConfig.ColorRule("NEW红", { it in 80..180 }, { it < 60 }, { it < 90 })
        "快捷置入橙" -> DeviceConfig.ColorRule("快捷置入橙", { it > 170 }, { it in 60..160 }, { it < 80 })
        else -> null
    }

    // ===== v3.68 值积木读取（失败时回退旧字段，兼容未迁移的旧流程） =====

    private fun coordFromNode(node: FlowCondition?): Pair<Float, Float>? {
        if (node == null) return null
        if (node.type == FlowTypes.V_PARAM) {
            val v = procValue(node.str("name")) as? ProcVal.Coord ?: return null
            return v.x to v.y
        }
        if (node.type != FlowTypes.V_COORD) return null
        val x = node.str("x").trim().toFloatOrNull() ?: return null
        val y = node.str("y").trim().toFloatOrNull() ?: return null
        return x to y
    }

    private fun areaFromNode(node: FlowCondition?): DeviceConfig.PctRect? {
        if (node == null) return null
        if (node.type == FlowTypes.V_PARAM) {
            return (procValue(node.str("name")) as? ProcVal.Area)?.area
        }
        if (node.type != FlowTypes.V_AREA) return null
        val l = node.str("l").trim().toFloatOrNull() ?: return null
        val t = node.str("t").trim().toFloatOrNull() ?: return null
        val r = node.str("r").trim().toFloatOrNull() ?: return null
        val b = node.str("b").trim().toFloatOrNull() ?: return null
        return DeviceConfig.PctRect(l, t, r, b)
    }

    /** 颜色值 → 规则：名字 / #RRGGBB；命中代表色时还原成原规则（保留范围判断），否则固定色 ± 容差 */
    private fun colorRuleFromValue(value: String, tolerance: Int = 30): DeviceConfig.ColorRule? {
        val raw = value.trim()
        if (raw.isEmpty()) return null
        colorRuleOf(raw)?.let { return it }
        val ruleName = ColorValues.ruleOfHex(raw)
        if (ruleName != null) colorRuleOf(ruleName)?.let { return it }
        val hex = ColorValues.normalizeHex(raw) ?: return null
        val rgb = hex.substring(1).toLong(16).toInt()
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        val tol = tolerance.coerceIn(0, 255)
        return DeviceConfig.ColorRule(
            "颜色 $hex",
            { kotlin.math.abs(it - r) <= tol },
            { kotlin.math.abs(it - g) <= tol },
            { kotlin.math.abs(it - b) <= tol }
        )
    }

    private fun colorFromNode(node: FlowCondition?, tolerance: Int = 30): DeviceConfig.ColorRule? {
        if (node == null) return null
        if (node.type == FlowTypes.V_PARAM) {
            val v = (procValue(node.str("name")) as? ProcVal.Color)?.value ?: return null
            return colorRuleFromValue(v, tolerance)
        }
        if (node.type != FlowTypes.V_COLOR) return null
        val v = node.str("color").ifBlank { node.str("value") }
        return colorRuleFromValue(v, tolerance)
    }

    private fun blockCoord(block: FlowBlock, inputName: String, fxKey: String, fyKey: String): Pair<Float, Float>? {
        coordFromNode(block.inputs?.get(inputName))?.let { return it }
        val x = block.str(fxKey).trim().toFloatOrNull() ?: return null
        val y = block.str(fyKey).trim().toFloatOrNull() ?: return null
        return x to y
    }

    private fun blockArea(block: FlowBlock, inputName: String, fieldName: String): DeviceConfig.PctRect? {
        areaFromNode(block.inputs?.get(inputName))?.let { return it }
        return areaOf(block.str(fieldName))
    }

    private fun blockColor(block: FlowBlock, inputName: String, fieldName: String, tolerance: Int = 30): DeviceConfig.ColorRule? {
        colorFromNode(block.inputs?.get(inputName), tolerance)?.let { return it }
        return colorRuleFromValue(block.str(fieldName), tolerance)
    }

    private fun condArea(c: FlowCondition, inputName: String, fieldName: String): DeviceConfig.PctRect? {
        areaFromNode(c.inputs?.get(inputName))?.let { return it }
        return areaOf(c.str(fieldName))
    }

    private fun condColor(c: FlowCondition, inputName: String, fieldName: String, tolerance: Int = 30): DeviceConfig.ColorRule? {
        colorFromNode(c.inputs?.get(inputName), tolerance)?.let { return it }
        return colorRuleFromValue(c.str(fieldName), tolerance)
    }

    private fun parseFeatures(s: String): Array<Pair<String, DeviceConfig.PctRect>> {
        val list = mutableListOf<Pair<String, DeviceConfig.PctRect>>()
        for (item in s.split(";")) {
            val idx = item.indexOf("|")
            if (idx <= 0) continue
            val label = item.substring(0, idx).trim()
            val area = areaOf(item.substring(idx + 1)) ?: continue
            list.add(label to area)
        }
        return list.toTypedArray()
    }

    private fun evalCondition(c: FlowCondition): Boolean {
        return when (c.type) {
            FlowConds.OCR_EXISTS -> {
                val area = condArea(c, "AREA", "area") ?: return false
                checkOcrText(condText(c), area) != null
            }
            FlowConds.OCR_WAIT -> {
                val area = condArea(c, "AREA", "area") ?: return false
                waitForOcrText(condText(c), area, c.long("timeout", 30000), c.long("interval", 500)) != null
            }
            FlowConds.COLOR_EXISTS -> {
                val rule = condColor(c, "COLOR", "rule") ?: return false
                val area = condArea(c, "AREA", "area") ?: return false
                checkColorInArea(area, rule) != null
            }
            FlowConds.COLOR_WAIT -> {
                val rule = condColor(c, "COLOR", "rule") ?: return false
                val area = condArea(c, "AREA", "area") ?: return false
                waitForColorInArea(area, rule, c.long("timeout", 30000), c.long("interval", 500)) != null
            }
            FlowConds.COLOR_RATIO -> {
                val rule = condColor(c, "COLOR", "rule")
                val area = condArea(c, "AREA", "area")
                if (rule != null && area != null) {
                    val min = c.float("min", 0.2f)
                    if (rule.name == "NEW红") {
                        // 原创 NEW 标判定：深红且 R 明显大于 G
                        colorRatioInArea(area) { r, g, b ->
                            r in 80..180 && g < 60 && b < 90 && r > g + 50
                        } > min
                    } else {
                        colorRatioInArea(area) { r, g, b -> rule.check(r, g, b) } > min
                    }
                } else false
            }
            FlowConds.BRIGHTNESS -> {
                val area = condArea(c, "AREA", "area")
                if (area == null) false else {
                    val v = averageBrightnessInArea(area)
                    val target = c.int("value", 170)
                    if (c.str("op", ">") == "<") v < target else v > target
                }
            }
            FlowConds.OCR_WAIT_ANY -> {
                val area = condArea(c, "AREA", "area") ?: return false
                val texts = condText(c).split("|").map { it.trim() }.filter { it.isNotEmpty() }
                texts.isNotEmpty() && waitTextAnyInArea(texts, area, c.long("timeout", 3000), c.long("interval", 300))
            }
            FlowConds.COLOR_DENSE -> {
                val rule = condColor(c, "COLOR", "rule") ?: return false
                val min = c.float("min", 0.08f)
                val exclude = condArea(c, "EXCLUDE", "exclude")
                val area = condArea(c, "AREA", "area")
                var found = false
                val bmp = screenshot()
                if (bmp != null) {
                    if (area != null) {
                        found = searchColorDense(bmp, area, rule, min, excludeArea = exclude) != null
                    } else {
                        // 兼容旧流程的多个区域字段
                        for (item in c.str("areas").split(";")) {
                            val a = areaOf(item.trim()) ?: continue
                            if (searchColorDense(bmp, a, rule, min, excludeArea = exclude) != null) {
                                found = true
                                break
                            }
                        }
                    }
                    bmp.recycle()
                }
                found
            }
            FlowConds.SPECIAL_TAG -> findSpecialTag() != null
            FlowConds.REFRESH_AVAILABLE -> canRefreshTag()
            FlowConds.NUM_CMP -> {
                if (c.args.size < 2) return false
                val a = evalNumExpr(c.args[0]) ?: return false
                val b = evalNumExpr(c.args[1]) ?: return false
                when (c.str("op", "ge")) {
                    "ge" -> a >= b
                    "le" -> a <= b
                    "gt" -> a > b
                    "lt" -> a < b
                    "eq" -> kotlin.math.abs(a - b) < 0.001f
                    else -> false
                }
            }
            FlowConds.OCR_NUM_CMP -> {
                val aa = condArea(c, "AREA_A", "area_a") ?: return false
                val ab = condArea(c, "AREA_B", "area_b") ?: return false
                val na = ocrNumberInArea(aa, c.str("mode_a", "first")) ?: return false
                val nb = ocrNumberInArea(ab, c.str("mode_b", "first")) ?: return false
                when (c.str("op", "gt")) {
                    "gt" -> na > nb
                    "ge" -> na >= nb
                    "lt" -> na < nb
                    "le" -> na <= nb
                    else -> false
                }
            }
            FlowConds.MAIN_SCREEN -> checkMainScreen()
            FlowConds.LOADING_SCREEN -> isLoadingScreen()
            FlowConds.AND -> c.args.size >= 2 && evalCondition(c.args[0]) && evalCondition(c.args[1])
            FlowConds.OR -> c.args.size >= 2 && (evalCondition(c.args[0]) || evalCondition(c.args[1]))
            FlowConds.NOT -> c.args.isNotEmpty() && !evalCondition(c.args[0])
            FlowConds.TRUE -> true
            FlowConds.FALSE -> false
            else -> false
        }
    }

    /** 数值表达式（ac_round / ac_number） */
    private fun evalNumExpr(node: FlowCondition?): Float? = when (node?.type) {
        FlowTypes.NUMBER -> node.str("value").trim().toFloatOrNull()
        FlowTypes.ROUND -> flowRounds.lastOrNull()?.toFloat()
        FlowTypes.V_PARAM -> (procValue(node.str("name")) as? ProcVal.Num)?.value
        else -> null
    }

    /** 等等文字之一（| 分隔）在区域内出现 */
    private fun waitTextAnyInArea(
        texts: List<String>, area: DeviceConfig.PctRect, timeoutMs: Long, intervalMs: Long
    ): Boolean {
        val deadline = System.currentTimeMillis() + maxOf(timeoutMs, 0L)
        while (isRunning) {
            checkPaused()
            val blocks = ocrBlocksIn(area)
            if (blocks.any { b -> texts.any { t -> ocrMatch(b.first, t) } }) return true
            if (System.currentTimeMillis() >= deadline) break
            delay(intervalMs)
        }
        return false
    }

    /** 在区域里找颜色；timeout=0 只查一次；minDensity>0 时用密集色块搜索，否则用质心 */
    private fun findColorPolling(
        rule: DeviceConfig.ColorRule, area: DeviceConfig.PctRect,
        timeoutMs: Long, intervalMs: Long, minDensity: Float, excludeArea: DeviceConfig.PctRect?
    ): Pair<Int, Int>? {
        val deadline = System.currentTimeMillis() + maxOf(timeoutMs, 0L)
        while (isRunning) {
            checkPaused()
            val bmp = screenshot()
            if (bmp != null) {
                val res = if (minDensity > 0f) {
                    searchColorDense(bmp, area, rule, minDensity, excludeArea = excludeArea)
                } else {
                    searchColorCentroid(bmp, area, rule)
                }
                bmp.recycle()
                if (res != null) return res
            }
            if (System.currentTimeMillis() >= deadline) break
            delay(intervalMs)
        }
        return null
    }

    /** 公招「刷新标签」是否还可用（蓝字刷新标签 + 没有 人脉/联络中） */
    private fun canRefreshTag(): Boolean {
        val bmp = screenshot() ?: return false
        val absArea = screenToBmpRect(DeviceConfig.RECRUIT_REFRESH_OCR_AREA, bmp)
        val blocks = OcrHelper.recognizeText(bmp).filter {
            android.graphics.Rect.intersects(it.boundingBox, absArea)
        }
        val exhausted = blocks.any { ocrMatch(it.text, "人脉") || ocrMatch(it.text, "联络中") }
        val canRefresh = blocks.any { ocrMatch(it.text, "刷新标签") }
        bmp.recycle()
        return canRefresh && !exhausted
    }

    /**
     * 读区域里的 OCR 数字。
     * mode=first：从左到右第一个带数字的文字块（信用数 / 弹窗售价）
     * mode=card：卡片价（多块时取最右那块，1~3 位数字）
     */
    private fun ocrNumberInArea(area: DeviceConfig.PctRect, mode: String): Int? {
        val blocks = ocrBlocksIn(area).filter { firstNumber(it.first) != null }
        if (blocks.isEmpty()) return null
        return if (mode == "card") {
            val target = if (blocks.size == 1) blocks[0] else blocks.maxByOrNull { it.second } ?: return null
            val digits = target.first.filter { it in '0'..'9' }
            if (digits.length in 1..3) digits.toIntOrNull() else null
        } else {
            firstNumber(blocks.first().first)
        }
    }

    private fun execBlock(block: FlowBlock) {
        when (block.type) {
            // v3.69：开始积木只是标记；后续步骤在后面的链上正常执行
            FlowTypes.FLOW_START -> {}
            // 定义积木只存在于编辑器画布，正常流程里不应出现
            FlowTypes.PROC_DEF -> {}
            FlowTypes.PROC_CALL -> callProcedure(block)
            FlowTypes.CLICK -> {
                val c = blockCoord(block, "COORD", "x", "y")
                if (c != null) click(DeviceConfig.PctCoord(c.first, c.second)) else log("⏭ 点击缺少坐标，跳过")
            }
            FlowTypes.LONG_PRESS -> {
                val c = blockCoord(block, "COORD", "x", "y")
                if (c != null) {
                    val (x, y) = Pct2Abs(DeviceConfig.PctCoord(c.first, c.second))
                    log("长按 ($x, $y)")
                    onAction?.invoke(TestAction.Click(x, y))
                    ClickUtils.longPress(service, x.toFloat(), y.toFloat(), block.long("duration", 500))
                }
            }
            FlowTypes.WAIT -> delay(block.long("ms", block.long("duration", 1000)))
            FlowTypes.SWIPE -> {
                val from = blockCoord(block, "FROM", "x", "y")
                val to = blockCoord(block, "TO", "end_x", "end_y")
                if (from != null && to != null) {
                    val (sx, sy) = Pct2Abs(DeviceConfig.PctCoord(from.first, from.second))
                    val (ex, ey) = Pct2Abs(DeviceConfig.PctCoord(to.first, to.second))
                    ClickUtils.swipe(service, sx.toFloat(), sy.toFloat(), ex.toFloat(), ey.toFloat(), block.long("duration", 300))
                }
            }
            FlowTypes.DRAG -> {
                val from = blockCoord(block, "FROM", "x", "y")
                val to = blockCoord(block, "TO", "end_x", "end_y")
                if (from != null && to != null) {
                    val (sx, sy) = Pct2Abs(DeviceConfig.PctCoord(from.first, from.second))
                    val (ex, ey) = Pct2Abs(DeviceConfig.PctCoord(to.first, to.second))
                    ClickUtils.longPressDrag(service, sx.toFloat(), sy.toFloat(), ex.toFloat(), ey.toFloat(), block.long("duration", 500))
                }
            }
            FlowTypes.MULTI_CLICK -> {
                val c = blockCoord(block, "COORD", "x", "y")
                if (c != null) {
                    val coord = DeviceConfig.PctCoord(c.first, c.second)
                    val count = block.int("count", 1).coerceIn(1, 1000)
                    val interval = block.long("interval", 300)
                    for (i in 0 until count) {
                        click(coord)
                        delay(interval)
                    }
                }
            }
            FlowTypes.WAIT_PIXEL -> {
                val tol = block.int("tolerance", 30)
                val rule = blockColor(block, "COLOR", "color", tol)
                val c = blockCoord(block, "COORD", "x", "y")
                if (rule != null && c != null) {
                    waitForColor(
                        DeviceConfig.PctCoord(c.first, c.second),
                        rule,
                        block.long("timeout", 30000),
                        block.long("interval", 500)
                    )
                } else {
                    log("⏭ 等待像素颜色缺少颜色或坐标，跳过")
                }
            }
            FlowTypes.BACK -> {
                try { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) } catch (_: Exception) {}
                log("🔙 返回键")
            }
            FlowTypes.LOG -> log(block.str("text"))
            FlowTypes.WAIT_OCR -> {
                val area = blockArea(block, "AREA", "area")
                val text = blockText(block)
                if (area != null) {
                    waitForOcrText(text, area,
                        block.long("timeout", 30000), block.long("interval", 500))
                } else log("⏭ 等待文字缺少区域，跳过")
            }
            FlowTypes.CLICK_OCR -> {
                val area = blockArea(block, "AREA", "area")
                val text = blockText(block)
                val pos = if (area != null) waitForOcrText(text, area,
                    block.long("timeout", 30000), block.long("interval", 500)) else null
                if (pos != null) {
                    delay(200)
                    clickAbs(pos.first, pos.second)
                } else {
                    when (block.str("on_missing", "skip")) {
                        "fallback" -> {
                            val fb = blockCoord(block, "FALLBACK", "fx", "fy")
                            if (fb != null) click(DeviceConfig.PctCoord(fb.first, fb.second))
                        }
                        "error" -> failStep("未识别到文字「$text」")
                        else -> log("⏭ 未找到文字「$text」，跳过")
                    }
                }
            }
            FlowTypes.CLICK_OCR_CONFIRMED -> {
                val area = blockArea(block, "AREA", "area")
                val pt = blockCoord(block, "POINT", "x", "y")
                val text = blockText(block)
                if (area != null && pt != null) {
                    clickOcrConfirmed(text, area,
                        DeviceConfig.PctCoord(pt.first, pt.second), block.long("timeout", 5000))
                } else log("⏭ 确认文字缺少区域或兜底坐标，跳过")
            }
            FlowTypes.CLICK_COLOR -> {
                val rule = blockColor(block, "COLOR", "rule")
                val area = blockArea(block, "AREA", "area")
                if (rule != null && area != null) {
                    val found = findColorPolling(
                        rule, area, block.long("timeout", 0), block.long("interval", 300),
                        block.float("min", 0f), blockArea(block, "EXCLUDE", "exclude")
                    )
                    if (found != null) {
                        clickAbs(found.first, found.second)
                    } else {
                        val fb = blockCoord(block, "FALLBACK", "fx", "fy") ?: run {
                            val fx0 = block.str("fallback_x").trim().toFloatOrNull()
                            val fy0 = block.str("fallback_y").trim().toFloatOrNull()
                            if (fx0 != null && fy0 != null) fx0 to fy0 else null
                        }
                        val missing = block.str("on_missing").ifBlank {
                            if (fb != null) "fallback" else "skip"
                        }
                        when (missing) {
                            "fallback" -> {
                                if (fb != null) click(DeviceConfig.PctCoord(fb.first, fb.second))
                            }
                            "error" -> failStep("未检测到颜色「${rule.name}」")
                            else -> log("⏭ 未找到颜色「${rule.name}」，跳过")
                        }
                    }
                }
            }
            FlowTypes.CLICK_OCR_OR_COLOR -> {
                val ocrArea = blockArea(block, "OCR_AREA", "ocr_area")
                val text = blockText(block)
                var pos = if (ocrArea != null) waitForOcrText(text, ocrArea,
                    block.long("timeout", 10000), 1000) else null
                if (pos == null) {
                    val rule = blockColor(block, "COLOR", "rule")
                    val cArea = blockArea(block, "COLOR_AREA", "color_area")
                    if (rule != null && cArea != null) {
                        var byColor = checkColorInArea(cArea, rule)
                        val retry = block.long("retry_ms", 0)
                        if (byColor == null && retry > 0) {
                            delay(retry)
                            byColor = checkColorInArea(cArea, rule)
                        }
                        pos = byColor
                    }
                }
                if (pos != null) {
                    delay(200)
                    clickAbs(pos.first, pos.second)
                } else {
                    when (block.str("on_missing", "skip")) {
                        "break" -> throw FlowBreak()
                        "error" -> failStep("未找到文字「$text」或颜色")
                        else -> log("⏭ 未找到「$text」，跳过")
                    }
                }
            }
            FlowTypes.CLICK_SPECIAL_TAG -> {
                val tag = findSpecialTag()
                if (tag != null) {
                    delay(200)
                    clickAbs(tag.first, tag.second)
                } else {
                    log("⏭ 没有优先标签")
                }
            }
            FlowTypes.END_MODULE -> throw FlowModuleEnd()
            FlowTypes.WAIT_COLOR -> {
                val rule = blockColor(block, "COLOR", "rule")
                val area = blockArea(block, "AREA", "area")
                if (rule != null && area != null) {
                    waitForColorInArea(area, rule, block.long("timeout", 30000), block.long("interval", 500))
                } else log("⏭ 等待颜色缺少颜色或区域，跳过")
            }
            FlowTypes.WAIT_LOADING -> waitWhileLoading(block.long("timeout", 90000))
            FlowTypes.WAIT_BATTLE_END -> {
                if (!waitForBattleEnd(block.long("timeout", 120000))) failStep("等待「行动结束」超时")
            }
            FlowTypes.WAIT_MAIN_SCREEN -> waitForMainScreen(block.long("timeout", 4000))
            FlowTypes.ENSURE_SCREEN -> {
                val features = parseFeatures(block.str("features"))
                val timeout = maxOf(block.long("timeout", 30000), 30000L)
                if (features.isEmpty() || !waitForFeature(timeout, *features)) {
                    failStep("未检测到「${block.str("desc")}」界面，已停止")
                }
            }
            FlowTypes.IF -> {
                val c = block.cond
                if (c != null && evalCondition(c)) execBlockList(block.children) else execBlockList(block.elseChildren)
            }
            FlowTypes.WHILE -> {
                val c = block.cond
                var guard = 0
                var breakLoop = false
                while (isRunning && c != null && evalCondition(c) && guard < 10000) {
                    guard++
                    flowRounds.addLast(guard)
                    try {
                        execBlockList(block.children)
                    } catch (e: FlowBreak) {
                        breakLoop = true
                    } finally {
                        flowRounds.removeLast()
                    }
                    if (breakLoop) break
                }
            }
            FlowTypes.REPEAT -> {
                val times = block.int("times", 1).coerceIn(0, 10000)
                var breakLoop = false
                for (i in 1..times) {
                    if (!isRunning) throw FlowStop()
                    checkPaused()
                    flowRounds.addLast(i)
                    try {
                        execBlockList(block.children)
                    } catch (e: FlowBreak) {
                        breakLoop = true
                    } finally {
                        flowRounds.removeLast()
                    }
                    if (breakLoop) break
                }
            }
            FlowTypes.BREAK -> throw FlowBreak()
            FlowTypes.STOP -> throw FlowStop()
            FlowTypes.CALL_MODULE -> {
                val module = block.str("module")
                val flow = moduleFlowOverride(module) ?: FlowDefaults.blocks(module)
                if (flow.isEmpty()) failStep("未知模块：$module") else {
                    try {
                        execBlockList(flow)
                    } catch (e: FlowModuleEnd) {
                        // 被调用的模块正常结束，继续外层流程
                    }
                }
            }
            else -> log("⚠️ 未知积木类型：${block.type}")
        }
    }

    // ==================== 模块阶段函数（供阶段积木调用） ====================

    private fun doEnterGameStart(): Boolean {
        log("=== 等待START界面 ===")
        val startFound = waitForColorInArea(DeviceConfig.START_SEARCH_AREA, DeviceConfig.COLOR_START_YELLOW, timeoutMs = 60000)
        if (startFound == null) {
            failStep("等待START超时，请确认游戏已启动")
            return false
        }
        delay(300)
        clickAbs(startFound.first, startFound.second)
        delay(5000)
        return true
    }

    private fun doEnterGameWake(): Boolean {
        log("=== 等待开始唤醒 ===")
        val wakeFound = waitForOcrText("开始唤醒", DeviceConfig.WAKE_SEARCH_AREA, timeoutMs = 25000, intervalMs = 500)
        if (wakeFound != null) {
            log("✅ OCR找到'开始唤醒'，点击文字正中心")
            delay(300)
            clickAbs(wakeFound.first, wakeFound.second)
        } else {
            log("⚠️ OCR未识别到'开始唤醒'，兜底点击")
            click(DeviceConfig.WAKE_CLICK)
        }
        delay(20000)
        return true
    }

    private fun doClearPopupsDailyRation(): Boolean {
        val dailyRation = waitForOcrText("今日配给", DeviceConfig.DAILY_RATION_OCR_AREA, timeoutMs = 60000, intervalMs = 800)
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
        return true
    }

    private fun doClearPopupsLoop(): Boolean {
        var popupRound = 0
        while (isRunning && popupRound < 8) {
            checkPaused()
            if (isLoadingScreen()) {
                if (!waitWhileLoading(90000)) {
                    log("⚠️ 加载画面等待超时，停止清弹窗")
                    failStep("清弹窗：等待加载超时")
                    return false
                }
                continue
            }
            popupRound++
            if (checkMainScreen()) {
                log("✅ 第${popupRound}轮检测到主界面卡片（任务/基建）→ 已在主界面，停止清弹窗")
                enterBase()
                return true
            }
            val baseText = checkOcrText("基建", DeviceConfig.MAIN_BASE_SEARCH_AREA)
            if (baseText != null) {
                log("✅ 第${popupRound}轮检测到'基建'文字 → 已在主界面，直接进入基建")
                clickAbs(baseText.first, baseText.second)
                delay(2000)
                return true
            }
            var xPositions = searchAllPopupX()
            if (xPositions.isEmpty()) {
                if (popupRound >= 3) {
                    log("⚠️ 连续3轮识别不到X → 改用固定坐标兜底")
                    for ((i, area) in DeviceConfig.POPUP_X_AREAS.withIndex()) {
                        if (checkMainScreen()) {
                            log("✅ 点X前检测到主界面 → 点基建进入基建")
                            enterBase()
                            return true
                        }
                        val cx = (area.leftPct + area.rightPct) / 2f
                        val cy = (area.topPct + area.bottomPct) / 2f
                        log("  → 兜底点击X位置${i + 1} (${"%.1f".format(cx)}%, ${"%.1f".format(cy)}%)")
                        click(DeviceConfig.PctCoord(cx, cy))
                        delay(1200)
                    }
                    delay(1000)
                    if (checkOcrText("基建", DeviceConfig.MAIN_BASE_SEARCH_AREA) != null) {
                        log("✅ 兜底后已回到主界面")
                        enterBase()
                        return true
                    }
                    if (popupRound >= 5) {
                        log("⚠️ 兜底多轮无果，按主界面处理")
                        click(DeviceConfig.MAIN_BASE)
                        delay(2000)
                        return true
                    }
                    continue
                }
                delay(800)
                continue
            }
            for ((idx, xFound) in xPositions.withIndex()) {
                if (checkMainScreen()) {
                    log("✅ 点X前检测到主界面 → 点基建进入基建")
                    enterBase()
                    return true
                }
                log("✅ 第${popupRound}轮找到X(${idx + 1}) → 点击 (${xFound.first}, ${xFound.second})")
                clickAbs(xFound.first, xFound.second)
                delay(1000)
            }
        }
        log("⚠️ 清弹窗${popupRound}轮结束，兜底点击基建")
        click(DeviceConfig.MAIN_BASE)
        delay(2000)
        return true
    }

    private fun doBaseBell(): Boolean {
        delay(500)
        var bellOk = false
        for (attempt in 1..3) {
            if (!isRunning) return false
            checkPaused()
            var bellFound = checkColorInArea(DeviceConfig.BASE_BELL_AREA, DeviceConfig.COLOR_BASE_BELL)
            if (bellFound == null) {
                delay(3000)
                bellFound = checkColorInArea(DeviceConfig.BASE_BELL_AREA, DeviceConfig.COLOR_BASE_BELL)
            }
            if (bellFound != null) {
                log("✅ 找到蓝底铃铛(第${attempt}次) → 点击 (${bellFound.first}, ${bellFound.second})")
                clickAbs(bellFound.first, bellFound.second)
            } else {
                log("⚠️ 未识别到蓝底铃铛，固定位置点击")
                val centerX = (DeviceConfig.BASE_BELL_AREA.leftPct + DeviceConfig.BASE_BELL_AREA.rightPct) / 2
                val centerY = (DeviceConfig.BASE_BELL_AREA.topPct + DeviceConfig.BASE_BELL_AREA.bottomPct) / 2
                click(DeviceConfig.PctCoord(centerX, centerY))
            }
            delay(500)
            val barVisible = checkColorDense(DeviceConfig.BASE_BOTTOM_BAR_AREA, DeviceConfig.COLOR_BASE_BELL, minDensity = 0.08f)
            if (barVisible != null) {
                log("✅ 底部快捷栏已展开（蓝底颜色验证）")
                bellOk = true
                break
            }
            log("⚠️ 底部栏未出现，重试(${attempt}/3)")
        }
        if (!bellOk) log("⚠️ 铃铛点击3次仍未展开底部栏，继续尝试后续步骤")
        return true
    }

    private fun doBaseBarItems(): Boolean {
        var clicked = 0
        for (name in DeviceConfig.BASE_BAR_ITEMS) {
            if (!isRunning) return false
            checkPaused()
            val pos = waitForOcrText(name, DeviceConfig.BASE_BAR_FIRST_SLOT_AREA, timeoutMs = 6000, intervalMs = 500)
            if (pos == null) {
                log("⏭「$name」未出现，跳过")
                continue
            }
            delay(500)
            click(DeviceConfig.BASE_BAR_FIRST_ITEM)
            clicked++
            log("✅ 底部栏[$clicked] 点击「$name」")
            delay(1000)
            if (name == "材料产出") {
                delay(500)
                log("📦 关闭「获得物资」弹窗")
                click(DeviceConfig.BASE_BAR_FIRST_ITEM)
                clicked++
                delay(1000)
            }
        }
        log("✅ 底部栏共点击 $clicked 次")
        return true
    }

    private fun doBaseMeetingRoom(): Boolean {
        val clue = checkOcrText("线索", DeviceConfig.BASE_BOTTOM_BAR_AREA)
        if (clue != null) log("✅ 识别到底部「线索」入口") else log("⚠️ 未识别到底部「线索」")
        delay(500)
        val meetingFound = checkOcrText("会客室", DeviceConfig.BASE_MEETING_ROOM_OCR_AREA)
        if (meetingFound != null) {
            log("✅ 找到'会客室' → 点击 (${meetingFound.first}, ${meetingFound.second})")
            clickAbs(meetingFound.first, meetingFound.second)
        } else {
            log("⚠️ OCR未找到'会客室'，兜底点击固定位置")
            click(DeviceConfig.BASE_MEETING_ROOM)
        }
        delay(1000)
        return true
    }

    private fun doClueClickCollect(): Boolean {
        log("点左下角收集中")
        delay(200)
        click(DeviceConfig.CLUE_ROOM_COLLECT_BTN)
        delay(1500)
        return true
    }

    private fun doClueOpenBoard(): Boolean {
        var onBoard = false
        val deadline = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < deadline && isRunning) {
            checkPaused()
            if (checkClueEvent()) {
                log("识别到线索交流活动页 → 点左上角<")
                delay(200)
                click(DeviceConfig.NAV_BACK)
                delay(1500)
                onBoard = ensureClueScreen("线索面板(图3)", 5000,
                    "解锁线索" to DeviceConfig.CLUE_BOARD_UNLOCK_AREA,
                    "快捷置入" to DeviceConfig.CLUE_BOARD_QUICK_AREA)
                break
            }
            if (checkClueBoard()) { onBoard = true; break }
            delay(400)
        }
        if (!onBoard) {
            log("❌ 没识别到线索面板，已停止")
            abortFlow("线索收集：没识别到线索面板")
            return false
        }
        log("✅ 界面确认：线索面板")
        return true
    }

    private fun doClueTopReceive(): Boolean {
        if (hasNewBadge(DeviceConfig.CLUE_TOP_NEW_AREA)) {
            log("上面按钮有 NEW → 点它进图4")
            delay(200)
            click(DeviceConfig.CLUE_TOP_BTN)
            if (!ensureClueScreen("线索领取弹窗(图4)", 5000, "领取" to DeviceConfig.CLUE_RECEIVE_AREA)) {
                abortFlow("线索收集：没识别到线索领取弹窗")
                return false
            }
            delay(200)
            clickOcrConfirmed("领取", DeviceConfig.CLUE_RECEIVE_AREA, DeviceConfig.CLUE_RECEIVE_BTN, timeoutMs = 3000)
            delay(1500)
            if (!ensureClueScreen("线索面板(图3)", 5000,
                    "解锁线索" to DeviceConfig.CLUE_BOARD_UNLOCK_AREA,
                    "快捷置入" to DeviceConfig.CLUE_BOARD_QUICK_AREA)) {
                abortFlow("线索收集：没回到线索面板")
                return false
            }
        } else {
            log("上面按钮没有 NEW，跳过")
        }
        return true
    }

    private fun doClueMidTake(): Boolean {
        if (hasNewBadge(DeviceConfig.CLUE_MIDDLE_NEW_AREA)) {
            log("中间按钮有 NEW → 点它进图5")
            delay(200)
            click(DeviceConfig.CLUE_MIDDLE_BTN)
            if (!ensureClueScreen("接收线索页(图5)", 5000,
                    "接收线索" to DeviceConfig.CLUE_RECEIVE_PAGE_AREA,
                    "全部收取" to DeviceConfig.CLUE_TAKE_ALL_AREA)) {
                abortFlow("线索收集：没识别到接收线索页")
                return false
            }
            delay(200)
            clickOcrConfirmed("全部收取", DeviceConfig.CLUE_TAKE_ALL_AREA, DeviceConfig.CLUE_TAKE_ALL_BTN, timeoutMs = 3000)
            delay(1500)
            log("点屏幕中心返回")
            delay(200)
            click(DeviceConfig.CLUE_RETURN_CENTER)
            delay(1500)
            if (!ensureClueScreen("线索面板(图3)", 5000,
                    "解锁线索" to DeviceConfig.CLUE_BOARD_UNLOCK_AREA,
                    "快捷置入" to DeviceConfig.CLUE_BOARD_QUICK_AREA)) {
                abortFlow("线索收集：没回到线索面板")
                return false
            }
        } else {
            log("中间按钮没有 NEW，跳过")
        }
        return true
    }

    private fun doClueQuickInsert(): Boolean {
        if (isOrangeInArea(DeviceConfig.CLUE_QUICK_INSERT_AREA)) {
            log("快捷置入是橙色 → 点击")
            delay(200)
            click(DeviceConfig.CLUE_QUICK_INSERT_BTN)
            delay(1500)
        } else {
            log("快捷置入是灰色（已置入过），跳过")
        }
        return true
    }

    private fun doClueUnlock(): Boolean {
        if (averageBrightnessInArea(DeviceConfig.CLUE_UNLOCK_LIT_AREA) > 170) {
            log("解锁线索亮着 → 点击")
            delay(200)
            click(DeviceConfig.CLUE_UNLOCK_BTN)
            delay(1500)
        } else {
            log("解锁线索不亮 → 点左上角<返回")
            delay(200)
            click(DeviceConfig.NAV_BACK)
            delay(1500)
        }
        return true
    }

    private fun doClueConfirmRoom(): Boolean {
        if (!ensureClueScreen("会客室房间(图1)", 5000,
                "收集中" to DeviceConfig.CLUE_ROOM_COLLECT_AREA,
                "会客室" to DeviceConfig.CLUE_ROOM_TITLE_AREA)) {
            abortFlow("线索收集：没回到会客室")
            return false
        }
        return true
    }

    private fun doFriendEntry(): Boolean {
        delay(800)
        val entry = waitForOcrText("好友", DeviceConfig.FRIEND_ENTRY_OCR_AREA, timeoutMs = 8000, intervalMs = 500)
        if (entry != null) {
            log("✅ OCR找到「好友」→ 点击 (${entry.first}, ${entry.second})")
            clickAbs(entry.first, entry.second)
        } else {
            log("⚠️ 未识别到「好友」→ 固定坐标兜底")
            click(DeviceConfig.FRIEND_ENTRY)
        }
        delay(1000)
        return true
    }

    private fun doFriendList(): Boolean {
        val list = waitForOcrText("好友列表", DeviceConfig.FRIEND_LIST_OCR_AREA, timeoutMs = 8000, intervalMs = 500)
        if (list != null) {
            log("✅ OCR找到「好友列表」→ 点击 (${list.first}, ${list.second})")
            clickAbs(list.first, list.second)
        } else {
            log("⚠️ 未识别到「好友列表」→ 固定坐标兜底")
            click(DeviceConfig.FRIEND_LIST)
        }
        delay(2500)
        return true
    }

    private fun doFriendRow1(): Boolean {
        log("点击第一行右侧「倒数第二个」按钮 → 进入对方基建")
        click(DeviceConfig.FRIEND_ROW1_MORE)
        delay(3000)
        return true
    }

    private fun doRecruitWaitScreen(): Boolean {
        delay(800)
        if (!waitRecruitScreen()) {
            log("❌ 未检测到公开招募界面，已中止（请先进入公招列表）")
            abortFlow("请先进入公开招募界面")
            return false
        }
        return true
    }

    private fun doRecruitCollect(): Boolean {
        collectRecruitCandidates()
        return true
    }

    private fun doRecruitOpenSlots(): Boolean {
        for (i in 1..4) {
            if (!isRunning) return false
            checkPaused()
            log("--- 开始招募第 $i/4 位 ---")
            recruitOneSlot(i)
        }
        return true
    }

    private fun doCreditEnter(): Boolean {
        if (!enterCreditShop()) {
            abortFlow("未进入信用交易所，请先站在公开招募列表页")
            return false
        }
        return true
    }

    private fun doCreditCollect(): Boolean {
        collectCredit()
        return true
    }

    private fun doCreditBuyTop(): Boolean {
        for (col in 4 downTo 0) {
            if (!isRunning) return false
            checkPaused()
            when (buyCard(1, col, null)) {
                BuyResult.BOUGHT -> {}
                BuyResult.SOLD_OUT -> log("⚠️ 上排第 ${col + 1} 格已售罄，跳过")
                BuyResult.TOO_EXPENSIVE -> log("⚠️ 上排第 ${col + 1} 格信用不够，跳过")
                BuyResult.NO_DIALOG -> log("⚠️ 上排第 ${col + 1} 格没弹出详情，跳过")
                BuyResult.FAILED -> log("⚠️ 上排第 ${col + 1} 格未确认买到")
            }
        }
        return true
    }

    private fun doCreditBuyBottom(): Boolean {
        for (col in 0..4) {
            if (!isRunning) return false
            checkPaused()
            val credit = readCreditAmount()
            if (credit == null) {
                log("⚠️ 信用数读不出来，跳过卡片预检，改由弹窗售价判断")
            } else {
                val cardPrice = readCardPrice(2, col)
                if (cardPrice != null) {
                    log("下排第 ${col + 1} 格：价格 $cardPrice，信用 $credit")
                    if (cardPrice > credit) {
                        log("💤 信用不够（$credit < $cardPrice），结束信用商店")
                        break
                    }
                }
            }
            when (buyCard(2, col, credit)) {
                BuyResult.BOUGHT -> {}
                BuyResult.SOLD_OUT -> log("⚠️ 下排第 ${col + 1} 格已售罄，跳过")
                BuyResult.TOO_EXPENSIVE -> {
                    log("💤 信用不够（弹窗售价超了），结束信用商店")
                    break
                }
                BuyResult.NO_DIALOG -> log("⚠️ 下排第 ${col + 1} 格没弹出详情，跳过")
                BuyResult.FAILED -> log("⚠️ 下排第 ${col + 1} 格未确认买到")
            }
        }
        return true
    }

    private fun doMissionEnter(): Boolean {
        if (!ensureScreen("主界面", 3000,
                "任务" to DeviceConfig.MAIN_MISSION_CARD_AREA,
                "基建" to DeviceConfig.MAIN_BASE_CARD_AREA)) {
            abortFlow("领任务：未检测到主界面")
            return false
        }
        log("点任务卡片")
        delay(200)
        click(DeviceConfig.MISSION_CARD)
        if (!ensureScreen("任务页", 6000,
                "日常任务" to DeviceConfig.MISSION_TAB_OCR_AREA,
                "周常任务" to DeviceConfig.MISSION_TAB_OCR_AREA,
                "收集全部" to DeviceConfig.MISSION_COLLECT_OCR_AREA)) {
            abortFlow("领任务：未检测到任务页")
            return false
        }
        return true
    }

    private fun doMissionWeeklyTab(): Boolean {
        log("切到周常任务")
        delay(200)
        if (!clickOcrConfirmed("周常任务", DeviceConfig.MISSION_TAB_OCR_AREA, DeviceConfig.MISSION_WEEKLY_TAB, timeoutMs = 30000)) {
            log("❌ 没找到「周常任务」tab，已停止")
            abortFlow("领任务：没找到周常任务 tab")
            return false
        }
        delay(1500)
        if (!ensureScreen("周常任务页", 5000,
                "周常任务" to DeviceConfig.MISSION_TAB_OCR_AREA,
                "收集全部" to DeviceConfig.MISSION_COLLECT_OCR_AREA)) {
            abortFlow("领任务：未检测到周常任务页")
            return false
        }
        return true
    }

    private fun doBattleNavTo17(): Boolean {
        if (!ensureScreen("信用商店", 3000,
                "库存更新倒计时" to DeviceConfig.CREDIT_SCREEN_OCR_AREA,
                "干员解锁进度" to DeviceConfig.CREDIT_SCREEN_OCR_AREA_LEFT)) {
            abortFlow("刷1-7：未检测到信用商店界面")
            return false
        }
        log("点小房子打开导航栏")
        delay(200)
        click(DeviceConfig.CREDIT_HOME_BTN)
        if (!ensureScreen("导航栏", 5000, "首页" to DeviceConfig.NAV_BAR_HOME_OCR_AREA)) {
            abortFlow("刷1-7：未检测到导航栏")
            return false
        }
        log("点导航栏「终端」")
        delay(200)
        click(DeviceConfig.BATTLE_NAV_TERMINAL)
        if (!ensureScreen("终端首页", 6000, "终端" to DeviceConfig.BATTLE_TERMINAL_TAB_AREA)) {
            abortFlow("刷1-7：未检测到终端首页")
            return false
        }
        log("点主题曲tab")
        delay(200)
        click(DeviceConfig.TERM_THEME_TAB)
        if (!ensureScreen("主题曲列表", 6000,
                "主题曲" to DeviceConfig.BATTLE_THEME_TITLE_AREA,
                "为了明日" to DeviceConfig.BATTLE_THEME_TITLE_AREA)) {
            abortFlow("刷1-7：未检测到主题曲列表")
            return false
        }
        log("点黑暗时代下")
        delay(200)
        click(DeviceConfig.DARK_AGE_BELOW)
        if (!ensureScreen("黑暗时代下章节页", 6000, "前往章节" to DeviceConfig.BATTLE_CHAPTER_OCR_AREA)) {
            abortFlow("刷1-7：未检测到章节页")
            return false
        }
        log("点前往章节")
        delay(200)
        click(DeviceConfig.GO_TO_CHAPTER)
        if (!ensureScreen("关卡地图", 6000,
                "当前进度" to DeviceConfig.BATTLE_MAP_OCR_AREA,
                "EPISODE" to DeviceConfig.BATTLE_MAP_OCR_AREA,
                "TR-9" to DeviceConfig.BATTLE_MAP_NODE_AREA)) {
            abortFlow("刷1-7：未检测到关卡地图")
            return false
        }
        log("点1-7关卡")
        delay(200)
        click(DeviceConfig.STAGE_1_7)
        if (!ensureScreen("关卡详情", 6000, "代理指挥" to DeviceConfig.BATTLE_DETAIL_OCR_AREA)) {
            abortFlow("刷1-7：未检测到关卡详情")
            return false
        }
        return true
    }

    private fun doBattleEnter(): Boolean {
        val startBlue = checkOcrText("开始行动", DeviceConfig.BATTLE_START_BLUE_AREA)
        if (startBlue != null) {
            log("✅ OCR找到开始行动(蓝) → 点击")
            delay(200)
            clickAbs(startBlue.first, startBlue.second)
        } else {
            log("⚠️ 未识别到开始行动(蓝) → 固定坐标兜底")
            delay(200)
            click(DeviceConfig.BATTLE_START_BLUE_BTN)
        }
        if (!ensureScreen("编队界面", 6000,
                "快捷编队" to DeviceConfig.BATTLE_SQUAD_TOP_AREA,
                "本次行动配置不可更改" to DeviceConfig.BATTLE_SQUAD_BOTTOM_AREA)) {
            abortFlow("刷1-7：未检测到编队界面")
            return false
        }
        val startOrange = checkOcrText("开始", DeviceConfig.BATTLE_SQUAD_START_AREA)
        if (startOrange != null) {
            log("✅ OCR找到开始行动(橙) → 点击")
            delay(200)
            clickAbs(startOrange.first, startOrange.second)
        } else {
            log("⚠️ 未识别到开始行动(橙) → 固定坐标兜底")
            delay(200)
            click(DeviceConfig.BATTLE_SQUAD_START_BTN)
        }
        return true
    }

    private fun doBattleWaitEnd(): Boolean {
        if (!waitForBattleEnd(2 * 60 * 1000L)) {
            log("❌ 等待「行动结束」超时（2分钟）")
            abortFlow("刷1-7 等待行动结束超时")
            return false
        }
        return true
    }

    private fun doBattleReturnHome(): Boolean {
        if (!isRunning) return false
        log("点右方继续")
        delay(200)
        click(DeviceConfig.BATTLE_RESULT_CONTINUE)
        if (!ensureScreen("战后关卡界面", 15000,
                "当前进度" to DeviceConfig.BATTLE_MAP_OCR_AREA,
                "EPISODE" to DeviceConfig.BATTLE_MAP_OCR_AREA,
                "代理指挥" to DeviceConfig.BATTLE_DETAIL_OCR_AREA)) {
            abortFlow("刷1-7：未检测到战后关卡界面")
            return false
        }
        if (!isRunning) return false
        log("点小房子打开导航栏")
        delay(200)
        click(DeviceConfig.BATTLE_MAP_HOME_BTN)
        if (!ensureScreen("导航栏", 5000, "首页" to DeviceConfig.NAV_BAR_HOME_OCR_AREA)) {
            abortFlow("刷1-7：未检测到导航栏")
            return false
        }
        delay(200)
        clickOcrConfirmed("首页", DeviceConfig.NAV_BAR_HOME_OCR_AREA, DeviceConfig.NAV_BAR_HOME, timeoutMs = 2000)
        if (!waitForMainScreen(4000)) {
            log("⚠️ 没识别到主界面卡片（可能还在切界面）")
        }
        log("✅ 刷1-7 完成，已回主界面")
        return true
    }

    /** 从积木工坊启动一条自定义方案（试跑）；procedures 非空表示用画布上的定义，不保存 */
    fun startFlow(blocks: List<FlowBlock>, label: String, procedures: List<FlowProcedure>? = null) {
        if (isRunning) return
        if (!ScreenshotHelper.isSupported) {
            onError?.invoke("当前系统版本不支持截图（需Android 11+）")
            onAction?.invoke(TestAction.Error("当前系统版本不支持截图（需Android 11+）"))
            return
        }
        cancelled = false
        isRunning = true
        isPaused = false
        trialProcedures = procedures
        proceduresCache = null
        procFrames.clear()
        runnerThread = Thread({
            log("🚀 积木流程启动: $label")
            log("📷 预检截图权限...")
            val testBmp = screenshot()
            if (testBmp == null) {
                val detail = ScreenshotHelper.lastError ?: "未知"
                val userMsg = "[v${ScreenshotHelper.VERSION}] $detail"
                onError?.invoke(userMsg)
                onAction?.invoke(TestAction.Error(userMsg))
                isRunning = false
                return@Thread
            } else {
                log("✅ 截图成功 (${testBmp.width}x${testBmp.height})")
                testBmp.recycle()
            }
            try {
                val ok = runFlowBlocks(blocks)
                if (ok && isRunning) {
                    log("✅ 积木流程完成")
                    onDone?.invoke()
                }
            } catch (e: InterruptedException) {
                log("⛔ 积木流程被中断")
            } catch (e: Exception) {
                Log.e(TAG, "Flow error", e)
                onError?.invoke("运行出错: ${e.message}")
            } finally {
                isRunning = false
            }
        }, "Flow-$label")
        runnerThread?.start()
    }

}

package com.autoclicker.arknights.util

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager

/**
 * 屏幕尺寸工具
 *
 * displayMetrics.widthPixels 会被系统"显示大小"缩放影响（例如 2400 的机器可能返回 2175），
 * 而截图和手势点击用的是物理分辨率。这里统一取真实物理分辨率。
 */
object ScreenUtils {

    /** 返回真实屏幕尺寸，且保证 width >= height（游戏横屏） */
    fun realSize(context: Context): Pair<Int, Int> {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            ?: return fallback(context)
        val (w, h) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            dm.widthPixels to dm.heightPixels
        }
        return if (w >= h) w to h else h to w
    }

    private fun fallback(context: Context): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        return maxOf(dm.widthPixels, dm.heightPixels) to minOf(dm.widthPixels, dm.heightPixels)
    }
}

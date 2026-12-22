package com.autoclicker.arknights.service

import android.widget.Toast
import com.autoclicker.arknights.data.FlowScheme

/**
 * 积木方案试跑（v3.61）：由积木工坊「试跑」调用。
 * 复用测试状态栏与 DailyRoutine.startFlow，日志/点击/停止与单模块测试一致。
 */
internal fun FloatingWindowService.startFlowScheme(scheme: FlowScheme) {
    if (isTestRunning) {
        Toast.makeText(this, "已有流程在跑，请先停止", Toast.LENGTH_SHORT).show()
        return
    }
    if (fullDailyBar != null) hideFullDailyBar()
    val routine = setupDailyRoutine("积木方案：${scheme.name}") ?: return
    fullDailyRunUsesBar = false
    showTestStatusBar("积木：${scheme.name}")
    routine.startFlow(scheme.blocks, scheme.name)
}

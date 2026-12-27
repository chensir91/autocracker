package com.autoclicker.arknights.service

import android.widget.Toast
import com.autoclicker.arknights.data.DailyRoutine
import com.autoclicker.arknights.data.FlowBlock
import com.autoclicker.arknights.data.FlowProcedure
import com.autoclicker.arknights.data.FlowScheme

/**
 * 积木方案 / 模块试跑（v3.61，v3.69 支持全局定义 + 不保存试跑）。
 * 复用测试状态栏与 DailyRoutine，日志/点击/停止与单模块测试一致。
 */
internal fun FloatingWindowService.startFlowScheme(
    scheme: FlowScheme,
    procedures: List<FlowProcedure>? = null,
    trial: Boolean = false
) {
    if (isTestRunning) {
        Toast.makeText(this, "已有流程在跑，请先停止", Toast.LENGTH_SHORT).show()
        return
    }
    if (fullDailyBar != null) hideFullDailyBar()
    val title = if (trial) "试跑方案：${scheme.name}" else "积木：${scheme.name}"
    val routine = setupDailyRoutine(title) ?: return
    fullDailyRunUsesBar = false
    showTestStatusBar(title)
    routine.startFlow(scheme.blocks, scheme.name, procedures)
}

/** 积木工坊里试跑某个日常模块（v3.69）：直接用画布里的积木，不写覆盖 */
internal fun FloatingWindowService.startModuleTrial(
    module: DailyRoutine.TestModule,
    blocks: List<FlowBlock>,
    label: String,
    procedures: List<FlowProcedure>?
) {
    if (isTestRunning) {
        Toast.makeText(this, "已有流程在跑，请先停止", Toast.LENGTH_SHORT).show()
        return
    }
    if (fullDailyBar != null) hideFullDailyBar()
    val title = "试跑模块：$label"
    val routine = setupDailyRoutine(title) ?: return
    fullDailyRunUsesBar = false
    showTestStatusBar(title)
    routine.startModuleTrial(module, blocks, label, procedures)
}

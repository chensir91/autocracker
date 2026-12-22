package com.autoclicker.arknights.data

import java.util.Locale

/**
 * 旧点位方案 <-> 积木流程的转换。
 *
 * v3.61：旧「我的方案」的 ClickPoint 列表全部迁移成 FlowScheme。
 * 迁移后在 UI 里只显示积木流程；旧的 schemes JSON 键保持原样，作为备份。
 */
object FlowLegacy {

    /** 浮点转字符串，避免科学计数法 */
    private fun f(v: Float): String = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')

    /** 旧点位坐标是物理像素，转成百分比 */
    private fun px(v: Float, screen: Int): Float = if (screen > 0) v * 100f / screen else v

    /** 旧点位方案 -> 积木链 */
    fun pointsToBlocks(points: List<ClickPoint>, screenWidth: Int, screenHeight: Int): List<FlowBlock> {
        return points.mapIndexed { index, p ->
            val x = f(px(p.x, screenWidth))
            val y = f(px(p.y, screenHeight))
            val id = "legacy_${index}_${p.order}"
            when (p.type) {
                OperationType.CLICK -> FlowBlock(
                    id = id,
                    type = FlowTypes.CLICK,
                    fields = mapOf("x" to x, "y" to y)
                )
                OperationType.LONG_PRESS -> FlowBlock(
                    id = id,
                    type = FlowTypes.LONG_PRESS,
                    fields = mapOf("x" to x, "y" to y, "duration" to p.duration.toString())
                )
                OperationType.WAIT -> FlowBlock(
                    id = id,
                    type = FlowTypes.WAIT,
                    fields = mapOf("ms" to p.duration.toString())
                )
                OperationType.SWIPE -> FlowBlock(
                    id = id,
                    type = FlowTypes.SWIPE,
                    fields = mapOf(
                        "x" to x, "y" to y,
                        "end_x" to f(px(p.endX, screenWidth)),
                        "end_y" to f(px(p.endY, screenHeight)),
                        "duration" to p.duration.toString()
                    )
                )
                OperationType.LONG_PRESS_DRAG -> FlowBlock(
                    id = id,
                    type = FlowTypes.DRAG,
                    fields = mapOf(
                        "x" to x, "y" to y,
                        "end_x" to f(px(p.endX, screenWidth)),
                        "end_y" to f(px(p.endY, screenHeight)),
                        "duration" to p.duration.toString()
                    )
                )
                OperationType.WAIT_PIXEL -> FlowBlock(
                    id = id,
                    type = FlowTypes.WAIT_PIXEL,
                    fields = mapOf(
                        "x" to x, "y" to y,
                        "color" to String.format(Locale.US, "#%08X", p.targetColor),
                        "tolerance" to p.colorTolerance.toString(),
                        "timeout" to p.timeoutMs.toString(),
                        "interval" to p.checkIntervalMs.toString()
                    )
                )
                OperationType.MULTI_CLICK -> FlowBlock(
                    id = id,
                    type = FlowTypes.MULTI_CLICK,
                    fields = mapOf(
                        "x" to x, "y" to y,
                        "count" to p.repeatCount.toString(),
                        "interval" to p.repeatIntervalMs.toString()
                    )
                )
            }
        }
    }

    /** 积木链 -> 旧点位（只用于纯基础动作流程，交给老的 ClickEngine 执行） */
    fun blocksToPoints(blocks: List<FlowBlock>, screenWidth: Int, screenHeight: Int): List<ClickPoint> {
        val result = mutableListOf<ClickPoint>()
        var order = 0
        for (b in blocks) {
            if (b.disabled) continue
            val x = b.float("x") * screenWidth / 100f
            val y = b.float("y") * screenHeight / 100f
            val point = when (b.type) {
                FlowTypes.CLICK -> ClickPoint(x, y, ++order, OperationType.CLICK)
                FlowTypes.LONG_PRESS -> ClickPoint(
                    x, y, ++order, OperationType.LONG_PRESS,
                    duration = b.long("duration", 500L)
                )
                FlowTypes.WAIT -> ClickPoint(
                    0f, 0f, ++order, OperationType.WAIT,
                    duration = b.long("ms", b.long("duration", 1000L))
                )
                FlowTypes.SWIPE -> ClickPoint(
                    x, y, ++order, OperationType.SWIPE,
                    duration = b.long("duration", 300L),
                    endX = b.float("end_x") * screenWidth / 100f,
                    endY = b.float("end_y") * screenHeight / 100f
                )
                FlowTypes.DRAG -> ClickPoint(
                    x, y, ++order, OperationType.LONG_PRESS_DRAG,
                    duration = b.long("duration", 500L),
                    endX = b.float("end_x") * screenWidth / 100f,
                    endY = b.float("end_y") * screenHeight / 100f
                )
                else -> null
            }
            if (point != null) result.add(point)
        }
        return result
    }
}

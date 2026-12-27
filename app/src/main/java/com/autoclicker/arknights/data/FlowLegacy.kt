package com.autoclicker.arknights.data

import java.util.Locale

/**
 * 旧点位方案 <-> 积木流程的转换。
 *
 * v3.61：旧「我的方案」的 ClickPoint 列表全部迁移成 FlowScheme。
 * v3.68：坐标改成「坐标」值积木输入；读取时兼容旧 x/y 字段。
 */
object FlowLegacy {

    /** 浮点转字符串，避免科学计数法 */
    private fun f(v: Float): String = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')

    /** 旧点位坐标是物理像素，转成百分比 */
    private fun px(v: Float, screen: Int): Float = if (screen > 0) v * 100f / screen else v

    private fun coordNode(x: String, y: String): FlowCondition =
        FlowCondition(type = FlowTypes.V_COORD, fields = mapOf("x" to x, "y" to y))

    /** 取坐标：优先值积木输入，其次旧 x/y 字段 */
    private fun coordOf(block: FlowBlock, input: String, fx: String, fy: String): Pair<Float, Float>? {
        block.inputs?.get(input)?.let { node ->
            val x = node.str("x").trim().toFloatOrNull()
            val y = node.str("y").trim().toFloatOrNull()
            if (x != null && y != null) return x to y
        }
        val x = block.str(fx).trim().toFloatOrNull()
        val y = block.str(fy).trim().toFloatOrNull()
        return if (x != null && y != null) x to y else null
    }

    /** 旧点位方案 -> 积木链 */
    fun pointsToBlocks(points: List<ClickPoint>, screenWidth: Int, screenHeight: Int): List<FlowBlock> {
        return points.mapIndexed { index, p ->
            val x = f(px(p.x, screenWidth))
            val y = f(px(p.y, screenHeight))
            val ex = f(px(p.endX, screenWidth))
            val ey = f(px(p.endY, screenHeight))
            val id = "legacy_${index}_${p.order}"
            when (p.type) {
                OperationType.CLICK -> FlowBlock(
                    id = id, type = FlowTypes.CLICK,
                    inputs = mapOf("COORD" to coordNode(x, y))
                )
                OperationType.LONG_PRESS -> FlowBlock(
                    id = id, type = FlowTypes.LONG_PRESS,
                    fields = mapOf("duration" to p.duration.toString()),
                    inputs = mapOf("COORD" to coordNode(x, y))
                )
                OperationType.WAIT -> FlowBlock(
                    id = id, type = FlowTypes.WAIT,
                    fields = mapOf("ms" to p.duration.toString())
                )
                OperationType.SWIPE -> FlowBlock(
                    id = id, type = FlowTypes.SWIPE,
                    fields = mapOf("duration" to p.duration.toString()),
                    inputs = mapOf("FROM" to coordNode(x, y), "TO" to coordNode(ex, ey))
                )
                OperationType.LONG_PRESS_DRAG -> FlowBlock(
                    id = id, type = FlowTypes.DRAG,
                    fields = mapOf("duration" to p.duration.toString()),
                    inputs = mapOf("FROM" to coordNode(x, y), "TO" to coordNode(ex, ey))
                )
                OperationType.WAIT_PIXEL -> FlowBlock(
                    id = id, type = FlowTypes.WAIT_PIXEL,
                    fields = mapOf(
                        "tolerance" to p.colorTolerance.toString(),
                        "timeout" to p.timeoutMs.toString(),
                        "interval" to p.checkIntervalMs.toString()
                    ),
                    inputs = mapOf(
                        "COORD" to coordNode(x, y),
                        "COLOR" to FlowCondition(
                            type = FlowTypes.V_COLOR,
                            fields = mapOf("color" to String.format(Locale.US, "#%06X", p.targetColor and 0xFFFFFF))
                        )
                    )
                )
                OperationType.MULTI_CLICK -> FlowBlock(
                    id = id, type = FlowTypes.MULTI_CLICK,
                    fields = mapOf(
                        "count" to p.repeatCount.toString(),
                        "interval" to p.repeatIntervalMs.toString()
                    ),
                    inputs = mapOf("COORD" to coordNode(x, y))
                )
            }
        }
    }

    /** 积木链 -> 旧点位（只用于纯基础动作流程，交给老的 ClickEngine 执行） */
    fun blocksToPoints(blocks: List<FlowBlock>, screenWidth: Int, screenHeight: Int): List<ClickPoint> {
        val result = mutableListOf<ClickPoint>()
        var order = 0
        for (b in blocks.withoutStartMarkers()) {
            if (b.disabled) continue
            val from = coordOf(b, "FROM", "x", "y")
            val to = coordOf(b, "TO", "end_x", "end_y")
            val point = when (b.type) {
                FlowTypes.CLICK -> {
                    val c = coordOf(b, "COORD", "x", "y") ?: continue
                    ClickPoint(c.first * screenWidth / 100f, c.second * screenHeight / 100f,
                        ++order, OperationType.CLICK)
                }
                FlowTypes.LONG_PRESS -> {
                    val c = coordOf(b, "COORD", "x", "y") ?: continue
                    ClickPoint(c.first * screenWidth / 100f, c.second * screenHeight / 100f,
                        ++order, OperationType.LONG_PRESS, duration = b.long("duration", 500L))
                }
                FlowTypes.WAIT -> ClickPoint(
                    0f, 0f, ++order, OperationType.WAIT,
                    duration = b.long("ms", b.long("duration", 1000L))
                )
                FlowTypes.SWIPE -> {
                    if (from == null || to == null) continue
                    ClickPoint(from.first * screenWidth / 100f, from.second * screenHeight / 100f,
                        ++order, OperationType.SWIPE, duration = b.long("duration", 300L),
                        endX = to.first * screenWidth / 100f, endY = to.second * screenHeight / 100f)
                }
                FlowTypes.DRAG -> {
                    if (from == null || to == null) continue
                    ClickPoint(from.first * screenWidth / 100f, from.second * screenHeight / 100f,
                        ++order, OperationType.LONG_PRESS_DRAG, duration = b.long("duration", 500L),
                        endX = to.first * screenWidth / 100f, endY = to.second * screenHeight / 100f)
                }
                else -> null
            }
            if (point != null) result.add(point)
        }
        return result
    }
}

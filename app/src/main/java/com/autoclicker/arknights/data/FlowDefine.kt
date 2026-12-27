package com.autoclicker.arknights.data

/**
 * 内置「特殊积木定义」方案的积木（v3.67）。
 *
 * 用最基本的识别/条件积木把几个特殊积木的判定过程写出来，方便查看：
 * - 当前在主界面 / 当前是加载画面
 * - 识别到优先标签 / 点击优先标签
 * - 「刷新标签」可用（次数未用完）
 * - 按返回键：系统级操作，基础积木定义不了
 *
 * 这个方案只是定义/演示，被加入「我的方案」后可正常打开查看；不参与一键日常执行。
 */
object FlowDefine {

    private val TAG_AREA = "31,52,63,70"
    private val REFRESH_AREA = "60,46,84,68"
    /** 优先标签，按优先级从高到低（和 DeviceConfig.RECRUIT_SPECIAL_TAGS 一致） */
    private val TAGS = listOf(
        "高级资深干员", "资深干员", "特种", "削弱", "位移",
        "快速复活", "爆发", "控场", "召唤"
    )

    private fun c(type: String, vararg fields: Pair<String, String>, args: List<FlowCondition> = emptyList()) =
        FlowCondition(type = type, fields = fields.toMap(), args = args)

    private fun f(type: String, vararg fields: Pair<String, String>) =
        FlowBlock(type = type, fields = fields.toMap())

    private fun log(text: String) = f(FlowTypes.LOG, "text" to text)

    private fun areaVal(area: String): FlowCondition {
        val p = area.split(",").map { it.trim() }
        fun g(i: Int, def: String) = p.getOrNull(i)?.takeIf { it.isNotBlank() } ?: def
        return FlowCondition(
            type = FlowTypes.V_AREA,
            fields = mapOf("l" to g(0, "0"), "t" to g(1, "0"), "r" to g(2, "100"), "b" to g(3, "100"))
        )
    }

    private fun ocrExists(text: String, area: String) =
        FlowCondition(
            type = FlowConds.OCR_EXISTS,
            fields = mapOf("text" to text),
            inputs = mapOf("AREA" to areaVal(area))
        )

    private fun cOr(a: FlowCondition, b: FlowCondition) = c(FlowConds.OR, args = listOf(a, b))

    private fun cAnd(a: FlowCondition, b: FlowCondition) = c(FlowConds.AND, args = listOf(a, b))

    private fun cNot(a: FlowCondition) = c(FlowConds.NOT, args = listOf(a))

    private fun orAll(list: List<FlowCondition>): FlowCondition =
        list.reduce { acc, item -> cOr(acc, item) }

    private fun ifBlock(cond: FlowCondition, then: List<FlowBlock>, other: List<FlowBlock> = emptyList()) =
        FlowBlock(type = FlowTypes.IF, cond = cond, children = then, elseChildren = other)

    private fun clickOcr(text: String, area: String) =
        FlowBlock(
            type = FlowTypes.CLICK_OCR,
            fields = mapOf(
                "text" to text, "timeout" to "300", "interval" to "300",
                "on_missing" to "skip"
            ),
            inputs = mapOf("AREA" to areaVal(area))
        )

    /** 按优先级依次判断：找到第一个出现的标签就点它，下一个从“否则”里继续 */
    private fun priorityClick(index: Int): FlowBlock {
        val tag = TAGS[index]
        val elseBlocks = if (index + 1 < TAGS.size) {
            listOf(priorityClick(index + 1))
        } else {
            listOf(log("没有找到优先标签（不点击）"))
        }
        return ifBlock(
            ocrExists(tag, TAG_AREA),
            then = listOf(clickOcr(tag, TAG_AREA)),
            other = elseBlocks
        )
    }

    fun blocks(): List<FlowBlock> {
        val out = mutableListOf<FlowBlock>()
        out += log("【特殊积木定义】用基础积木写出这 5 个特殊积木的判定方式；「按返回键」定义不了。这里只看不执行")

        out += log("定义① 当前在主界面 = 识别到「任务」区域(55,74,68,93) 或「基建」区域(71,78,82,95)")
        out += ifBlock(
            cOr(ocrExists("任务", "55,74,68,93"), ocrExists("基建", "71,78,82,95")),
            then = listOf(log("→ 当前在主界面：成立"))
        )

        out += log("定义② 当前是加载画面 = 识别到「正在尝试」或「取得神经连接」区域(30,74,70,86)")
        out += ifBlock(
            cOr(ocrExists("正在尝试", "30,74,70,86"), ocrExists("取得神经连接", "30,74,70,86")),
            then = listOf(log("→ 当前是加载画面：成立"))
        )

        out += log("定义③ 识别到优先标签 = 下面 9 个标签任意一个出现 区域(31,52,63,70)")
        out += ifBlock(
            orAll(TAGS.map { ocrExists(it, TAG_AREA) }),
            then = listOf(log("→ 识别到优先标签：成立"))
        )

        out += log("定义④ 「刷新标签」可用 = 识别到「刷新标签」且没有「人脉」「联络中」区域(60,46,84,68)")
        out += ifBlock(
            cAnd(
                ocrExists("刷新标签", REFRESH_AREA),
                cNot(cOr(ocrExists("人脉", REFRESH_AREA), ocrExists("联络中", REFRESH_AREA)))
            ),
            then = listOf(log("→ 刷新标签可用：成立"))
        )

        out += log("定义⑤ 点击优先标签 = 按优先级判断，找到第一个就点它的文字中心（高级资深干员 > 资深干员 > 特种 > 削弱 > 位移 > 快速复活 > 爆发 > 控场 > 召唤）")
        out += priorityClick(0)

        out += log("定义⑥ 按返回键：这是 Android 的系统返回操作，基础积木定义不了（没有对应的识别/点击步骤）")
        return out
    }
}

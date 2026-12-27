package com.autoclicker.arknights.data

/**
 * 内置「特殊积木定义」示例方案（v3.69 改版）。
 *
 * v3.67/v3.68 的版本用日志说明主界面/加载画面等特殊积木；
 * v3.69 起改成真正的定义积木示例：
 * - 全局定义「找字并点」带两个参数：文字、区域；
 * - 示例方案里用「调用积木」调用它；
 * - 定义保存在 flow_procedures_v1，所有方案和模块共享。
 *
 * 该方案只供查看，不参与一键日常执行（source=builtin）。
 */
object FlowDefine {

    const val SAMPLE_PROC_ID = "builtin_find_text_click"
    private const val SAMPLE_CALL_EXTRA =
        """{"params":[{"name":"文字","type":"text"},{"name":"区域","type":"area"}]}"""

    private fun vText(s: String) = FlowCondition(
        type = FlowTypes.V_TEXT,
        fields = mapOf("text" to s)
    )

    private fun vParam(name: String) = FlowCondition(
        type = FlowTypes.V_PARAM,
        fields = mapOf("name" to name)
    )

    private fun vArea(l: String, t: String, r: String, b: String) = FlowCondition(
        type = FlowTypes.V_AREA,
        fields = mapOf("l" to l, "t" to t, "r" to r, "b" to b)
    )

    private fun log(text: String) = FlowBlock(
        type = FlowTypes.LOG,
        fields = mapOf("text" to text)
    )

    /** 全局定义示例：找字并点(文字, 区域) */
    fun sampleProcedures(): List<FlowProcedure> = listOf(
        FlowProcedure(
            id = SAMPLE_PROC_ID,
            name = "找字并点",
            params = listOf(
                FlowParam("文字", "text"),
                FlowParam("区域", "area")
            ),
            blocks = listOf(
                FlowBlock(
                    type = FlowTypes.CLICK_OCR,
                    fields = mapOf(
                        "timeout" to "30000",
                        "interval" to "500",
                        "on_missing" to "skip"
                    ),
                    inputs = mapOf(
                        "TEXT" to vParam("文字"),
                        "AREA" to vParam("区域")
                    )
                )
            )
        )
    )

    /** 内置示例方案：开始 → 说明 → 调用「找字并点」 */
    fun blocks(): List<FlowBlock> = listOf(
        FlowBlock(type = FlowTypes.FLOW_START),
        log("【定义积木示例】「找字并点」是全局定义；在任意流程的「定义」分类拖「调用积木」，会自动出现参数插槽。"),
        FlowBlock(
            type = FlowTypes.PROC_CALL,
            fields = mapOf("proc" to SAMPLE_PROC_ID),
            inputs = mapOf(
                "ARG_0" to vText("基建"),
                "ARG_1" to vArea("70", "78", "85", "92")
            ),
            extra = SAMPLE_CALL_EXTRA
        )
    )
}

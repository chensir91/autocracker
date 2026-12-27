package com.autoclicker.arknights.data

/**
 * 积木流程数据模型（v3.61）
 *
 * 设计原则：
 * - 积木类型用字符串，和前端 Blockly 的积木 type 一一对应；新增积木不需要迁移旧数据。
 * - 所有参数放在 fields 里（值统一是字符串），便于编辑器/JSON 扩展。
 * - 控制积木用 children / elseChildren 表示嵌套语句。
 * - 条件表达式用 cond 表示，支持 and/or/not 嵌套。
 * - 旧「我的方案」的 ClickScheme 会迁移成这里的数据（保留原 schemes 键作备份）。
 *
 * 注意：R8 会保留 data 包全部字段（proguard-rules.pro）。Gson 直接用
 * Array<FlowScheme>::class.java 解析，不要用 TypeToken。
 */
data class FlowBlock(
    val id: String = "",
    val type: String = "",
    val fields: Map<String, String> = emptyMap(),
    val cond: FlowCondition? = null,
    val children: List<FlowBlock> = emptyList(),
    val elseChildren: List<FlowBlock> = emptyList(),
    val disabled: Boolean = false,
    /** 命名输入端口（v3.68 起：坐标/区域/颜色值等），值为值积木的表达式树 */
    val inputs: Map<String, FlowCondition>? = null,
    /** Blockly 扩展状态（v3.69：定义积木/调用积木的参数签名等），存 JSON 字符串 */
    val extra: String? = null
)

/** 条件表达式（用于 ac_if / ac_while 和条件积木） */
data class FlowCondition(
    val type: String = "",
    val fields: Map<String, String> = emptyMap(),
    val args: List<FlowCondition> = emptyList(),
    /** 命名输入端口（条件积木/值积木用：AREA、COLOR、AREA_A…） */
    val inputs: Map<String, FlowCondition>? = null
) {
    /** Blockly 的 cond_* 积木可选有 disabled 状态；条件一般不用，先保留简单结构 */
    fun normalized(): FlowCondition = this
}

/** 我的方案里的一个积木流程 */
data class FlowScheme(
    val name: String,
    val blocks: List<FlowBlock> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    /** "legacy" = 由旧点位方案自动迁移而来；"user" = 积木工坊保存的 */
    val source: String = "user"
)

/** 某个日常模块的积木覆盖（保存后直接覆盖内置模块） */
data class ModuleFlow(
    val module: String,
    val blocks: List<FlowBlock> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

/** 自定义积木的参数（v3.69）：type = number/text/coord/area/color */
data class FlowParam(
    val name: String = "",
    val type: String = "number"
)

/** 全局「定义积木」（v3.69）：所有方案和模块共享 */
data class FlowProcedure(
    val id: String = "",
    val name: String = "",
    val params: List<FlowParam> = emptyList(),
    val blocks: List<FlowBlock> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

/** 编辑器草稿/试跑回传：流程 + 画布上的全局定义（v3.69） */
data class FlowDraft(
    val blocks: List<FlowBlock> = emptyList(),
    val procedures: List<FlowProcedure> = emptyList()
)

/** 积木 type 常量，前后端共用同一套字符串 */
object FlowTypes {
    // ---- 动作 ----
    const val CLICK = "ac_click"
    const val LONG_PRESS = "ac_long_press"
    const val SWIPE = "ac_swipe"
    const val DRAG = "ac_drag"
    const val WAIT = "ac_wait"
    const val MULTI_CLICK = "ac_multi_click"
    const val WAIT_PIXEL = "ac_wait_pixel"
    const val BACK = "ac_press_back"
    const val LOG = "ac_log"

    // ---- 识别/等待动作 ----
    const val CLICK_OCR = "ac_click_ocr"
    const val CLICK_OCR_CONFIRMED = "ac_click_ocr_confirmed"
    const val CLICK_COLOR = "ac_click_color"
    const val WAIT_OCR = "ac_wait_ocr"
    const val WAIT_COLOR = "ac_wait_color"
    const val WAIT_LOADING = "ac_wait_loading"
    const val WAIT_BATTLE_END = "ac_wait_battle_end"
    const val WAIT_MAIN_SCREEN = "ac_wait_main_screen"
    const val ENSURE_SCREEN = "ac_ensure_screen"

    // ---- 控制 ----
    const val IF = "ac_if"
    const val WHILE = "ac_while"
    const val REPEAT = "ac_repeat"
    const val BREAK = "ac_break"
    const val STOP = "ac_stop"
    const val CALL_MODULE = "ac_call_module"

    // ---- 细粒度识别/组合动作（v3.65 模块积木化） ----
    const val CLICK_OCR_OR_COLOR = "ac_click_ocr_or_color"
    const val CLICK_SPECIAL_TAG = "ac_click_special_tag"
    const val END_MODULE = "ac_end_module"
    const val NUMBER = "ac_number"
    const val ROUND = "ac_round"

    // ---- 值积木（v3.68）----
    const val V_COORD = "v_coord"
    const val V_AREA = "v_area"
    const val V_COLOR = "v_color"

    // ---- 开始 / 自定义积木（v3.69）----
    const val FLOW_START = "flow_start"
    const val PROC_DEF = "proc_def"
    const val PROC_CALL = "proc_call"
    const val V_PARAM = "v_param"
    const val V_TEXT = "v_text"
}

/** 条件 type 常量 */
object FlowConds {
    const val OCR_EXISTS = "cond_ocr_exists"
    const val OCR_WAIT = "cond_ocr_wait"
    const val OCR_WAIT_ANY = "cond_ocr_wait_any"
    const val COLOR_EXISTS = "cond_color_exists"
    const val COLOR_WAIT = "cond_color_wait"
    const val COLOR_RATIO = "cond_color_ratio"
    const val COLOR_DENSE = "cond_color_dense"
    const val BRIGHTNESS = "cond_brightness"
    const val SPECIAL_TAG = "cond_special_tag_exists"
    const val REFRESH_AVAILABLE = "cond_refresh_available"
    const val NUM_CMP = "cond_num_cmp"
    const val OCR_NUM_CMP = "cond_ocr_num_cmp"
    const val MAIN_SCREEN = "cond_main_screen"
    const val LOADING_SCREEN = "cond_loading"
    const val AND = "cond_and"
    const val OR = "cond_or"
    const val NOT = "cond_not"
    const val TRUE = "cond_true"
    const val FALSE = "cond_false"
}

/** 日常模块 key（和 TestModule 名称一致，包含隐藏的 CLUE_EXCHANGE） */
object ModuleKeys {
    val ALL = listOf(
        "ENTER_GAME",
        "CLEAR_POPUPS",
        "BASE_COLLECT",
        "CLUE_COLLECT",
        "CLUE_EXCHANGE",
        "FRIEND_VISIT",
        "RECRUIT",
        "CREDIT_SHOP",
        "BATTLE_1_7",
        "MISSION"
    )

    /** 给编辑器/日志用的中文名 */
    fun label(key: String): String = when (key) {
        "ENTER_GAME" -> "进游戏"
        "CLEAR_POPUPS" -> "关弹窗"
        "BASE_COLLECT" -> "清基建"
        "CLUE_COLLECT" -> "线索收集"
        "CLUE_EXCHANGE" -> "好友线索交流"
        "FRIEND_VISIT" -> "好友访问"
        "RECRUIT" -> "公招"
        "CREDIT_SHOP" -> "信用商店"
        "BATTLE_1_7" -> "刷1-7"
        "MISSION" -> "领任务"
        else -> key
    }
}

/** 便捷读取 fields 的扩展，避免到处都是 ?.toIntOrNull() ?: 默认值 */
fun FlowBlock.str(key: String, def: String = ""): String = fields[key] ?: def
fun FlowBlock.int(key: String, def: Int = 0): Int = fields[key]?.trim()?.toIntOrNull() ?: def
fun FlowBlock.long(key: String, def: Long = 0L): Long = fields[key]?.trim()?.toLongOrNull() ?: def
fun FlowBlock.float(key: String, def: Float = 0f): Float = fields[key]?.trim()?.toFloatOrNull() ?: def
fun FlowBlock.bool(key: String, def: Boolean = false): Boolean =
    fields[key]?.trim()?.lowercase()?.let { it == "true" || it == "1" || it == "是" } ?: def

fun FlowCondition.str(key: String, def: String = ""): String = fields[key] ?: def
fun FlowCondition.int(key: String, def: Int = 0): Int = fields[key]?.trim()?.toIntOrNull() ?: def
fun FlowCondition.long(key: String, def: Long = 0L): Long = fields[key]?.trim()?.toLongOrNull() ?: def
fun FlowCondition.float(key: String, def: Float = 0f): Float = fields[key]?.trim()?.toFloatOrNull() ?: def
fun FlowCondition.bool(key: String, def: Boolean = false): Boolean =
    fields[key]?.trim()?.lowercase()?.let { it == "true" || it == "1" || it == "是" } ?: def

/** 去掉「当流程开始」标记（v3.69）；开始积木只是标记，不参与老引擎转换 */
fun List<FlowBlock>.withoutStartMarkers(): List<FlowBlock> = flatMap { b ->
    when (b.type) {
        FlowTypes.FLOW_START -> b.children.withoutStartMarkers()
        else -> listOf(b)
    }
}

/**
 * 只包含旧版基础动作的流程：可以直接交给老的 ClickEngine 跑，
 * 从而保留随机偏移、微停顿、循环次数等原有行为。
 */
fun List<FlowBlock>.isBasicActionFlow(): Boolean {
    val flat = withoutStartMarkers()
    if (flat.isEmpty()) return false
    var hasAction = false
    return flat.all { b ->
        if (b.disabled) return@all true
        when (b.type) {
            // 只包含老 ClickEngine 真正会执行的动作，才能安全走老引擎
            FlowTypes.CLICK, FlowTypes.LONG_PRESS, FlowTypes.WAIT,
            FlowTypes.SWIPE, FlowTypes.DRAG -> {
                hasAction = true
                true
            }
            else -> false
        }
    } && hasAction
}

/** 把条件里的 OR 拆出来也简单封装一下 */
fun FlowCondition.conditionName(): String = when (type) {
    FlowConds.OCR_EXISTS -> "识别文字"
    FlowConds.OCR_WAIT -> "等待文字"
    FlowConds.OCR_WAIT_ANY -> "等待任一文字"
    FlowConds.COLOR_EXISTS -> "识别颜色"
    FlowConds.COLOR_WAIT -> "等待颜色"
    FlowConds.COLOR_RATIO -> "颜色占比"
    FlowConds.BRIGHTNESS -> "亮度判断"
    FlowConds.MAIN_SCREEN -> "主界面"
    FlowConds.LOADING_SCREEN -> "加载画面"
    FlowConds.AND -> "且"
    FlowConds.OR -> "或"
    FlowConds.NOT -> "非"
    FlowConds.TRUE -> "真"
    FlowConds.FALSE -> "假"
    else -> type
}

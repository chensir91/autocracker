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
    val disabled: Boolean = false
)

/** 条件表达式（用于 ac_if / ac_while 和条件积木） */
data class FlowCondition(
    val type: String = "",
    val fields: Map<String, String> = emptyMap(),
    val args: List<FlowCondition> = emptyList()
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

    // ---- 日常模块专用步骤（内部复用原有逻辑） ----
    const val ENTER_GAME_START = "ac_enter_game_start"
    const val ENTER_GAME_WAKE = "ac_enter_game_wake"
    const val ENTER_BASE = "ac_enter_base"
    const val CLEAR_POPUPS_DAILY_RATION = "ac_clear_popups_daily_ration"
    const val CLEAR_POPUPS_LOOP = "ac_clear_popups_loop"
    const val BASE_BELL = "ac_base_bell"
    const val BASE_BAR_ITEMS = "ac_base_bar_items"
    const val BASE_MEETING_ROOM = "ac_base_meeting_room"
    const val CLUE_CLICK_COLLECT = "ac_clue_click_collect"
    const val CLUE_OPEN_BOARD = "ac_clue_open_board"
    const val CLUE_TOP_RECEIVE = "ac_clue_top_receive"
    const val CLUE_MID_TAKE = "ac_clue_mid_take"
    const val CLUE_QUICK_INSERT = "ac_clue_quick_insert"
    const val CLUE_UNLOCK = "ac_clue_unlock"
    const val CLUE_CONFIRM_ROOM = "ac_clue_confirm_room"
    const val FRIEND_ENTRY = "ac_friend_entry"
    const val FRIEND_LIST = "ac_friend_list"
    const val FRIEND_ROW1 = "ac_friend_row1"
    const val FRIEND_VISITS = "ac_friend_visits"
    const val FRIEND_FINISH_NAV = "ac_friend_finish_nav"
    const val RECRUIT_WAIT_SCREEN = "ac_recruit_wait_screen"
    const val RECRUIT_COLLECT = "ac_recruit_collect"
    const val RECRUIT_OPEN_SLOTS = "ac_recruit_open_slots"
    const val CREDIT_ENTER = "ac_credit_enter"
    const val CREDIT_COLLECT = "ac_credit_collect"
    const val CREDIT_BUY_TOP = "ac_credit_buy_top"
    const val CREDIT_BUY_BOTTOM = "ac_credit_buy_bottom"
    const val DISMISS_OBTAIN_POPUP = "ac_dismiss_obtain_popup"
    const val MISSION_ENTER = "ac_mission_enter"
    const val MISSION_COLLECT_DAILY = "ac_mission_collect_daily"
    const val MISSION_WEEKLY_TAB = "ac_mission_weekly_tab"
    const val MISSION_COLLECT_WEEKLY = "ac_mission_collect_weekly"
    const val BATTLE_NAV_TO_1_7 = "ac_battle_nav_to_1_7"
    const val BATTLE_ENTER = "ac_battle_enter"
    const val BATTLE_WAIT_END = "ac_battle_wait_end"
    const val BATTLE_RETURN_HOME = "ac_battle_return_home"
}

/** 条件 type 常量 */
object FlowConds {
    const val OCR_EXISTS = "cond_ocr_exists"
    const val OCR_WAIT = "cond_ocr_wait"
    const val OCR_WAIT_ANY = "cond_ocr_wait_any"
    const val COLOR_EXISTS = "cond_color_exists"
    const val COLOR_WAIT = "cond_color_wait"
    const val COLOR_RATIO = "cond_color_ratio"
    const val BRIGHTNESS = "cond_brightness"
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

/**
 * 只包含旧版基础动作的流程：可以直接交给老的 ClickEngine 跑，
 * 从而保留随机偏移、微停顿、循环次数等原有行为。
 */
fun List<FlowBlock>.isBasicActionFlow(): Boolean {
    if (isEmpty()) return false
    return all { b ->
        if (b.disabled) return@all true
        when (b.type) {
            // 只包含老 ClickEngine 真正会执行的动作，才能安全走老引擎
            FlowTypes.CLICK, FlowTypes.LONG_PRESS, FlowTypes.WAIT,
            FlowTypes.SWIPE, FlowTypes.DRAG -> true
            else -> false
        }
    }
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

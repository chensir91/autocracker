package com.autoclicker.arknights.data

/**
 * 10 个日常模块的默认积木流程（v3.61）。
 *
 * 编辑器和执行器共用：
 * - 用户没有保存过模块覆盖时，执行器执行这里的默认流程；
 * - 用户在积木工坊保存后，执行器执行覆盖流程（直接覆盖内置模块）；
 * - 「恢复默认」= 删除覆盖，回到这里。
 *
 * 阶段积木（ac_*）由 DailyRoutine 里的阶段函数实现，尽量与原有逻辑保持一致。
 */
object FlowDefaults {

    private fun b(type: String, id: String, vararg fields: Pair<String, String>): FlowBlock =
        FlowBlock(id = id, type = type, fields = fields.toMap())

    private fun cond(type: String, vararg fields: Pair<String, String>): FlowCondition =
        FlowCondition(type = type, fields = fields.toMap())

    private fun moduleBlocks(module: String): List<FlowBlock> {
        fun id(i: Int) = "${module}_$i"
        return when (module) {
            "ENTER_GAME" -> listOf(
                b(FlowTypes.ENTER_GAME_START, id(1)),
                b(FlowTypes.ENTER_GAME_WAKE, id(2))
            )
            "CLEAR_POPUPS" -> listOf(
                b(FlowTypes.WAIT, id(1), "ms" to "500"),
                b(FlowTypes.WAIT_LOADING, id(2), "timeout" to "90000"),
                FlowBlock(
                    id = id(3),
                    type = FlowTypes.IF,
                    cond = cond(FlowConds.MAIN_SCREEN),
                    children = listOf(b(FlowTypes.ENTER_BASE, id(4))),
                    elseChildren = listOf(
                        b(FlowTypes.CLEAR_POPUPS_DAILY_RATION, id(5)),
                        b(FlowTypes.CLEAR_POPUPS_LOOP, id(6))
                    )
                )
            )
            "BASE_COLLECT" -> listOf(
                b(FlowTypes.BASE_BELL, id(1)),
                b(FlowTypes.BASE_BAR_ITEMS, id(2)),
                b(FlowTypes.BASE_MEETING_ROOM, id(3))
            )
            "CLUE_COLLECT" -> listOf(
                b(FlowTypes.ENSURE_SCREEN, id(1), "desc" to "会客室房间",
                    "features" to "收集中|14,85,25,100;会客室|24,1,42,8", "timeout" to "30000"),
                b(FlowTypes.CLUE_CLICK_COLLECT, id(2)),
                b(FlowTypes.CLUE_OPEN_BOARD, id(3)),
                b(FlowTypes.CLUE_TOP_RECEIVE, id(4)),
                b(FlowTypes.CLUE_MID_TAKE, id(5)),
                b(FlowTypes.CLUE_QUICK_INSERT, id(6)),
                b(FlowTypes.CLUE_UNLOCK, id(7)),
                b(FlowTypes.CLUE_CONFIRM_ROOM, id(8))
            )
            "CLUE_EXCHANGE" -> listOf(
                b(FlowTypes.FRIEND_ENTRY, id(1)),
                b(FlowTypes.FRIEND_LIST, id(2)),
                b(FlowTypes.FRIEND_ROW1, id(3))
            )
            "FRIEND_VISIT" -> listOf(
                b(FlowTypes.FRIEND_VISITS, id(1)),
                b(FlowTypes.FRIEND_FINISH_NAV, id(2))
            )
            "RECRUIT" -> listOf(
                b(FlowTypes.RECRUIT_WAIT_SCREEN, id(1)),
                b(FlowTypes.RECRUIT_COLLECT, id(2)),
                b(FlowTypes.RECRUIT_OPEN_SLOTS, id(3))
            )
            "CREDIT_SHOP" -> listOf(
                b(FlowTypes.CREDIT_ENTER, id(1)),
                b(FlowTypes.CREDIT_COLLECT, id(2)),
                b(FlowTypes.CREDIT_BUY_TOP, id(3)),
                b(FlowTypes.CREDIT_BUY_BOTTOM, id(4))
            )
            "BATTLE_1_7" -> listOf(
                b(FlowTypes.BATTLE_NAV_TO_1_7, id(1)),
                b(FlowTypes.BATTLE_ENTER, id(2)),
                b(FlowTypes.BATTLE_WAIT_END, id(3)),
                b(FlowTypes.BATTLE_RETURN_HOME, id(4))
            )
            "MISSION" -> listOf(
                b(FlowTypes.MISSION_ENTER, id(1)),
                b(FlowTypes.MISSION_COLLECT_DAILY, id(2)),
                b(FlowTypes.MISSION_WEEKLY_TAB, id(3)),
                b(FlowTypes.MISSION_COLLECT_WEEKLY, id(4))
            )
            else -> emptyList()
        }
    }

    fun blocks(module: String): List<FlowBlock> = moduleBlocks(module)

    /** 编辑器打开模块时：有覆盖用覆盖，没有用默认 */
    fun effective(module: String, saved: ModuleFlow?): List<FlowBlock> =
        saved?.blocks ?: blocks(module)
}

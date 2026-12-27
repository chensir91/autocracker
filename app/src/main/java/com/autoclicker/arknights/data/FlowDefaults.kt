package com.autoclicker.arknights.data

/**
 * 10 个日常模块的默认积木流程（v3.65）。
 *
 * v3.65 起删除了「日常模块」阶段的粗粒度积木，每个模块的默认流程全部用
 * 动作 / 识别 / 控制 / 条件 这些细粒度积木搭出来，在编辑器里可以逐步查看和修改。
 *
 * 编辑器打开模块时：有用户覆盖用覆盖，没有用这里的默认流程。
 * 用户在积木工坊保存后，执行器执行覆盖流程（直接覆盖内置模块）。
 * 「恢复默认」= 删除覆盖，回到这里。
 */
object FlowDefaults {

    // ==================== 小工具 ====================

    private fun f(type: String, vararg fields: Pair<String, String>): FlowBlock =
        FlowBlock(type = type, fields = fields.toMap())

    private fun c(
        type: String,
        vararg fields: Pair<String, String>,
        args: List<FlowCondition> = emptyList()
    ): FlowCondition = FlowCondition(type = type, fields = fields.toMap(), args = args)

    /** 积木（可能带值积木输入端口） */
    private fun block(
        type: String,
        fields: Map<String, String> = emptyMap(),
        inputs: Map<String, FlowCondition> = emptyMap()
    ): FlowBlock = FlowBlock(type = type, fields = fields, inputs = inputs.ifEmpty { null })

    // ---- 值积木 ----
    private fun coordVal(x: String, y: String): FlowCondition =
        FlowCondition(type = FlowTypes.V_COORD, fields = mapOf("x" to x, "y" to y))

    private fun areaVal(area: String): FlowCondition {
        val p = area.split(",").map { it.trim() }
        fun g(i: Int, def: String) = p.getOrNull(i)?.takeIf { it.isNotBlank() } ?: def
        return FlowCondition(
            type = FlowTypes.V_AREA,
            fields = mapOf("l" to g(0, "0"), "t" to g(1, "0"), "r" to g(2, "100"), "b" to g(3, "100"))
        )
    }

    /** 颜色规则名 → 颜色值积木（存代表色 #RRGGBB） */
    private fun colorVal(rule: String): FlowCondition =
        FlowCondition(type = FlowTypes.V_COLOR, fields = mapOf("color" to ColorValues.hexOf(rule)))

    private fun click(x: String, y: String) =
        block(FlowTypes.CLICK, inputs = mapOf("COORD" to coordVal(x, y)))

    private fun wait(ms: Long) = f(FlowTypes.WAIT, "ms" to ms.toString())

    private fun log(text: String) = f(FlowTypes.LOG, "text" to text)

    private fun ifBlock(cond: FlowCondition, then: List<FlowBlock>, other: List<FlowBlock> = emptyList()) =
        FlowBlock(type = FlowTypes.IF, cond = cond, children = then, elseChildren = other)

    private fun rep(times: Int, body: List<FlowBlock>) =
        FlowBlock(type = FlowTypes.REPEAT, fields = mapOf("times" to times.toString()), children = body)

    private fun whileDo(cond: FlowCondition, body: List<FlowBlock>) =
        FlowBlock(type = FlowTypes.WHILE, cond = cond, children = body)

    private fun breakLoop() = f(FlowTypes.BREAK)

    private fun endModule() = f(FlowTypes.END_MODULE)

    private fun clickOcr(
        text: String, area: String, timeout: Long = 30000, interval: Long = 500,
        missing: String = "skip", fx: String = "", fy: String = ""
    ): FlowBlock {
        val inputs = mutableMapOf("AREA" to areaVal(area))
        if (fx.isNotBlank() && fy.isNotBlank()) inputs["FALLBACK"] = coordVal(fx, fy)
        return block(
            FlowTypes.CLICK_OCR,
            mapOf(
                "text" to text, "timeout" to timeout.toString(),
                "interval" to interval.toString(), "on_missing" to missing
            ),
            inputs
        )
    }

    private fun clickColor(
        rule: String, area: String, timeout: Long = 0, interval: Long = 300,
        min: String = "", exclude: String = "", missing: String = "skip",
        fx: String = "", fy: String = ""
    ): FlowBlock {
        val inputs = mutableMapOf(
            "COLOR" to colorVal(rule),
            "AREA" to areaVal(area)
        )
        if (exclude.isNotBlank()) inputs["EXCLUDE"] = areaVal(exclude)
        if (fx.isNotBlank() && fy.isNotBlank()) inputs["FALLBACK"] = coordVal(fx, fy)
        return block(
            FlowTypes.CLICK_COLOR,
            mapOf(
                "timeout" to timeout.toString(), "interval" to interval.toString(),
                "min" to min, "on_missing" to missing
            ),
            inputs
        )
    }

    private fun clickOcrConfirmed(text: String, area: String, x: String, y: String, timeout: Long = 5000) =
        block(
            FlowTypes.CLICK_OCR_CONFIRMED,
            mapOf("text" to text, "timeout" to timeout.toString()),
            mapOf("AREA" to areaVal(area), "POINT" to coordVal(x, y))
        )

    private fun ensureScreen(desc: String, features: String, timeout: Long = 30000) =
        f(FlowTypes.ENSURE_SCREEN, "desc" to desc, "features" to features, "timeout" to timeout.toString())

    private fun cOcrExists(text: String, area: String) =
        FlowCondition(
            type = FlowConds.OCR_EXISTS,
            fields = mapOf("text" to text),
            inputs = mapOf("AREA" to areaVal(area))
        )

    private fun cOcrWait(text: String, area: String, timeout: Long = 30000, interval: Long = 500) =
        FlowCondition(
            type = FlowConds.OCR_WAIT,
            fields = mapOf("text" to text, "timeout" to timeout.toString(), "interval" to interval.toString()),
            inputs = mapOf("AREA" to areaVal(area))
        )

    private fun cOcrWaitAny(texts: String, area: String, timeout: Long = 3000, interval: Long = 300) =
        FlowCondition(
            type = FlowConds.OCR_WAIT_ANY,
            fields = mapOf("text" to texts, "timeout" to timeout.toString(), "interval" to interval.toString()),
            inputs = mapOf("AREA" to areaVal(area))
        )

    private fun cColorExists(rule: String, area: String) =
        FlowCondition(
            type = FlowConds.COLOR_EXISTS,
            inputs = mapOf("COLOR" to colorVal(rule), "AREA" to areaVal(area))
        )

    private fun cColorRatio(rule: String, area: String, min: String) =
        FlowCondition(
            type = FlowConds.COLOR_RATIO,
            fields = mapOf("min" to min),
            inputs = mapOf("COLOR" to colorVal(rule), "AREA" to areaVal(area))
        )

    private fun cColorDense(rule: String, area: String, min: String = "0.08", exclude: String = ""): FlowCondition {
        val inputs = mutableMapOf(
            "COLOR" to colorVal(rule),
            "AREA" to areaVal(area)
        )
        if (exclude.isNotBlank()) inputs["EXCLUDE"] = areaVal(exclude)
        return FlowCondition(
            type = FlowConds.COLOR_DENSE,
            fields = mapOf("min" to min),
            inputs = inputs
        )
    }

    /** 多个区域任意一个出现密集颜色（等价于区域的 或） */
    private fun cColorDenseAny(rule: String, areas: List<String>, min: String = "0.08", exclude: String = "") =
        areas.map { cColorDense(rule, it, min, exclude) }.reduce { acc, item -> cOr(acc, item) }

    private fun cBrightness(area: String, op: String, value: String) =
        FlowCondition(
            type = FlowConds.BRIGHTNESS,
            fields = mapOf("op" to op, "value" to value),
            inputs = mapOf("AREA" to areaVal(area))
        )

    private fun cMainScreen() = c(FlowConds.MAIN_SCREEN)

    private fun cLoading() = c(FlowConds.LOADING_SCREEN)

    private fun cAnd(a: FlowCondition, b: FlowCondition) = c(FlowConds.AND, args = listOf(a, b))

    private fun cOr(a: FlowCondition, b: FlowCondition) = c(FlowConds.OR, args = listOf(a, b))

    private fun cSpecialTag() = c(FlowConds.SPECIAL_TAG)

    private fun cRefresh() = c(FlowConds.REFRESH_AVAILABLE)

    /** 第几轮 ≥ N 这样的数值条件 */
    private fun cRoundGe(value: String) = c(
        FlowConds.NUM_CMP, "op" to "ge",
        args = listOf(
            c(FlowTypes.ROUND),
            c(FlowTypes.NUMBER, "value" to value)
        )
    )

    /** OCR 数字比较：区域 A（modeA: first 第一个数字 / card 卡片价）op 区域 B（modeB） */
    private fun cOcrNumCmp(areaA: String, modeA: String, op: String, areaB: String, modeB: String) =
        FlowCondition(
            type = FlowConds.OCR_NUM_CMP,
            fields = mapOf("mode_a" to modeA, "op" to op, "mode_b" to modeB),
            inputs = mapOf("AREA_A" to areaVal(areaA), "AREA_B" to areaVal(areaB))
        )

    // ==================== 公共片段 ====================

    /** 进基建：OCR「基建」→ 点文字中心，认不到点固定 (83,85)，等 6 秒 */
    private fun enterBaseBlocks(): List<FlowBlock> = listOf(
        clickOcr("基建", "70,78,85,92", 300, 300, "fallback", "83", "85"),
        wait(6000)
    )

    /** 点掉「获得物资/获得信用」弹窗（等最多 3 秒），点掉后等 0.7 秒 */
    private fun dismissObtainBlocks(): List<FlowBlock> = listOf(
        ifBlock(
            cOcrWaitAny("获得物资|获得信用", "20,10,80,40", 3000, 300),
            then = listOf(click("50", "89.5"), wait(700))
        )
    )

    // ==================== ① 进游戏 ====================

    private fun enterGame(): List<FlowBlock> = listOf(
        clickColor("START黄字", "42,88,58,96", 60000, 500, missing = "error"),
        wait(5000),
        clickOcr("开始唤醒", "30,25,70,75", 25000, 500, "fallback", "45", "38"),
        wait(20000)
    )

    // ==================== ② 关弹窗 ====================

    private fun clearPopupRound(): List<FlowBlock> = listOf(
        ifBlock(cLoading(), then = listOf(f(FlowTypes.WAIT_LOADING, "timeout" to "90000"))),
        ifBlock(cMainScreen(), then = enterBaseBlocks() + endModule()),
        ifBlock(
            cOcrWait("基建", "70,78,85,92", 300, 300),
            then = listOf(
                clickOcr("基建", "70,78,85,92", 300, 300, "fallback", "83", "85"),
                wait(2000),
                endModule()
            )
        ),
        ifBlock(
            cColorDenseAny("弹窗X灰圆", listOf("83.5,6,88.5,13", "92,9.5,97,16", "89,1,95,6"), "0.08", "72,1,98,10"),
            then = listOf(
                // 找到 X：逐个点，点之前都先确认是不是已回主界面（v3.60 逻辑）
                ifBlock(cMainScreen(), then = enterBaseBlocks() + endModule()),
                clickColor("弹窗X灰圆", "83.5,6,88.5,13", 0, 300, "0.08", "72,1,98,10"),
                wait(1000),
                ifBlock(cMainScreen(), then = enterBaseBlocks() + endModule()),
                clickColor("弹窗X灰圆", "92,9.5,97,16", 0, 300, "0.08", "72,1,98,10"),
                wait(1000),
                ifBlock(cMainScreen(), then = enterBaseBlocks() + endModule()),
                clickColor("弹窗X灰圆", "89,1,95,6", 0, 300, "0.08", "72,1,98,10"),
                wait(1000)
            ),
            other = listOf(
                // 没找到 X：第 3 轮起按 3 个区域中心盲点兜底；第 5 轮还不行点 (83,85)
                ifBlock(
                    cRoundGe("3"),
                    then = listOf(
                        ifBlock(cMainScreen(), then = enterBaseBlocks() + endModule()),
                        click("86", "9.5"),
                        wait(1200),
                        ifBlock(cMainScreen(), then = enterBaseBlocks() + endModule()),
                        click("94.5", "12.75"),
                        wait(1200),
                        ifBlock(cMainScreen(), then = enterBaseBlocks() + endModule()),
                        click("92", "3.5"),
                        wait(1200),
                        wait(1000),
                        ifBlock(
                            cOcrExists("基建", "70,78,85,92"),
                            then = listOf(
                                clickOcr("基建", "70,78,85,92", 300, 300, "fallback", "83", "85"),
                                wait(2000),
                                endModule()
                            )
                        ),
                        ifBlock(
                            cRoundGe("5"),
                            then = listOf(click("83", "85"), wait(2000), endModule())
                        )
                    ),
                    other = listOf(wait(800))
                )
            )
        )
    )

    private fun clearPopups(): List<FlowBlock> = listOf(
        wait(500),
        f(FlowTypes.WAIT_LOADING, "timeout" to "90000"),
        ifBlock(
            cMainScreen(),
            then = enterBaseBlocks() + endModule(),
            other = listOf(
                ifBlock(
                    cOcrWait("今日配给", "43,15,57,27", 60000, 800),
                    then = listOf(
                        clickColor(
                            "确认按钮白", "42,88,60,97", 500, 300, "0.05",
                            missing = "fallback", fx = "50", fy = "91"
                        ),
                        wait(1500)
                    ),
                    other = listOf(log("等待今日配给超时，继续"))
                )
            ) + rep(8, clearPopupRound()) + listOf(click("83", "85"), wait(2000))
        )
    )

    // ==================== ③ 清基建 ====================

    private fun baseCollect(): List<FlowBlock> {
        val flow = mutableListOf<FlowBlock>()
        flow += wait(500)
        flow += rep(
            3,
            listOf(
                ifBlock(
                    cColorExists("蓝底铃铛", "88,9,100,24"),
                    then = listOf(clickColor("蓝底铃铛", "88,9,100,24", 0, 300)),
                    other = listOf(
                        wait(3000),
                        ifBlock(
                            cColorExists("蓝底铃铛", "88,9,100,24"),
                            then = listOf(clickColor("蓝底铃铛", "88,9,100,24", 0, 300)),
                            other = listOf(click("94", "16.5"))
                        )
                    )
                ),
                wait(500),
                ifBlock(
                    cColorDense("蓝底铃铛", "3,88,97,98", "0.08"),
                    then = listOf(breakLoop()),
                    other = listOf(log("底部快捷栏未展开，重试"))
                )
            )
        )
        for (name in DeviceConfig.BASE_BAR_ITEMS) {
            val collect = mutableListOf<FlowBlock>(
                wait(500),
                click("12.5", "95.5"),
                wait(1000)
            )
            if (name == "材料产出") {
                collect += wait(500)
                collect += click("12.5", "95.5")
                collect += wait(1000)
            }
            flow += ifBlock(
                cOcrWait(name, "7,91,19,100", 6000, 500),
                then = collect,
                other = listOf(log("「$name」未出现，跳过"))
            )
        }
        flow += wait(500)
        flow += clickOcr("会客室", "55,15,85,35", 300, 300, "fallback", "76", "27")
        flow += wait(1000)
        return flow
    }

    // ==================== ④ 线索收集 ====================

    private fun clueBoardFeatures() = "解锁线索|40,84,64,97;快捷置入|86,84,100,97"
    private fun clueRoomFeatures() = "收集中|14,85,25,100;会客室|24,1,42,8"

    private fun clueCollect(): List<FlowBlock> = listOf(
        ensureScreen("会客室房间", clueRoomFeatures()),
        wait(200),
        click("19", "92"),
        wait(1500),
        rep(
            20,
            listOf(
                ifBlock(
                    cOr(
                        cOcrExists("线索交流活动", "0,8,30,40"),
                        cOcrExists("访问人数", "0,8,30,40")
                    ),
                    then = listOf(
                        wait(200),
                        click("3", "4"),
                        wait(1500),
                        ensureScreen("线索面板", clueBoardFeatures()),
                        breakLoop()
                    )
                ),
                ifBlock(
                    cOr(
                        cOcrExists("解锁线索", "40,84,64,97"),
                        cOcrExists("快捷置入", "86,84,100,97")
                    ),
                    then = listOf(breakLoop())
                ),
                wait(400)
            )
        ),
        ensureScreen("线索面板", clueBoardFeatures()),
        // 上面按钮（有 NEW 才点）
        ifBlock(
            cColorRatio("NEW红", "95.4,19.5,98.8,22.5", "0.2"),
            then = listOf(
                wait(200),
                click("94.9", "24.5"),
                ensureScreen("线索领取弹窗", "领取|50,72,70,88"),
                wait(200),
                clickOcrConfirmed("领取", "50,72,70,88", "60.4", "80.4", 3000),
                wait(1500),
                ensureScreen("线索面板", clueBoardFeatures())
            )
        ),
        // 中间按钮（有 NEW 才点）
        ifBlock(
            cColorRatio("NEW红", "95.4,32.5,98.8,35.5", "0.2"),
            then = listOf(
                wait(200),
                click("94.9", "38"),
                ensureScreen("接收线索页", "接收线索|70,0,92,12;全部收取|70,88,95,100"),
                wait(200),
                clickOcrConfirmed("全部收取", "70,88,95,100", "82.1", "95", 3000),
                wait(1500),
                click("50", "50"),
                wait(1500),
                ensureScreen("线索面板", clueBoardFeatures())
            )
        ),
        // 快捷置入（橙色才点）
        ifBlock(
            cColorRatio("快捷置入橙", "89,87,99,94.5", "0.25"),
            then = listOf(wait(200), click("93.5", "90.8"), wait(1500))
        ),
        // 解锁线索（亮才点，暗则点左上角返回）
        ifBlock(
            cBrightness("45,86,60,94", ">", "170"),
            then = listOf(wait(200), click("52.6", "90.2"), wait(1500)),
            other = listOf(wait(200), click("3", "4"), wait(1500))
        ),
        ensureScreen("会客室房间", clueRoomFeatures())
    )

    // ==================== ⑤ 好友线索交流 ====================

    private fun clueExchange(): List<FlowBlock> = listOf(
        wait(800),
        clickOcr("好友", "0,58,14,82", 8000, 500, "fallback", "4.2", "70.4"),
        wait(1000),
        clickOcr("好友列表", "0,20,18,42", 8000, 500, "fallback", "5.0", "30.9"),
        wait(2500),
        click("67.8", "22.6"),
        wait(3000)
    )

    // ==================== ⑥ 好友访问 ====================

    private fun clickVisitNext(timeout: Long, retryMs: String, missing: String): FlowBlock =
        block(
            FlowTypes.CLICK_OCR_OR_COLOR,
            mapOf(
                "text" to "访问下位", "timeout" to timeout.toString(),
                "retry_ms" to retryMs, "on_missing" to missing
            ),
            mapOf(
                "OCR_AREA" to areaVal("75,74,100,96"),
                "COLOR" to colorVal("访问下位橙"),
                "COLOR_AREA" to areaVal("85,88,97,97")
            )
        )

    private fun friendVisit(): List<FlowBlock> = listOf(
        clickVisitNext(10000, "0", "skip"),
        rep(
            10,
            listOf(
                wait(5000),
                clickVisitNext(6000, "3000", "break")
            )
        ),
        wait(5000),
        block(
            FlowTypes.WAIT_OCR,
            mapOf("text" to "访问下位", "timeout" to "15000", "interval" to "1000"),
            mapOf("AREA" to areaVal("75,74,100,96"))
        ),
        clickOcr("首页", "8,0,34,12", 300, 300, "fallback", "18.9", "4.3"),
        wait(1500),
        clickOcrConfirmed("公开招募", "60,20,75,46", "69.2", "36", 30000),
        wait(2000)
    )

    // ==================== ⑦ 公招 ====================

    private fun recruit(): List<FlowBlock> {
        val hireFallback = listOf("30.2" to "54.6", "69.5" to "54.6", "30.2" to "92.7", "69.5" to "92.7")
        val slotFallback = listOf("30.6" to "43.0", "69.4" to "43.0", "30.6" to "81.6", "69.4" to "81.6")
        val flow = mutableListOf<FlowBlock>()

        flow += ensureScreen("公开招募列表", "聘用候选人|0,30,100,100;开始招募干员|0,30,100,100")

        // 领取 4 个已完成的招募
        for ((fx, fy) in hireFallback) {
            flow += clickOcr("聘用候选人", "0,12,100,100", 300, 300, "fallback", fx, fy)
            flow += wait(500)
            flow += clickOcr("SKIP", "88,0,100,14", 5000, 300, "fallback", "97.2", "6.2")
            flow += wait(3000)
            flow += click("50", "50")
            flow += wait(500)
        }

        // 开 4 个空位的招募
        for ((fx, fy) in slotFallback) {
            flow += clickOcr("开始招募干员", "0,12,100,100", 300, 300, "fallback", fx, fy)
            flow += wait(500)
            flow += ifBlock(
                cSpecialTag(),
                then = listOf(f(FlowTypes.CLICK_SPECIAL_TAG), wait(400)),
                other = listOf(
                    rep(
                        3,
                        listOf(
                            ifBlock(
                                cRefresh(),
                                then = listOf(
                                    click("70", "55.6"),
                                    wait(600),
                                    ifBlock(
                                        cOcrWait("是否消耗", "0,0,100,100", 3000, 500),
                                        then = listOf(click("67.5", "68"), wait(800))
                                    ),
                                    wait(600),
                                    ifBlock(
                                        cSpecialTag(),
                                        then = listOf(f(FlowTypes.CLICK_SPECIAL_TAG), wait(400), breakLoop())
                                    )
                                ),
                                other = listOf(breakLoop())
                            )
                        )
                    )
                )
            )
            flow += click("37.8", "42.5")
            flow += wait(500)
            flow += click("71.3", "82.9")
            flow += wait(500)
        }
        return flow
    }

    // ==================== ⑧ 信用商店 ====================

    private fun buyBlocks(): List<FlowBlock> = listOf(
        clickOcr("购买物品", "58,75,77,86", 300, 300, "fallback", "67.4", "80.5"),
        wait(1200)
    ) + dismissObtainBlocks()

    private fun creditShop(): List<FlowBlock> {
        val topCards = listOf(
            "8.45" to "36", "24.25" to "36", "40.05" to "36", "55.85" to "36", "71.7" to "36"
        )
        val bottomCards = listOf(
            "8.45" to "71.5", "24.25" to "71.5", "40.05" to "71.5", "55.85" to "71.5", "71.7" to "71.5"
        )
        val priceRow2 = listOf(
            "1.5,83,15.4,88.3", "17.3,83,31.2,88.3", "33.1,83,47,88.3",
            "48.9,83,62.8,88.3", "64.7,83,78.7,88.3"
        )
        val flow = mutableListOf<FlowBlock>()

        flow += click("17.3", "4.6")
        flow += wait(1800)
        flow += clickOcrConfirmed("采购中心", "65,15,100,45", "84.4", "38.3", 5000)
        flow += wait(1600)
        flow += clickOcrConfirmed("信用交易所", "70,8,92,22", "83.1", "13.2", 5000)
        flow += wait(1500)
        flow += ensureScreen("信用交易所", "库存更新倒计时|45,86,100,100;干员解锁进度|0,86,25,100")
        flow += clickOcr("收取信用", "75,1,90,10", 300, 300, "fallback", "83.6", "5.5")
        flow += wait(1000)
        flow += dismissObtainBlocks()

        // 上排 5 格：从右到左全买（不看价格）
        for (i in 4 downTo 0) {
            flow += click(topCards[i].first, topCards[i].second)
            flow += wait(700)
            flow += ifBlock(
                cOcrWait("售价", "55,26,80,36", 2500, 300),
                then = listOf(
                    ifBlock(
                        cColorExists("购买物品橙", "58,75,77,86"),
                        then = buyBlocks(),
                        other = listOf(f(FlowTypes.BACK), wait(400))
                    )
                )
            )
        }

        // 下排 5 格：从左到右，价格 > 信用就结束
        flow += whileDo(
            c(FlowConds.TRUE),
            listOf(
                ifBlock(
                    cOcrNumCmp(priceRow2[0], "card", "gt", "90,2,98,8.5", "first"),
                    then = listOf(breakLoop())
                ),
                click(bottomCards[0].first, bottomCards[0].second),
                wait(700),
                ifBlock(
                    cOcrWait("售价", "55,26,80,36", 2500, 300),
                    then = listOf(
                        ifBlock(
                            cOcrNumCmp("55,26,80,36", "first", "gt", "90,2,98,8.5", "first"),
                            then = listOf(f(FlowTypes.BACK), wait(400), breakLoop())
                        ),
                        ifBlock(
                            cColorExists("购买物品橙", "58,75,77,86"),
                            then = buyBlocks(),
                            other = listOf(f(FlowTypes.BACK), wait(400))
                        )
                    )
                ),
                ifBlock(
                    cOcrNumCmp(priceRow2[1], "card", "gt", "90,2,98,8.5", "first"),
                    then = listOf(breakLoop())
                ),
                click(bottomCards[1].first, bottomCards[1].second),
                wait(700),
                ifBlock(
                    cOcrWait("售价", "55,26,80,36", 2500, 300),
                    then = listOf(
                        ifBlock(
                            cOcrNumCmp("55,26,80,36", "first", "gt", "90,2,98,8.5", "first"),
                            then = listOf(f(FlowTypes.BACK), wait(400), breakLoop())
                        ),
                        ifBlock(
                            cColorExists("购买物品橙", "58,75,77,86"),
                            then = buyBlocks(),
                            other = listOf(f(FlowTypes.BACK), wait(400))
                        )
                    )
                ),
                ifBlock(
                    cOcrNumCmp(priceRow2[2], "card", "gt", "90,2,98,8.5", "first"),
                    then = listOf(breakLoop())
                ),
                click(bottomCards[2].first, bottomCards[2].second),
                wait(700),
                ifBlock(
                    cOcrWait("售价", "55,26,80,36", 2500, 300),
                    then = listOf(
                        ifBlock(
                            cOcrNumCmp("55,26,80,36", "first", "gt", "90,2,98,8.5", "first"),
                            then = listOf(f(FlowTypes.BACK), wait(400), breakLoop())
                        ),
                        ifBlock(
                            cColorExists("购买物品橙", "58,75,77,86"),
                            then = buyBlocks(),
                            other = listOf(f(FlowTypes.BACK), wait(400))
                        )
                    )
                ),
                ifBlock(
                    cOcrNumCmp(priceRow2[3], "card", "gt", "90,2,98,8.5", "first"),
                    then = listOf(breakLoop())
                ),
                click(bottomCards[3].first, bottomCards[3].second),
                wait(700),
                ifBlock(
                    cOcrWait("售价", "55,26,80,36", 2500, 300),
                    then = listOf(
                        ifBlock(
                            cOcrNumCmp("55,26,80,36", "first", "gt", "90,2,98,8.5", "first"),
                            then = listOf(f(FlowTypes.BACK), wait(400), breakLoop())
                        ),
                        ifBlock(
                            cColorExists("购买物品橙", "58,75,77,86"),
                            then = buyBlocks(),
                            other = listOf(f(FlowTypes.BACK), wait(400))
                        )
                    )
                ),
                ifBlock(
                    cOcrNumCmp(priceRow2[4], "card", "gt", "90,2,98,8.5", "first"),
                    then = listOf(breakLoop())
                ),
                click(bottomCards[4].first, bottomCards[4].second),
                wait(700),
                ifBlock(
                    cOcrWait("售价", "55,26,80,36", 2500, 300),
                    then = listOf(
                        ifBlock(
                            cOcrNumCmp("55,26,80,36", "first", "gt", "90,2,98,8.5", "first"),
                            then = listOf(f(FlowTypes.BACK), wait(400), breakLoop())
                        ),
                        ifBlock(
                            cColorExists("购买物品橙", "58,75,77,86"),
                            then = buyBlocks(),
                            other = listOf(f(FlowTypes.BACK), wait(400))
                        )
                    )
                ),
                breakLoop()
            )
        )
        return flow
    }

    // ==================== ⑨ 刷1-7 ====================

    private fun battle17(): List<FlowBlock> = listOf(
        ensureScreen("信用商店", "库存更新倒计时|45,86,100,100;干员解锁进度|0,86,25,100"),
        click("17.3", "4.6"),
        wait(200),
        ensureScreen("导航栏", "首页|8,20,26,45", 5000),
        click("42.0", "17.2"),
        wait(200),
        ensureScreen("终端首页", "终端|0,82,16,100", 6000),
        click("22.0", "93.0"),
        wait(200),
        ensureScreen("主题曲列表", "主题曲|5,15,45,42;为了明日|5,15,45,42", 6000),
        click("69.5", "56.1"),
        wait(200),
        ensureScreen("黑暗时代下章节页", "前往章节|78,76,100,92", 6000),
        click("90.1", "83.5"),
        wait(200),
        ensureScreen("关卡地图", "当前进度|55,80,100,100;EPISODE|55,80,100,100;TR-9|20,25,60,50", 6000),
        click("49.2", "33.1"),
        wait(200),
        ensureScreen("关卡详情", "代理指挥|75,74,100,88", 6000),
        wait(200),
        clickOcr("开始行动", "83,82,98,96", 300, 300, "fallback", "90.2", "90.6"),
        ensureScreen("编队界面", "快捷编队|68,1,98,12;本次行动配置不可更改|15,88,45,100", 6000),
        wait(200),
        clickOcr("开始", "68,45,90,95", 300, 300, "fallback", "77.8", "70.1"),
        f(FlowTypes.WAIT_BATTLE_END, "timeout" to "120000"),
        wait(200),
        click("70.2", "47.7"),
        ensureScreen("战后关卡界面", "当前进度|55,80,100,100;EPISODE|55,80,100,100;代理指挥|75,74,100,88", 15000),
        wait(200),
        click("19.5", "6.4"),
        ensureScreen("导航栏", "首页|8,20,26,45", 5000),
        wait(200),
        clickOcrConfirmed("首页", "8,20,26,45", "17.1", "39.4", 2000),
        f(FlowTypes.WAIT_MAIN_SCREEN, "timeout" to "4000")
    )

    // ==================== ⑩ 领任务 ====================

    private fun missionCollectBlocks(): List<FlowBlock> = listOf(
        click("80.4", "16.9"),
        wait(1200),
        rep(
            3,
            listOf(
                ifBlock(
                    cOcrWaitAny("获得物资|获得信用", "20,10,80,40", 2500, 300),
                    then = listOf(click("50", "89.5"), wait(700)),
                    other = listOf(breakLoop())
                )
            )
        )
    )

    private fun mission(): List<FlowBlock> = listOf(
        ensureScreen("主界面", "任务|55,74,68,93;基建|71,78,82,95", 3000),
        wait(200),
        click("66.0", "85.5"),
        ensureScreen("任务页", "日常任务|30,0,75,13;周常任务|30,0,75,13;收集全部|70,10,90,24", 6000),
        ifBlock(
            cAnd(
                cOcrExists("收集全部", "70,10,90,24"),
                cColorExists("任务收集蓝", "70,10,90,24")
            ),
            then = missionCollectBlocks()
        ),
        wait(200),
        clickOcrConfirmed("周常任务", "30,0,75,13", "56.4", "6.6", 30000),
        wait(1500),
        ensureScreen("周常任务页", "周常任务|30,0,75,13;收集全部|70,10,90,24", 5000),
        ifBlock(
            cAnd(
                cOcrExists("收集全部", "70,10,90,24"),
                cColorExists("任务收集蓝", "70,10,90,24")
            ),
            then = missionCollectBlocks()
        )
    )

    // ==================== 对外入口 ====================

    private fun moduleBlocks(module: String): List<FlowBlock> = when (module) {
        "ENTER_GAME" -> enterGame()
        "CLEAR_POPUPS" -> clearPopups()
        "BASE_COLLECT" -> baseCollect()
        "CLUE_COLLECT" -> clueCollect()
        "CLUE_EXCHANGE" -> clueExchange()
        "FRIEND_VISIT" -> friendVisit()
        "RECRUIT" -> recruit()
        "CREDIT_SHOP" -> creditShop()
        "BATTLE_1_7" -> battle17()
        "MISSION" -> mission()
        else -> emptyList()
    }

    fun blocks(module: String): List<FlowBlock> = moduleBlocks(module)

    /** 编辑器打开模块时：有覆盖用覆盖，没有用默认 */
    fun effective(module: String, saved: ModuleFlow?): List<FlowBlock> =
        saved?.blocks ?: blocks(module)
}

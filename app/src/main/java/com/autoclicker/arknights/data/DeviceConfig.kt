package com.autoclicker.arknights.data

/**
 * 一键肝舟 v2 - 设备配置
 * 所有坐标用百分比（相对屏幕宽高），运行时按实际分辨率转为绝对坐标
 * 基于30+张截图交叉验证（K30 2400×1080 + iqoo z9t 2800×1260）
 *
 * 坐标稳定性评级:
 * ✅ 跨设备差异<1% — 可直接用固定百分比
 * ⚠️ 差异1-5% 或仅基于单设备截图 — 可用但需留余量
 * ❌ 差异>5% 或主题相关 — 必须搜索区域或OCR
 *
 * v3.13: 全面重写导航流程，新增线索交流/1-7循环/任务双页
 */
object DeviceConfig {
    
    // ============ 百分比坐标 ============
    
    /** 百分比坐标（0-100，相对屏幕宽/高） */
    data class PctCoord(val xPct: Float, val yPct: Float) {
        fun toAbs(screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
            return (xPct * screenWidth / 100f).toInt() to (yPct * screenHeight / 100f).toInt()
        }
    }
    
    /** 百分比矩形区域（用于搜索） */
    data class PctRect(val leftPct: Float, val topPct: Float, val rightPct: Float, val bottomPct: Float) {
        fun toAbs(screenWidth: Int, screenHeight: Int): android.graphics.Rect {
            return android.graphics.Rect(
                (leftPct * screenWidth / 100f).toInt(),
                (topPct * screenHeight / 100f).toInt(),
                (rightPct * screenWidth / 100f).toInt(),
                (bottomPct * screenHeight / 100f).toInt()
            )
        }
    }
    
    // ============ 顶部导航栏（各子界面通用） ============
    // 从公招截图验证：返回箭头 | 首页(小房子) | 编队 | 干员 | 档案 | 终端 | 基建 | 公开招募 | 干员寻访 | 采购中心
    
    /** 返回箭头 (左上角) — 点它回上一层 */
    val NAV_BACK = PctCoord(3f, 4f)
    
    /** 小房子/首页 (导航栏第二个) — 点它出导航栏或回主界面 */
    val NAV_HOME = PctCoord(10f, 4f)
    
    /** 导航栏-公开招募 (中偏右) ⚠️位置因屏幕宽度可能偏移 */
    val NAV_BAR_RECRUIT = PctCoord(68f, 4f)
    
    /** 导航栏-终端 ⚠️ */
    val NAV_BAR_TERMINAL = PctCoord(50f, 4f)
    
    /** 导航栏-基建 ⚠️ */
    val NAV_BAR_BASE = PctCoord(58f, 4f)
    
    /** 导航栏-采购中心(含信用商店) ⚠️ */
    val NAV_BAR_SHOP = PctCoord(88f, 4f)
    
    // ============ 主界面模块（右侧排列，主题相关） ============
    // ❌ 主界面布局因主题变化大，以下坐标仅为估算，需OCR最终替代
    
    /** 主界面-基建模块 (右下区域) ❌需OCR */
    val MAIN_BASE = PctCoord(83f, 85f)
    
    /** 主界面-基建搜索区域（OCR搜索"基建"文字） ✅截图验证 (74.8-79.7%, 81.9-87.7%) +余量 */
    val MAIN_BASE_SEARCH_AREA = PctRect(70f, 78f, 85f, 92f)
    
    /** 主界面-任务模块 (中下方) ❌需OCR */
    val MAIN_MISSION = PctCoord(83f, 78f)
    
    /** 主界面-采购中心/信用商店 (中偏右) ❌需OCR */
    val MAIN_SHOP = PctCoord(83f, 55f)
    
    /** 主界面-终端 (右上区域) ❌需OCR */
    val MAIN_TERMINAL = PctCoord(83f, 20f)
    
    // ============ 进游戏 ============
    
    /** START黄字搜索区域 (42-58%, 88-96%) — 菱形区域 */
    val START_SEARCH_AREA = PctRect(42f, 88f, 58f, 96f)
    
    /** START点击位置 (50%, 91%) */
    val START_CLICK = PctCoord(50f, 91f)
    
    /** 开始唤醒灰按钮搜索区域 — 屏幕中偏左区域，覆盖不同设备按钮位置 */
    val WAKE_SEARCH_AREA = PctRect(30f, 25f, 70f, 75f)
    
    /** 开始唤醒点击位置 (45%, 38%) — 兜底位置，优先搜索 */
    val WAKE_CLICK = PctCoord(45f, 38f)
    
    // ============ 清弹窗 ============
    
    /** 今日配给弹窗-黄色徽章搜索区域 (屏幕中央) ✅截图验证 */
    val DAILY_RATION_BADGE_AREA = PctRect(35f, 35f, 65f, 65f)
    
    /** 「今日配给」标题的 OCR 搜索区域（v3.58 按截图收紧到标题处，
     *  避免把测试状态栏/加载画面的文字误认成弹窗） */
    val DAILY_RATION_OCR_AREA = PctRect(43f, 15f, 57f, 27f)

    /** 游戏加载画面底部文字（「正在尝试…取得神经连接」） */
    val LOADING_OCR_AREA = PctRect(30f, 74f, 70f, 86f)
    
    /** 今日配给弹窗-确认按钮(底部中心黑色圆形) ✅截图验证 */
    val DAILY_RATION_CONFIRM = PctCoord(50f, 82f)
    
    /** 弹窗X按钮搜索区域（旧版，兼容保留） */
    val POPUP_X_AREA = PctRect(78f, 3f, 95f, 18f)
    
    /** 弹窗X按钮3个固定位置 — v3.23 排除源石/+干扰
     *  签到X: 灰圆 x:84.2-87.7% y:5.6-13.2% 质心(86.0%,9.4%)
     *  活动X: 灰圆 x:92.6-96.1% y:8.6-16.4% 质心(94.4%,12.5%) — y>9%不冲突
     *  公告X: 约(92-96%, 1-5%) — v3.22区域(91.5-97.5%)与黄票+(86-97%,2-9%)严重重叠!
     *  修正: 公告X左移到89-94%避开黄票+, 颜色规则收紧到75-130双保险
     */
    val POPUP_X_AREAS = listOf(
        PctRect(83.5f, 6f, 88.5f, 13f),     // 签到弹窗X (y从7→6, 覆盖灰圆顶部)
        PctRect(92f, 9.5f, 97f, 16f),        // 活动弹窗X (y从10→9.5)
        PctRect(89f, 1f, 95f, 6f)            // 公告弹窗X (左移避开黄票+ 86-97%)
    )
    
    /** 弹窗深色背景检测区域（用于验证X按钮确实在弹窗上） */
    val POPUP_DARK_CHECK_AREA = PctRect(20f, 30f, 80f, 70f)
    
    /** 源石/+号排除区域 — v3.23 主界面右上角资源栏，避免X搜索误匹配
     *  源石(8545+): x:73-85%, y:2-9%
     *  黄票(36+): x:86-97%, y:2-9%
     *  合并: x:72-98%, y:1-10%
     */
    val ORIGIN_STONE_EXCLUDE = PctRect(72f, 1f, 98f, 10f)
    
    /** 弹窗确认按钮搜索区域（底部中心，今日配给等无X按钮弹窗的确认按钮）
     *  v3.58 收紧到勾的位置，避开加载画面底部那行白字 */
    val POPUP_CONFIRM_SEARCH_AREA = PctRect(42f, 88f, 60f, 97f)
    
    /** 弹窗确认按钮兜底点击位置 */
    val POPUP_CONFIRM_FALLBACK = PctCoord(50f, 91f)
    
    // ============ 基建 ============
    
    /** 蓝底铃铛搜索区域 — v3.33 实测：右侧 NOTIFICATION 面板（不是顶部货币栏！）
     *  旧区域 (82,1)-(96,8) 会命中龙门币图标，已废弃 */
    val BASE_BELL_AREA = PctRect(88f, 9f, 100f, 24f)
    
    /** 基建底部快捷栏最左侧「可收获」位置（也用于关闭「获得物资」弹窗） */
    val BASE_BAR_FIRST_ITEM = PctCoord(12.5f, 95.5f)
    
    /** 底栏第一格的识别区域 —— 点掉一个后下一个按钮会滑进这一格，
     *  所以只在固定位置识别，且识别后要等缩进动画结束再点 */
    val BASE_BAR_FIRST_SLOT_AREA = PctRect(7f, 91f, 19f, 100f)
    
    /** 基建底部快捷栏按钮，按从左到右的顺序（OCR 按名字找，识别不到就跳过）
     *  「材料产出」每 48 小时才有一次，点完会弹「获得物资」需要多点一次关闭 */
    val BASE_BAR_ITEMS = listOf(
        "可收获",
        "订单交付",
        "干员信赖",
        "材料产出",
        "队列轮换",
        "干员休整"
    )
    
    /** 底部功能栏"可收获"按钮 (第二项) ⚠️需OCR确认 */
    val BASE_HARVEST = PctCoord(20f, 95f)
    
    /** 会客室入口 (基建网格中，控制中枢右侧) ⚠️截图估算 */
    val BASE_MEETING_ROOM = PctCoord(76f, 27f)
    
    /** 基建内返回按钮 (6%, 5%) */
    val BACK_BASE = PctCoord(6f, 5f)

    /** 底部快捷栏搜索区域（可收获、订单交付、干员信赖等） ✅图3验证 y:88-98% */
    val BASE_BOTTOM_BAR_AREA = PctRect(3f, 88f, 97f, 98f)

    /** 基建内"会客室"OCR搜索区域（控制中枢右侧） ✅图2验证 */
    val BASE_MEETING_ROOM_OCR_AREA = PctRect(55f, 15f, 85f, 35f)

    /** 底部快捷栏各项文字（按从左到右顺序） */
    val BASE_BOTTOM_BAR_ITEMS = listOf(
        "可收获",
        "订单交付",
        "干员信赖",
        "队列轮换",
        "干员疲劳"   // 也匹配"干员修整"
    )

    /** 基建底部"待办事项"勾选框位置（左下角） */
    val BASE_TODO_CHECKBOX = PctCoord(8f, 95f)
    
    // ============ 会客室/线索交流 ============
    
    /** 线索传递图标 (左上) ⚠️ */
    val MEETING_CLUE_TRANSFER = PctCoord(10f, 5f)
    
    /** 好友按钮 (左下区域) ⚠️ */
    val MEETING_FRIEND = PctCoord(10f, 90f)
    
    // ============ 好友访问 ============
    
    /** 访问下位搜索区域 (85-97%, 88-97%) ✅跨设备稳定 */
    val VISIT_NEXT_AREA = PctRect(85f, 88f, 97f, 97f)
    
    // ---- 以下为 v3.30 真机录制实测（2400×1080）----
    
    /** 会客室界面左下角「好友」按钮 ✅实测 (100,760)/(2400,1080) */
    val FRIEND_ENTRY = PctCoord(4.2f, 70.4f)
    
    /** 「好友」按钮的 OCR 搜索区域（左下角，避开其他文字） */
    val FRIEND_ENTRY_OCR_AREA = PctRect(0f, 58f, 14f, 82f)
    
    /** 好友面板里「好友列表」✅实测 (119,334) */
    val FRIEND_LIST = PctCoord(5.0f, 30.9f)
    
    /** 「好友列表」OCR 搜索区域（左侧竖排按钮） */
    val FRIEND_LIST_OCR_AREA = PctRect(0f, 20f, 18f, 42f)
    
    /** 好友列表第一行右侧「倒数第二个」按钮（三条线）✅实测 (1627,244)
     *  点它直接进对方基建，之后的「访问下位」出现在右下角 */
    val FRIEND_ROW1_MORE = PctCoord(67.8f, 22.6f)
    
    /** 好友基建右下角「访问下位」✅实测 (2211,938)/(2219,922) */
    val VISIT_NEXT = PctCoord(92.3f, 86.0f)
    
    /** 「访问下位」OCR 搜索区域（右下角） */
    val VISIT_NEXT_OCR_AREA = PctRect(75f, 74f, 100f, 96f)
    
    /** 左上角小房子（打开导航栏）✅实测 (453,46) */
    val NAV_HOME_TAB = PctCoord(18.9f, 4.3f)
    
    /** 小房子 OCR 搜索区域 */
    val NAV_HOME_TAB_AREA = PctRect(8f, 0f, 34f, 12f)

    /** 展开导航栏后「首页」按钮 ✅录制 */
    val NAV_BAR_HOME = PctCoord(17.1f, 39.4f)

    /** 展开导航栏后「首页」OCR 区域 */
    val NAV_BAR_HOME_OCR_AREA = PctRect(8f, 20f, 26f, 45f)
    
    /** 导航栏「公开招募」✅实测 (1660,431)，y 有偏差用 OCR 兜底 */
    val NAV_RECRUIT = PctCoord(69.2f, 36.0f)
    
    /** 「公开招募」OCR 搜索区域（导航栏右半侧） */
    val NAV_RECRUIT_OCR_AREA = PctRect(60f, 20f, 75f, 46f)
    
    // ============ 公招 ============
    
    /** 公招入口 — 从导航栏直接点 */
    // (使用 NAV_BAR_RECRUIT)
    
    /** 公招slot搜索区域 */
    val RECRUIT_SLOT_AREA = PctRect(20f, 40f, 95f, 95f)
    
    /** 公招9h时间按钮 ⚠️需验证 */
    val RECRUIT_9H_BTN = PctCoord(86f, 42f)
    
    /** 公招确认按钮 ⚠️与信用确认购买坐标重叠！需状态机区分 */
    val RECRUIT_CONFIRM = PctCoord(71.4f, 79.1f)
    
    // ---- 以下为 v3.32 公招真机实测（2400×1080，2×2 网格）----
    
    /** 列表页 4 个「聘用候选人」按钮（有结果可领时） */
    val RECRUIT_HIRE_BUTTONS = listOf(
        PctCoord(30.2f, 54.6f),
        PctCoord(69.5f, 54.6f),
        PctCoord(30.2f, 92.7f),
        PctCoord(69.5f, 92.7f)
    )
    
    /** 列表页 4 个「开始招募干员」按钮（空位） */
    val RECRUIT_SLOT_BUTTONS = listOf(
        PctCoord(30.6f, 43.0f),
        PctCoord(69.4f, 43.0f),
        PctCoord(30.6f, 81.6f),
        PctCoord(69.4f, 81.6f)
    )
    
    /** 招募列表整体区域（OCR 找「聘用候选人」「开始招募干员」） */
    val RECRUIT_LIST_OCR_AREA = PctRect(0f, 12f, 100f, 100f)
    
    /** 公招界面特征区域 —— 从 y30% 开始，排除顶部导航栏里的「公开招募」字样，
     *  只认列表页才有的「聘用候选人 / 开始招募干员」 */
    val RECRUIT_SCREEN_OCR_AREA = PctRect(0f, 30f, 100f, 100f)
    
    /** 结算动画右上角 SKIP 按钮 */
    val RECRUIT_SKIP_BTN = PctCoord(97.2f, 6.2f)
    
    /** SKIP 按钮 OCR 搜索区域 */
    val RECRUIT_SKIP_AREA = PctRect(88f, 0f, 100f, 14f)
    
    /** 结算界面中央（点一下关闭） */
    val RECRUIT_RESULT_CENTER = PctCoord(50f, 50f)
    
    /** 招募详情页 5 个标签按钮位置（3 上 2 下） */
    val RECRUIT_TAG_SLOTS = listOf(
        PctCoord(37.0f, 56.7f),
        PctCoord(48.0f, 56.7f),
        PctCoord(58.9f, 56.7f),
        PctCoord(37.0f, 65.5f),
        PctCoord(48.0f, 65.5f)
    )
    
    /** 标签 OCR 区域（只框 5 个标签，避免识别到「职业需求」等说明文字） */
    val RECRUIT_TAG_OCR_AREA = PctRect(31f, 52f, 63f, 70f)
    
    /** 刷新标签的圆形按钮 ✅蓝色=可刷，灰色=人脉资源联络中 */
    val RECRUIT_REFRESH_BTN = PctCoord(70.0f, 55.6f)
    
    /** 刷新按钮区域（OCR 判别「点击刷新标签」/「人脉资源联络中」） */
    val RECRUIT_REFRESH_OCR_AREA = PctRect(60f, 46f, 84f, 68f)
    
    /** 招募时限「01」下方的下箭头 — 点一下 01:00 直接跳到 09:00 ✅实测 */
    val RECRUIT_HOUR_DOWN = PctCoord(37.8f, 42.5f)
    
    /** 刷新标签后的「是否消耗1次联络机会？」确认弹窗 — 右侧红色 ✓ ✅实测 */
    val RECRUIT_REFRESH_CONFIRM = PctCoord(67.5f, 68.0f)
    
    /** 详情页右下角蓝色带勾确认按钮 */
    val RECRUIT_CONFIRM_BTN = PctCoord(71.3f, 82.9f)
    
    /** 必出 4★ 以上的特殊标签，顺序即优先级（高级资深 > 资深 > …） */
    val RECRUIT_SPECIAL_TAGS = listOf(
        "高级资深干员",
        "资深干员",
        "特种",
        "削弱",
        "位移",
        "快速复活",
        "爆发",
        "控场",
        "召唤"
    )
    
    /** 公招SKIP动画按钮 ⚠️需验证 */
    val RECRUIT_SKIP = PctCoord(50f, 90f)
    
    // ============ 信用交易所 (v3.49 按真机录制重做) ============
    // 流程: 公招页小房子 → 导航栏「采购中心」→「信用交易所」tab → 收信用
    //      → 上排 5 格从右到左全买 → 下排 5 格从左到右(价格≤信用才买，不够结束)
    // 坐标来自 2400×1080 真机录制，均为百分比

    /** 公招页顶栏小房子（点开导航栏）✅录制 */
    val CREDIT_HOME_BTN = PctCoord(17.3f, 4.6f)

    /** 导航栏「采购中心」✅录制 */
    val CREDIT_NAV_SHOP = PctCoord(84.4f, 38.3f)

    /** 导航栏「采购中心」OCR 区域 */
    val CREDIT_NAV_OCR_AREA = PctRect(65f, 15f, 100f, 45f)

    /** 采购中心页「信用交易所」tab ✅录制 */
    val CREDIT_TAB = PctCoord(83.1f, 13.2f)

    /** 采购中心页顶部 tab 栏 OCR 区域 */
    val CREDIT_TAB_OCR_AREA = PctRect(70f, 8f, 92f, 22f)

    /** 「收取信用」按钮 OCR 区域 */
    val CREDIT_COLLECT_OCR_AREA = PctRect(75f, 1f, 90f, 10f)

    /** 「收取信用」固定坐标兜底 */
    val CREDIT_COLLECT_BTN = PctCoord(83.6f, 5.5f)

    /** 右上角信用数字（499/300） */
    val CREDIT_AMOUNT_AREA = PctRect(90f, 2f, 98f, 8.5f)

    /** 信用交易所页特征：右下角「库存更新倒计时」/ 左下角「干员解锁进度」 */
    val CREDIT_SCREEN_OCR_AREA = PctRect(45f, 86f, 100f, 100f)
    val CREDIT_SCREEN_OCR_AREA_LEFT = PctRect(0f, 86f, 25f, 100f)

    /** 商品卡片点击位置：上排 5 个（左→右），点卡片中心 */
    val CREDIT_CARD_ROW1 = listOf(
        PctCoord(8.45f, 36f),
        PctCoord(24.25f, 36f),
        PctCoord(40.05f, 36f),
        PctCoord(55.85f, 36f),
        PctCoord(71.70f, 36f)
    )

    /** 商品卡片点击位置：下排 5 个（左→右） */
    val CREDIT_CARD_ROW2 = listOf(
        PctCoord(8.45f, 71.5f),
        PctCoord(24.25f, 71.5f),
        PctCoord(40.05f, 71.5f),
        PctCoord(55.85f, 71.5f),
        PctCoord(71.70f, 71.5f)
    )

    /** 商品卡片价格条区域：上排 5 个（左→右） */
    val CREDIT_PRICE_ROW1 = listOf(
        PctRect(1.5f, 47.5f, 15.4f, 52.2f),
        PctRect(17.3f, 47.5f, 31.2f, 52.2f),
        PctRect(33.1f, 47.5f, 47.0f, 52.2f),
        PctRect(48.9f, 47.5f, 62.8f, 52.2f),
        PctRect(64.7f, 47.5f, 78.7f, 52.2f)
    )

    /** 商品卡片价格条区域：下排 5 个（左→右） */
    val CREDIT_PRICE_ROW2 = listOf(
        PctRect(1.5f, 83.0f, 15.4f, 88.3f),
        PctRect(17.3f, 83.0f, 31.2f, 88.3f),
        PctRect(33.1f, 83.0f, 47.0f, 88.3f),
        PctRect(48.9f, 83.0f, 62.8f, 88.3f),
        PctRect(64.7f, 83.0f, 78.7f, 88.3f)
    )

    /** 商品详情弹窗「售价 xx」区域（不含上方划线原价） */
    val CREDIT_DIALOG_PRICE_AREA = PctRect(55f, 26f, 80f, 36f)

    /** 商品详情弹窗「购买物品」按钮搜索区域 */
    val CREDIT_BUY_AREA = PctRect(58f, 75f, 77f, 86f)

    /** 商品详情弹窗「购买物品」按钮点击坐标（OCR 失败兜底） */
    val CREDIT_BUY_BTN = PctCoord(67.4f, 80.5f)

    /** 「获得物资 / 获得信用」弹窗标题区域 */
    val CREDIT_OBTAIN_TITLE_AREA = PctRect(20f, 10f, 80f, 40f)

    /** 「获得物资 / 获得信用」弹窗底部打勾 ✅录制 */
    val CREDIT_OBTAIN_OK = PctCoord(50f, 89.5f)
    
    // ============ 刷1-7 (v3.50 按真机录制重做) ============
    // 起点: 信用商店页 → 小房子 → 导航栏终端 → 主题曲 → 黑暗时代下 → 前往章节
    //      → 1-7 → 开始行动(蓝) → 编队页开始行动(橙)
    //      → 等「行动结束」→ 点右方继续 → 等地图 → 小房子 → 导航栏首页 → 主界面

    /** 导航栏「终端」✅录制（测试时文字被 App 顶栏遮住，只能点固定坐标） */
    val BATTLE_NAV_TERMINAL = PctCoord(42.0f, 17.2f)

    /** 终端首页底部主题曲tab ✅录制 */
    val TERM_THEME_TAB = PctCoord(22.0f, 93.0f)

    /** 黑暗时代下卡片 ✅录制 */
    val DARK_AGE_BELOW = PctCoord(69.5f, 56.1f)

    /** 前往章节按钮 ✅录制 */
    val GO_TO_CHAPTER = PctCoord(90.1f, 83.5f)

    /** 关卡地图 1-7 节点 ✅录制 */
    val STAGE_1_7 = PctCoord(49.2f, 33.1f)

    /** 关卡详情「开始行动」蓝按钮：OCR 区域 + 固定坐标兜底 */
    val BATTLE_START_BLUE_AREA = PctRect(83f, 82f, 98f, 96f)
    val BATTLE_START_BLUE_BTN = PctCoord(90.2f, 90.6f)

    /** 编队页「开始行动」橙按钮：OCR 区域 + 固定坐标兜底 */
    val BATTLE_SQUAD_START_AREA = PctRect(68f, 45f, 90f, 95f)
    val BATTLE_SQUAD_START_BTN = PctCoord(77.8f, 70.1f)

    /** 行动结束画面：左上方「行动结束 / MISSION RESULTS」 */
    val BATTLE_END_OCR_AREA = PctRect(0f, 10f, 45f, 50f)

    /** 行动结束画面点右方继续 ✅录制 */
    val BATTLE_RESULT_CONTINUE = PctCoord(70.2f, 47.7f)

    /** 战斗后地图特征（右下角「当前进度 / EPISODE」） */
    val BATTLE_MAP_OCR_AREA = PctRect(55f, 80f, 100f, 100f)

    /** 地图上的关卡名（「TR-9」/「1-7」） */
    val BATTLE_MAP_NODE_AREA = PctRect(20f, 25f, 60f, 50f)

    /** 地图页小房子 ✅录制 */
    val BATTLE_MAP_HOME_BTN = PctCoord(19.5f, 6.4f)

    // ---- 各界面特征（每次点击前先确认自己在预期界面） ----

    /** 终端首页：底部选中 tab 的「终端」文字 */
    val BATTLE_TERMINAL_TAB_AREA = PctRect(0f, 82f, 16f, 100f)

    /** 主题曲列表：「Main Story / 主题曲」「为了明日」 */
    val BATTLE_THEME_TITLE_AREA = PctRect(5f, 15f, 45f, 42f)

    /** 章节页：右下「前往章节」 */
    val BATTLE_CHAPTER_OCR_AREA = PctRect(78f, 76f, 100f, 92f)

    /** 关卡详情：右侧「代理指挥」 */
    val BATTLE_DETAIL_OCR_AREA = PctRect(75f, 74f, 100f, 88f)

    /** 编队页：右上「快捷编队」 */
    val BATTLE_SQUAD_TOP_AREA = PctRect(68f, 1f, 98f, 12f)

    /** 编队页：底部「本次行动配置不可更改」 */
    val BATTLE_SQUAD_BOTTOM_AREA = PctRect(15f, 88f, 45f, 100f)

    // ============ 主界面特征（判断"已在主界面"，v3.53 换成认右侧卡片文字） ============
    // 资源栏数字方案误判率高（弹窗计时器/App顶栏都会撞上），弃用。
    // 主界面右侧固定有「任务」「基建」卡片，弹窗盖住时它们不可见。

    /** 主界面「任务」卡片文字区域 */
    val MAIN_MISSION_CARD_AREA = PctRect(55f, 74f, 68f, 93f)

    /** 主界面「基建」卡片文字区域 */
    val MAIN_BASE_CARD_AREA = PctRect(71f, 78f, 82f, 95f)    
    // ============ 任务 (v3.54 按真机录制重做) ============
    // 主界面点「任务」卡 → 日常收集全部 → 点掉奖励弹窗 → 周常tab → 收集全部 → 点掉弹窗

    /** 主界面「任务」卡片 ✅录制 */
    val MISSION_CARD = PctCoord(66.0f, 85.5f)

    /** 任务页顶部 tab 栏（日常任务/周常任务/主线任务/特勤任务） */
    val MISSION_TAB_OCR_AREA = PctRect(30f, 0f, 75f, 13f)

    /** 「收集全部」按钮 OCR 区域 */
    val MISSION_COLLECT_OCR_AREA = PctRect(70f, 10f, 90f, 24f)

    /** 「收集全部」按钮点击坐标（日常/周常通用） ✅录制 */
    val MISSION_COLLECT_BTN = PctCoord(80.4f, 16.9f)

    /** 「周常任务」tab 点击坐标 ✅录制 */
    val MISSION_WEEKLY_TAB = PctCoord(56.4f, 6.6f)

    // ============ 线索收集 (v3.55) ============
    // 会客室房间(图1) 点「收集中」→ 可能图2(线索交流活动) 点< → 图3 线索面板
    // → 上面按钮带 NEW: 图4 领取 → 回图3
    // → 中间按钮带 NEW: 图5 全部收取 → 回图3
    // → 快捷置入(橙色才点) → 解锁线索(亮才点；不亮则点<) → 回会客室

    /** 图1 会客室房间「收集中」按钮（文件夹 + 4/10）坐标 */
    val CLUE_ROOM_COLLECT_BTN = PctCoord(19.0f, 92.0f)

    /** 图1「收集中」文字 OCR 区域 */
    val CLUE_ROOM_COLLECT_AREA = PctRect(14f, 85f, 25f, 100f)

    /** 图1 顶栏「会客室」标题 OCR 区域 */
    val CLUE_ROOM_TITLE_AREA = PctRect(24f, 1f, 42f, 8f)

    /** 图2 线索交流活动页特征区域（线索交流活动 / 访问人数） */
    val CLUE_EVENT_AREA = PctRect(0f, 8f, 30f, 40f)

    /** 图3 中下方「解锁线索」区域 */
    val CLUE_BOARD_UNLOCK_AREA = PctRect(40f, 84f, 64f, 97f)

    /** 图3 右下「快捷置入」区域 */
    val CLUE_BOARD_QUICK_AREA = PctRect(86f, 84f, 100f, 97f)

    /** 图3 右侧上面按钮（进图4） ✅截图测量 */
    val CLUE_TOP_BTN = PctCoord(94.9f, 24.5f)

    /** 图3 右侧中间按钮（进图5） ✅截图测量 */
    val CLUE_MIDDLE_BTN = PctCoord(94.9f, 38.0f)

    /** 上面按钮的 NEW 标记区域 */
    val CLUE_TOP_NEW_AREA = PctRect(95.4f, 19.5f, 98.8f, 22.5f)

    /** 中间按钮的 NEW 标记区域 */
    val CLUE_MIDDLE_NEW_AREA = PctRect(95.4f, 32.5f, 98.8f, 35.5f)

    /** 图4「领取」按钮 OCR 区域 */
    val CLUE_RECEIVE_AREA = PctRect(50f, 72f, 70f, 88f)

    /** 图4「领取」按钮点击坐标 ✅截图测量 */
    val CLUE_RECEIVE_BTN = PctCoord(60.4f, 80.4f)

    /** 图5「接收线索」标题区域 */
    val CLUE_RECEIVE_PAGE_AREA = PctRect(70f, 0f, 92f, 12f)

    /** 图5「全部收取」按钮 OCR 区域 */
    val CLUE_TAKE_ALL_AREA = PctRect(70f, 88f, 95f, 100f)

    /** 图5「全部收取」按钮点击坐标 ✅截图测量 */
    val CLUE_TAKE_ALL_BTN = PctCoord(82.1f, 95.0f)

    /** 全部收取后点屏幕中心返回（v3.60） */
    val CLUE_RETURN_CENTER = PctCoord(50f, 50f)

    /** 图3 右下「快捷置入」点击坐标 ✅截图测量 */
    val CLUE_QUICK_INSERT_BTN = PctCoord(93.5f, 90.8f)

    /** 快捷置入橙色检测区域（橙色才点） */
    val CLUE_QUICK_INSERT_AREA = PctRect(89f, 87f, 99f, 94.5f)

    /** 图3 中下方「解锁线索」点击坐标 ✅截图测量 */
    val CLUE_UNLOCK_BTN = PctCoord(52.6f, 90.2f)

    /** 解锁线索亮/暗判定采样区域（亮白才点） */
    val CLUE_UNLOCK_LIT_AREA = PctRect(45f, 86f, 60f, 94f)
    
    // ============ 识色规则 ============
    
    data class ColorRule(
        val name: String,
        val checkR: (Int) -> Boolean,
        val checkG: (Int) -> Boolean,
        val checkB: (Int) -> Boolean
    ) {
        fun check(r: Int, g: Int, b: Int): Boolean = checkR(r) && checkG(g) && checkB(b)
    }
    
    // ---- 进游戏 ----
    
    /** START黄字: R 220-249, G 180-229, B<80 */
    val COLOR_START_YELLOW = ColorRule("START黄字", { it in 220..249 }, { it in 180..229 }, { it < 80 })
    
    /** 开始唤醒灰按钮: R:82-115, G:78-108, B:78-108 — 收紧范围避免匹配背景渐变和UI线条 */
    val COLOR_WAKE_GRAY = ColorRule("开始唤醒灰", { it in 82..115 }, { it in 78..108 }, { it in 78..108 })
    
    // ---- 清弹窗 ----
    
    /** 今日配给黄色徽章(寻访凭证): R>200, G>150, B<80 ✅截图验证 */
    val COLOR_DAILY_RATION_YELLOW = ColorRule("今日配给黄", { it > 200 }, { it > 150 }, { it < 80 })
    
    /** 弹窗X按钮灰圆: RGB 75-130 均匀灰色 — v3.23 ✅排除源石/+干扰
     *  灰圆实测: RGB≈(88,88,88) 三通道极接近
     *  源石区蓝色: B≈126>130 被排除; 白色: >130 被排除
     *  不再用60-220宽范围(会匹配蓝色B通道和白色)
     */
    val COLOR_POPUP_X = ColorRule("弹窗X灰圆", { it in 75..130 }, { it in 75..130 }, { it in 75..130 })
    
    /** 确认按钮白色对勾: R>220, G>220, B>220 (今日配给等弹窗底部的确认按钮) */
    val COLOR_CONFIRM_WHITE = ColorRule("确认按钮白", { it > 220 }, { it > 220 }, { it > 220 })
    
    // ---- 基建 ----
    
    /** 蓝底铃铛: B>200, R<100, G>130 ✅截图验证 */
    val COLOR_BASE_BELL = ColorRule("蓝底铃铛", { it < 100 }, { it > 130 }, { it > 200 })
    
    /** 基建/收信用 橙色收取: R>180, G<150 */
    val COLOR_COLLECT_ORANGE = ColorRule("橙色收取", { it > 180 }, { it < 150 }, { true })
    
    /** 基建/收信用 已收完灰色: R<150 */
    val COLOR_COLLECT_GRAY = ColorRule("已收灰", { it < 150 }, { true }, { true })
    
    // ---- 好友访问 ----
    
    /** 访问下位橙色按钮: R>200, G 80-140, B<80 */
    val COLOR_VISIT_NEXT = ColorRule("访问下位橙", { it > 200 }, { it in 80..140 }, { it < 80 })
    
    // ---- 公招 ----
    
    /** 公招空槽蓝+按钮: B>200, R<20, G>140 */
    val COLOR_RECRUIT_EMPTY = ColorRule("公招空槽蓝", { it < 20 }, { it > 140 }, { it > 200 })
    
    /** 公招聘用候选人蓝按钮: B>200, R<20, G>140 */
    val COLOR_RECRUIT_FULL = ColorRule("公招已完成蓝", { it < 20 }, { it > 140 }, { it > 200 })
    
    /** 公招确认蓝按钮: B>200, R<100 */
    val COLOR_RECRUIT_CONFIRM = ColorRule("公招确认蓝", { it < 100 }, { true }, { it > 200 })
    
    // ---- 信用商店 ----
    
    /** 购买物品橙色按钮: R>200, G 80-140, B<50（售罄时按钮变灰，用这条判断可不可买） */
    val COLOR_CREDIT_BUY = ColorRule("购买物品橙", { it > 200 }, { it in 80..140 }, { it < 50 })
    
    // ---- 战斗 ----
    
    // ---- 任务 ----
    
    /** 任务收集全部蓝按钮: B>200, R<100 ✅截图验证 */
    val COLOR_MISSION_BLUE = ColorRule("任务收集蓝", { it < 100 }, { true }, { it > 200 })
}

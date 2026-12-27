package com.autoclicker.arknights.data

/**
 * 颜色规则名 ↔ #RRGGBB（v3.68）。
 *
 * 界面上颜色统一用「颜色值」积木显示 #RRGGBB；默认模块流程里的颜色规则也先转成这里的代表色。
 * 执行时若颜色值正好等于某条规则的代表色，会还原成那条规则（保留原来的范围判断，模块行为不变）；
 * 其它自定义颜色按固定色 ± 容差判断。
 */
object ColorValues {
    val RULE_HEX: Map<String, String> = linkedMapOf(
        "START黄字" to "#EACC28",
        "开始唤醒灰" to "#625D5D",
        "今日配给黄" to "#F0BE28",
        "弹窗X灰圆" to "#666666",
        "确认按钮白" to "#FFFFFF",
        "蓝底铃铛" to "#28A0E6",
        "橙色收取" to "#DC6E28",
        "已收灰" to "#6E6E6E",
        "访问下位橙" to "#E66E28",
        "公招空槽蓝" to "#0AA0E6",
        "公招确认蓝" to "#2888E6",
        "购买物品橙" to "#E66E1E",
        "任务收集蓝" to "#288CE6",
        "NEW红" to "#821E28",
        "快捷置入橙" to "#D26E28"
    )

    private val HEX_TO_RULE: Map<String, String> =
        RULE_HEX.entries.associate { it.value.uppercase() to it.key }

    fun hexOf(rule: String): String = RULE_HEX[rule] ?: rule

    /** 把 #RRGGBB / #AARRGGBB / RRGGBB 规范成 #RRGGBB；解析不了返回 null */
    fun normalizeHex(value: String): String? {
        var h = value.trim().uppercase()
        if (h.startsWith("0X")) h = h.substring(2)
        if (h.startsWith("#")) h = h.substring(1)
        if (h.length == 8) h = h.substring(2)
        if (h.length != 6) return null
        h.toLongOrNull(16) ?: return null
        return "#$h"
    }

    /** 颜色值对应的原规则名（如 #EACC28 → START黄字）；没有对应规则返回 null */
    fun ruleOfHex(value: String): String? {
        val n = normalizeHex(value) ?: return null
        return HEX_TO_RULE[n]
    }
}

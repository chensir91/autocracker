package com.autoclicker.arknights.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson

/**
 * 设置管理器，负责保存和加载应用设置
 */
class SettingsManager(context: Context) {
    
    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    
    companion object {
        private const val PREFS_NAME = "arknights_autoclicker_prefs"
        private const val KEY_MIN_INTERVAL = "min_interval"
        private const val KEY_MAX_INTERVAL = "max_interval"
        private const val KEY_LOOP_COUNT = "loop_count"
        private const val KEY_SCHEMES = "schemes"
        // v3.61 积木流程（我的方案新格式）；旧 schemes 键保持原样作为备份
        private const val KEY_FLOWS = "flow_schemes_v1"
        // 日常模块的积木覆盖（保存后直接覆盖内置模块）
        private const val KEY_MODULE_FLOWS = "module_flows_v2"
        private const val KEY_FLOWS_MIGRATED = "flows_migrated_v1"
        private const val KEY_FLOWS_REPAIR = "flows_repair_v2"
        private const val KEY_FLOWS_DEFINITION = "flows_definition_v1"
        // v3.69：全局「定义积木」；内置「特殊积木定义」方案换成定义积木示例
        private const val KEY_PROCEDURES = "flow_procedures_v1"
        private const val KEY_FLOWS_DEFINITION_V2 = "flows_definition_v2"
        private const val DEFINITION_SCHEME_NAME = "特殊积木定义"
        
        // 安全性设置
        private const val KEY_OFFSET_RANGE = "offset_range"
        private const val KEY_PAUSE_MIN_CLICKS = "pause_min_clicks"
        private const val KEY_PAUSE_MAX_CLICKS = "pause_max_clicks"
        private const val KEY_PAUSE_MIN_DURATION = "pause_min_duration"
        private const val KEY_PAUSE_MAX_DURATION = "pause_max_duration"
        
        // 操作类型默认值
        private const val KEY_LONG_PRESS_DURATION = "long_press_duration"
        private const val KEY_WAIT_DURATION = "wait_duration"
        
        // 屏幕分辨率
        private const val KEY_SCREEN_WIDTH = "screen_width"
        private const val KEY_SCREEN_HEIGHT = "screen_height"
        
        // 默认分辨率选项
        const val DEFAULT_WIDTH = 2800
        const val DEFAULT_HEIGHT = 1260
        const val ALT_WIDTH = 2400
        const val ALT_HEIGHT = 1080
        
        @Volatile
        private var instance: SettingsManager? = null
        
        fun getInstance(context: Context): SettingsManager {
            return instance ?: synchronized(this) {
                instance ?: SettingsManager(context.applicationContext).also { instance = it }
            }
        }
    }
    
    /**
     * 获取当前设置
     */
    fun getSettings(): AppSettings {
        return AppSettings(
            minIntervalMs = prefs.getInt(KEY_MIN_INTERVAL, 100),
            maxIntervalMs = prefs.getInt(KEY_MAX_INTERVAL, 200),
            loopCount = prefs.getInt(KEY_LOOP_COUNT, -1),
            // 安全性设置
            offsetRange = prefs.getInt(KEY_OFFSET_RANGE, 8),
            pauseMinClicks = prefs.getInt(KEY_PAUSE_MIN_CLICKS, 20),
            pauseMaxClicks = prefs.getInt(KEY_PAUSE_MAX_CLICKS, 50),
            pauseMinDuration = prefs.getInt(KEY_PAUSE_MIN_DURATION, 1000),
            pauseMaxDuration = prefs.getInt(KEY_PAUSE_MAX_DURATION, 3000),
            // 操作类型默认值
            longPressDuration = prefs.getInt(KEY_LONG_PRESS_DURATION, 500),
            waitDuration = prefs.getInt(KEY_WAIT_DURATION, 1000),
            // 屏幕分辨率
            screenWidth = prefs.getInt(KEY_SCREEN_WIDTH, DEFAULT_WIDTH),
            screenHeight = prefs.getInt(KEY_SCREEN_HEIGHT, DEFAULT_HEIGHT)
        )
    }
    
    /**
     * 保存设置
     */
    fun saveSettings(settings: AppSettings) {
        prefs.edit().apply {
            putInt(KEY_MIN_INTERVAL, settings.minIntervalMs)
            putInt(KEY_MAX_INTERVAL, settings.maxIntervalMs)
            putInt(KEY_LOOP_COUNT, settings.loopCount)
            // 安全性设置
            putInt(KEY_OFFSET_RANGE, settings.offsetRange)
            putInt(KEY_PAUSE_MIN_CLICKS, settings.pauseMinClicks)
            putInt(KEY_PAUSE_MAX_CLICKS, settings.pauseMaxClicks)
            putInt(KEY_PAUSE_MIN_DURATION, settings.pauseMinDuration)
            putInt(KEY_PAUSE_MAX_DURATION, settings.pauseMaxDuration)
            // 操作类型默认值
            putInt(KEY_LONG_PRESS_DURATION, settings.longPressDuration)
            putInt(KEY_WAIT_DURATION, settings.waitDuration)
            // 屏幕分辨率
            putInt(KEY_SCREEN_WIDTH, settings.screenWidth)
            putInt(KEY_SCREEN_HEIGHT, settings.screenHeight)
            apply()
        }
    }
    
    /**
     * 获取所有保存的方案
     */
    fun getAllSchemes(): List<ClickScheme> {
        readFailed = false
        val json = prefs.getString(KEY_SCHEMES, null)
        if (json == null) {
            debugLog("getAllSchemes: prefs 里没有 schemes 键")
            return emptyList()
        }
        return try {
            // 不用 TypeToken：匿名子类的泛型签名会被 R8 裁掉，导致
            // "TypeToken must be created with a type argument"
            val arr: Array<ClickScheme>? = gson.fromJson(json, Array<ClickScheme>::class.java)
            val list = arr?.toList() ?: emptyList()
            debugLog("getAllSchemes: 原始长度=${json.length}, 解析出 ${list.size} 个")
            list
        } catch (e: Exception) {
            // 解析失败：标记出来，避免保存时用空列表覆盖旧数据
            readFailed = true
            debugLog("getAllSchemes 解析失败: ${e.javaClass.simpleName}: ${e.message}; 原始长度=${json.length}")
            debugLog("原始数据前200字: ${json.take(200)}")
            emptyList()
        }
    }
    
    /** 原始 JSON（诊断用，可能为空） */
    fun rawSchemesJson(): String? = prefs.getString(KEY_SCHEMES, null)
    
    /** 最近一次读取是否解析失败 */
    @Volatile
    var readFailed = false
        private set
    
    /** 把诊断信息写进手机日志，方便排查 */
    private fun debugLog(msg: String) {
        android.util.Log.d("SettingsManager", msg)
        try {
            val dir = java.io.File("/sdcard/Download/DSH-Go")
            if (!dir.exists()) dir.mkdirs()
            val f = java.io.File(dir, "autocracker-log.txt")
            val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            f.appendText("[$ts] [存储] $msg\n")
        } catch (_: Exception) {}
    }
    
    /**
     * 保存方案
     */
    fun saveScheme(scheme: ClickScheme) {
        val schemes = getAllSchemes().toMutableList()
        if (readFailed) {
            // 读不出来就别写，否则会把旧方案全覆盖掉
            debugLog("saveScheme 中止：旧数据解析失败，拒绝覆盖")
            return
        }
        // 如果已存在同名方案，替换它
        val existingIndex = schemes.indexOfFirst { it.name == scheme.name }
        if (existingIndex >= 0) {
            schemes[existingIndex] = scheme
        } else {
            schemes.add(scheme)
        }
        saveAllSchemes(schemes)
    }
    
    /**
     * 删除方案
     */
    fun deleteScheme(name: String) {
        val schemes = getAllSchemes().filter { it.name != name }
        saveAllSchemes(schemes)
    }
    
    /**
     * 保存所有方案
     */
    private fun saveAllSchemes(schemes: List<ClickScheme>) {
        val json = gson.toJson(schemes)
        prefs.edit().putString(KEY_SCHEMES, json).apply()
    }
    
    /**
     * 保存屏幕分辨率
     */
    fun saveResolution(width: Int, height: Int) {
        prefs.edit().apply {
            putInt(KEY_SCREEN_WIDTH, width)
            putInt(KEY_SCREEN_HEIGHT, height)
            apply()
        }
    }
    
    /**
     * 获取当前屏幕分辨率
     * @return Pair(width, height)
     */
    fun getResolution(): Pair<Int, Int> {
        val width = prefs.getInt(KEY_SCREEN_WIDTH, DEFAULT_WIDTH)
        val height = prefs.getInt(KEY_SCREEN_HEIGHT, DEFAULT_HEIGHT)
        return Pair(width, height)
    }

    // ==================== 积木流程（v3.61） ====================

    /** 读取「我的方案」积木流程；首次调用时把旧点位方案迁移过来（旧 schemes 键不动） */
    fun getAllFlows(): List<FlowScheme> {
        if (!prefs.getBoolean(KEY_FLOWS_MIGRATED, false)) {
            val migrated = migrateLegacySchemes()
            if (migrated) {
                // 迁移成功才标记，避免旧数据解析失败时误以为已迁移
                prefs.edit().putBoolean(KEY_FLOWS_MIGRATED, true).apply()
            }
        }
        repairTruncatedFlowsIfNeeded()
        ensureDefinitionScheme()
        return readFlowsRaw()
    }

    /**
     * 内置「特殊积木定义」示例方案（只加一次；用户删掉后不再自动加回）。
     * v3.69：把旧版说明方案换成用「定义积木/调用积木/参数」写的新示例；
     * 同时确保全局定义库有示例（只在新键不存在时种入，用户删空后不再种）。
     */
    private fun ensureDefinitionScheme() {
        val flows = readFlowsRaw().toMutableList()
        val hadFlag = prefs.getBoolean(KEY_FLOWS_DEFINITION, false)
        var changed = false
        if (!hadFlag && flows.none { it.name == DEFINITION_SCHEME_NAME }) {
            flows.add(
                FlowScheme(
                    name = DEFINITION_SCHEME_NAME,
                    blocks = FlowDefine.blocks(),
                    source = "builtin"
                )
            )
            changed = true
        }
        if (!prefs.getBoolean(KEY_FLOWS_DEFINITION_V2, false)) {
            val idx = flows.indexOfFirst { it.name == DEFINITION_SCHEME_NAME }
            if (idx >= 0 && flows[idx].source == "builtin") {
                flows[idx] = flows[idx].copy(
                    blocks = FlowDefine.blocks(),
                    updatedAt = System.currentTimeMillis()
                )
                changed = true
            }
        }
        val edit = prefs.edit()
            .putBoolean(KEY_FLOWS_DEFINITION, true)
            .putBoolean(KEY_FLOWS_DEFINITION_V2, true)
        if (changed) edit.putString(KEY_FLOWS, gson.toJson(flows))
        edit.apply()
        if (changed) debugLog("已更新/加入内置方案：$DEFINITION_SCHEME_NAME")
        if (!prefs.contains(KEY_PROCEDURES)) {
            saveAllProcedures(FlowDefine.sampleProcedures())
            debugLog("已种入示例全局定义：找字并点")
        }
    }

    // ==================== 全局定义积木（v3.69） ====================

    fun getAllProcedures(): List<FlowProcedure> {
        if (!prefs.contains(KEY_PROCEDURES)) {
            saveAllProcedures(FlowDefine.sampleProcedures())
        }
        val json = prefs.getString(KEY_PROCEDURES, null)
        if (json.isNullOrBlank()) return emptyList()
        return try {
            gson.fromJson(json, Array<FlowProcedure>::class.java)?.toList() ?: emptyList()
        } catch (e: Exception) {
            debugLog("getAllProcedures 解析失败: ${e.message}")
            emptyList()
        }
    }

    fun saveAllProcedures(procedures: List<FlowProcedure>) {
        prefs.edit().putString(KEY_PROCEDURES, gson.toJson(procedures)).apply()
    }

    fun rawProceduresJson(): String? = prefs.getString(KEY_PROCEDURES, null)

    /**
     * v3.62 的保存 bug 会把方案截断成只剩 1 个积木（打开后返回也会触发）。
     * 旧 schemes 键一直保留着原始点位，所以这里一次性从备份恢复被截断的旧方案；
     * 模块覆盖被截断成 1 个积木时，删除覆盖、回到内置默认流程。
     */
    private fun repairTruncatedFlowsIfNeeded() {
        if (prefs.getBoolean(KEY_FLOWS_REPAIR, false)) return
        var changed = false
        val flows = readFlowsRaw().toMutableList()
        val legacy = getAllSchemes()
        if (!readFailed && legacy.isNotEmpty()) {
            val (w, h) = com.autoclicker.arknights.util.ScreenUtils.realSize(appContext)
            for (i in flows.indices) {
                val f = flows[i]
                val old = legacy.firstOrNull { it.name == f.name } ?: continue
                val restored = FlowLegacy.pointsToBlocks(old.points, w, h)
                val currentCount = countFlowBlocks(f.blocks)
                if (currentCount < restoredCount(restored)) {
                    flows[i] = f.copy(
                        blocks = restored,
                        source = "legacy",
                        updatedAt = System.currentTimeMillis()
                    )
                    changed = true
                    debugLog("修复被截断的方案：${f.name} ($currentCount → ${restoredCount(restored)})")
                }
            }
        }
        if (changed) prefs.edit().putString(KEY_FLOWS, gson.toJson(flows)).apply()

        val mods = getAllModuleFlows().toMutableMap()
        var modChanged = false
        for ((key, mf) in mods.entries.toList()) {
            val def = FlowDefaults.blocks(key)
            // v3.62 只要打开模块再返回就会自动覆盖保存；内容与内置默认一致的覆盖直接删掉，
            // 另外被截断成空/1 个的也回退到默认
            if (sameModuleContent(mf.blocks, def) ||
                mf.blocks.isEmpty() ||
                (mf.blocks.size == 1 && def.size > 1 && mf.blocks[0].type == def[0].type)) {
                mods.remove(key)
                modChanged = true
                debugLog("清理模块覆盖：$key（与默认一致或已截断）")
            }
        }
        if (modChanged) prefs.edit().putString(KEY_MODULE_FLOWS, gson.toJson(mods.values.toList())).apply()
        // v3.65：旧版（粗粒度阶段积木）保存的模块覆盖全部废弃，回到新的逐步骤积木默认流程
        prefs.edit()
            .remove("module_flows_v1")
            .putBoolean(KEY_FLOWS_REPAIR, true)
            .apply()
    }


    private fun countFlowBlocks(blocks: List<FlowBlock>): Int {
        var n = 0
        for (b in blocks) {
            n += 1
            n += countFlowBlocks(b.children)
            n += countFlowBlocks(b.elseChildren)
        }
        return n
    }

    private fun restoredCount(blocks: List<FlowBlock>): Int = countFlowBlocks(blocks)

    /** 结构比较（忽略 id），用于判断模块覆盖是否只是「打开看了看」产生的默认副本 */
    private fun sameFlowContent(a: List<FlowBlock>, b: List<FlowBlock>): Boolean {
        if (a.size != b.size) return false
        return a.indices.all { sameBlockContent(a[it], b[it]) }
    }


    /** 模块覆盖比较：忽略顺序（v3.62 加载时所有块叠在同一点，保存出来的顺序可能被打乱） */
    private fun sameModuleContent(a: List<FlowBlock>, b: List<FlowBlock>): Boolean {
        if (sameFlowContent(a, b)) return true
        if (a.size != b.size) return false
        val used = BooleanArray(b.size)
        for (x in a) {
            var matched = false
            for (j in b.indices) {
                if (!used[j] && sameBlockContent(x, b[j])) {
                    used[j] = true
                    matched = true
                    break
                }
            }
            if (!matched) return false
        }
        return true
    }

    private fun sameBlockContent(a: FlowBlock, b: FlowBlock): Boolean {
        if (a.type != b.type) return false
        if (a.disabled != b.disabled) return false
        if (a.fields != b.fields) return false
        if (a.extra != b.extra) return false
        if (!sameCondContent(a.cond, b.cond)) return false
        if (!sameCondMap(a.inputs, b.inputs)) return false
        if (!sameFlowContent(a.children, b.children)) return false
        if (!sameFlowContent(a.elseChildren, b.elseChildren)) return false
        return true
    }

    private fun sameCondMap(a: Map<String, FlowCondition>?, b: Map<String, FlowCondition>?): Boolean {
        if (a == null || b == null) return a == b
        if (a.keys != b.keys) return false
        return a.all { (k, v) -> sameCondContent(v, b[k]) }
    }

    private fun sameCondContent(a: FlowCondition?, b: FlowCondition?): Boolean {
        if (a == null || b == null) return a == b
        if (a.type != b.type) return false
        if (a.fields != b.fields) return false
        if (!sameCondMap(a.inputs, b.inputs)) return false
        if (a.args.size != b.args.size) return false
        return a.args.indices.all { sameCondContent(a.args[it], b.args[it]) }
    }

    private fun readFlowsRaw(): List<FlowScheme> {
        return try {
            val json = prefs.getString(KEY_FLOWS, null)
            if (json.isNullOrBlank()) emptyList()
            else gson.fromJson(json, Array<FlowScheme>::class.java)?.toList() ?: emptyList()
        } catch (e: Exception) {
            debugLog("readFlowsRaw 解析失败: ${e.message}")
            emptyList()
        }
    }

    /**
     * 旧 ClickScheme（物理像素点位）→ FlowScheme（百分比积木）。
     * 旧 key 不删除、不覆盖；解析失败时不动任何数据。
     */
    private fun migrateLegacySchemes(): Boolean {
        val legacy = getAllSchemes()
        if (readFailed) {
            debugLog("迁移中止：旧方案解析失败，拒绝覆盖")
            return false
        }
        if (legacy.isEmpty()) {
            debugLog("迁移：旧方案为空，无需迁移")
            return true
        }
        if (prefs.contains(KEY_FLOWS)) {
            // 已经有新格式数据，说明之前迁过或用户已保存；不再重复迁移
            debugLog("迁移跳过：新格式已存在")
            return true
        }
        val (w, h) = com.autoclicker.arknights.util.ScreenUtils.realSize(appContext)
        val flows = legacy.map { scheme ->
            FlowScheme(
                name = scheme.name,
                blocks = FlowLegacy.pointsToBlocks(scheme.points, w, h),
                createdAt = scheme.createdAt,
                updatedAt = System.currentTimeMillis(),
                source = "legacy"
            )
        }
        val json = gson.toJson(flows)
        prefs.edit().putString(KEY_FLOWS, json).apply()
        debugLog("迁移完成：${flows.size} 个方案，屏幕 ${w}x${h}")
        return true
    }

    /** 保存一个积木流程（同名替换） */
    fun saveFlow(flow: FlowScheme) {
        val flows = readFlowsRaw().toMutableList()
        val idx = flows.indexOfFirst { it.name == flow.name }
        val now = System.currentTimeMillis()
        if (idx >= 0) {
            flows[idx] = flow.copy(updatedAt = now)
        } else {
            flows.add(flow.copy(updatedAt = now))
        }
        prefs.edit().putString(KEY_FLOWS, gson.toJson(flows)).apply()
    }

    fun deleteFlow(name: String) {
        val flows = readFlowsRaw().filter { it.name != name }
        prefs.edit().putString(KEY_FLOWS, gson.toJson(flows)).apply()
    }

    // ==================== 日常模块积木覆盖 ====================

    /** 读取全部模块覆盖；解析失败返回空（调用方回退到内置默认流程） */
    fun getAllModuleFlows(): Map<String, ModuleFlow> {
        val json = prefs.getString(KEY_MODULE_FLOWS, null)
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val arr: Array<ModuleFlow>? = gson.fromJson(json, Array<ModuleFlow>::class.java)
            arr?.associateBy { it.module } ?: emptyMap()
        } catch (e: Exception) {
            debugLog("getAllModuleFlows 解析失败: ${e.message}")
            emptyMap()
        }
    }

    fun getModuleFlow(module: String): ModuleFlow? = getAllModuleFlows()[module]

    /** 保存某个模块的积木流程（直接覆盖内置模块的执行流程） */
    fun saveModuleFlow(module: String, blocks: List<FlowBlock>) {
        val map = getAllModuleFlows().toMutableMap()
        map[module] = ModuleFlow(module, blocks, System.currentTimeMillis())
        prefs.edit().putString(KEY_MODULE_FLOWS, gson.toJson(map.values.toList())).apply()
    }

    /** 恢复内置默认模块流程 */
    fun resetModuleFlow(module: String) {
        val map = getAllModuleFlows().toMutableMap()
        if (map.remove(module) != null) {
            prefs.edit().putString(KEY_MODULE_FLOWS, gson.toJson(map.values.toList())).apply()
        }
    }

    fun resetAllModuleFlows() {
        prefs.edit().remove(KEY_MODULE_FLOWS).apply()
    }

    /** 原始流程 JSON（诊断用） */
    fun rawFlowsJson(): String? = prefs.getString(KEY_FLOWS, null)
    fun rawModuleFlowsJson(): String? = prefs.getString(KEY_MODULE_FLOWS, null)

}

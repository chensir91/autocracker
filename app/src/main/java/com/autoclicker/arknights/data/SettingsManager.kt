package com.autoclicker.arknights.data

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson

/**
 * 设置管理器，负责保存和加载应用设置
 */
class SettingsManager(context: Context) {
    
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    
    companion object {
        private const val PREFS_NAME = "arknights_autoclicker_prefs"
        private const val KEY_MIN_INTERVAL = "min_interval"
        private const val KEY_MAX_INTERVAL = "max_interval"
        private const val KEY_LOOP_COUNT = "loop_count"
        private const val KEY_SCHEMES = "schemes"
        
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
}

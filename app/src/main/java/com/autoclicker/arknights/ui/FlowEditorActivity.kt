package com.autoclicker.arknights.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.autoclicker.arknights.data.DailyRoutine
import com.autoclicker.arknights.data.FlowBlock
import com.autoclicker.arknights.data.FlowDefaults
import com.autoclicker.arknights.data.FlowDraft
import com.autoclicker.arknights.data.FlowProcedure
import com.autoclicker.arknights.data.FlowScheme
import com.autoclicker.arknights.data.ModuleKeys
import com.autoclicker.arknights.data.SettingsManager
import com.autoclicker.arknights.service.FloatingWindowService
import com.autoclicker.arknights.service.startFlowScheme
import com.autoclicker.arknights.service.startModuleTrial
import com.google.gson.Gson

/**
 * 积木工坊编辑器（v3.61；v3.69 加开始积木 + 全局定义积木 + 不保存试跑）。
 * 支持两种模式：
 * - scheme：编辑「我的方案」里的积木流程，保存后写 flow_schemes_v1
 * - module：编辑日常模块的积木流程，保存后直接覆盖内置模块
 *
 * 全局定义积木保存在 flow_procedures_v1，所有方案/模块共享；保存流程时
 * 把画布上的定义一并写回，试跑时不写任何持久化方案/模块，只留草稿。
 */
class FlowEditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_NAME = "name"
        const val EXTRA_MODULE = "module"
    }

    private lateinit var webView: WebView
    private val gson = Gson()
    private var mode = "scheme"
    private var flowName = ""
    private var moduleKey = ""
    private var pageLoaded = false
    private var initialLoaded = false
    private var draftKey = ""

    private val draftPrefs by lazy {
        getSharedPreferences("flow_editor_draft", android.content.Context.MODE_PRIVATE)
    }

    private val compareLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == RESULT_OK) {
            val json = res.data?.getStringExtra(ImageCompareActivity.EXTRA_RESULT)
            if (!json.isNullOrBlank()) {
                webView.evaluateJavascript(
                    "editor.onImageCompareResult(${gson.toJson(json)})", null
                )
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra(EXTRA_MODE) ?: "scheme"
        flowName = intent.getStringExtra(EXTRA_NAME) ?: ""
        moduleKey = intent.getStringExtra(EXTRA_MODULE) ?: ""
        draftKey = "flow_" + mode + "_" + (if (mode == "module") moduleKey else flowName.ifBlank { "new" })

        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = true
        webView.settings.allowContentAccess = true
        @Suppress("DEPRECATION")
        webView.settings.allowFileAccessFromFileURLs = true
        webView.setBackgroundColor(0xFFFAFAFA.toInt())
        webView.addJavascriptInterface(Bridge(), "Android")
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                pageLoaded = true
                // WebView 重载（内存回收/重建）后要重新加载，草稿优先
                initialLoaded = false
                loadInitialFlow()
            }
        }
        setContentView(webView)
        webView.loadUrl("file:///android_asset/blockly/editor.html")
    }

    private fun loadInitialFlow() {
        if (!pageLoaded || initialLoaded) return
        initialLoaded = true
        val manager = SettingsManager.getInstance(this)
        val blocks: List<FlowBlock> = when (mode) {
            "module" -> FlowDefaults.effective(moduleKey, manager.getModuleFlow(moduleKey))
            else -> manager.getAllFlows().firstOrNull { it.name == flowName }?.blocks ?: emptyList()
        }
        var name = if (mode == "module") ModuleKeys.label(moduleKey) else flowName
        var blocksJson = gson.toJson(blocks)
        var procsJson = gson.toJson(manager.getAllProcedures())
        // 上次没保存完的草稿优先（防止 Activity 重建/WebView 重载后内容丢失）
        val draft = draftPrefs.getString("$draftKey.blocks", null)
        if (!draft.isNullOrBlank()) {
            blocksJson = draft
            if (mode != "module") {
                val draftName = draftPrefs.getString("$draftKey.name", null)
                if (!draftName.isNullOrBlank() && name.isBlank()) name = draftName
            }
            val draftProcs = draftPrefs.getString("$draftKey.procs", null)
            if (!draftProcs.isNullOrBlank()) procsJson = draftProcs
        }
        val js = "editor.loadFlow(${gson.toJson(blocksJson)}, ${gson.toJson(name)}, true, ${gson.toJson(procsJson)})"
        webView.evaluateJavascript(js, null)
    }

    private fun clearDraft() {
        draftPrefs.edit()
            .remove("$draftKey.blocks")
            .remove("$draftKey.name")
            .remove("$draftKey.procs")
            .apply()
    }

    private fun storeDraft(blocksJson: String, procsJson: String, name: String) {
        draftPrefs.edit()
            .putString("$draftKey.blocks", blocksJson)
            .putString("$draftKey.procs", procsJson)
            .putString("$draftKey.name", name)
            .apply()
    }

    private fun parseBlocks(json: String): List<FlowBlock>? = try {
        gson.fromJson(json, Array<FlowBlock>::class.java)?.toList() ?: emptyList()
    } catch (e: Exception) {
        null
    }

    private fun parseProcedures(json: String): List<FlowProcedure>? = try {
        gson.fromJson(json, Array<FlowProcedure>::class.java)?.toList() ?: emptyList()
    } catch (e: Exception) {
        null
    }

    private fun saveData(
        name: String,
        blocks: List<FlowBlock>,
        procs: List<FlowProcedure>,
        quiet: Boolean = false
    ): Boolean {
        val manager = SettingsManager.getInstance(this)
        // 全局定义始终保存（就算方案还没起名，定义积木也不能丢）
        manager.saveAllProcedures(procs)
        if (mode == "module") {
            manager.saveModuleFlow(moduleKey, blocks)
            clearDraft()
            if (!quiet) Toast.makeText(this, "已保存，覆盖「${ModuleKeys.label(moduleKey)}」模块", Toast.LENGTH_SHORT).show()
            return true
        }
        if (name.isBlank()) {
            Toast.makeText(this, "请填写方案名称（定义积木已保存）", Toast.LENGTH_SHORT).show()
            return false
        }
        if (flowName.isNotBlank() && flowName != name) manager.deleteFlow(flowName)
        manager.saveFlow(FlowScheme(name = name, blocks = blocks, source = "user"))
        flowName = name
        clearDraft()
        if (!quiet) Toast.makeText(this, "已保存到「我的方案」", Toast.LENGTH_SHORT).show()
        return true
    }

    private fun save(
        name: String,
        blocksJson: String,
        procsJson: String,
        quiet: Boolean = false
    ): Boolean {
        val blocks = parseBlocks(blocksJson)
        val procs = parseProcedures(procsJson)
        if (blocks == null || procs == null) {
            if (!quiet) Toast.makeText(this, "积木数据解析失败，未保存", Toast.LENGTH_SHORT).show()
            return false
        }
        return saveData(name, blocks, procs, quiet)
    }

    /** 试跑：只执行画布内容，不保存方案/模块；草稿照常保留 */
    private fun trialRun(name: String, blocksJson: String, procsJson: String) {
        val blocks = parseBlocks(blocksJson)
        val procs = parseProcedures(procsJson)
        if (blocks == null || procs == null) {
            Toast.makeText(this, "积木数据解析失败，无法试跑", Toast.LENGTH_SHORT).show()
            return
        }
        storeDraft(blocksJson, procsJson, name)
        val service = FloatingWindowService.instance
        if (service == null) {
            Toast.makeText(this, "悬浮窗服务未启动，请先开启无障碍服务", Toast.LENGTH_LONG).show()
            return
        }
        if (mode == "module") {
            val module = try {
                DailyRoutine.TestModule.valueOf(moduleKey)
            } catch (e: Exception) {
                Toast.makeText(this, "未知模块：$moduleKey", Toast.LENGTH_SHORT).show()
                return
            }
            val label = ModuleKeys.label(moduleKey)
            Toast.makeText(this, "已开始试跑，请尽快切到游戏", Toast.LENGTH_SHORT).show()
            service.startModuleTrial(module, blocks, label, procs)
        } else {
            val trialName = name.ifBlank { flowName.ifBlank { "未命名方案" } }
            Toast.makeText(this, "已开始试跑，请尽快切到游戏", Toast.LENGTH_SHORT).show()
            service.startFlowScheme(
                FlowScheme(name = trialName, blocks = blocks, source = "user"),
                procs,
                trial = true
            )
        }
        finish()
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (pageLoaded) {
            // 只在真正编辑过（dirty）才自动保存；只是点开看一眼就返回不写任何数据
            webView.evaluateJavascript("editor.getDirtyState()") { value ->
                val raw = try {
                    if (value == null || value == "null") "" else gson.fromJson(value, String::class.java)
                } catch (e: Exception) { "" }
                if (!raw.isNullOrBlank()) {
                    try {
                        val draft = gson.fromJson(raw, FlowDraft::class.java)
                        if (draft != null) {
                            saveData(flowName, draft.blocks, draft.procedures, quiet = true)
                        }
                    } catch (e: Exception) {
                        // 解析失败时保留草稿，不动已保存数据
                    }
                }
                // 没改动不删草稿：试跑/上次未保存的内容还能回来
                finish()
            }
        } else {
            finish()
        }
    }

    inner class Bridge {
        @JavascriptInterface
        fun onEditorReady() {
            runOnUiThread { loadInitialFlow() }
        }

        @JavascriptInterface
        fun onFlowChanged(json: String, name: String, procsJson: String) {
            storeDraft(json, procsJson, name)
        }

        @JavascriptInterface
        fun onSave(name: String, json: String, procsJson: String) {
            runOnUiThread { save(name, json, procsJson, quiet = false) }
        }

        @JavascriptInterface
        fun onTestRun(name: String, json: String, procsJson: String) {
            runOnUiThread { trialRun(name, json, procsJson) }
        }

        @JavascriptInterface
        fun openImageCompare() {
            runOnUiThread {
                try {
                    compareLauncher.launch(Intent(this@FlowEditorActivity, ImageCompareActivity::class.java))
                } catch (e: Exception) {
                    Toast.makeText(this@FlowEditorActivity, "打不开图片对比界面: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun onClose(json: String, name: String, procsJson: String) {
            runOnUiThread {
                if (!json.isNullOrBlank()) {
                    val blocks = parseBlocks(json)
                    val procs = parseProcedures(procsJson)
                    if (blocks != null && procs != null) {
                        saveData(name.ifBlank { flowName }, blocks, procs, quiet = true)
                    }
                }
                // 没改动不删草稿（保留试跑内容）
                finish()
            }
        }
    }
}

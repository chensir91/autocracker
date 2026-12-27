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
import com.autoclicker.arknights.data.FlowBlock
import com.autoclicker.arknights.data.FlowDefaults
import com.autoclicker.arknights.data.FlowScheme
import com.autoclicker.arknights.data.ModuleKeys
import com.autoclicker.arknights.data.SettingsManager
import com.autoclicker.arknights.service.FloatingWindowService
import com.autoclicker.arknights.service.startFlowScheme
import com.google.gson.Gson

/**
 * 积木工坊编辑器（v3.61）：离线 Blockly 画布 + 属性字段。
 * 支持两种模式：
 * - scheme：编辑「我的方案」里的积木流程，保存后写 flow_schemes_v1
 * - module：编辑日常模块的积木流程，保存后直接覆盖内置模块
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
    private var latestJson = ""
    private var initialJson = ""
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
        val blocks: List<FlowBlock> = when (mode) {
            "module" -> FlowDefaults.effective(
                moduleKey,
                SettingsManager.getInstance(this).getModuleFlow(moduleKey)
            )
            else -> SettingsManager.getInstance(this).getAllFlows()
                .firstOrNull { it.name == flowName }?.blocks ?: emptyList()
        }
        var name = if (mode == "module") ModuleKeys.label(moduleKey) else flowName
        // 上次没保存完的草稿优先（防止 Activity 重建/WebView 重载后内容丢失）
        var blocksJson = gson.toJson(blocks)
        val draft = draftPrefs.getString("$draftKey.blocks", null)
        if (!draft.isNullOrBlank()) {
            blocksJson = draft
            if (mode != "module") {
                val draftName = draftPrefs.getString("$draftKey.name", null)
                if (!draftName.isNullOrBlank() && name.isBlank()) name = draftName
            }
        }
        initialJson = blocksJson
        val js = "editor.loadFlow(${gson.toJson(blocksJson)}, ${gson.toJson(name)}, ${mode == "scheme"})"
        webView.evaluateJavascript(js, null)
    }

    private fun clearDraft() {
        draftPrefs.edit().remove("$draftKey.blocks").remove("$draftKey.name").apply()
    }

    private fun save(name: String, json: String, test: Boolean, quiet: Boolean = false): Boolean {
        val blocks: List<FlowBlock> = try {
            gson.fromJson(json, Array<FlowBlock>::class.java)?.toList() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val manager = SettingsManager.getInstance(this)
        if (mode == "module") {
            manager.saveModuleFlow(moduleKey, blocks)
            clearDraft()
            if (!quiet) Toast.makeText(this, "已保存，覆盖「${ModuleKeys.label(moduleKey)}」模块", Toast.LENGTH_SHORT).show()
            return true
        }
        if (name.isBlank()) {
            Toast.makeText(this, "请填写方案名称", Toast.LENGTH_SHORT).show()
            return false
        }
        if (flowName.isNotBlank() && flowName != name) manager.deleteFlow(flowName)
        manager.saveFlow(FlowScheme(name = name, blocks = blocks, source = "user"))
        flowName = name
        latestJson = json
        clearDraft()
        if (!quiet) Toast.makeText(this, "已保存到「我的方案」", Toast.LENGTH_SHORT).show()
        if (test) {
            val service = FloatingWindowService.instance
            if (service == null) {
                Toast.makeText(this, "已保存；悬浮窗服务未启动，请先开启无障碍服务", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this, "已开始试跑，请尽快切到游戏", Toast.LENGTH_SHORT).show()
                service.startFlowScheme(FlowScheme(name = name, blocks = blocks, source = "user"))
                finish()
            }
        }
        return true
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (pageLoaded) {
            // 只在真正编辑过（dirty）才自动保存；只是点开看一眼就返回不写任何数据
            webView.evaluateJavascript("editor.getDirtyJson()") { value ->
                val json = try {
                    if (value == null || value == "null") "" else gson.fromJson(value, String::class.java)
                } catch (e: Exception) { "" }
                if (!json.isNullOrBlank()) {
                    save(flowName, json, false, quiet = true)
                } else {
                    clearDraft()
                }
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
        fun onFlowChanged(json: String, name: String) {
            latestJson = json
            draftPrefs.edit()
                .putString("$draftKey.blocks", json)
                .putString("$draftKey.name", name)
                .apply()
        }

        @JavascriptInterface
        fun onSave(name: String, json: String) {
            runOnUiThread { save(name, json, false) }
        }

        @JavascriptInterface
        fun onTestRun(name: String, json: String) {
            runOnUiThread { save(name, json, true) }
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
        fun onClose(json: String, name: String) {
            runOnUiThread {
                if (!json.isNullOrBlank() && (name.isNotBlank() || mode == "module")) {
                    save(name.ifBlank { flowName }, json, false, quiet = true)
                } else {
                    clearDraft()
                }
                finish()
            }
        }
    }
}

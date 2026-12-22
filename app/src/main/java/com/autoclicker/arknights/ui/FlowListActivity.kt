package com.autoclicker.arknights.ui

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.autoclicker.arknights.R
import com.autoclicker.arknights.data.FlowBlock
import com.autoclicker.arknights.data.ModuleKeys
import com.autoclicker.arknights.data.SettingsManager
import com.google.android.material.button.MaterialButton

/**
 * 积木工坊（v3.61）：主界面下方入口。
 * 列出「我的方案」和 10 个日常模块，点进去用积木编辑器修改。
 */
class FlowListActivity : AppCompatActivity() {

    private lateinit var container: LinearLayout
    private lateinit var settingsManager: SettingsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsManager = SettingsManager.getInstance(this)
        val scroll = ScrollView(this)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 40, 40, 60)
        }
        scroll.addView(container)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        container.removeAllViews()
        addTitle("积木工坊")
        addHint("像搭积木一样修改 / 创建方案与日常模块的步骤")

        addSection("我的方案")
        addAction("＋ 新建积木方案") { openEditor("scheme", "", "") }
        val flows = settingsManager.getAllFlows()
        if (flows.isEmpty()) {
            addHint("还没有方案，点上面新建一个")
        } else {
            for (flow in flows) {
                val desc = "${countBlocks(flow.blocks)} 个积木" +
                    if (flow.source == "legacy") " · 由旧点位方案迁移" else ""
                addItem(
                    title = flow.name,
                    desc = desc,
                    onClick = { openEditor("scheme", flow.name, "") },
                    onLongClick = { confirmDelete(flow.name) }
                )
            }
        }

        addSection("日常模块（保存后直接覆盖内置模块）")
        val overrides = settingsManager.getAllModuleFlows()
        for (key in ModuleKeys.ALL) {
            val overridden = overrides.containsKey(key)
            addItem(
                title = ModuleKeys.label(key),
                desc = if (overridden) "已自定义 · 点开编辑" else "内置默认 · 点开查看 / 编辑",
                onClick = { openEditor("module", ModuleKeys.label(key), key) },
                extraText = if (overridden) "恢复默认" else null,
                onExtra = { confirmReset(key) }
            )
        }
        addHint("长按方案可删除；模块点「恢复默认」回到内置流程")
    }

    private fun countBlocks(blocks: List<FlowBlock>): Int {
        var n = 0
        for (b in blocks) {
            n += 1
            n += countBlocks(b.children)
            n += countBlocks(b.elseChildren)
        }
        return n
    }

    private fun addTitle(text: String) {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 22f
            setTextColor(0xFF212121.toInt())
            setPadding(0, 0, 0, 8)
        }
        container.addView(tv)
    }

    private fun addSection(text: String) {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 16f
            setTextColor(0xFF2E7D32.toInt())
            setPadding(0, 32, 0, 8)
        }
        container.addView(tv)
    }

    private fun addHint(text: String) {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(0xFF757575.toInt())
            setPadding(0, 4, 0, 4)
        }
        container.addView(tv)
    }

    private fun addAction(text: String, onClick: () -> Unit) {
        val btn = MaterialButton(this).apply {
            this.text = text
            textSize = 14f
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 8; bottomMargin = 8 }
        }
        container.addView(btn)
    }

    private fun addItem(
        title: String,
        desc: String,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)? = null,
        extraText: String? = null,
        onExtra: (() -> Unit)? = null
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.bg_point_item)
            setPadding(24, 20, 24, 20)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 12 }
            setOnClickListener { onClick() }
            if (onLongClick != null) {
                setOnLongClickListener { onLongClick(); true }
            }
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(this).apply {
            this.text = title
            textSize = 16f
            setTextColor(0xFF212121.toInt())
        })
        texts.addView(TextView(this).apply {
            this.text = desc
            textSize = 12f
            setTextColor(0xFF757575.toInt())
            setPadding(0, 4, 0, 0)
        })
        row.addView(texts)
        if (extraText != null && onExtra != null) {
            val btn = MaterialButton(this).apply {
                this.text = extraText
                textSize = 12f
                setOnClickListener { onExtra() }
            }
            row.addView(btn)
        }
        container.addView(row)
    }

    private fun openEditor(mode: String, name: String, module: String) {
        startActivity(Intent(this, FlowEditorActivity::class.java).apply {
            putExtra(FlowEditorActivity.EXTRA_MODE, mode)
            putExtra(FlowEditorActivity.EXTRA_NAME, name)
            putExtra(FlowEditorActivity.EXTRA_MODULE, module)
        })
    }

    private fun confirmDelete(name: String) {
        AlertDialog.Builder(this)
            .setTitle("删除方案")
            .setMessage("确定删除「$name」吗？")
            .setPositiveButton("删除") { _, _ ->
                settingsManager.deleteFlow(name)
                Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
                refresh()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmReset(module: String) {
        AlertDialog.Builder(this)
            .setTitle("恢复默认")
            .setMessage("把「${ModuleKeys.label(module)}」恢复成内置默认流程？")
            .setPositiveButton("恢复") { _, _ ->
                settingsManager.resetModuleFlow(module)
                Toast.makeText(this, "已恢复默认", Toast.LENGTH_SHORT).show()
                refresh()
            }
            .setNegativeButton("取消", null)
            .show()
    }
}

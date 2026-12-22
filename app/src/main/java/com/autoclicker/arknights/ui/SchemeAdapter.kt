package com.autoclicker.arknights.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.autoclicker.arknights.R
import com.autoclicker.arknights.data.FlowScheme

/**
 * 我的方案适配器
 */
class SchemeAdapter(
    private var schemes: List<FlowScheme>,
    private val onItemClick: (FlowScheme) -> Unit,
    private val onDeleteClick: ((FlowScheme) -> Unit)? = null
) : RecyclerView.Adapter<SchemeAdapter.SchemeViewHolder>() {
    
    inner class SchemeViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvName: TextView = itemView.findViewById(R.id.tvSchemeName)
        val tvDesc: TextView = itemView.findViewById(R.id.tvSchemeDesc)
        val tvPoints: TextView = itemView.findViewById(R.id.tvSchemePoints)
        val btnLoad: ImageButton = itemView.findViewById(R.id.btnLoadScheme)
        val btnDelete: ImageButton? = itemView.findViewById(R.id.btnDeleteScheme)
    }
    
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SchemeViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_scheme, parent, false)
        return SchemeViewHolder(view)
    }
    
    override fun onBindViewHolder(holder: SchemeViewHolder, position: Int) {
        val scheme = schemes[position]
        
        holder.tvName.text = scheme.name
        
        // 格式化创建时间
        val dateFormat = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
        val dateStr = dateFormat.format(java.util.Date(scheme.createdAt))
        holder.tvDesc.text = dateStr
        
        holder.tvPoints.text = "${countBlocks(scheme.blocks)} 个积木"
        
        holder.btnLoad.setOnClickListener {
            onItemClick(scheme)
        }
        
        holder.itemView.setOnClickListener {
            onItemClick(scheme)
        }
        
        holder.btnDelete?.setOnClickListener {
            onDeleteClick?.invoke(scheme)
        }
        
        // 如果没有删除回调，隐藏删除按钮
        if (onDeleteClick == null) {
            holder.btnDelete?.visibility = View.GONE
        }
    }
    
    override fun getItemCount(): Int = schemes.size

    private fun countBlocks(blocks: List<com.autoclicker.arknights.data.FlowBlock>): Int {
        var n = 0
        for (b in blocks) {
            n += 1
            n += countBlocks(b.children)
            n += countBlocks(b.elseChildren)
        }
        return n
    }
    
    /**
     * 更新方案列表
     */
    fun updateSchemes(newSchemes: List<ClickScheme>) {
        schemes = newSchemes
        notifyDataSetChanged()
    }
}

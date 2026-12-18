package com.autoclicker.arknights.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.view.WindowManager
import android.util.Log

/**
 * 可拖动的FrameLayout
 * 用于悬浮窗的拖动功能
 */
class DraggableFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private var lastX = 0f
    private var lastY = 0f
    private var isDragging = false
    private var dragThreshold = 10f // 移动超过这个距离才算拖动

    /** 只有按在这个 View 上才开始拖动；为 null 时整块区域可拖（保持旧行为） */
    var dragHandle: View? = null
    private var touchStartedOnHandle = true

    // 回调接口
    var onDragStart: (() -> Unit)? = null
    var onDrag: ((dx: Float, dy: Float) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null
    var onTap: (() -> Unit)? = null

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.action) {
            MotionEvent.ACTION_DOWN -> {
                lastX = ev.rawX
                lastY = ev.rawY
                isDragging = false
                val handle = dragHandle
                touchStartedOnHandle = if (handle == null) {
                    true
                } else {
                    val loc = IntArray(2)
                    handle.getLocationOnScreen(loc)
                    ev.rawX >= loc[0] && ev.rawX <= loc[0] + handle.width &&
                        ev.rawY >= loc[1] && ev.rawY <= loc[1] + handle.height
                }
            }
            MotionEvent.ACTION_MOVE -> {
                // 不是从拖动把手按下的（比如在滚动的列表里），交给子控件处理
                if (!touchStartedOnHandle) return super.onInterceptTouchEvent(ev)
                val dx = Math.abs(ev.rawX - lastX)
                val dy = Math.abs(ev.rawY - lastY)
                // 如果移动距离超过阈值，拦截触摸事件用于拖动
                if (dx > dragThreshold || dy > dragThreshold) {
                    isDragging = true
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.rawX
                lastY = event.rawY
                isDragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - lastX
                val dy = event.rawY - lastY
                
                // 如果开始拖动，通知回调
                if (!isDragging) {
                    val moveDistance = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
                    if (moveDistance > dragThreshold) {
                        isDragging = true
                        onDragStart?.invoke()
                    }
                }
                
                if (isDragging) {
                    onDrag?.invoke(dx, dy)
                    lastX = event.rawX
                    lastY = event.rawY
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    onDragEnd?.invoke()
                    isDragging = false
                    return true
                } else if (event.action == MotionEvent.ACTION_UP) {
                    // 非拖动的点击
                    onTap?.invoke()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    /**
     * 是否正在拖动
     */
    fun isDragging(): Boolean = isDragging
}

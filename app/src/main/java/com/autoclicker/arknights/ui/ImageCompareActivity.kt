package com.autoclicker.arknights.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.gson.Gson
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 图片对比 / 取点界面（v3.67）
 *
 * - 右下角可移动按钮：从相册导入/切换图片
 * - 左上角可移动按钮：返回
 * - 单指点击图片：显示该点相对原图的百分比坐标和颜色
 * - 单指拖动：框一个区域，显示相对原图的百分比区域
 * - 双指：拖动 + 缩放（查看大图细节）
 * - 点信息面板：返回积木编辑器，并弹出积木类型选择菜单
 */
class ImageCompareActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_RESULT = "result"
    }

    private lateinit var root: FrameLayout
    private lateinit var compareView: CompareView
    private lateinit var popup: LinearLayout
    private lateinit var hint: TextView
    private var popupResult: String? = null
    private val gson = Gson()

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) loadImage(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        compareView = CompareView(this).apply {
            onGestureStart = { hidePopup() }
            onPointSelected = { xp, yp, color, ax, ay -> showPointPopup(xp, yp, color, ax, ay) }
            onRegionSelected = { l, t, r, b, ax, ay -> showRegionPopup(l, t, r, b, ax, ay) }
        }
        root.addView(compareView, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        hint = TextView(this).apply {
            text = "点右下角「导入/切换」选择图片\n点一下取坐标和颜色，拖动框选区域，双指缩放/移动"
            setTextColor(Color.argb(220, 255, 255, 255))
            textSize = 15f
            gravity = Gravity.CENTER
        }
        root.addView(hint, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER))

        popup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(8), dp(12), dp(8))
            elevation = dp(8).toFloat()
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.WHITE)
            }
            setOnClickListener {
                val r = popupResult
                if (!r.isNullOrBlank()) finishWithResult(r)
            }
        }
        root.addView(popup, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.START
        })

        // 左上角返回按钮（可拖动）
        val backBtn = TextView(this).apply {
            text = "←"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(33, 33, 33))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(240, 255, 255, 255))
            }
            layoutParams = FrameLayout.LayoutParams(dp(52), dp(52)).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = dp(12)
                topMargin = dp(12)
            }
            setOnClickListener { finish() }
        }
        root.addView(backBtn)
        makeDraggable(backBtn) { finish() }

        // 右下角导入/切换按钮（可拖动）
        val albumBtn = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_gallery)
            setColorFilter(Color.WHITE)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(46, 125, 50))
            }
            layoutParams = FrameLayout.LayoutParams(dp(56), dp(56)).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            setOnClickListener { pickImage.launch("image/*") }
        }
        root.addView(albumBtn)
        root.post {
            val lp = albumBtn.layoutParams as FrameLayout.LayoutParams
            lp.leftMargin = (root.width - albumBtn.width - dp(12)).coerceAtLeast(0)
            lp.topMargin = (root.height - albumBtn.height - dp(12)).coerceAtLeast(0)
            albumBtn.layoutParams = lp
        }
        makeDraggable(albumBtn) { pickImage.launch("image/*") }

        setContentView(root)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun finishWithResult(json: String) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT, json))
        finish()
    }

    /** 让按钮可拖动；没拖动时抬手算点击 */
    private fun makeDraggable(view: View, onClick: () -> Unit) {
        var downRawX = 0f
        var downRawY = 0f
        var startLeft = 0
        var startTop = 0
        var dragged = false
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    dragged = false
                    val lp = v.layoutParams as? FrameLayout.LayoutParams
                    if (lp != null) {
                        startLeft = lp.leftMargin
                        startTop = lp.topMargin
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - downRawX).toInt()
                    val dy = (ev.rawY - downRawY).toInt()
                    if (abs(dx) > slop || abs(dy) > slop) dragged = true
                    val lp = v.layoutParams as? FrameLayout.LayoutParams
                    if (lp != null) {
                        val maxLeft = max(0, root.width - v.width)
                        val maxTop = max(0, root.height - v.height)
                        lp.leftMargin = (startLeft + dx).coerceIn(0, maxLeft)
                        lp.topMargin = (startTop + dy).coerceIn(0, maxTop)
                        v.layoutParams = lp
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) onClick()
                    true
                }
                else -> true
            }
        }
    }

    private fun hidePopup() {
        popup.visibility = View.GONE
        popupResult = null
    }

    private fun label(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun showPointPopup(xPct: Float, yPct: Float, colorHex: String, anchorX: Float, anchorY: Float) {
        popup.removeAllViews()
        popup.addView(label("点坐标", 11f, Color.rgb(117, 117, 117)))
        popup.addView(label("X ${fmt(xPct)}%   Y ${fmt(yPct)}%", 16f, Color.rgb(33, 33, 33), true))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val sw = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(parseColor(colorHex))
            }
        }
        row.addView(sw, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginEnd = dp(6) })
        row.addView(label(colorHex, 14f, Color.rgb(33, 33, 33)))
        popup.addView(row)
        popup.addView(label("点这里 → 选积木插入", 11f, Color.rgb(46, 125, 50)))
        popupResult = gson.toJson(mapOf(
            "kind" to "point",
            "x" to round1(xPct),
            "y" to round1(yPct),
            "color" to colorHex
        ))
        showPopupAt(anchorX, anchorY)
    }

    private fun showRegionPopup(lPct: Float, tPct: Float, rPct: Float, bPct: Float, anchorX: Float, anchorY: Float) {
        popup.removeAllViews()
        popup.addView(label("区域", 11f, Color.rgb(117, 117, 117)))
        popup.addView(label("左 ${fmt(lPct)}%  上 ${fmt(tPct)}%", 15f, Color.rgb(33, 33, 33), true))
        popup.addView(label("右 ${fmt(rPct)}%  下 ${fmt(bPct)}%", 15f, Color.rgb(33, 33, 33), true))
        popup.addView(label("点这里 → 选积木插入", 11f, Color.rgb(46, 125, 50)))
        popupResult = gson.toJson(mapOf(
            "kind" to "region",
            "l" to round1(lPct),
            "t" to round1(tPct),
            "r" to round1(rPct),
            "b" to round1(bPct)
        ))
        showPopupAt(anchorX, anchorY)
    }

    private fun showPopupAt(anchorX: Float, anchorY: Float) {
        popup.visibility = View.VISIBLE
        popup.post {
            val w = popup.width
            val h = popup.height
            if (w <= 0 || h <= 0 || root.width <= 0) return@post
            val gap = dp(10)
            val edge = dp(8)
            var x = (anchorX + gap).toInt()
            if (x + w > root.width - edge) x = (anchorX - gap - w).toInt()
            x = x.coerceIn(edge, max(edge, root.width - w - edge))
            var y = (anchorY - h / 2f).toInt()
            y = y.coerceIn(edge, max(edge, root.height - h - edge))
            val lp = popup.layoutParams as FrameLayout.LayoutParams
            lp.gravity = Gravity.TOP or Gravity.START
            lp.leftMargin = x
            lp.topMargin = y
            popup.layoutParams = lp
        }
    }

    private fun parseColor(hex: String): Int = try {
        Color.parseColor(hex)
    } catch (e: Exception) {
        Color.GRAY
    }

    private fun round1(v: Float): Float = (v * 10f).roundToInt() / 10f

    private fun fmt(v: Float): String {
        val r = round1(v)
        return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
    }

    private fun loadImage(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                Toast.makeText(this, "这个文件不是图片", Toast.LENGTH_SHORT).show()
                return
            }
            var sample = 1
            val maxDim = 3200
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (bmp == null) {
                Toast.makeText(this, "图片读取失败", Toast.LENGTH_SHORT).show()
                return
            }
            hidePopup()
            hint.visibility = View.GONE
            compareView.setBitmapAndReset(bmp)
        } catch (e: Exception) {
            Toast.makeText(this, "图片读取失败: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 图片显示控件：缩放/平移 + 点选/框选。
     * 单指移动是选区；双指才平移和缩放。
     */
    @SuppressLint("ViewConstructor")
    private class CompareView(context: Context) : View(context) {

        var onGestureStart: (() -> Unit)? = null
        var onPointSelected: ((Float, Float, String, Float, Float) -> Unit)? = null
        var onRegionSelected: ((Float, Float, Float, Float, Float, Float) -> Unit)? = null

        private var bitmap: Bitmap? = null
        private var fitScale = 1f
        private var scale = 1f
        private var offsetX = 0f
        private var offsetY = 0f

        private var selPoint: PointF? = null
        private var selRect: RectF? = null

        private var downViewX = 0f
        private var downViewY = 0f
        private var downImageX = 0f
        private var downImageY = 0f
        private var dragging = false
        private var ignoreUntilUp = false
        private var pinching = false
        private var pinchStartDist = 0f
        private var pinchStartScale = 0f
        private var pinchWorldX = 0f
        private var pinchWorldY = 0f

        private val fillPaint = Paint().apply {
            color = Color.argb(70, 76, 175, 80)
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint().apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 3f * context.resources.displayMetrics.density
            isAntiAlias = true
        }
        private val pointPaint = Paint().apply {
            color = Color.rgb(255, 82, 82)
            style = Paint.Style.FILL
            isAntiAlias = true
        }
        private val slop = ViewConfiguration.get(context).scaledTouchSlop

        fun setBitmapAndReset(bmp: Bitmap) {
            bitmap = bmp
            selPoint = null
            selRect = null
            if (width > 0 && height > 0) resetFit()
            invalidate()
        }

        private fun resetFit() {
            val b = bitmap ?: return
            if (width <= 0 || height <= 0) return
            fitScale = min(width.toFloat() / b.width, height.toFloat() / b.height)
            scale = fitScale
            offsetX = (width - b.width * scale) / 2f
            offsetY = (height - b.height * scale) / 2f
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            resetFit()
        }

        private fun toImageRaw(x: Float, y: Float): PointF =
            PointF((x - offsetX) / scale, (y - offsetY) / scale)

        private fun toImageClamped(x: Float, y: Float): PointF {
            val b = bitmap ?: return PointF(0f, 0f)
            val p = toImageRaw(x, y)
            p.x = p.x.coerceIn(0f, b.width - 1f)
            p.y = p.y.coerceIn(0f, b.height - 1f)
            return p
        }

        private fun toView(ix: Float, iy: Float): PointF =
            PointF(ix * scale + offsetX, iy * scale + offsetY)

        private fun distance(ev: MotionEvent): Float {
            if (ev.pointerCount < 2) return 0f
            val dx = (ev.getX(0) - ev.getX(1)).toDouble()
            val dy = (ev.getY(0) - ev.getY(1)).toDouble()
            return Math.hypot(dx, dy).toFloat()
        }

        private fun startPinch(ev: MotionEvent) {
            if (ev.pointerCount < 2) return
            pinchStartDist = distance(ev)
            pinchStartScale = scale
            val fx = (ev.getX(0) + ev.getX(1)) / 2f
            val fy = (ev.getY(0) + ev.getY(1)) / 2f
            pinchWorldX = (fx - offsetX) / scale
            pinchWorldY = (fy - offsetY) / scale
        }

        private fun updatePinch(ev: MotionEvent) {
            if (ev.pointerCount < 2 || pinchStartDist <= 0f) return
            val fx = (ev.getX(0) + ev.getX(1)) / 2f
            val fy = (ev.getY(0) + ev.getY(1)) / 2f
            val newScale = (pinchStartScale * distance(ev) / pinchStartDist)
                .coerceIn(fitScale * 0.4f, fitScale * 10f)
            scale = newScale
            offsetX = fx - pinchWorldX * scale
            offsetY = fy - pinchWorldY * scale
            invalidate()
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val b = bitmap ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    onGestureStart?.invoke()
                    selPoint = null
                    selRect = null
                    dragging = false
                    pinching = false
                    ignoreUntilUp = false
                    downViewX = event.x
                    downViewY = event.y
                    val p = toImageClamped(event.x, event.y)
                    downImageX = p.x
                    downImageY = p.y
                    invalidate()
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (event.pointerCount >= 2) {
                        dragging = false
                        pinching = true
                        selRect = null
                        selPoint = null
                        startPinch(event)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pinching && event.pointerCount >= 2) {
                        updatePinch(event)
                    } else if (!pinching && !ignoreUntilUp && event.pointerCount == 1) {
                        val dist = Math.hypot(
                            (event.x - downViewX).toDouble(),
                            (event.y - downViewY).toDouble()
                        ).toFloat()
                        if (!dragging && dist > slop) dragging = true
                        if (dragging) {
                            val p = toImageClamped(event.x, event.y)
                            selRect = RectF(
                                min(downImageX, p.x), min(downImageY, p.y),
                                max(downImageX, p.x), max(downImageY, p.y)
                            )
                            invalidate()
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (pinching && event.pointerCount - 1 < 2) {
                        pinching = false
                        ignoreUntilUp = true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (pinching) {
                        pinching = false
                        ignoreUntilUp = true
                    }
                    if (ignoreUntilUp) {
                        ignoreUntilUp = false
                        dragging = false
                        return true
                    }
                    if (dragging) {
                        dragging = false
                        val r = selRect
                        if (r != null && (r.width() > 1f || r.height() > 1f)) {
                            val lp = r.left / b.width * 100f
                            val tp = r.top / b.height * 100f
                            val rp = r.right / b.width * 100f
                            val bp = r.bottom / b.height * 100f
                            val anchor = toView(r.right, (r.top + r.bottom) / 2f)
                            onRegionSelected?.invoke(lp, tp, rp, bp, anchor.x, anchor.y)
                        }
                    } else {
                        val raw = toImageRaw(event.x, event.y)
                        if (raw.x >= 0f && raw.x < b.width && raw.y >= 0f && raw.y < b.height) {
                            val ix = raw.x.toInt().coerceIn(0, b.width - 1)
                            val iy = raw.y.toInt().coerceIn(0, b.height - 1)
                            val c = b.getPixel(ix, iy)
                            val hex = String.format("#%06X", 0xFFFFFF and c)
                            val xp = raw.x / b.width * 100f
                            val yp = raw.y / b.height * 100f
                            selPoint = PointF(raw.x, raw.y)
                            selRect = null
                            invalidate()
                            val anchor = toView(raw.x, raw.y)
                            onPointSelected?.invoke(xp, yp, hex, anchor.x, anchor.y)
                        }
                    }
                }
            }
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val b = bitmap ?: return
            val dest = RectF(offsetX, offsetY, offsetX + b.width * scale, offsetY + b.height * scale)
            canvas.drawBitmap(b, null, dest, null)

            val r = selRect
            if (r != null) {
                val v = RectF(
                    offsetX + r.left * scale, offsetY + r.top * scale,
                    offsetX + r.right * scale, offsetY + r.bottom * scale
                )
                canvas.drawRect(v, fillPaint)
                canvas.drawRect(v, strokePaint)
            }
            val p = selPoint
            if (p != null) {
                val cx = offsetX + p.x * scale
                val cy = offsetY + p.y * scale
                val radius = 7f * resources.displayMetrics.density
                canvas.drawCircle(cx, cy, radius, pointPaint)
                canvas.drawCircle(cx, cy, radius, strokePaint)
                val len = 16f * resources.displayMetrics.density
                canvas.drawLine(cx - len, cy, cx + len, cy, strokePaint)
                canvas.drawLine(cx, cy - len, cx, cy + len, strokePaint)
            }
        }
    }
}

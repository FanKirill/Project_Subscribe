package ru.kubsu.subscriptionmanager

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

internal class Ui(private val context: Context) {
    val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
        Configuration.UI_MODE_NIGHT_YES
    val background = tone("#F5F5FB", "#11121C")
    val surface = tone("#FFFFFF", "#1C1D2B")
    val text = tone("#18182E", "#F5F2FF")
    val muted = tone("#66667D", "#B6B4CD")
    val line = tone("#E7E6F1", "#343448")
    val accent = tone("#5041C4", "#C2B8FF")
    val tint = tone("#EEEBFF", "#332A5C")
    val danger = tone("#A72746", "#FF9BB0")
    val amber = tone("#845209", "#F7C575")
    val green = tone("#207254", "#82DDB4")
    val white = Color.WHITE
    val graph = listOf("#7D6AEA", "#40B9A1", "#F4A567", "#4D92E9", "#E17BB2", "#A9BD52")
        .map(Color::parseColor)

    fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
    private fun tone(light: String, dark: String) = Color.parseColor(if (night) dark else light)

    fun fill(color: Int, radius: Int, borders: Int = Color.TRANSPARENT) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        if (borders != Color.TRANSPARENT) setStroke(dp(1), borders)
    }

    fun gradient() = GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.parseColor("#30267E"), Color.parseColor("#5141BA"), Color.parseColor("#6755DD")))
        .apply { cornerRadius = dp(27).toFloat() }

    fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    fun row() = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    fun pad(view: View, horizontal: Int, vertical: Int) =
        view.setPadding(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical))

    fun label(value: String, size: Int, color: Int = text, weight: Boolean = false) =
        TextView(context).apply {
            text = value
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size.toFloat())
            typeface = Typeface.create(if (weight) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            includeFontPadding = false
        }

    fun button(value: String, primary: Boolean = false, action: () -> Unit): TextView =
        label(value, 15, if (primary) white else accent, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            minWidth = dp(48)
            pad(this, 14, 8)
            val color = if (primary) Color.parseColor("#5748CA") else tint
            background = RippleDrawable(ColorStateList.valueOf(0x267d6aeb), fill(color, 15), null)
            setOnClickListener { action() }
        }

    fun add(parent: LinearLayout, view: View, gap: Int = 0, height: Int = -2) {
        parent.addView(view, LinearLayout.LayoutParams(-1, if (height < 0) height else dp(height))
            .apply { topMargin = dp(gap) })
    }

    fun weight(parent: LinearLayout, view: View) =
        parent.addView(view, LinearLayout.LayoutParams(0, -2, 1f))

    fun card(radius: Int = 23): LinearLayout = column().apply {
        background = fill(surface, radius, line)
        pad(this, 16, 16)
    }

    fun divider() = View(context).apply { setBackgroundColor(line) }

    fun chart(slices: List<Pair<Int, Float>>) = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val centerX = width / 2f
            val centerY = height / 2f
            val radius = min(width, height) * 0.365f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = min(width, height) * 0.14f
            val bounds = RectF(centerX - radius, centerY - radius, centerX + radius, centerY + radius)
            paint.color = line
            canvas.drawOval(bounds, paint)
            var start = -90f
            for ((color, fraction) in slices) {
                val sweep = 360f * fraction
                val gap = if (slices.size == 1) 0f else min(3f, sweep / 4f)
                paint.color = color
                canvas.drawArc(bounds, start + gap / 2, sweep - gap, false, paint)
                start += sweep
            }
        }
    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun orbit() = object : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            val x = width * .91f
            val y = height * .48f
            val unit = min(width, height) * .32f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1).toFloat()
            repeat(4) { i ->
                paint.color = Color.argb(48 - i * 7, 236, 226, 255)
                canvas.drawCircle(x, y, unit + i * unit * .32f, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = 0x66D9D0FF
            canvas.drawCircle(x - unit * .94f, y - unit * .35f, dp(3).toFloat(), paint)
            canvas.drawCircle(x + unit * .31f, y + unit * 1.49f, dp(2).toFloat(), paint)
        }
    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
}

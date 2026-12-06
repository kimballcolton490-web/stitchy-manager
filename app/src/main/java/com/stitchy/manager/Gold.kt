package com.stitchy.manager

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

object Gold {
    val BG = 0xFF0C0904.toInt()
    val PANEL = 0xFF171106.toInt()
    val SURFACE = 0xFF241B09.toInt()
    val GOLD = 0xFFFFC83D.toInt()
    val GOLD_DIM = 0xFFB8892B.toInt()
    val GOLD_PALE = 0xFFFFE9A8.toInt()
    val TEXT = 0xFFF6EBCB.toInt()
    val TEXT_DIM = 0xFFB3A579.toInt()
    val DANGER = 0xFFE5604A.toInt()
    const val SELECT = 0x44FFC83D
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.rounded(fill: Int, radiusDp: Int, stroke: Int = 0, strokeDp: Int = 0): GradientDrawable {
    val g = GradientDrawable()
    g.setColor(fill)
    g.cornerRadius = dp(radiusDp).toFloat()
    if (strokeDp > 0) g.setStroke(dp(strokeDp), stroke)
    return g
}

fun Context.label(text: String, sizeSp: Float = 16f, color: Int = Gold.TEXT, bold: Boolean = false): TextView {
    val t = TextView(this)
    t.text = text
    t.textSize = sizeSp
    t.setTextColor(color)
    if (bold) t.typeface = Typeface.DEFAULT_BOLD
    return t
}

fun Context.goldButton(text: String, filled: Boolean = true, onClick: () -> Unit): Button {
    val b = Button(this)
    b.text = text
    b.isAllCaps = false
    b.textSize = 14f
    b.setTextColor(if (filled) Gold.BG else Gold.GOLD)
    b.background = rounded(if (filled) Gold.GOLD else Gold.SURFACE, 12, Gold.GOLD_DIM, 1)
    b.minHeight = dp(48)
    b.minimumHeight = dp(48)
    b.minWidth = dp(48)
    b.minimumWidth = dp(48)
    b.setPadding(dp(10), dp(4), dp(10), dp(4))
    b.setOnClickListener { onClick() }
    return b
}

fun humanSize(b: Long): String {
    if (b < 1024) return "$b B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = b.toDouble()
    var i = -1
    while (v >= 1024 && i < units.size - 1) {
        v /= 1024
        i++
    }
    return String.format(Locale.US, "%.1f %s", v, units[i])
}

fun fmtDate(ms: Long): String {
    if (ms <= 0) return "-"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
}

package com.stitchy.manager

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Environment
import android.os.StatFs
import android.view.Gravity
import android.view.View
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class RingView(ctx: Context) : View(ctx) {
    var fraction = 0f
    var centerText = ""
    var subText = ""
    private val stroke = ctx.dp(14).toFloat()
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = Paint(Paint.ANTI_ALIAS_FLAG)
    private val small = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        track.style = Paint.Style.STROKE
        track.strokeWidth = stroke
        track.color = 0x330C0904
        arc.style = Paint.Style.STROKE
        arc.strokeWidth = stroke
        arc.strokeCap = Paint.Cap.ROUND
        arc.color = Gold.BG
        big.color = Gold.BG
        big.textAlign = Paint.Align.CENTER
        big.textSize = ctx.dp(34).toFloat()
        big.typeface = Typeface.DEFAULT_BOLD
        small.color = Gold.BG
        small.textAlign = Paint.Align.CENTER
        small.textSize = ctx.dp(13).toFloat()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = stroke / 2f + 2f
        val r = RectF(pad, pad, width - pad, height - pad)
        canvas.drawArc(r, 0f, 360f, false, track)
        canvas.drawArc(r, -90f, 360f * fraction.coerceIn(0f, 1f), false, arc)
        canvas.drawText(centerText, width / 2f, height / 2f + big.textSize * 0.2f, big)
        canvas.drawText(subText, width / 2f, height / 2f + big.textSize * 0.2f + small.textSize * 1.6f, small)
    }
}

@SuppressLint("ViewConstructor")
class HomeView(private val act: MainActivity, private val onTile: (String) -> Unit) : LinearLayout(act) {
    private val ring = RingView(act)
    private val stats = act.label("", 17f, Gold.BG, true)

    private val tiles = listOf(
        Triple("main", "Main storage", "SD"),
        Triple("obb", "Android/obb", "OBB"),
        Triple("data", "Android/data", "DATA"),
        Triple("dl", "Downloads", "DL"),
        Triple("apps", "Apps", "APK"),
        Triple("marks", "Bookmarks", "★"),
        Triple("diag", "Diagnostics", "i")
    )

    init {
        orientation = LinearLayout.VERTICAL

        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER
        val g = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Gold.GOLD_PALE, Gold.GOLD))
        g.cornerRadii = floatArrayOf(
            act.dp(18).toFloat(), act.dp(18).toFloat(), act.dp(18).toFloat(), act.dp(18).toFloat(),
            0f, 0f, 0f, 0f
        )
        header.background = g
        header.setPadding(act.dp(24), act.dp(16), act.dp(24), act.dp(16))
        header.addView(ring, LinearLayout.LayoutParams(act.dp(170), act.dp(170)))
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(act.dp(28), 0, 0, 0)
        col.addView(stats)
        col.addView(act.goldButton("Analyze space", filled = true) { onTile("analyze") })
        header.addView(col, LinearLayout.LayoutParams(WRAP, WRAP))
        addView(header, LinearLayout.LayoutParams(MATCH, 0, 0.42f))

        val grid = GridLayout(act)
        grid.columnCount = 4
        for ((key, name, badge) in tiles) {
            val cell = LinearLayout(act)
            cell.orientation = LinearLayout.VERTICAL
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.setPadding(act.dp(8), act.dp(14), act.dp(8), act.dp(10))
            val circle = TextView(act)
            circle.text = badge
            circle.textSize = 15f
            circle.typeface = Typeface.DEFAULT_BOLD
            circle.gravity = Gravity.CENTER
            circle.setTextColor(Gold.BG)
            val o = GradientDrawable()
            o.shape = GradientDrawable.OVAL
            o.setColor(Gold.GOLD)
            o.setStroke(act.dp(3), Gold.GOLD_PALE)
            circle.background = o
            cell.addView(circle, LinearLayout.LayoutParams(act.dp(72), act.dp(72)))
            val lbl = act.label(name, 15f, Gold.TEXT)
            lbl.gravity = Gravity.CENTER
            val llp = LinearLayout.LayoutParams(WRAP, WRAP)
            llp.topMargin = act.dp(8)
            cell.addView(lbl, llp)
            cell.setOnClickListener { onTile(key) }
            val lp = GridLayout.LayoutParams()
            lp.width = 0
            lp.height = WRAP
            lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            grid.addView(cell, lp)
        }
        val sv = ScrollView(act)
        sv.addView(grid)
        val slp = LinearLayout.LayoutParams(MATCH, 0, 0.58f)
        slp.topMargin = act.dp(14)
        addView(sv, slp)
        refresh()
    }

    fun refresh() {
        try {
            val sf = StatFs(Environment.getExternalStorageDirectory().path)
            val total = sf.totalBytes
            val free = sf.availableBytes
            val used = total - free
            ring.fraction = if (total > 0) used.toFloat() / total.toFloat() else 0f
            ring.centerText = "${(ring.fraction * 100).toInt()}%"
            ring.subText = "Main storage"
            stats.text = "Total   ${humanSize(total)}\nUsed    ${humanSize(used)}\nFree    ${humanSize(free)}\n"
        } catch (e: Exception) {
            stats.text = "Storage size unavailable"
        }
        ring.invalidate()
    }
}

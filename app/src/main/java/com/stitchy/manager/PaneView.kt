package com.stitchy.manager

import android.annotation.SuppressLint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

@SuppressLint("ViewConstructor")
class PaneView(private val act: MainActivity, val paneIndex: Int) : LinearLayout(act) {
    val stack = ArrayList<FsNode>()
    var items: List<FsNode> = emptyList()
    val selected = LinkedHashSet<String>()
    var showHidden = false
    var sortMode = 0 // 0 name, 1 size, 2 date

    private val pathView = act.label("", 15f, Gold.GOLD_PALE)
    private val listView = ListView(act)
    private val adapter = Adapter()

    val current: FsNode? get() = stack.lastOrNull()

    init {
        orientation = LinearLayout.VERTICAL
        setPadding(act.dp(6), act.dp(6), act.dp(6), act.dp(6))
        pathView.maxLines = 1
        pathView.ellipsize = TextUtils.TruncateAt.START
        pathView.setPadding(act.dp(10), act.dp(8), act.dp(10), act.dp(8))
        pathView.background = act.rounded(Gold.SURFACE, 10)
        addView(pathView, LinearLayout.LayoutParams(MATCH, WRAP))
        listView.divider = null
        listView.selector = ColorDrawable(0)
        listView.adapter = adapter
        listView.setOnItemClickListener { _, _, pos, _ -> onTap(items[pos]) }
        listView.setOnItemLongClickListener { _, _, pos, _ ->
            act.setActive(paneIndex)
            toggle(items[pos])
            true
        }
        val lp = LinearLayout.LayoutParams(MATCH, 0, 1f)
        lp.topMargin = act.dp(6)
        addView(listView, lp)
        setActive(false)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.action == MotionEvent.ACTION_DOWN) act.setActive(paneIndex)
        return super.dispatchTouchEvent(ev)
    }

    fun setActive(a: Boolean) {
        background = act.rounded(Gold.BG, 14, if (a) Gold.GOLD else Gold.SURFACE, if (a) 3 else 1)
    }

    private fun onTap(n: FsNode) {
        act.setActive(paneIndex)
        if (n is LinkNode) {
            n.onOpen()
            return
        }
        if (selected.isNotEmpty()) {
            toggle(n)
            return
        }
        if (n.isDir) push(n) else act.openFile(n)
    }

    fun toggle(n: FsNode) {
        if (n is LinkNode) return
        if (!selected.remove(n.path)) selected.add(n.path)
        adapter.notifyDataSetChanged()
    }

    fun selectedNodes(): List<FsNode> = items.filter { it !is LinkNode && it.path in selected }

    fun selectAll() {
        items.forEach { if (it !is LinkNode) selected.add(it.path) }
        adapter.notifyDataSetChanged()
    }

    fun invertSelection() {
        items.forEach { if (it !is LinkNode) toggleQuiet(it) }
        adapter.notifyDataSetChanged()
    }

    private fun toggleQuiet(n: FsNode) {
        if (!selected.remove(n.path)) selected.add(n.path)
    }

    fun clearSelection() {
        selected.clear()
        adapter.notifyDataSetChanged()
    }

    fun push(n: FsNode) {
        if (n.list() == null) {
            act.toast("Can't read ${n.name}")
            return
        }
        stack.add(n)
        selected.clear()
        refresh()
    }

    fun setStack(nodes: List<FsNode>) {
        stack.clear()
        stack.addAll(nodes)
        selected.clear()
        refresh()
    }

    fun up() {
        val top = current ?: return
        if (stack.size > 1) {
            stack.removeAt(stack.size - 1)
            selected.clear()
            refresh()
            return
        }
        val f = top.rawFile
        val parent = f?.parentFile
        val inVolume = act.volumeRoots.any { top.path.startsWith("$it/") }
        if (f != null && parent != null && inVolume && parent.listFiles() != null) {
            stack[0] = RawNode(parent)
            selected.clear()
            refresh()
        } else {
            showRoots()
        }
    }

    fun showRoots() {
        stack.clear()
        selected.clear()
        refresh()
    }

    fun refresh() {
        val cur = current
        if (cur == null) {
            items = act.rootItems()
            pathView.text = "Storage roots"
            adapter.notifyDataSetChanged()
            return
        }
        val kids = cur.list()
        if (kids == null) {
            act.toast("Can't read ${cur.name}")
            showRoots()
            return
        }
        val filtered = if (showHidden) kids else kids.filter { !it.name.startsWith(".") }
        val cmp: Comparator<FsNode> = when (sortMode) {
            1 -> compareByDescending<FsNode> { it.size }
            2 -> compareByDescending<FsNode> { it.modified }
            else -> compareBy<FsNode> { it.name.lowercase() }
        }
        items = filtered.sortedWith(compareByDescending<FsNode> { it.isDir }.then(cmp))
        val paths = items.map { it.path }.toSet()
        selected.retainAll(paths)
        val where = if (stack.size == 1) cur.path else stack.joinToString(" / ") { it.name }
        pathView.text = "$where   (${items.size})"
        adapter.notifyDataSetChanged()
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val n = items[position]
            val row = (convertView as? LinearLayout) ?: buildRow()
            val badge = row.getChildAt(0) as TextView
            val col = row.getChildAt(1) as LinearLayout
            val name = col.getChildAt(0) as TextView
            val sub = col.getChildAt(1) as TextView

            val ext = n.name.substringAfterLast('.', "").lowercase()
            val (txt, bg, fg) = when {
                n is LinkNode -> Triple("★", Gold.GOLD, Gold.BG)
                n.isDir -> Triple("DIR", Gold.GOLD, Gold.BG)
                ext == "apk" -> Triple("APK", Gold.GOLD_PALE, Gold.BG)
                ext == "obb" -> Triple("OBB", Gold.GOLD_PALE, Gold.BG)
                ext in MainActivity.ZIP_EXT -> Triple("ZIP", Gold.GOLD_DIM, Gold.BG)
                else -> Triple(if (ext.isEmpty()) "FILE" else ext.take(4).uppercase(), Gold.SURFACE, Gold.GOLD)
            }
            badge.text = txt
            badge.setTextColor(fg)
            badge.background = act.rounded(bg, 8, Gold.GOLD_DIM, 1)
            name.text = n.name
            sub.text = when {
                n is LinkNode -> n.sub
                n.isDir -> "folder  ·  ${fmtDate(n.modified)}"
                else -> "${humanSize(n.size)}  ·  ${fmtDate(n.modified)}"
            }
            val sel = n !is LinkNode && n.path in selected
            row.background = if (sel) act.rounded(Gold.SELECT, 10, Gold.GOLD, 2) else null
            return row
        }

        private fun buildRow(): LinearLayout {
            val row = LinearLayout(act)
            row.orientation = LinearLayout.HORIZONTAL
            row.gravity = android.view.Gravity.CENTER_VERTICAL
            row.setPadding(act.dp(8), act.dp(8), act.dp(8), act.dp(8))
            val badge = TextView(act)
            badge.textSize = 12f
            badge.typeface = Typeface.DEFAULT_BOLD
            badge.gravity = android.view.Gravity.CENTER
            row.addView(badge, LinearLayout.LayoutParams(act.dp(56), act.dp(40)))
            val col = LinearLayout(act)
            col.orientation = LinearLayout.VERTICAL
            val name = act.label("", 17f, Gold.TEXT)
            name.maxLines = 1
            name.ellipsize = TextUtils.TruncateAt.MIDDLE
            val sub = act.label("", 13f, Gold.TEXT_DIM)
            sub.maxLines = 1
            col.addView(name)
            col.addView(sub)
            val clp = LinearLayout.LayoutParams(0, WRAP, 1f)
            clp.leftMargin = act.dp(12)
            row.addView(col, clp)
            return row
        }
    }
}

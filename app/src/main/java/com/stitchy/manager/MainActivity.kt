package com.stitchy.manager

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.security.MessageDigest

typealias DialogAction = Pair<String, (Dialog) -> Unit>

class MainActivity : Activity() {

    companion object {
        const val INSTALL_ACTION = "com.stitchy.manager.INSTALL_RESULT"
        const val REQ_TREE = 77
        const val REQ_LEGACY_PERM = 78
        val TEXT_EXT = setOf(
            "txt", "log", "json", "xml", "ini", "cfg", "conf", "properties", "md", "csv", "smali",
            "java", "kt", "js", "html", "htm", "css", "yml", "yaml", "sh", "lua", "py", "toml",
            "gradle", "bat", "c", "cpp", "h", "rc", "cs"
        )
        val IMG_EXT = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
        val ZIP_EXT = setOf("zip", "jar", "obb", "apks", "xapk", "mcpack")
    }

    lateinit var store: SafStore
    private lateinit var panes: List<PaneView>
    private lateinit var banner: LinearLayout
    private lateinit var browser: LinearLayout
    private lateinit var home: HomeView
    private var activeIdx = 0
    val volumeRoots = ArrayList<String>()
    private val ui = Handler(Looper.getMainLooper())
    private var pendingKind: String? = null
    private var pendingSub: String? = null

    private val ap: PaneView get() = panes[activeIdx]
    private val other: PaneView get() = panes[1 - activeIdx]

    private val installReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(confirm)
                    }
                }
                PackageInstaller.STATUS_SUCCESS -> toast("Installed")
                else -> toast("Install failed: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
            }
        }
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SafStore(this)
        computeVolumes()
        window.statusBarColor = Gold.BG
        window.navigationBarColor = Gold.BG

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(Gold.BG)
        root.setPadding(dp(10), dp(8), dp(10), dp(8))

        val title = label("✦  Stitchy Manager", 24f, Gold.GOLD, true)
        root.addView(title)

        banner = LinearLayout(this)
        banner.orientation = LinearLayout.HORIZONTAL
        banner.gravity = Gravity.CENTER_VERTICAL
        banner.background = rounded(Gold.SURFACE, 10, Gold.DANGER, 2)
        banner.setPadding(dp(12), dp(6), dp(12), dp(6))
        val bt = label("All files access is OFF - Stitchy can only see its own folder.", 14f, Gold.TEXT)
        banner.addView(bt, LinearLayout.LayoutParams(0, WRAP, 1f))
        banner.addView(goldButton("Grant") { requestAllFiles() })
        val blp = LinearLayout.LayoutParams(MATCH, WRAP)
        blp.topMargin = dp(4)
        browser = LinearLayout(this)
        browser.orientation = LinearLayout.VERTICAL
        browser.addView(banner, blp)

        browser.addView(buildToolbar(), LinearLayout.LayoutParams(MATCH, WRAP))

        val paneBox = LinearLayout(this)
        paneBox.orientation =
            if (resources.configuration.screenWidthDp >= 700) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        panes = listOf(PaneView(this, 0), PaneView(this, 1))
        for (p in panes) {
            val lp = LinearLayout.LayoutParams(
                if (paneBox.orientation == LinearLayout.HORIZONTAL) 0 else MATCH,
                if (paneBox.orientation == LinearLayout.HORIZONTAL) MATCH else 0,
                1f
            )
            lp.setMargins(dp(3), dp(3), dp(3), dp(3))
            paneBox.addView(p, lp)
        }
        browser.addView(paneBox, LinearLayout.LayoutParams(MATCH, 0, 1f))
        home = HomeView(this) { key -> onHomeTile(key) }
        root.addView(home, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(browser, LinearLayout.LayoutParams(MATCH, 0, 1f))
        browser.visibility = View.GONE
        setContentView(root)

        registerReceiver(installReceiver, IntentFilter(INSTALL_ACTION))
        panes.forEach { it.showRoots() }
        setActive(0)
        if (!allFilesGranted()) requestAllFiles()
    }

    override fun onResume() {
        super.onResume()
        banner.visibility = if (allFilesGranted()) View.GONE else View.VISIBLE
        if (::panes.isInitialized) panes.forEach { it.refresh() }
        if (::home.isInitialized) home.refresh()
    }

    private fun showBrowser() {
        home.visibility = View.GONE
        browser.visibility = View.VISIBLE
    }

    private fun showHome() {
        browser.visibility = View.GONE
        home.visibility = View.VISIBLE
        home.refresh()
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (browser.visibility == View.VISIBLE) {
            if (ap.current != null) ap.up() else showHome()
        } else {
            super.onBackPressed()
        }
    }

    private fun onHomeTile(key: String) {
        val base = Environment.getExternalStorageDirectory()
        when (key) {
            "main" -> { showBrowser(); openRaw(base.absolutePath) }
            "obb" -> { showBrowser(); openProtected("obb") }
            "data" -> { showBrowser(); openProtected("data") }
            "dl" -> { showBrowser(); openRaw(File(base, "Download").absolutePath) }
            "apps" -> { showBrowser(); showApps() }
            "marks" -> { showBrowser(); ap.showRoots() }
            "analyze" -> { showBrowser(); openRaw(base.absolutePath); analyzeHere() }
            "diag" -> showDiagnostics()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(installReceiver)
        } catch (e: Exception) {
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_TREE || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) {
            toast("Could not keep that grant: ${e.message}")
            return
        }
        store.addTree(uri)
        toast("Granted: " + DocumentsContract.getTreeDocumentId(uri))
        val kind = pendingKind
        pendingKind = null
        if (kind != null) openProtected(kind, pendingSub) else panes.forEach { if (it.current == null) it.refresh() }
    }

    // ---------------------------------------------------------------- permissions

    private fun allFilesGranted(): Boolean =
        checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager())

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        banner.visibility = if (allFilesGranted()) View.GONE else View.VISIBLE
        panes.forEach { it.refresh() }
        home.refresh()
    }

    private fun requestAllFiles() {
        if (checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                arrayOf(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                ), REQ_LEGACY_PERM
            )
            return
        }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                } catch (e2: Exception) {
                    info(
                        "All files access",
                        "This system has no 'All files access' settings screen that Stitchy could open.\n\n" +
                            "Stitchy still works on folders you grant through the folder picker (Roots > Grant folder access)."
                    )
                }
            }
        } else {
            requestPermissions(
                arrayOf(
                    android.Manifest.permission.READ_EXTERNAL_STORAGE,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                ), REQ_LEGACY_PERM
            )
        }
    }

    // ---------------------------------------------------------------- tiny UI kit

    fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun btn(text: String, f: (Dialog) -> Unit): DialogAction = text to f

    private fun vbox(vararg views: View): LinearLayout {
        val l = LinearLayout(this)
        l.orientation = LinearLayout.VERTICAL
        for (v in views) {
            val lp = LinearLayout.LayoutParams(MATCH, WRAP)
            lp.topMargin = dp(4)
            l.addView(v, lp)
        }
        return l
    }

    private fun panel(title: String, body: View, actions: List<DialogAction>, tall: Boolean = false): Dialog {
        val d = Dialog(this)
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(20), dp(16), dp(20), dp(16))
        root.background = rounded(Gold.PANEL, 18, Gold.GOLD, 2)
        root.addView(label(title, 21f, Gold.GOLD, true))
        val blp = if (tall) LinearLayout.LayoutParams(MATCH, 0, 1f) else LinearLayout.LayoutParams(MATCH, WRAP)
        blp.topMargin = dp(12)
        blp.bottomMargin = dp(12)
        root.addView(body, blp)
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        for ((t, f) in actions) {
            val b = goldButton(t) { f(d) }
            val lp = LinearLayout.LayoutParams(0, WRAP, 1f)
            lp.leftMargin = dp(4)
            lp.rightMargin = dp(4)
            row.addView(b, lp)
        }
        root.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        d.setContentView(root)
        val dm = resources.displayMetrics
        d.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        d.window?.setLayout((dm.widthPixels * 0.8).toInt(), if (tall) (dm.heightPixels * 0.9).toInt() else WRAP)
        d.show()
        return d
    }

    private fun styledEdit(initial: String, hint: String): EditText {
        val et = EditText(this)
        et.setText(initial)
        et.hint = hint
        et.setTextColor(Gold.TEXT)
        et.setHintTextColor(Gold.TEXT_DIM)
        et.textSize = 17f
        et.setPadding(dp(12), dp(10), dp(12), dp(10))
        et.background = rounded(Gold.SURFACE, 10, Gold.GOLD_DIM, 1)
        return et
    }

    private fun mono(text: String, size: Float = 13f): TextView {
        val t = label(text, size, Gold.TEXT)
        t.typeface = Typeface.MONOSPACE
        t.setTextIsSelectable(true)
        return t
    }

    fun ask(title: String, hint: String, initial: String, onOk: (String) -> Unit) {
        val et = styledEdit(initial, hint)
        et.setSingleLine(true)
        et.setSelectAllOnFocus(true)
        panel(
            title, et, listOf(
                btn("Cancel") { it.dismiss() },
                btn("OK") { d ->
                    val v = et.text.toString().trim()
                    if (v.isNotEmpty()) {
                        d.dismiss()
                        onOk(v)
                    }
                })
        )
    }

    private fun confirm(title: String, msg: String, onYes: () -> Unit) {
        panel(
            title, label(msg, 16f), listOf(
                btn("Cancel") { it.dismiss() },
                btn("Yes") { d ->
                    d.dismiss()
                    onYes()
                })
        )
    }

    fun info(title: String, text: String) {
        val sv = ScrollView(this)
        sv.addView(mono(text))
        panel(
            title, sv, listOf(
                btn("Copy") {
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("stitchy", text))
                    toast("Copied")
                },
                btn("Close") { it.dismiss() }), tall = true
        )
    }

    private fun goldAdapter(rows: List<String>): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, rows) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.setTextColor(Gold.TEXT)
                v.textSize = 15f
                v.setPadding(dp(10), dp(12), dp(10), dp(12))
                return v
            }
        }

    /** Runs [work] off the UI thread behind a cancellable progress panel. */
    private fun runJob(title: String, after: ((String) -> Unit)? = null, work: (Progress) -> String) {
        val p = Progress()
        val lbl = label("...", 15f)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 1000
        bar.isIndeterminate = true
        bar.progressTintList = ColorStateList.valueOf(Gold.GOLD)
        bar.indeterminateTintList = ColorStateList.valueOf(Gold.GOLD)
        val dlg = panel(title, vbox(lbl, bar), listOf(btn("Cancel") { p.cancel = true }))
        dlg.setCancelable(false)
        val tick = object : Runnable {
            override fun run() {
                lbl.text = p.current
                if (p.total > 0) {
                    bar.isIndeterminate = false
                    bar.progress = (p.done * 1000 / p.total).toInt().coerceIn(0, 1000)
                } else {
                    bar.isIndeterminate = true
                }
                ui.postDelayed(this, 200)
            }
        }
        ui.post(tick)
        Thread {
            val result = try {
                work(p)
            } catch (e: Throwable) {
                "Failed: ${e.message}"
            }
            ui.post {
                ui.removeCallbacks(tick)
                dlg.dismiss()
                panes.forEach { it.refresh() }
                if (after != null) after(result) else toast(result)
            }
        }.start()
    }

    private fun summary(verb: String, ok: Int, n: Int, p: Progress): String {
        var s = "$verb $ok/$n"
        if (p.cancel) s += " (cancelled)"
        if (p.errors > 0) s += "  -  ${p.errors} error(s): ${p.lastError}"
        return s
    }

    // ---------------------------------------------------------------- roots & protected folders

    fun setActive(i: Int) {
        activeIdx = i
        panes.forEachIndexed { j, p -> p.setActive(j == i) }
    }

    private fun computeVolumes() {
        val set = LinkedHashSet<String>()
        set.add(Environment.getExternalStorageDirectory().absolutePath)
        for (f in getExternalFilesDirs(null)) {
            if (f == null) continue
            val p = f.absolutePath
            val i = p.indexOf("/Android/")
            if (i > 0) set.add(p.substring(0, i))
        }
        volumeRoots.addAll(set)
    }

    fun rootItems(): List<FsNode> {
        val out = ArrayList<FsNode>()
        volumeRoots.forEachIndexed { i, p ->
            out.add(LinkNode(if (i == 0) "Internal storage" else "Volume $i", p) { openRaw(p) })
        }
        val base = Environment.getExternalStorageDirectory().absolutePath
        out.add(LinkNode("Android/data", "game save data (needs folder grant on newer Android)") { openProtected("data") })
        out.add(LinkNode("Android/obb", "game expansion files (needs folder grant on newer Android)") { openProtected("obb") })
        out.add(LinkNode("Android/media", "$base/Android/media") { openRaw("$base/Android/media") })
        for (d in listOf("Download", "DCIM", "Pictures", "Movies", "Music", "Documents", "Oculus")) {
            val f = File(base, d)
            if (f.isDirectory) out.add(LinkNode(d, f.absolutePath) { openRaw(f.absolutePath) })
        }
        for (b in store.bookmarks()) {
            out.add(LinkNode("★ " + File(b).name.ifEmpty { b }, b) {
                panel(
                    "Bookmark", label(b, 15f), listOf(
                        btn("Open") { d ->
                            d.dismiss()
                            openRaw(b)
                        },
                        btn("Remove") { d ->
                            d.dismiss()
                            store.removeBookmark(b)
                            panes.forEach { it.refresh() }
                        },
                        btn("Close") { it.dismiss() })
                )
            })
        }
        for (t in store.trees()) {
            val id = DocumentsContract.getTreeDocumentId(t)
            out.add(LinkNode("Granted: $id", "folder-picker access") {
                if (store.hasPersisted(t)) ap.push(SafNode.forDoc(contentResolver, t, id))
                else {
                    store.removeTree(t)
                    toast("That grant was revoked by the system")
                    panes.forEach { it.refresh() }
                }
            })
        }
        out.add(LinkNode("Grant folder access...", "open Android's folder picker") { pickTree(null) })
        return out
    }

    private fun openRaw(path: String) {
        val f = File(path)
        if (f.listFiles() == null) toast("Can't read $path") else ap.push(RawNode(f))
    }

    /** Android/data and Android/obb: plain file access first, then a folder-picker grant. */
    fun openProtected(kind: String, sub: String? = null) {
        val docId = "primary:Android/$kind"
        val raw = File(Environment.getExternalStorageDirectory(), "Android/$kind")
        var root: FsNode? = null
        val kids = raw.listFiles()
        if (kids != null && kids.isNotEmpty()) root = RawNode(raw)
        val tree = store.findFor(docId)
        if (root == null && tree != null && store.hasPersisted(tree)) {
            root = SafNode.forDoc(contentResolver, tree, docId)
        }
        val r = root ?: run {
            askGrant(kind, sub)
            return
        }
        val chain = arrayListOf(r)
        if (sub != null) r.list()?.firstOrNull { it.name == sub }?.let { chain.add(it) }
        ap.setStack(chain)
    }

    private fun askGrant(kind: String, sub: String?) {
        panel(
            "Android/$kind",
            label(
                "Android doesn't let apps read Android/$kind directly. Stitchy will open Android's own folder picker " +
                    "pointed at it - tap 'Use this folder' / 'Allow'.\n\n" +
                    "If the picker refuses to let you pick that folder, that's a limit of this system's Android version.",
                15f
            ),
            listOf(
                btn("Cancel") { it.dismiss() },
                btn("Open picker") { d ->
                    d.dismiss()
                    pendingKind = kind
                    pendingSub = sub
                    pickTree("primary:Android/$kind")
                })
        )
    }

    @Suppress("DEPRECATION")
    private fun pickTree(initialDocId: String?) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        if (initialDocId != null) {
            i.putExtra(
                DocumentsContract.EXTRA_INITIAL_URI,
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", initialDocId)
            )
        }
        i.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
        )
        try {
            startActivityForResult(i, REQ_TREE)
        } catch (e: ActivityNotFoundException) {
            toast("This system has no folder picker (DocumentsUI missing)")
        }
    }

    // ---------------------------------------------------------------- toolbar

    private fun buildToolbar(): View {
        val grid = GridLayout(this)
        grid.columnCount = maxOf(4, resources.configuration.screenWidthDp / 96)
        val defs = listOf<Pair<String, () -> Unit>>(
            "Home" to { showHome() },
            "Roots" to { ap.showRoots() },
            "Up" to { ap.up() },
            "New" to { newItem() },
            "Copy ▶" to { copyOrMove(false) },
            "Move ▶" to { copyOrMove(true) },
            "Delete" to { deleteSel() },
            "Rename" to { renameSel() },
            "Zip" to { zipSel() },
            "Unzip" to { unzipSel() },
            "Hash" to { hashSel() },
            "Info" to { infoSel() },
            "Open as" to { openAsSel() },
            "Search" to { searchHere() },
            "Analyze" to { analyzeHere() },
            "Apps" to { showApps() },
            "Bookmark" to { bookmarkHere() },
            "All" to { ap.selectAll() },
            "Invert" to { ap.invertSelection() },
            "None" to { ap.clearSelection() },
            "Hidden" to { ap.showHidden = !ap.showHidden; ap.refresh() },
            "Sort" to {
                ap.sortMode = (ap.sortMode + 1) % 3
                toast("Sort: " + listOf("name", "size", "date")[ap.sortMode])
                ap.refresh()
            },
            "1/2 Pane" to { togglePane() },
            "Diagnostics" to { showDiagnostics() }
        )
        for ((t, f) in defs) {
            val b = goldButton(t, filled = false) { f() }
            val lp = GridLayout.LayoutParams()
            lp.width = 0
            lp.height = WRAP
            lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            grid.addView(b, lp)
        }
        return grid
    }

    private fun togglePane() {
        val second = panes[1]
        if (second.visibility == View.VISIBLE) {
            second.visibility = View.GONE
            setActive(0)
        } else {
            second.visibility = View.VISIBLE
        }
    }

    private fun needSel(): List<FsNode>? {
        val s = ap.selectedNodes()
        if (s.isEmpty()) {
            toast("Select something first (long-press an item)")
            return null
        }
        return s
    }

    private fun newItem() {
        val cur = ap.current ?: return toast("Open a folder first")
        panel(
            "New in ${cur.name}", label("What do you want to create?", 16f), listOf(
                btn("Folder") { d ->
                    d.dismiss()
                    ask("New folder", "name", "New folder") { n ->
                        toast(if (cur.createDir(n) != null) "Created" else "Failed")
                        ap.refresh()
                    }
                },
                btn("File") { d ->
                    d.dismiss()
                    ask("New file", "name", "new.txt") { n ->
                        toast(if (cur.createFile(n) != null) "Created" else "Failed")
                        ap.refresh()
                    }
                },
                btn("Cancel") { it.dismiss() })
        )
    }

    private fun copyOrMove(move: Boolean) {
        val srcs = needSel() ?: return
        val dest = other.current ?: return toast("Open a destination folder in the other pane")
        if (dest.path == ap.current?.path) return toast("Both panes show the same folder")
        runJob(if (move) "Moving" else "Copying") { p ->
            p.total = srcs.sumOf { Ops.totalSize(it) }
            var ok = 0
            for (s in srcs) {
                if (p.cancel) break
                val r = if (move) Ops.move(s, dest, p) else Ops.copy(s, dest, p) != null
                if (r) ok++
            }
            summary(if (move) "Moved" else "Copied", ok, srcs.size, p)
        }
    }

    private fun deleteSel() {
        val srcs = needSel() ?: return
        val what = if (srcs.size == 1) "'${srcs[0].name}'" else "${srcs.size} items"
        confirm("Delete", "Permanently delete $what? This cannot be undone.") {
            runJob("Deleting") { p ->
                var ok = 0
                for (s in srcs) {
                    if (Ops.deleteTree(s, p)) ok++
                }
                summary("Deleted", ok, srcs.size, p)
            }
        }
    }

    private fun renameSel() {
        val srcs = needSel() ?: return
        if (srcs.size == 1) {
            val n = srcs[0]
            ask("Rename", "new name", n.name) { nn ->
                toast(if (n.rename(nn) != null) "Renamed" else "Rename failed")
                ap.refresh()
            }
        } else {
            ask("Batch rename", "pattern", "{name}_{n3}") { pat ->
                var ok = 0
                srcs.forEachIndexed { i, n -> if (n.rename(Names.batch(pat, n.name, i + 1)) != null) ok++ }
                toast("Renamed $ok/${srcs.size}   ({name} = old name, {n} / {n3} = counter)")
                ap.refresh()
            }
        }
    }

    private fun zipSel() {
        val srcs = needSel() ?: return
        val cur = ap.current ?: return
        val def = (if (srcs.size == 1) srcs[0].name.substringBeforeLast('.', srcs[0].name) else "Archive") + ".zip"
        ask("Create zip", "file name", def) { name ->
            runJob("Zipping") { p ->
                p.total = srcs.sumOf { Ops.totalSize(it) }
                val existing = cur.list()?.map { it.name }?.toSet() ?: emptySet()
                val r = Archive.zip(srcs, cur, Names.unique(name, existing), p)
                if (r != null) "Created ${r.name}" else "Zip failed"
            }
        }
    }

    private fun unzipSel() {
        val srcs = needSel() ?: return
        extractZips(srcs)
    }

    private fun extractZips(srcs: List<FsNode>) {
        val cur = ap.current ?: return toast("Open a folder first")
        runJob("Extracting") { p ->
            var files = 0
            for (s in srcs) {
                val existing = cur.list()?.map { it.name }?.toSet() ?: emptySet()
                val folder = Names.unique(s.name.substringBeforeLast('.', s.name), existing)
                val d = cur.createDir(folder)
                if (d == null) {
                    p.errors++
                    p.lastError = "Cannot create $folder"
                    continue
                }
                files += Archive.unzip(s, d, p)
            }
            var msg = "Extracted $files file(s)"
            if (p.errors > 0) msg += "  -  ${p.errors} error(s): ${p.lastError}"
            msg
        }
    }

    private fun hashSel() {
        val srcs = needSel() ?: return
        val n = srcs[0]
        if (n.isDir) return toast("Pick a file")
        runJob("Hashing ${n.name}", { r -> info("Checksums - ${n.name}", r) }) { p ->
            p.total = n.size
            p.current = n.name
            val m = Ops.hashAll(n, p)
            if (m.isEmpty()) "cancelled" else m.entries.joinToString("\n") { "${it.key.padEnd(8)} ${it.value}" }
        }
    }

    private fun infoSel() {
        val srcs = ap.selectedNodes()
        val n = srcs.firstOrNull() ?: ap.current ?: return toast("Nothing to inspect")
        runJob("Measuring", { r -> info("Properties", r) }) { p ->
            val sz = if (n.isDir) Ops.totalSize(n, p) else n.size
            val sb = StringBuilder()
            sb.append("Name      ${n.name}\n")
            sb.append("Path      ${n.path}\n")
            sb.append("Type      ${if (n.isDir) "folder" else "file"}\n")
            sb.append("Size      ${humanSize(sz)}  ($sz bytes)\n")
            sb.append("Modified  ${fmtDate(n.modified)}\n")
            val f = n.rawFile
            if (f != null) {
                sb.append("Read/Write ${f.canRead()}/${f.canWrite()}\n")
            } else {
                sb.append("Access    via folder-picker grant\n")
            }
            sb.toString()
        }
    }

    private fun openAsSel() {
        val srcs = needSel() ?: return
        val n = srcs[0]
        if (n.isDir) return toast("Pick a file")
        openAs(n)
    }

    private fun bookmarkHere() {
        val f = ap.current?.rawFile
        if (f == null) {
            toast("Only normal folders can be bookmarked")
            return
        }
        store.addBookmark(f.absolutePath)
        toast("Bookmarked ${f.absolutePath}")
    }

    private fun searchHere() {
        val cur = ap.current ?: return toast("Open a folder first")
        ask("Search in ${cur.name}", "part of a name", "") { q ->
            val results = ArrayList<FsNode>()
            runJob("Searching", { r ->
                val lv = ListView(this)
                lv.adapter = goldAdapter(results.map { it.path })
                val dlg = panel(
                    r, lv, listOf(btn("Close") { it.dismiss() }), tall = true
                )
                lv.setOnItemClickListener { _, _, i, _ ->
                    dlg.dismiss()
                    val n = results[i]
                    if (n.isDir) ap.push(n) else openFile(n)
                }
            }) { p ->
                Ops.search(cur, q, results, p, 500)
                "Found ${results.size} match(es)" + (if (results.size >= 500) " (capped at 500)" else "")
            }
        }
    }

    private fun analyzeHere() {
        val cur = ap.current ?: return toast("Open a folder first")
        val rows = ArrayList<Pair<FsNode, Long>>()
        runJob("Analyzing ${cur.name}", { _ ->
            val sorted = rows.sortedByDescending { it.second }
            val max = (sorted.firstOrNull()?.second ?: 1L).coerceAtLeast(1L)
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            for ((n, sz) in sorted) {
                col.addView(label("${n.name}   ${humanSize(sz)}", 14f))
                val bar = View(this)
                bar.background = rounded(Gold.GOLD, 4)
                val w = (dp(520) * (sz.toDouble() / max)).toInt().coerceAtLeast(dp(4))
                val lp = LinearLayout.LayoutParams(w, dp(8))
                lp.bottomMargin = dp(8)
                col.addView(bar, lp)
            }
            val sv = ScrollView(this)
            sv.addView(col)
            panel("Space in ${cur.name}", sv, listOf(btn("Close") { it.dismiss() }), tall = true)
        }) { p ->
            val kids = cur.list() ?: return@runJob "Can't read folder"
            for (k in kids) {
                if (p.cancel) break
                p.current = k.name
                rows.add(k to Ops.totalSize(k, p))
            }
            "done"
        }
    }

    // ---------------------------------------------------------------- open files

    fun openFile(n: FsNode) {
        val ext = n.name.substringAfterLast('.', "").lowercase()
        when {
            ext == "apk" -> apkDialog(n)
            ext in TEXT_EXT -> editText(n)
            ext in IMG_EXT -> viewImage(n)
            ext in ZIP_EXT -> zipDialog(n)
            else -> openAs(n)
        }
    }

    private fun openAs(n: FsNode) {
        val body = vbox(
            goldButton("Text editor") { editText(n) },
            goldButton("Hex viewer") { hexView(n) },
            goldButton("Image viewer") { viewImage(n) },
            goldButton("Archive (zip) contents") { zipDialog(n, fallback = false) },
            goldButton("APK info") { apkDialog(n) },
            goldButton("Checksums") {
                runJob("Hashing ${n.name}", { r -> info("Checksums - ${n.name}", r) }) { p ->
                    p.total = n.size
                    val m = Ops.hashAll(n, p)
                    if (m.isEmpty()) "cancelled" else m.entries.joinToString("\n") { "${it.key.padEnd(8)} ${it.value}" }
                }
            }
        )
        panel("Open ${n.name} as...", body, listOf(btn("Close") { it.dismiss() }))
    }

    private fun editText(n: FsNode) {
        if (n.size > 2_000_000) {
            toast("Too big for the editor (limit 2 MB) - use the hex viewer")
            return
        }
        Thread {
            val txt = try {
                n.openIn().use { String(it.readBytes(), Charsets.UTF_8) }
            } catch (e: Exception) {
                null
            }
            ui.post { if (txt == null) toast("Can't read file") else showEditor(n, txt) }
        }.start()
    }

    private fun showEditor(n: FsNode, text: String) {
        val et = styledEdit(text, "")
        et.typeface = Typeface.MONOSPACE
        et.textSize = 14f
        et.gravity = Gravity.TOP or Gravity.START
        et.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        panel(
            n.name, et, listOf(
                btn("Find") {
                    ask("Find", "text", "") { q ->
                        val s = et.text.toString()
                        var idx = s.indexOf(q, et.selectionEnd, ignoreCase = true)
                        if (idx < 0) idx = s.indexOf(q, 0, ignoreCase = true)
                        if (idx < 0) toast("Not found") else {
                            et.requestFocus()
                            et.setSelection(idx, idx + q.length)
                        }
                    }
                },
                btn("Save") {
                    val bytes = et.text.toString().toByteArray(Charsets.UTF_8)
                    Thread {
                        val ok = try {
                            n.openOut().use { it.write(bytes) }
                            true
                        } catch (e: Exception) {
                            false
                        }
                        ui.post { toast(if (ok) "Saved (UTF-8)" else "Save failed") }
                    }.start()
                },
                btn("Close") { it.dismiss() }), tall = true
        )
    }

    private fun hexView(n: FsNode) {
        var offset = 0L
        val page = 4096
        val tv = mono("", 12f)
        val sv = ScrollView(this)
        sv.addView(tv)
        fun load() {
            Thread {
                val b = try {
                    Hex.readRange(n, offset, page)
                } catch (e: Exception) {
                    null
                }
                ui.post {
                    tv.text = when {
                        b == null -> "Read error"
                        b.isEmpty() -> "(end of file)"
                        else -> Hex.dump(b, b.size, offset)
                    }
                    sv.scrollTo(0, 0)
                }
            }.start()
        }
        panel(
            "Hex - ${n.name}", sv, listOf(
                btn("Prev") {
                    offset = maxOf(0L, offset - page)
                    load()
                },
                btn("Next") {
                    if (n.size == 0L || offset + page < n.size) offset += page
                    load()
                },
                btn("Goto") {
                    ask("Go to offset (hex)", "e.g. 1F40", "") { s ->
                        val v = s.toLongOrNull(16)
                        if (v == null) toast("Not a hex number") else {
                            offset = v
                            load()
                        }
                    }
                },
                btn("Close") { it.dismiss() }), tall = true
        )
        load()
    }

    private fun viewImage(n: FsNode) {
        Thread {
            val bmp = try {
                val o = BitmapFactory.Options()
                o.inJustDecodeBounds = true
                n.openIn().use { BitmapFactory.decodeStream(it, null, o) }
                var s = 1
                val m = maxOf(o.outWidth, o.outHeight)
                while (m / s > 2048) s *= 2
                val o2 = BitmapFactory.Options()
                o2.inSampleSize = s
                n.openIn().use { BitmapFactory.decodeStream(it, null, o2) }
            } catch (e: Throwable) {
                null
            }
            ui.post {
                if (bmp == null) toast("Can't decode image") else {
                    val iv = ImageView(this)
                    iv.setImageBitmap(bmp)
                    iv.scaleType = ImageView.ScaleType.FIT_CENTER
                    panel(n.name, iv, listOf(btn("Close") { it.dismiss() }), tall = true)
                }
            }
        }.start()
    }

    private fun zipDialog(n: FsNode, fallback: Boolean = true) {
        Thread {
            val names = try {
                Archive.listEntries(n)
            } catch (e: Exception) {
                null
            }
            ui.post {
                if (names == null || names.isEmpty()) {
                    toast("Not a readable zip")
                    if (fallback) openAs(n)
                } else {
                    val lv = ListView(this)
                    lv.adapter = goldAdapter(names)
                    panel(
                        "${n.name}  (${names.size} entries)", lv, listOf(
                            btn("Extract to new folder") { d ->
                                d.dismiss()
                                extractZips(listOf(n))
                            },
                            btn("Close") { it.dismiss() }), tall = true
                    )
                }
            }
        }.start()
    }

    // ---------------------------------------------------------------- APKs & apps

    private fun apkDialog(n: FsNode) {
        Thread {
            val text = try {
                val f = n.rawFile
                val path = if (f != null) f.absolutePath else {
                    val tmp = File(cacheDir, "inspect.apk")
                    n.openIn().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                    tmp.absolutePath
                }
                val pm = packageManager
                val pi = pm.getPackageArchiveInfo(
                    path, PackageManager.GET_PERMISSIONS or PackageManager.GET_SIGNING_CERTIFICATES
                )
                val ai = pi?.applicationInfo
                if (pi == null || ai == null) null else {
                    ai.sourceDir = path
                    ai.publicSourceDir = path
                    val sig = pi.signingInfo?.apkContentsSigners?.firstOrNull()
                    val sigHash = if (sig == null) "unsigned/unknown" else
                        Hex.toHex(MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()))
                    val perms = pi.requestedPermissions?.toList() ?: emptyList()
                    "Label     ${ai.loadLabel(pm)}\n" +
                        "Package   ${pi.packageName}\n" +
                        "Version   ${pi.versionName} (${pi.longVersionCode})\n" +
                        "minSdk    ${ai.minSdkVersion}\n" +
                        "targetSdk ${ai.targetSdkVersion}\n" +
                        "Signer    SHA-256 $sigHash\n" +
                        "Size      ${humanSize(n.size)}\n\n" +
                        "Permissions (${perms.size}):\n" + perms.joinToString("\n") { "  $it" }
                }
            } catch (e: Throwable) {
                null
            }
            ui.post {
                if (text == null) toast("Not a readable APK") else {
                    val sv = ScrollView(this)
                    sv.addView(mono(text, 13f))
                    panel(
                        n.name, sv, listOf(
                            btn("Install") { d ->
                                d.dismiss()
                                installApk(n)
                            },
                            btn("Extract") { d ->
                                d.dismiss()
                                extractZips(listOf(n))
                            },
                            btn("Close") { it.dismiss() }), tall = true
                    )
                }
            }
        }.start()
    }

    private fun installApk(n: FsNode) {
        if (!packageManager.canRequestPackageInstalls()) {
            toast("Allow 'install unknown apps' for Stitchy, then try again")
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
            }
            return
        }
        Thread {
            try {
                val pi = packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                val id = pi.createSession(params)
                pi.openSession(id).use { s ->
                    n.openIn().use { i ->
                        s.openWrite("base.apk", 0, if (n.size > 0) n.size else -1).use { o ->
                            i.copyTo(o)
                            s.fsync(o)
                        }
                    }
                    val intent = Intent(INSTALL_ACTION).setPackage(packageName)
                    val pend = android.app.PendingIntent.getBroadcast(
                        this, id, intent,
                        android.app.PendingIntent.FLAG_MUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    )
                    s.commit(pend.intentSender)
                }
            } catch (e: Exception) {
                ui.post { toast("Install failed: ${e.message}") }
            }
        }.start()
    }

    private fun showApps() {
        val pm = packageManager
        Thread {
            val apps = pm.getInstalledApplications(0).sortedBy { it.loadLabel(pm).toString().lowercase() }
            val rows = apps.map { "${it.loadLabel(pm)}  -  ${it.packageName}" }
            ui.post {
                val lv = ListView(this)
                lv.adapter = goldAdapter(rows)
                lv.setOnItemClickListener { _, _, i, _ -> appActions(apps[i]) }
                panel("Installed apps (${apps.size})", lv, listOf(btn("Close") { it.dismiss() }), tall = true)
            }
        }.start()
    }

    private fun appActions(ai: ApplicationInfo) {
        val pkg = ai.packageName
        var dlg: Dialog? = null
        fun closeThen(f: () -> Unit): () -> Unit = {
            dlg?.dismiss()
            f()
        }
        val body = vbox(
            goldButton("Extract APK to current folder", filled = false, onClick = closeThen { extractApk(ai) }),
            goldButton("Open its obb folder", filled = false, onClick = closeThen { openProtected("obb", pkg) }),
            goldButton("Open its data folder", filled = false, onClick = closeThen { openProtected("data", pkg) }),
            goldButton("Launch", filled = false, onClick = closeThen {
                val li = packageManager.getLaunchIntentForPackage(pkg)
                if (li == null) toast("No launcher activity") else startActivity(li)
            }),
            goldButton("App settings", filled = false, onClick = closeThen {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
            }),
            goldButton("Uninstall", filled = false, onClick = closeThen {
                startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")))
            })
        )
        dlg = panel("${ai.loadLabel(packageManager)}\n$pkg", body, listOf(btn("Close") { it.dismiss() }))
    }

    private fun extractApk(ai: ApplicationInfo) {
        val dest = ap.current ?: return toast("Open a destination folder first")
        val paths = ArrayList<String>()
        paths.add(ai.sourceDir)
        ai.splitSourceDirs?.let { paths.addAll(it) }
        runJob("Extracting APK") { p ->
            var ok = 0
            paths.forEachIndexed { i, path ->
                val src = RawNode(File(path))
                val existing = dest.list()?.map { it.name }?.toSet() ?: emptySet()
                val name = Names.unique(if (i == 0) "${ai.packageName}.apk" else "${ai.packageName}-split$i.apk", existing)
                val d = dest.createFile(name)
                if (d != null) {
                    try {
                        src.openIn().use { a -> d.openOut().use { b -> Ops.pump(a, b, p) } }
                        ok++
                    } catch (e: Exception) {
                        p.errors++
                        p.lastError = e.message ?: "?"
                    }
                }
            }
            summary("Extracted", ok, paths.size, p)
        }
    }

    // ---------------------------------------------------------------- diagnostics

    private fun showDiagnostics() {
        val sb = StringBuilder()
        sb.append("Device    ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})\n")
        sb.append("Android   ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        sb.append("Stitchy targetSdk: ${applicationInfo.targetSdkVersion}\n")
        sb.append("Storage permission: ${allFilesGranted()}\n")
        sb.append("Install unknown apps: ${packageManager.canRequestPackageInstalls()}\n\n")
        for (k in listOf("data", "obb", "media")) {
            val f = File(Environment.getExternalStorageDirectory(), "Android/$k")
            val l = f.listFiles()
            sb.append("Android/$k  exists=${f.exists()} canRead=${f.canRead()} list=${if (l == null) "BLOCKED" else l.size.toString() + " entries"}\n")
        }
        sb.append("\nFolder-picker grants:\n")
        val trees = store.trees()
        if (trees.isEmpty()) sb.append("  (none)\n")
        for (t in trees) {
            sb.append("  ${DocumentsContract.getTreeDocumentId(t)}  persisted=${store.hasPersisted(t)}\n")
        }
        sb.append("\nVolumes: ${volumeRoots.joinToString(", ")}\n")
        info("Access diagnostics", sb.toString())
    }
}

package com.neykoor.files

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : BaseActivity() {

    private companion object {
        const val ZIP_REQUEST = 2
    }

    private enum class Screen { HOME, FOLDER, RESULTS }

    private class Volume(val name: String, val root: File, val removable: Boolean)

    private val worker = Executors.newSingleThreadExecutor()
    private val scanner = Executors.newSingleThreadExecutor()
    private lateinit var adapter: FilesAdapter
    private val prefs by lazy { getSharedPreferences("files", Context.MODE_PRIVATE) }

    private var screen = Screen.HOME
    private var folder: File? = null
    private var volumeRoot: File? = null
    private var resultsTitle = ""
    private var resultsSpec = ""
    private var resultsRoot: File? = null
    private var scanFlag = AtomicBoolean(false)

    private var clipboard: List<File> = emptyList()
    private var cutting = false

    private var list: ListView? = null
    private var titleView: TextView? = null
    private var emptyView: TextView? = null
    private var bottomBar: LinearLayout? = null
    private var backView: ImageView? = null
    private var selectAllView: ImageView? = null
    private var toolViews: List<View> = emptyList()
    private val positions = HashMap<String, Pair<Int, Int>>()
    private var shownKey: String? = null
    private var restorePending = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        adapter = FilesAdapter(this)
        savedInstanceState?.let { restore(it) }
    }

    private fun restore(state: Bundle) {
        state.getString("folder")?.let { path ->
            folder = File(path)
            volumeRoot = volumes().map { it.root }.firstOrNull { path.startsWith(it.path) }
            screen = Screen.FOLDER
        }
        clipboard = state.getStringArrayList("clipboard").orEmpty().map { File(it) }
        cutting = state.getBoolean("cutting")
        val spec = state.getString("spec") ?: return
        resultsSpec = spec
        resultsTitle = state.getString("title").orEmpty()
        resultsRoot = state.getString("base")?.let { File(it) }
        screen = Screen.RESULTS
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (screen != Screen.HOME) outState.putString("folder", folder?.path)
        if (screen == Screen.RESULTS) {
            outState.putString("spec", resultsSpec)
            outState.putString("title", resultsTitle)
            outState.putString("base", resultsRoot?.path)
        }
        outState.putStringArrayList("clipboard", ArrayList(clipboard.map { it.path }))
        outState.putBoolean("cutting", cutting)
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onDestroy() {
        scanFlag.set(true)
        scanner.shutdownNow()
        worker.shutdown()
        adapter.close()
        super.onDestroy()
    }

    private fun hasAccess(): Boolean = if (Build.VERSION.SDK_INT >= 30) {
        Environment.isExternalStorageManager()
    } else {
        checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            val specific = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            runCatching { startActivity(specific) }.onFailure {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ),
                1
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        render()
    }

    private fun volumes(): List<Volume> {
        val primary = Environment.getExternalStorageDirectory()
        val result = arrayListOf(Volume("Almacenamiento interno", primary, false))
        val manager = getSystemService(Context.STORAGE_SERVICE) as StorageManager
        for (volume in manager.storageVolumes) {
            if (volume.isPrimary || volume.state != Environment.MEDIA_MOUNTED) continue
            val directory = if (Build.VERSION.SDK_INT >= 30) {
                volume.directory
            } else {
                volume.uuid?.let { File("/storage/$it") }
            }
            if (directory != null) {
                result.add(Volume(volume.getDescription(this), directory, true))
            }
        }
        return result
    }

    private fun render() {
        scanFlag.set(true)
        savePosition()
        root.removeAllViews()
        list = null
        titleView = null
        emptyView = null
        bottomBar = null
        backView = null
        selectAllView = null
        toolViews = emptyList()
        val access = hasAccess()
        if (!access || screen == Screen.HOME) shownKey = null
        when {
            !access -> renderPermission()
            screen == Screen.HOME -> renderHome()
            else -> renderList()
        }
    }

    private fun locationKey(): String =
        if (screen == Screen.FOLDER) "folder:${folder?.path}" else "results:$resultsTitle"

    private fun savePosition() {
        val view = list ?: return
        val key = shownKey ?: return
        if (restorePending || view.childCount == 0) return
        positions[key] = view.firstVisiblePosition to view.getChildAt(0).top
    }

    private fun renderPermission() {
        val box = column()
        box.gravity = 17
        box.setPadding(dp(32), dp(32), dp(32), dp(32))
        box.addView(badge(R.drawable.ic_folder, getColor(R.color.accent), 96))
        val title = label("Acceso a tus archivos", 22f, R.color.text, true)
        title.setPadding(0, dp(24), 0, dp(8))
        box.addView(title)
        val text = label("Neykoor Files necesita permiso para ver y organizar tus archivos.", 14f, R.color.muted)
        text.maxLines = 4
        text.gravity = 17
        box.addView(text)
        val button = label("Conceder permiso", 15f, R.color.card, true)
        button.background = pressable(getColor(R.color.accent), 26)
        button.setPadding(dp(28), dp(14), dp(28), dp(14))
        button.setOnClickListener { requestAccess() }
        val spacing = params(WRAP, WRAP)
        spacing.topMargin = dp(24)
        box.addView(button, spacing)
        root.addView(box, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun renderHome() {
        adapter.selected.clear()
        val content = column()
        content.setPadding(dp(16), dp(12), dp(16), dp(24))

        val header = row()
        val titles = column()
        titles.addView(label("Neykoor Files", 26f, R.color.text, true))
        titles.addView(label("Todo en su sitio", 13f, R.color.muted))
        header.addView(titles, params(0, WRAP, 1f))
        header.addView(iconButton(R.drawable.ic_search, "Buscar") { askSearch(Environment.getExternalStorageDirectory()) })
        header.addView(iconButton(R.drawable.ic_more, "Más") { homeMenu(it) })
        content.addView(header)

        volumes().forEach { content.addView(volumeCard(it), spaced(14)) }

        content.addView(sectionTitle("Categorías"), spaced(22))
        val categories = listOf(
            Triple("Imágenes", Kind.IMAGE, R.drawable.ic_image),
            Triple("Videos", Kind.VIDEO, R.drawable.ic_video),
            Triple("Audio", Kind.AUDIO, R.drawable.ic_audio),
            Triple("Documentos", Kind.DOCUMENT, R.drawable.ic_doc),
            Triple("APK", Kind.APK, R.drawable.ic_apk),
            Triple("Comprimidos", Kind.ARCHIVE, R.drawable.ic_zip)
        )
        val tiles = categories.map { (name, kind, icon) ->
            tile(name, icon, kind.tint()) {
                showResults(name, Environment.getExternalStorageDirectory(), "kind:${kind.name}")
            }
        } + listOf(
            tile("Descargas", R.drawable.ic_download, 0xFF0EA5E9.toInt()) {
                openFolder(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    Environment.getExternalStorageDirectory()
                )
            },
            tile("Recientes", R.drawable.ic_recent, 0xFFEF4444.toInt()) {
                showResults("Recientes", Environment.getExternalStorageDirectory(), "recent")
            }
        )
        tiles.chunked(4).forEach { group ->
            val line = row()
            group.forEach { line.addView(it, params(0, WRAP, 1f)) }
            content.addView(line, spaced(8))
        }

        val favorites = favorites()
        if (favorites.isNotEmpty()) {
            content.addView(sectionTitle("Favoritos"), spaced(22))
            favorites.forEach { favorite ->
                val line = row()
                line.background = pressable(getColor(R.color.card), 18)
                line.setPadding(dp(12), dp(10), dp(12), dp(10))
                line.addView(badge(R.drawable.ic_star, Kind.FOLDER.tint(), 40))
                val name = label(favorite.name, 15f, R.color.text, true)
                name.setPadding(dp(14), 0, 0, 0)
                line.addView(name, params(0, WRAP, 1f))
                line.setOnClickListener {
                    val base = volumes().map { it.root }.firstOrNull { favorite.path.startsWith(it.path) }
                    openFolder(favorite, base ?: Environment.getExternalStorageDirectory())
                }
                content.addView(line, spaced(8))
            }
        }

        val scroll = ScrollView(this)
        scroll.addView(content)
        val page = column()
        page.addView(scroll, params(MATCH, 0, 1f))
        if (clipboard.isNotEmpty()) {
            val hint = label("${clipboard.size} en el portapapeles · abre una carpeta para pegar", 13f, R.color.muted)
            hint.setPadding(dp(16), dp(10), dp(16), dp(10))
            page.addView(hint)
        }
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun spaced(top: Int): LinearLayout.LayoutParams {
        val layout = params(MATCH, WRAP)
        layout.topMargin = dp(top)
        return layout
    }

    private fun sectionTitle(text: String): TextView = label(text, 16f, R.color.text, true)

    private fun volumeCard(volume: Volume): View {
        val card = column()
        card.background = pressable(getColor(R.color.card), 22)
        card.setPadding(dp(16), dp(16), dp(16), dp(16))
        val stats = runCatching { StatFs(volume.root.path) }.getOrNull()
        val total = stats?.totalBytes ?: 0L
        val used = total - (stats?.availableBytes ?: 0L)
        val percent = if (total > 0) (used * 100 / total).toInt() else 0

        val top = row()
        val icon = if (volume.removable) R.drawable.ic_sd else R.drawable.ic_phone
        top.addView(badge(icon, getColor(R.color.accent), 48))
        val texts = column()
        texts.setPadding(dp(14), 0, 0, 0)
        texts.addView(label(volume.name, 15f, R.color.text, true))
        texts.addView(
            label("${FileOps.readableSize(used)} de ${FileOps.readableSize(total)}", 12f, R.color.muted)
        )
        top.addView(texts, params(0, WRAP, 1f))
        top.addView(label("$percent%", 18f, R.color.accent, true))
        card.addView(top)

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.max = 100
        bar.progress = percent
        bar.progressTintList = ColorStateList.valueOf(getColor(R.color.accent))
        bar.progressBackgroundTintList = ColorStateList.valueOf(getColor(R.color.track))
        val layout = params(MATCH, dp(8))
        layout.topMargin = dp(14)
        card.addView(bar, layout)
        card.setOnClickListener { openFolder(volume.root, volume.root) }
        return card
    }

    private fun tile(name: String, icon: Int, tint: Int, action: () -> Unit): View {
        val box = column()
        box.gravity = 1
        box.background = pressable(0, 18)
        box.setPadding(dp(2), dp(10), dp(2), dp(10))
        box.addView(badge(icon, tint, 56))
        val text = label(name, 12f, R.color.text)
        text.setPadding(0, dp(6), 0, 0)
        box.addView(text)
        box.setOnClickListener { action() }
        return box
    }

    private fun favorites(): List<File> =
        prefs.getStringSet("favorites", emptySet()).orEmpty().map { File(it) }
            .filter { it.isDirectory }
            .sortedBy { it.name.lowercase() }

    private fun toggleFavorite(target: File) {
        val values = HashSet(prefs.getStringSet("favorites", emptySet()).orEmpty())
        val added = values.add(target.path)
        if (!added) values.remove(target.path)
        prefs.edit().putStringSet("favorites", values).apply()
        toast(if (added) "Añadido a favoritos" else "Quitado de favoritos")
    }

    private fun openFolder(target: File, base: File) {
        val returning = folder?.path?.startsWith(target.path + "/") == true
        if (!returning) positions.remove("folder:${target.path}")
        adapter.selected.clear()
        folder = target
        volumeRoot = base
        screen = Screen.FOLDER
        render()
    }

    private fun queryFor(spec: String): (File) -> Boolean {
        val value = spec.substringAfter(':')
        val since = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        val byKind: (File) -> Boolean = { it.isFile && FileOps.kindOfName(it.name).name == value }
        val recent: (File) -> Boolean = { it.isFile && it.lastModified() >= since }
        val byName: (File) -> Boolean = { it.name.contains(value, true) }
        return when (spec.substringBefore(':')) {
            "kind" -> byKind
            "recent" -> recent
            else -> byName
        }
    }

    private fun showResults(title: String, base: File, spec: String) {
        adapter.selected.clear()
        resultsTitle = title
        resultsRoot = base
        resultsSpec = spec
        positions.remove("results:$title")
        shownKey = null
        screen = Screen.RESULTS
        render()
    }

    private fun renderList() {
        val page = column()

        val toolbar = row()
        toolbar.setPadding(dp(6), dp(8), dp(6), dp(4))
        val back = iconButton(R.drawable.ic_back, "Atrás") {
            if (adapter.selected.isEmpty()) goBack() else clearSelection()
        }
        backView = back
        toolbar.addView(back)
        val title = label("", 19f, R.color.text, true)
        title.setPadding(dp(8), 0, dp(8), 0)
        titleView = title
        toolbar.addView(title, params(0, WRAP, 1f))
        val current = folder
        if (screen == Screen.FOLDER && current != null) {
            toolbar.addView(iconButton(R.drawable.ic_search, "Buscar") { askSearch(current) })
            toolbar.addView(iconButton(R.drawable.ic_add, "Crear") { createMenu(it) })
        }
        toolbar.addView(iconButton(R.drawable.ic_more, "Más") { listMenu(it) })
        toolViews = (2 until toolbar.childCount).map { toolbar.getChildAt(it) }
        val selectAll = iconButton(R.drawable.ic_add, "Seleccionar todo") { selectAll() }
        selectAll.imageTintList = null
        selectAll.setImageDrawable(GlyphDrawable(Glyph.SELECT_ALL, getColor(R.color.text)))
        selectAllView = selectAll
        toolbar.addView(selectAll)
        page.addView(toolbar)

        if (screen == Screen.FOLDER) page.addView(breadcrumbs())

        val holder = FrameLayout(this)
        val view = ListView(this)
        view.divider = null
        view.selector = rounded(0, 0)
        adapter.showPath = screen == Screen.RESULTS
        view.adapter = adapter
        view.setOnItemClickListener { _, _, position, _ -> onItem(adapter.files[position]) }
        view.setOnItemLongClickListener { _, _, position, _ ->
            adapter.toggle(adapter.files[position])
            updateSelection()
            true
        }
        list = view
        holder.addView(view, FrameLayout.LayoutParams(MATCH, MATCH))
        val empty = label("", 15f, R.color.muted)
        empty.gravity = 17
        empty.maxLines = 3
        emptyView = empty
        holder.addView(empty, FrameLayout.LayoutParams(MATCH, MATCH))
        page.addView(holder, params(MATCH, 0, 1f))

        val bar = row()
        bar.setBackgroundColor(getColor(R.color.card))
        bar.setPadding(dp(8), dp(6), dp(8), dp(6))
        bottomBar = bar
        page.addView(bar, params(MATCH, WRAP))

        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        val key = locationKey()
        if (key != shownKey) adapter.submit(emptyList())
        shownKey = key
        restorePending = true
        updateSelection()
        load()
    }

    private fun breadcrumbs(): View {
        val scroll = HorizontalScrollView(this)
        scroll.isHorizontalScrollBarEnabled = false
        val line = row()
        line.setPadding(dp(14), 0, dp(14), dp(8))
        val base = volumeRoot ?: Environment.getExternalStorageDirectory()
        val chain = generateSequence(folder) { if (it.path == base.path) null else it.parentFile }
            .toList()
            .reversed()
        chain.forEach { part ->
            val name = if (part.path == base.path) "Inicio" else part.name
            val chip = label(name, 12f, if (part.path == folder?.path) R.color.accent else R.color.muted, true)
            chip.background = pressable(getColor(R.color.card), 14)
            chip.setPadding(dp(12), dp(6), dp(12), dp(6))
            chip.setOnClickListener { openFolder(part, base) }
            val layout = params(WRAP, WRAP)
            layout.marginEnd = dp(6)
            line.addView(chip, layout)
        }
        scroll.addView(line)
        scroll.post { scroll.fullScroll(View.FOCUS_RIGHT) }
        return scroll
    }

    private fun load() {
        scanFlag.set(true)
        val flag = AtomicBoolean(false)
        scanFlag = flag
        val sort = sortMode()
        val hidden = prefs.getBoolean("hidden", false)
        val mode = screen
        val target = folder
        val base = resultsRoot
        val query = queryFor(resultsSpec)
        val recent = resultsSpec == "recent"
        emptyView?.text = "Cargando…"
        emptyView?.visibility = if (adapter.files.isEmpty()) View.VISIBLE else View.GONE
        scanner.execute {
            val files: List<File>? = runCatching {
                if (mode == Screen.FOLDER && target != null) {
                    FileOps.list(target, sort, hidden)
                } else if (base != null) {
                    val found = FileOps.newestFirst(FileOps.walk(base, { flag.get() }, Int.MAX_VALUE, query))
                    if (recent) found.take(200) else found
                } else {
                    emptyList()
                }
            }.getOrNull()
            runOnUiThread {
                if (flag.get() || isDestroyed) return@runOnUiThread
                adapter.submit(files.orEmpty())
                if (restorePending) {
                    positions[locationKey()]?.let { (index, top) -> list?.setSelectionFromTop(index, top) }
                    restorePending = false
                }
                emptyView?.text = when {
                    files == null -> "Android no permite abrir esta carpeta"
                    files.isEmpty() -> "No hay nada aquí"
                    else -> ""
                }
                emptyView?.visibility = if (files.isNullOrEmpty()) View.VISIBLE else View.GONE
                updateSelection()
            }
        }
    }

    private fun sortMode(): Sort = Sort.values()[prefs.getInt("sort", 0).coerceIn(0, Sort.values().lastIndex)]

    private fun onItem(file: File) {
        if (adapter.selected.isNotEmpty()) {
            adapter.toggle(file)
            updateSelection()
        } else if (file.isDirectory) {
            val base = volumeRoot ?: resultsRoot ?: Environment.getExternalStorageDirectory()
            openFolder(file, base)
        } else if (isZip(file)) {
            viewZip(file)
        } else if (GalleryActivity.isMedia(file.name)) {
            GalleryActivity.open(this, file, adapter.files)
        } else if (TextDocument.isText(file.name) && file.length() <= TextDocument.LIMIT) {
            edit(file)
        } else {
            openFile(file)
        }
    }

    private fun isZip(file: File): Boolean = file.isFile && (file.extension.equals("zip", true) || RarArchive.handles(file))

    private fun edit(file: File) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra("path", file.path))
    }

    private fun viewZip(file: File) {
        startActivityForResult(Intent(this, ZipActivity::class.java).putExtra("path", file.path), ZIP_REQUEST)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val path = data?.getStringExtra("folder") ?: return
        if (requestCode != ZIP_REQUEST || resultCode != RESULT_OK) return
        adapter.selected.clear()
        folder = File(path)
        volumeRoot = volumes().map { it.root }.firstOrNull { path.startsWith(it.path) }
        screen = Screen.FOLDER
    }

    private fun updateSelection() {
        val selection = adapter.selected
        titleView?.text = when {
            selection.isNotEmpty() -> "${selection.size}/${adapter.files.size}"
            screen == Screen.RESULTS -> resultsTitle
            folder?.path == volumeRoot?.path -> "Archivos"
            else -> folder?.name.orEmpty()
        }
        val selecting = selection.isNotEmpty()
        backView?.let {
            if (selecting) {
                it.imageTintList = null
                it.setImageDrawable(GlyphDrawable(Glyph.CLOSE, getColor(R.color.text)))
                it.contentDescription = "Quitar selección"
            } else {
                it.imageTintList = ColorStateList.valueOf(getColor(R.color.text))
                it.setImageResource(R.drawable.ic_back)
                it.contentDescription = "Atrás"
            }
        }
        selectAllView?.visibility = if (selecting) View.VISIBLE else View.GONE
        toolViews.forEach { it.visibility = if (selecting) View.GONE else View.VISIBLE }
        val bar = bottomBar ?: return
        bar.removeAllViews()
        bar.orientation = LinearLayout.VERTICAL
        when {
            selection.isNotEmpty() -> {
                val main = row()
                val single = selection.singleOrNull()
                fun add(view: View) = main.addView(view, params(0, WRAP, 1f))
                add(barAction(Glyph.COPY, "Copiar") { hold(false) })
                add(barAction(Glyph.CUT, "Cortar") { hold(true) })
                add(barAction(Glyph.DELETE, "Eliminar") { confirmDelete() })
                val renameView = barAction(Glyph.RENAME, "Renombrar") { single?.let { file -> rename(file) } }
                renameView.isEnabled = single != null
                renameView.alpha = if (single != null) 1f else 0.35f
                add(renameView)
                add(barAction(Glyph.MORE, "Más") { selectionMenu(it) })
                bar.addView(main, params(MATCH, WRAP))
            }
            clipboard.isNotEmpty() && screen == Screen.FOLDER -> {
                val paste = row()
                paste.addView(textAction("Cancelar") {
                    clipboard = emptyList()
                    updateSelection()
                }, params(0, WRAP, 1f))
                paste.addView(textAction("Pegar ${clipboard.size}") { paste() }, params(0, WRAP, 2f))
                bar.addView(paste, params(MATCH, WRAP))
            }
        }
        bar.visibility = if (bar.childCount == 0) View.GONE else View.VISIBLE
    }

    private fun hold(cut: Boolean) {
        clipboard = adapter.selected.toList()
        cutting = cut
        adapter.selected.clear()
        adapter.notifyDataSetChanged()
        updateSelection()
        toast("Abre la carpeta de destino y pulsa Pegar")
    }

    private fun paste() {
        val target = folder ?: return
        transfer(clipboard, target, cutting, "paste")
    }

    private fun transfer(sources: List<File>, target: File, move: Boolean, tag: String) {
        resolveConflicts(sources, target) { conflict ->
            startTask(if (move) "Moviendo" else "Copiando", tag) { progress, cancelled ->
                progress.total = sources.sumOf { FileOps.sizeOf(it) }
                if (!move) {
                    val skipped = if (conflict == Conflict.SKIP) FileOps.conflicts(sources, target) else emptyList()
                    FileOps.requireSpace(target, progress.total - skipped.sumOf { FileOps.sizeOf(it) })
                }
                sources.forEach {
                    if (move) FileOps.move(it, target, conflict, progress, cancelled)
                    else FileOps.copy(it, target, conflict, progress, cancelled)
                }
                null
            }
        }
    }

    private fun resolveConflicts(sources: List<File>, target: File, proceed: (Conflict) -> Unit) {
        val clashes = FileOps.conflicts(sources, target)
        if (clashes.isEmpty()) return proceed(Conflict.KEEP)
        val title = if (clashes.size == 1) "«${clashes[0].name}» ya existe"
        else "${clashes.size} elementos ya existen"
        val choices = arrayOf("Reemplazar", "Omitir", "Conservar ambos")
        AlertDialog.Builder(this)
            .setTitle(title)
            .setItems(choices) { _, which -> proceed(Conflict.values()[which]) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun confirmDelete() {
        val targets = adapter.selected.toList()
        AlertDialog.Builder(this)
            .setTitle("Eliminar ${targets.size} elemento(s)")
            .setMessage("Se borrarán definitivamente. No hay papelera.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ ->
                startTask("Eliminando", "delete") { progress, cancelled ->
                    targets.forEach {
                        progress.current = it.name
                        FileOps.delete(it, cancelled)
                    }
                    null
                }
            }
            .show()
    }

    override fun onTaskFinished(job: Tasks.Job) {
        if (job.error == null) {
            if (job.tag == "paste") clipboard = emptyList()
            adapter.selected.clear()
        }
        super.onTaskFinished(job)
        render()
    }

    private fun chooseDestination(sources: List<File>) {
        val storage = volumes()
        var current: File? = folder?.takeIf { screen == Screen.FOLDER } ?: storage.first().root
        var entries: List<Pair<String, File?>> = emptyList()
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1)
        val path = label("", 12f, R.color.muted)
        path.setPadding(dp(20), dp(8), dp(20), dp(8))
        val view = ListView(this)
        view.adapter = adapter
        val content = column()
        content.addView(path, params(MATCH, WRAP))
        content.addView(view, params(MATCH, resources.displayMetrics.heightPixels / 2))
        val dialog = AlertDialog.Builder(this)
            .setTitle("Mover a")
            .setView(content)
            .setPositiveButton("Mover aquí") { _, _ -> current?.let { moveTo(sources, it) } }
            .setNegativeButton("Cancelar", null)
            .setNeutralButton("Nueva carpeta", null)
            .create()

        fun show(target: File?) {
            current = target
            val result = ArrayList<Pair<String, File?>>()
            if (target == null) {
                storage.forEach { result.add(it.name to it.root) }
            } else {
                val atRoot = storage.any { it.root.path == target.path }
                if (!atRoot) result.add("↑ Subir" to target.parentFile)
                else if (storage.size > 1) result.add("↑ Almacenamientos" to null)
                FileOps.list(target, Sort.NAME, prefs.getBoolean("hidden", false)).orEmpty()
                    .filter { it.isDirectory && it !in sources }
                    .forEach { result.add("📁 ${it.name}" to it) }
            }
            entries = result
            adapter.clear()
            adapter.addAll(result.map { it.first })
            path.text = target?.path ?: "Elige un almacenamiento"
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = target != null
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = target != null
        }

        view.setOnItemClickListener { _, _, position, _ -> show(entries[position].second) }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            val parent = current ?: return@setOnClickListener
            prompt("Nueva carpeta", "") { name ->
                val target = File(parent, name)
                if (FileOps.isValidName(name) && !target.exists() && target.mkdir()) show(target)
                else toast("No se pudo crear: revisa el nombre")
            }
        }
        show(current)
    }

    private fun moveTo(sources: List<File>, target: File) {
        transfer(sources, target, true, "move")
    }

    private fun selectAll() {
        adapter.selected.addAll(adapter.files)
        adapter.notifyDataSetChanged()
        updateSelection()
    }

    private fun clearSelection() {
        adapter.selected.clear()
        adapter.notifyDataSetChanged()
        updateSelection()
    }

    private fun barAction(glyph: Glyph, text: String, run: (View) -> Unit): View {
        val box = column()
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.background = pressable(0, 16)
        box.setPadding(0, dp(8), 0, dp(8))
        val icon = ImageView(this)
        icon.setImageDrawable(GlyphDrawable(glyph, getColor(R.color.muted)))
        box.addView(icon, params(dp(24), dp(24)))
        val name = label(text, 12f, R.color.muted)
        name.setPadding(0, dp(4), 0, 0)
        box.addView(name, params(WRAP, WRAP))
        box.setOnClickListener { run(it) }
        return box
    }

    private class MenuEntry(val glyph: Glyph, val text: String, val run: () -> Unit)

    private fun selectionMenu(anchor: View) {
        val selection = adapter.selected.toList()
        val single = selection.singleOrNull()
        val options = ArrayList<MenuEntry>()
        options.add(MenuEntry(Glyph.SHARE, "Compartir") { share() })
        options.add(MenuEntry(Glyph.MOVE, "Mover a") { chooseDestination(selection) })
        if (single != null && single.isDirectory) {
            options.add(MenuEntry(Glyph.STAR, "Favorito") { toggleFavorite(single) })
        }
        if (screen == Screen.FOLDER) {
            options.add(MenuEntry(Glyph.COMPRESS, "Crear ZIP") { compress(selection) })
        }
        if (single != null && isZip(single)) {
            options.add(MenuEntry(Glyph.EXTRACT, "Extraer aquí") { extract(single) })
            options.add(MenuEntry(Glyph.OPEN, "Ver contenido") { viewZip(single) })
        }
        if (single != null && single.isFile) {
            options.add(MenuEntry(Glyph.TEXT, "Abrir como texto") { edit(single) })
        }
        if (single != null) {
            options.add(MenuEntry(Glyph.INFO, "Propiedades") { details(single) })
        }
        iconPopup(anchor, options)
    }

    private fun iconPopup(anchor: View, options: List<MenuEntry>) {
        val content = column()
        content.setPadding(0, dp(6), 0, dp(6))
        val scroll = ScrollView(this)
        scroll.addView(content)
        val window = PopupWindow(scroll, dp(230), WRAP, true)
        options.forEach { option ->
            val line = row()
            line.background = pressable(0, 0)
            line.setPadding(dp(16), dp(13), dp(16), dp(13))
            val icon = ImageView(this)
            icon.setImageDrawable(GlyphDrawable(option.glyph, getColor(R.color.muted)))
            line.addView(icon, params(dp(22), dp(22)))
            val name = label(option.text, 15f, R.color.text)
            name.setPadding(dp(16), 0, 0, 0)
            line.addView(name, params(0, WRAP, 1f))
            line.setOnClickListener {
                window.dismiss()
                option.run()
            }
            content.addView(line, params(MATCH, WRAP))
        }
        window.setBackgroundDrawable(rounded(getColor(R.color.card), 10))
        window.elevation = dp(8).toFloat()
        scroll.measure(
            View.MeasureSpec.makeMeasureSpec(dp(230), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val position = IntArray(2)
        anchor.getLocationInWindow(position)
        val height = minOf(scroll.measuredHeight, position[1])
        window.height = height
        window.showAtLocation(anchor, Gravity.NO_GRAVITY, position[0] + anchor.width - dp(230), position[1] - height)
    }

    private fun popup(anchor: View, options: List<Pair<String, () -> Unit>>) {
        val menu = PopupMenu(this, anchor)
        options.forEachIndexed { index, option -> menu.menu.add(0, index, index, option.first) }
        menu.setOnMenuItemClickListener {
            options[it.itemId].second()
            true
        }
        menu.show()
    }

    private fun createMenu(anchor: View) {
        popup(anchor, listOf("Nueva carpeta" to { create(true) }, "Nuevo archivo" to { create(false) }))
    }

    private fun listMenu(anchor: View) {
        val options = ArrayList<Pair<String, () -> Unit>>()
        if (screen == Screen.FOLDER) {
            options.add("Ordenar por" to { chooseSort() })
            val hidden = prefs.getBoolean("hidden", false)
            options.add((if (hidden) "Ocultar archivos ocultos" else "Mostrar archivos ocultos") to {
                prefs.edit().putBoolean("hidden", !hidden).apply()
                load()
            })
            folder?.let { current -> options.add("Favorito" to { toggleFavorite(current) }) }
        }
        options.add("Actualizar lista" to { load() })
        options.add("Ir al inicio" to { goHome() })
        popup(anchor, options)
    }

    private fun homeMenu(anchor: View) {
        popup(anchor, listOf("Tema" to { chooseTheme() }, "Buscar actualizaciones" to { checkUpdate() }, "Acerca de" to { about() }))
    }

    private fun chooseSort() {
        AlertDialog.Builder(this)
            .setTitle("Ordenar por")
            .setSingleChoiceItems(
                Sort.values().map { it.label }.toTypedArray(),
                sortMode().ordinal
            ) { dialog, which ->
                prefs.edit().putInt("sort", which).apply()
                dialog.dismiss()
                load()
            }
            .show()
    }

    private fun prompt(title: String, initial: String, accept: (String) -> Unit) {
        val input = EditText(this)
        input.isSingleLine = true
        input.setText(initial)
        input.setSelectAllOnFocus(true)
        val frame = FrameLayout(this)
        frame.setPadding(dp(20), dp(8), dp(20), 0)
        frame.addView(input)
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(frame)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Aceptar") { _, _ -> accept(input.text.toString().trim()) }
            .create()
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = !s.isNullOrBlank()
            }
        })
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = initial.isNotBlank()
        input.requestFocus()
    }

    private fun create(directory: Boolean) {
        val parent = folder ?: return
        prompt(if (directory) "Nueva carpeta" else "Nuevo archivo", "") { name ->
            val target = File(parent, name)
            val ok = FileOps.isValidName(name) && !target.exists() && runCatching {
                if (directory) target.mkdir() else target.createNewFile()
            }.getOrDefault(false)
            if (!ok) toast("No se pudo crear: revisa el nombre")
            load()
        }
    }

    private fun rename(file: File) {
        prompt("Renombrar", file.name) { name ->
            val ok = FileOps.rename(file, name)
            if (!ok) toast("No se pudo renombrar")
            adapter.selected.clear()
            render()
        }
    }

    private fun compress(sources: List<File>) {
        val parent = folder ?: return
        val suggestion = if (sources.size == 1) sources[0].nameWithoutExtension else "archivos"
        prompt("Nombre del ZIP", suggestion) { name ->
            if (!FileOps.isValidName(name)) {
                toast("Nombre no válido")
                return@prompt
            }
            val target = FileOps.unique(parent, "${name.removeSuffix(".zip")}.zip")
            startTask("Comprimiendo", "zip") { progress, cancelled ->
                progress.total = sources.sumOf { FileOps.sizeOf(it) }
                FileOps.zip(sources, target, progress, cancelled)
                null
            }
        }
    }

    private fun extract(archive: File) {
        val parent = archive.parentFile ?: return
        unlock(archive) {
            startTask("Extrayendo", "unzip") { progress, cancelled ->
                FileOps.unzip(archive, parent, cancelled, progress = progress)
                null
            }
        }
    }

    private fun details(file: File) {
        worker.execute {
            val size = FileOps.sizeOf(file)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle(file.name)
                    .setMessage(
                        "Ruta: ${file.path}\n\nTamaño: ${FileOps.readableSize(size)}\n\n" +
                            "Modificado: ${java.util.Date(file.lastModified())}"
                    )
                    .setPositiveButton("Cerrar", null)
                    .show()
            }
        }
    }

    private fun openFile(file: File) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileShareProvider.uriFor(this, file), FileShareProvider.mimeOf(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(intent) }.onFailure { toast("No hay ninguna app para abrirlo") }
    }

    private fun share() {
        val files = adapter.selected.filter { it.isFile }
        if (files.isEmpty()) {
            toast("Las carpetas se comparten comprimidas en ZIP")
            return
        }
        val uris = ArrayList(files.map { FileShareProvider.uriFor(this, it) })
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND)
                .setType(FileShareProvider.mimeOf(files[0]))
                .putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE)
                .setType("*/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }
        val clip = ClipData.newRawUri("", uris[0])
        uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
        intent.clipData = clip
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(intent, "Compartir"))
    }

    private fun askSearch(base: File) {
        prompt("Buscar", "") { text ->
            if (text.isNotBlank()) {
                showResults("Búsqueda: $text", base, "search:$text")
            }
        }
    }

    private fun checkUpdate() {
        val repository = BuildConfig.REPOSITORY
        if (repository.isBlank()) {
            toast("Disponible en los APK compilados por GitHub")
            return
        }
        worker.execute {
            val result = runCatching { Updater.latest(repository) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val release = result.getOrNull()
                if (release == null) {
                    toast("No se pudo consultar GitHub")
                } else if (!Updater.isNewer(release.version, BuildConfig.VERSION_NAME)) {
                    toast("Ya tienes la última versión")
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Versión ${release.version} disponible")
                        .setMessage("Descarga el APK e instálalo encima. Tus ajustes se conservan.")
                        .setNegativeButton("Después", null)
                        .setPositiveButton("Descargar") { _, _ ->
                            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.page))) }
                                .onFailure { toast("No hay navegador disponible") }
                        }
                        .show()
                }
            }
        }
    }

    private fun about() {
        AlertDialog.Builder(this)
            .setTitle("Neykoor Files")
            .setMessage("Versión ${BuildConfig.VERSION_NAME}")
            .setPositiveButton("Cerrar", null)
            .show()
    }

    private fun goHome() {
        adapter.selected.clear()
        screen = Screen.HOME
        render()
    }

    private fun goBack() {
        val current = folder
        if (adapter.selected.isNotEmpty()) {
            adapter.selected.clear()
            adapter.notifyDataSetChanged()
            updateSelection()
        } else if (screen == Screen.FOLDER && current != null && current.path != volumeRoot?.path) {
            val parent = current.parentFile
            if (parent == null) goHome() else openFolder(parent, volumeRoot ?: parent)
        } else {
            goHome()
        }
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        if (screen == Screen.HOME) super.onBackPressed() else goBack()
    }
}

package com.neykoor.files

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ZipActivity : BaseActivity() {

    private val worker = Executors.newSingleThreadExecutor()
    private val selected = LinkedHashSet<String>()
    private var items: List<ZipItem> = emptyList()
    private var shown: List<ZipItem> = emptyList()
    private var folder = ""
    private lateinit var archive: File
    private lateinit var title: TextView
    private lateinit var empty: TextView
    private lateinit var bar: LinearLayout

    private val adapter = object : BaseAdapter() {
        override fun getCount(): Int = shown.size
        override fun getItem(position: Int): Any = shown[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: fileRow().view
            val row = view.tag as FileRow
            val item = shown[position]
            val kind = if (item.isDirectory) Kind.FOLDER else FileOps.kindOfName(item.name)
            row.name.text = item.name
            row.info.text = if (item.isDirectory) "Carpeta" else FileOps.readableSize(item.size)
            row.icon.setImageResource(kind.icon())
            row.icon.imageTintList = ColorStateList.valueOf(kind.tint())
            row.icon.background = rounded((kind.tint() and 0x00FFFFFF) or 0x26000000, 14)
            row.card.background = pressable(
                getColor(if (item.path in selected) R.color.accent_soft else R.color.card), 18
            )
            return view
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        archive = File(intent.getStringExtra("path") ?: return finish())
        folder = savedInstanceState?.getString("folder").orEmpty()

        val page = column()
        val toolbar = row()
        toolbar.setPadding(dp(6), dp(8), dp(6), dp(4))
        toolbar.addView(iconButton(R.drawable.ic_back, "Atrás") { goBack() })
        title = label(archive.name, 19f, R.color.text, true)
        title.setPadding(dp(8), 0, dp(8), 0)
        toolbar.addView(title, params(0, WRAP, 1f))
        page.addView(toolbar)

        val holder = FrameLayout(this)
        val list = ListView(this)
        list.divider = null
        list.selector = rounded(0, 0)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> onItem(shown[position]) }
        list.setOnItemLongClickListener { _, _, position, _ ->
            toggle(shown[position])
            true
        }
        holder.addView(list, FrameLayout.LayoutParams(MATCH, MATCH))
        empty = label("Cargando…", 15f, R.color.muted)
        empty.gravity = 17
        holder.addView(empty, FrameLayout.LayoutParams(MATCH, MATCH))
        page.addView(holder, params(MATCH, 0, 1f))

        bar = row()
        bar.setBackgroundColor(getColor(R.color.card))
        bar.setPadding(dp(8), dp(6), dp(8), dp(6))
        page.addView(bar, params(MATCH, WRAP))
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        unlock(archive, onCancel = { finish() }) { load() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("folder", folder)
    }

    private fun load() {
        worker.execute {
            val result = runCatching { FileOps.zipItems(archive) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                items = result.getOrNull() ?: run {
                    toast(result.exceptionOrNull()?.message ?: "No se pudo abrir el archivo")
                    finish()
                    return@runOnUiThread
                }
                show()
            }
        }
    }

    private fun show() {
        shown = FileOps.zipChildren(items, folder)
        empty.text = "El archivo está vacío"
        empty.visibility = if (shown.isEmpty()) View.VISIBLE else View.GONE
        adapter.notifyDataSetChanged()
        refreshBar()
    }

    private fun refreshBar() {
        title.text = when {
            selected.isNotEmpty() -> "${selected.size} seleccionados"
            folder.isEmpty() -> archive.name
            else -> folder.removeSuffix("/").substringAfterLast('/')
        }
        bar.removeAllViews()
        if (selected.isEmpty()) {
            bar.addView(textAction("Extraer todo") { extract(null) }, params(0, WRAP, 1f))
        } else {
            bar.addView(textAction("Cancelar") {
                selected.clear()
                show()
            }, params(0, WRAP, 1f))
            bar.addView(textAction("Extraer selección") { extract(HashSet(selected)) }, params(0, WRAP, 2f))
        }
    }

    private fun toggle(item: ZipItem) {
        if (!selected.remove(item.path)) selected.add(item.path)
        adapter.notifyDataSetChanged()
        refreshBar()
    }

    private fun onItem(item: ZipItem) {
        when {
            selected.isNotEmpty() -> toggle(item)
            item.isDirectory -> {
                folder = item.path
                show()
            }
            GalleryActivity.isMedia(item.name) -> GalleryActivity.openInZip(this, archive, folder, item.path)
            else -> preview(item)
        }
    }

    private fun preview(item: ZipItem) {
        runTask("Abriendo", { cancelled ->
            val cache = File(cacheDir, "preview")
            if (cache.exists()) FileOps.delete(cache)
            cache.mkdirs()
            File(FileOps.unzip(archive, cache, cancelled, setOf(item.path)), item.path)
        }) { file ->
            if (TextDocument.isText(file.name)) {
                startActivity(
                    Intent(this, EditorActivity::class.java)
                        .putExtra("path", file.path)
                        .putExtra("readOnly", true)
                )
            } else {
                val view = Intent(Intent.ACTION_VIEW)
                    .setDataAndType(FileShareProvider.uriFor(this, file), FileShareProvider.mimeOf(file))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                runCatching { startActivity(view) }.onFailure { toast("Extráelo para abrirlo") }
            }
        }
    }

    private fun extract(only: Set<String>?) {
        val parent = archive.parentFile ?: return
        val source = archive
        startTask("Extrayendo", "extract") { progress, cancelled ->
            FileOps.unzip(source, parent, cancelled, only, progress)
        }
    }

    override fun onTaskFinished(job: Tasks.Job) {
        val target = job.output
        if (job.tag != "extract" || target == null) return super.onTaskFinished(job)
        toast("Extraído en ${target.name}")
        setResult(RESULT_OK, Intent().putExtra("folder", target.path))
        finish()
    }

    private fun runTask(text: String, work: (() -> Boolean) -> File, done: (File) -> Unit) {
        val cancelled = AtomicBoolean(false)
        val spinner = ProgressBar(this)
        spinner.setPadding(dp(16), dp(16), dp(16), dp(16))
        val dialog = AlertDialog.Builder(this)
            .setTitle(text)
            .setView(spinner)
            .setCancelable(false)
            .setNegativeButton("Cancelar") { _, _ -> cancelled.set(true) }
            .show()
        worker.execute {
            val result = runCatching { work { cancelled.get() } }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                dialog.dismiss()
                val file = result.getOrNull()
                if (file != null) done(file)
                else toast(result.exceptionOrNull()?.message ?: "No se pudo extraer")
            }
        }
    }

    private fun goBack() {
        when {
            selected.isNotEmpty() -> {
                selected.clear()
                show()
            }
            folder.isNotEmpty() -> {
                val above = folder.removeSuffix("/")
                folder = if ('/' in above) above.substringBeforeLast('/') + "/" else ""
                show()
            }
            else -> finish()
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        goBack()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }
}

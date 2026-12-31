package com.neykoor.files

import android.app.AlertDialog
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewConfiguration
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.VideoView
import java.io.File
import java.util.concurrent.Executors

class GalleryActivity : BaseActivity() {

    private class Media(val name: String, val path: String)

    companion object {
        private const val DETAIL_SIDE = 4096
        private var queue: List<String> = emptyList()

        fun isMedia(name: String): Boolean =
            FileOps.kindOfName(name).let { it == Kind.IMAGE || it == Kind.VIDEO }

        fun open(context: Context, file: File, siblings: List<File>) {
            queue = siblings.filter { it.isFile && isMedia(it.name) }.map { it.path }
            context.startActivity(Intent(context, GalleryActivity::class.java).putExtra("path", file.path))
        }

        fun openInZip(context: Context, archive: File, folder: String, entry: String) {
            context.startActivity(
                Intent(context, GalleryActivity::class.java)
                    .putExtra("archive", archive.path)
                    .putExtra("folder", folder)
                    .putExtra("path", entry)
            )
        }
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val loaded = HashMap<Int, Drawable>()
    private val files = HashMap<Int, File>()
    private var media: List<Media> = emptyList()
    private var archive: File? = null
    private var index = 0
    private var revision = 0
    private var deleting = false
    private var video: VideoView? = null
    private var player: MediaPlayer? = null
    private var seeking = false
    private var waitingTap = false
    private val durations = HashMap<Int, Int>()
    private val handler = Handler(Looper.getMainLooper())
    private val singleTap = Runnable {
        waitingTap = false
        toggleVideo()
    }
    private val progress = object : Runnable {
        override fun run() {
            val playing = video ?: return
            if (!seeking && playing.isPlaying) showProgress(playing.currentPosition)
            handler.postDelayed(this, 250)
        }
    }
    private lateinit var controls: LinearLayout
    private lateinit var seekBar: SeekBar
    private lateinit var elapsed: TextView
    private lateinit var total: TextView
    private lateinit var pager: SwipePager
    private lateinit var title: TextView
    private lateinit var counter: TextView
    private lateinit var play: ImageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val start = intent.getStringExtra("path") ?: return finish()
        archive = intent.getStringExtra("archive")?.let { File(it) }

        val page = column()
        val toolbar = row()
        toolbar.setPadding(dp(6), dp(8), dp(6), dp(4))
        toolbar.addView(iconButton(R.drawable.ic_back, "Atrás") { finish() })
        val texts = column()
        texts.setPadding(dp(8), 0, dp(8), 0)
        title = label("", 16f, R.color.text, true)
        counter = label("", 12f, R.color.muted)
        texts.addView(title)
        texts.addView(counter)
        toolbar.addView(texts, params(0, WRAP, 1f))
        toolbar.addView(glyphButton(Glyph.SHARE, "Compartir") { share() })
        if (archive == null) {
            toolbar.addView(glyphButton(Glyph.DELETE, "Eliminar") { confirmDelete() })
        }
        toolbar.addView(glyphButton(Glyph.OPEN, "Abrir con") { openOutside() })
        page.addView(toolbar)

        val stage = FrameLayout(this)
        pager = SwipePager(this)
        pager.canMove = { index + it in media.indices }
        pager.onMoveStart = {
            cancelTap()
            stopVideo()
        }
        pager.onMoved = {
            index += it
            bind()
        }
        pager.onTap = { x, y -> tap(x, y) }
        pager.canZoom = {
            val item = media.getOrNull(index)
            item != null && FileOps.kindOfName(item.name) == Kind.IMAGE && loaded[index] != null
        }
        pager.onZoomStart = { sharpen() }
        stage.addView(pager, FrameLayout.LayoutParams(MATCH, MATCH))
        play = ImageView(this)
        play.setImageResource(android.R.drawable.ic_media_play)
        play.background = rounded(0x99000000.toInt(), 36)
        play.visibility = View.GONE
        val center = FrameLayout.LayoutParams(dp(72), dp(72))
        center.gravity = Gravity.CENTER
        stage.addView(play, center)
        page.addView(stage, params(MATCH, 0, 1f))
        page.addView(videoControls(), params(MATCH, WRAP))
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        load(start, savedInstanceState?.getInt("index"))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("index", index)
    }

    private fun load(start: String, restored: Int?) {
        worker.execute {
            val result = runCatching { collect(start) }.getOrDefault(emptyList())
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (result.isEmpty()) {
                    toast("No se pudo abrir")
                    finish()
                    return@runOnUiThread
                }
                media = result
                index = (restored ?: result.indexOfFirst { it.path == start }).coerceIn(0, result.lastIndex)
                pager.post { bind() }
            }
        }
    }

    private fun collect(start: String): List<Media> {
        val zip = archive
        if (zip != null) {
            val cache = File(cacheDir, "preview/gallery")
            if (cache.exists()) FileOps.delete(cache)
            val folder = intent.getStringExtra("folder").orEmpty()
            return FileOps.zipChildren(FileOps.zipItems(zip), folder)
                .filter { !it.isDirectory && isMedia(it.name) }
                .map { Media(it.name, it.path) }
        }
        val paths = if (start in queue) {
            queue
        } else {
            val parent = File(start).parentFile ?: return emptyList()
            FileOps.list(parent, Sort.NAME, false).orEmpty()
                .filter { it.isFile && isMedia(it.name) }
                .map { it.path }
        }
        return paths.map { File(it) }.filter { it.isFile }.map { Media(it.name, it.path) }
    }

    private fun bind() {
        if (media.isEmpty()) return
        val item = media[index]
        title.text = item.name
        counter.text = "${index + 1} / ${media.size}"
        play.visibility = if (FileOps.kindOfName(item.name) == Kind.VIDEO) View.VISIBLE else View.GONE
        controls.visibility = if (FileOps.kindOfName(item.name) == Kind.VIDEO) View.VISIBLE else View.GONE
        showDuration()
        showProgress(0)
        pager.resetZoom()
        loaded.keys.retainAll(setOf(index - 1, index, index + 1))
        pager.pages.forEachIndexed { slot, view ->
            val position = index + slot - 1
            val drawable = loaded[position]
            view.setImageDrawable(drawable)
            (drawable as? Animatable)?.start()
        }
        pager.place()
        listOf(index, index + 1, index - 1)
            .filter { it in media.indices && it !in loaded }
            .forEach { request(it) }
    }

    private fun request(position: Int) {
        val item = media[position]
        val width = pager.width
        val height = pager.height
        val requested = revision
        worker.execute {
            if (position !in index - 1..index + 1) return@execute
            val file = runCatching { fileOf(position, item) }.getOrNull()
            val drawable = file?.let { runCatching { decode(it, width, height) }.getOrNull() }
            val duration = file?.takeIf { FileOps.kindOfName(it.name) == Kind.VIDEO }?.let { durationOf(it) }
            runOnUiThread {
                if (isDestroyed || file == null || requested != revision) return@runOnUiThread
                files[position] = file
                if (duration != null) durations[position] = duration
                if (position == index && video == null) showDuration()
                val slot = position - index + 1
                if (drawable == null || slot !in 0..2) return@runOnUiThread
                loaded[position] = drawable
                pager.pages[slot].setImageDrawable(drawable)
                (drawable as? Animatable)?.start()
            }
        }
    }

    private fun fileOf(position: Int, item: Media): File {
        val zip = archive ?: return File(item.path)
        val extension = item.name.substringAfterLast('.', "")
        val target = File(cacheDir, "preview/gallery/$position.$extension")
        if (!target.exists()) FileOps.extractEntry(zip, item.path, target)
        return target
    }

    private fun decode(file: File, width: Int, height: Int): Drawable? {
        val side = maxOf(width, height, 1)
        if (FileOps.kindOfName(file.name) == Kind.VIDEO) {
            val retriever = MediaMetadataRetriever()
            return try {
                retriever.setDataSource(file.path)
                retriever.frameAtTime?.let { BitmapDrawable(resources, it) }
            } finally {
                retriever.release()
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val largest = maxOf(info.size.width, info.size.height)
                decoder.setTargetSampleSize(maxOf(1, (largest + side - 1) / side))
            }
        }
        val options = BitmapFactory.Options()
        options.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, options)
        options.inSampleSize = maxOf(1, (maxOf(options.outWidth, options.outHeight) + side - 1) / side)
        options.inJustDecodeBounds = false
        return BitmapFactory.decodeFile(file.path, options)?.let { BitmapDrawable(resources, it) }
    }

    private fun videoControls(): View {
        controls = row()
        controls.setPadding(dp(14), dp(10), dp(14), dp(14))
        elapsed = label("0:00", 12f, R.color.muted)
        total = label("0:00", 12f, R.color.muted)
        seekBar = SeekBar(this)
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) elapsed.text = time(value)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                seeking = true
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                seeking = false
                seekTo(bar.progress)
            }
        })
        controls.addView(elapsed)
        controls.addView(seekBar, params(0, WRAP, 1f))
        controls.addView(total)
        controls.visibility = View.GONE
        return controls
    }

    private fun durationOf(file: File): Int? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toIntOrNull()
        } catch (error: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    private fun time(millis: Int): String {
        val seconds = millis / 1000
        val minutes = seconds / 60
        val rest = (seconds % 60).toString().padStart(2, '0')
        if (minutes < 60) return "$minutes:$rest"
        return "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}:$rest"
    }

    private fun showDuration() {
        val duration = durations[index] ?: 0
        seekBar.max = duration
        total.text = time(duration)
    }

    private fun showProgress(position: Int) {
        seekBar.progress = position
        elapsed.text = time(position)
    }

    private fun sharpen() {
        val position = index
        val requested = revision
        val file = files[position] ?: return
        if (loaded[position] is Animatable) return
        worker.execute {
            if (position != index) return@execute
            val drawable = runCatching { decode(file, DETAIL_SIDE, DETAIL_SIDE) }.getOrNull() ?: return@execute
            runOnUiThread {
                if (isDestroyed || requested != revision || position != index) return@runOnUiThread
                pager.pages[1].setImageDrawable(drawable)
            }
        }
    }

    private fun tap(x: Float, y: Float) {
        val item = media.getOrNull(index) ?: return
        if (waitingTap) {
            cancelTap()
            if (FileOps.kindOfName(item.name) == Kind.VIDEO) forward() else pager.toggleZoom(x, y)
        } else {
            waitingTap = true
            handler.postDelayed(singleTap, ViewConfiguration.getDoubleTapTimeout().toLong())
        }
    }

    private fun cancelTap() {
        handler.removeCallbacks(singleTap)
        waitingTap = false
    }

    private fun forward() {
        val current = video?.currentPosition ?: 0
        val target = current + 5000
        val duration = durations[index] ?: 0
        seekTo(if (duration > 0) minOf(target, duration) else target)
    }

    private fun seekTo(position: Int) {
        if (video == null) toggleVideo()
        val playing = video ?: return
        val ready = player
        if (ready != null && Build.VERSION.SDK_INT >= 26) {
            ready.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST)
        } else {
            playing.seekTo(position)
        }
        showProgress(position)
    }

    private fun toggleVideo() {
        val playing = video
        if (playing != null) {
            if (playing.isPlaying) {
                playing.pause()
                play.visibility = View.VISIBLE
            } else {
                playing.start()
                play.visibility = View.GONE
            }
            return
        }
        val file = files[index] ?: return
        if (FileOps.kindOfName(file.name) != Kind.VIDEO) return
        val view = VideoView(this)
        val layout = FrameLayout.LayoutParams(MATCH, MATCH)
        layout.gravity = Gravity.CENTER
        pager.addView(view, layout)
        video = view
        view.setOnPreparedListener {
            player = it
            durations[index] = it.duration
            showDuration()
        }
        view.setOnCompletionListener {
            showProgress(seekBar.max)
            play.visibility = View.VISIBLE
        }
        view.setOnErrorListener { _, _, _ ->
            stopVideo()
            toast("No se puede reproducir aquí")
            true
        }
        view.setVideoPath(file.path)
        view.start()
        play.visibility = View.GONE
        handler.post(progress)
    }

    private fun stopVideo() {
        val playing = video ?: return
        handler.removeCallbacks(progress)
        playing.stopPlayback()
        pager.removeView(playing)
        video = null
        player = null
        showProgress(0)
        play.visibility = View.VISIBLE
    }

    private fun confirmDelete() {
        if (deleting) return
        val item = media.getOrNull(index) ?: return
        cancelTap()
        val isVideo = FileOps.kindOfName(item.name) == Kind.VIDEO
        stopVideo()
        AlertDialog.Builder(this)
            .setTitle(if (isVideo) "Eliminar video" else "Eliminar imagen")
            .setMessage("${item.name} se borrará definitivamente. No hay papelera.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ -> delete(item) }
            .show()
    }

    private fun delete(item: Media) {
        deleting = true
        stopVideo()
        worker.execute {
            val error = runCatching { FileOps.delete(File(item.path)) }.exceptionOrNull()
            runOnUiThread {
                deleting = false
                if (isDestroyed) return@runOnUiThread
                if (error != null) {
                    toast(error.message ?: "No se pudo eliminar")
                } else {
                    remove(item)
                }
            }
        }
    }

    private fun remove(item: Media) {
        val position = media.indexOfFirst { it.path == item.path }
        if (position < 0) return
        stopVideo()
        media = media.filterIndexed { i, _ -> i != position }
        queue = queue.filter { it != item.path }
        revision++
        loaded.clear()
        files.clear()
        durations.clear()
        toast("Eliminado")
        if (media.isEmpty()) {
            finish()
            return
        }
        if (position < index) index--
        index = index.coerceIn(0, media.lastIndex)
        bind()
    }

    private fun glyphButton(glyph: Glyph, description: String, action: () -> Unit): ImageView {
        val button = iconButton(R.drawable.ic_more, description) { action() }
        button.imageTintList = null
        button.setImageDrawable(GlyphDrawable(glyph, getColor(R.color.text)))
        return button
    }

    private fun share() {
        val file = files[index] ?: return
        val uri = FileShareProvider.uriFor(this, file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(FileShareProvider.mimeOf(file))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("", uri)
        startActivity(Intent.createChooser(send, "Compartir"))
    }

    private fun openOutside() {
        val file = files[index] ?: return
        val view = Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileShareProvider.uriFor(this, file), FileShareProvider.mimeOf(file))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { startActivity(Intent.createChooser(view, "Abrir con")) }
            .onFailure { toast("No hay ninguna app para abrirlo") }
    }

    override fun onPause() {
        cancelTap()
        stopVideo()
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}

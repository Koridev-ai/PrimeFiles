package com.neykoor.files

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.media.ThumbnailUtils
import android.os.Build
import android.util.LruCache
import android.util.Size
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class FilesAdapter(private val context: Context) : BaseAdapter() {

    private class Holder(val row: View, val icon: ImageView, val name: TextView, val info: TextView)

    var files: List<File> = emptyList()
        private set
    val selected = LinkedHashSet<File>()
    var showPath = false

    private val dates = SimpleDateFormat("dd MMM yyyy, HH:mm", Locale("es"))
    private val loader = Executors.newFixedThreadPool(2)
    private val thumbnails = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun submit(values: List<File>) {
        files = values
        selected.retainAll(values.toSet())
        notifyDataSetChanged()
    }

    fun toggle(file: File) {
        if (!selected.remove(file)) selected.add(file)
        notifyDataSetChanged()
    }

    fun close() {
        loader.shutdownNow()
    }

    override fun getCount(): Int = files.size

    override fun getItem(position: Int): Any = files[position]

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView ?: createRow()
        val holder = view.tag as Holder
        val file = files[position]
        val kind = FileOps.kindOf(file)
        val chosen = file in selected

        holder.name.text = file.name
        holder.info.text = describe(file, kind)
        holder.row.background = context.pressable(
            context.getColor(if (chosen) R.color.accent_soft else R.color.card), 18
        )
        showIcon(holder.icon, file, kind)

        return view
    }

    private fun createRow(): View {
        val row = context.row()
        row.setPadding(context.dp(12), context.dp(10), context.dp(12), context.dp(10))
        val icon = context.badge(R.drawable.ic_file, Kind.OTHER.tint(), 44)
        val texts = context.column()
        texts.setPadding(context.dp(14), 0, 0, 0)
        val name = context.label("", 15f, R.color.text, true)
        val info = context.label("", 12f, R.color.muted)
        texts.addView(name)
        texts.addView(info)
        row.addView(icon)
        row.addView(texts, params(0, WRAP, 1f))
        val wrapper = context.column()
        wrapper.setPadding(context.dp(12), context.dp(3), context.dp(12), context.dp(3))
        wrapper.addView(row, params(MATCH, WRAP))
        wrapper.tag = Holder(row, icon, name, info)
        return wrapper
    }

    private fun describe(file: File, kind: Kind): String {
        val date = dates.format(Date(file.lastModified()))
        val detail = if (kind == Kind.FOLDER) {
            val count = file.list()?.size
            if (count == null) "Carpeta" else if (count == 1) "1 elemento" else "$count elementos"
        } else {
            FileOps.readableSize(file.length())
        }
        return if (showPath) "$detail · ${file.parent}" else "$detail · $date"
    }

    private fun showIcon(view: ImageView, file: File, kind: Kind) {
        val key = "${file.absolutePath}:${file.lastModified()}"
        view.tag = key
        val cached = thumbnails.get(key)
        if (cached != null) {
            showThumbnail(view, cached)
            return
        }
        view.scaleType = ImageView.ScaleType.FIT_CENTER
        view.background = context.rounded((kind.tint() and 0x00FFFFFF) or 0x26000000, 14)
        view.setImageResource(kind.icon())
        view.imageTintList = android.content.res.ColorStateList.valueOf(kind.tint())
        val pad = context.dp(11)
        view.setPadding(pad, pad, pad, pad)
        if (kind != Kind.IMAGE && kind != Kind.VIDEO) return
        loader.execute {
            val bitmap = runCatching { decode(file, kind) }.getOrNull() ?: return@execute
            thumbnails.put(key, bitmap)
            view.post { if (view.tag == key) showThumbnail(view, bitmap) }
        }
    }

    private fun showThumbnail(view: ImageView, bitmap: Bitmap) {
        view.setPadding(0, 0, 0, 0)
        view.imageTintList = null
        view.scaleType = ImageView.ScaleType.CENTER_CROP
        view.background = GradientDrawable().apply { cornerRadius = context.dp(14).toFloat() }
        view.clipToOutline = true
        view.setImageBitmap(bitmap)
    }

    private fun decode(file: File, kind: Kind): Bitmap? {
        val side = context.dp(56)
        if (Build.VERSION.SDK_INT >= 29) {
            return if (kind == Kind.IMAGE) {
                ThumbnailUtils.createImageThumbnail(file, Size(side, side), null)
            } else {
                ThumbnailUtils.createVideoThumbnail(file, Size(side, side), null)
            }
        }
        if (kind != Kind.IMAGE) return null
        val bounds = BitmapFactory.Options()
        bounds.inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, bounds)
        val options = BitmapFactory.Options()
        options.inSampleSize = maxOf(1, minOf(bounds.outWidth, bounds.outHeight) / side)
        return BitmapFactory.decodeFile(file.path, options)
    }
}

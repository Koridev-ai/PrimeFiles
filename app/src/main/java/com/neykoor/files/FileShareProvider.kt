package com.neykoor.files

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException
import java.util.Locale

class FileShareProvider : ContentProvider() {

    companion object {
        fun uriFor(context: Context, file: File): Uri = Uri.Builder()
            .scheme("content")
            .authority("${context.packageName}.files")
            .path(file.absolutePath)
            .build()

        fun mimeOf(file: File): String {
            val ext = file.extension.lowercase(Locale.ROOT)
            if (ext == "apk") return "application/vnd.android.package-archive"
            return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }

    private fun fileOf(uri: Uri): File {
        val file = File(uri.path ?: throw FileNotFoundException()).canonicalFile
        val privateDir = context?.dataDir?.canonicalFile
        val preview = context?.let { File(it.cacheDir, "preview").canonicalFile }
        val isPreview = preview != null && file.toPath().startsWith(preview.toPath())
        if (!isPreview && privateDir != null && file.toPath().startsWith(privateDir.toPath())) {
            throw FileNotFoundException()
        }
        return file
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = mimeOf(fileOf(uri))

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val file = fileOf(uri)
        val columns: Array<String> = projection?.map { it }?.toTypedArray()
            ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row: Array<Any?> = columns.map { column ->
            when (column) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> file.length()
                else -> null
            }
        }.toTypedArray()
        return MatrixCursor(columns).apply { addRow(row) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}

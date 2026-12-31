package com.neykoor.files

import net.sf.sevenzipjbinding.ExtractAskMode
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.IArchiveExtractCallback
import net.sf.sevenzipjbinding.IInArchive
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile

object RarArchive {

    private const val FAILED = "RAR dañado, dividido en partes o protegido con contraseña"

    fun handles(file: File): Boolean = file.extension.equals("rar", true)

    private fun <T> open(archive: File, work: (IInArchive) -> T): T =
        RandomAccessFile(archive, "r").use { source ->
            val opened = try {
                SevenZip.openInArchive(null, RandomAccessFileInStream(source))
            } catch (error: Exception) {
                throw IOException(FAILED)
            }
            try {
                work(opened)
            } finally {
                opened.close()
            }
        }

    private fun entry(opened: IInArchive, index: Int): ZipItem {
        val path = (opened.getProperty(index, PropID.PATH) as String).replace('\\', '/')
        val folder = opened.getProperty(index, PropID.IS_FOLDER) as? Boolean == true
        val size = opened.getProperty(index, PropID.SIZE) as? Long ?: 0L
        return ZipItem(if (folder) "${path.removeSuffix("/")}/" else path, size)
    }

    fun items(archive: File): List<ZipItem> = open(archive) { opened ->
        (0 until opened.numberOfItems).map { entry(opened, it) }
    }

    fun extractEntry(archive: File, path: String, target: File) {
        target.parentFile?.mkdirs()
        val partial = File(target.path + ".parte")
        try {
            open(archive) { opened ->
                val index = (0 until opened.numberOfItems).firstOrNull { entry(opened, it).path == path }
                    ?: throw IOException("No está en el RAR")
                extract(opened, mapOf(index to partial), { false })
            }
            if (!partial.renameTo(target)) throw IOException("No se pudo extraer")
        } finally {
            partial.delete()
        }
    }

    fun extractAll(
        archive: File,
        root: File,
        cancelled: () -> Boolean,
        only: Set<String>?,
        progress: Progress? = null
    ) {
        open(archive) { opened ->
            val targets = LinkedHashMap<Int, File>()
            var needed = 0L
            for (index in 0 until opened.numberOfItems) {
                val item = entry(opened, index)
                if (only != null && only.none { item.path == it || (it.endsWith("/") && item.path.startsWith(it)) }) {
                    continue
                }
                val output = File(root, item.path)
                if (!FileOps.isInside(output, root)) throw IOException("El RAR contiene rutas no seguras")
                if (item.isDirectory) {
                    output.mkdirs()
                } else {
                    targets[index] = output
                    needed += item.size
                }
            }
            FileOps.requireSpace(root, needed)
            extract(opened, targets, cancelled, progress)
        }
    }

    private fun extract(
        opened: IInArchive,
        targets: Map<Int, File>,
        cancelled: () -> Boolean,
        progress: Progress? = null
    ) {
        if (targets.isEmpty()) return
        var stream: OutputStream? = null
        var failed = false

        val callback = object : IArchiveExtractCallback {
            override fun getStream(index: Int, mode: ExtractAskMode): ISequentialOutStream? {
                stream?.close()
                stream = null
                if (cancelled()) throw CancelledException()
                if (mode != ExtractAskMode.EXTRACT) return null
                val target = targets[index] ?: return null
                target.parentFile?.mkdirs()
                progress?.current = target.name
                val output = target.outputStream()
                stream = output
                return ISequentialOutStream { data ->
                    if (cancelled()) throw net.sf.sevenzipjbinding.SevenZipException("Cancelado")
                    output.write(data)
                    data.size
                }
            }

            override fun prepareOperation(mode: ExtractAskMode) = Unit

            override fun setOperationResult(result: ExtractOperationResult) {
                stream?.close()
                stream = null
                if (result != ExtractOperationResult.OK) failed = true
            }

            override fun setTotal(total: Long) {
                progress?.total = total
            }

            override fun setCompleted(completed: Long) {
                progress?.done = completed
            }
        }

        try {
            opened.extract(targets.keys.sorted().toIntArray(), false, callback)
        } catch (error: Exception) {
            if (cancelled()) throw CancelledException()
            throw IOException(FAILED)
        } finally {
            stream?.close()
        }
        if (failed) throw IOException(FAILED)
    }
}

package com.neykoor.files

import net.sf.sevenzipjbinding.ExtractAskMode
import net.sf.sevenzipjbinding.ExtractOperationResult
import net.sf.sevenzipjbinding.IArchiveExtractCallback
import net.sf.sevenzipjbinding.ICryptoGetTextPassword
import net.sf.sevenzipjbinding.IInArchive
import net.sf.sevenzipjbinding.ISequentialOutStream
import net.sf.sevenzipjbinding.PropID
import net.sf.sevenzipjbinding.SevenZip
import net.sf.sevenzipjbinding.impl.RandomAccessFileInStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap

class PasswordException(message: String) : IOException(message)

object RarArchive {

    private const val FAILED = "Archivo dañado o dividido en partes"
    private const val LOCKED = "El archivo tiene contraseña"
    private const val WRONG = "Contraseña incorrecta o archivo dañado"

    private val passwords = ConcurrentHashMap<String, String>()

    fun setPassword(archive: File, password: String) {
        passwords[archive.absolutePath] = password
    }

    fun handles(file: File): Boolean =
        file.extension.equals("rar", true) ||
            (file.extension.equals("zip", true) && ZipHeader.isEncrypted(file))

    fun verify(archive: File) {
        if (!handles(archive)) return
        open(archive) { opened ->
            val index = (0 until opened.numberOfItems)
                .filter { isEncrypted(opened, it) && !entry(opened, it).isDirectory }
                .minByOrNull { entry(opened, it).size }
                ?: return@open
            extract(archive, opened, mapOf(index to archive), { false }, test = true)
        }
    }

    private fun isEncrypted(opened: IInArchive, index: Int): Boolean =
        opened.getProperty(index, PropID.ENCRYPTED) as? Boolean == true

    private fun <T> open(archive: File, work: (IInArchive) -> T): T =
        RandomAccessFile(archive, "r").use { source ->
            val password = passwords[archive.absolutePath]
            val opened = try {
                val stream = RandomAccessFileInStream(source)
                if (password == null) SevenZip.openInArchive(null, stream)
                else SevenZip.openInArchive(null, stream, password)
            } catch (error: Exception) {
                throw refused(archive, password)
            }
            try {
                if (opened.numberOfItems == 0 && archive.extension.equals("rar", true)) {
                    throw refused(archive, password)
                }
                work(opened)
            } finally {
                opened.close()
            }
        }

    private fun refused(archive: File, password: String?): PasswordException {
        passwords.remove(archive.absolutePath)
        return PasswordException(if (password == null) LOCKED else WRONG)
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
                extract(archive, opened, mapOf(index to partial), { false })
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
            extract(archive, opened, targets, cancelled, progress)
        }
    }

    private fun extract(
        archive: File,
        opened: IInArchive,
        targets: Map<Int, File>,
        cancelled: () -> Boolean,
        progress: Progress? = null,
        test: Boolean = false
    ) {
        if (targets.isEmpty()) return
        val password = passwords[archive.absolutePath]
        val locked = targets.keys.any { isEncrypted(opened, it) }
        if (locked && password == null) throw PasswordException(LOCKED)
        var stream: OutputStream? = null
        var failed = false

        val callback = object : IArchiveExtractCallback, ICryptoGetTextPassword {
            override fun cryptoGetTextPassword(): String = password.orEmpty()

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
            opened.extract(targets.keys.sorted().toIntArray(), test, callback)
        } catch (error: Exception) {
            if (cancelled()) throw CancelledException()
            if (locked) throw refused(archive, password)
            throw IOException(FAILED)
        } finally {
            stream?.close()
        }
        if (failed) {
            if (locked) throw refused(archive, password)
            throw IOException(FAILED)
        }
    }
}

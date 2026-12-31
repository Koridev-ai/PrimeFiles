package com.neykoor.files

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class CancelledException : IOException("Operación cancelada")

data class ZipItem(val path: String, val size: Long) {
    val isDirectory: Boolean get() = path.endsWith("/")
    val name: String get() = path.removeSuffix("/").substringAfterLast('/')
}

enum class Kind { FOLDER, IMAGE, VIDEO, AUDIO, DOCUMENT, APK, ARCHIVE, OTHER }

enum class Sort(val label: String) { NAME("Nombre"), DATE("Fecha"), SIZE("Tamaño"), TYPE("Tipo") }

enum class Conflict { REPLACE, SKIP, KEEP }

object FileOps {

    private val images = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic")
    private val videos = setOf("mp4", "mkv", "webm", "avi", "mov", "3gp", "m4v")
    private val audios = setOf("mp3", "m4a", "ogg", "opus", "wav", "flac", "aac", "amr")
    private val documents = setOf(
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "json", "xml",
        "csv", "html", "js", "ts", "kt", "java", "py", "sh", "log", "epub", "yml", "yaml",
        "css", "kts", "gradle", "properties", "ini", "toml"
    )
    private val archives = setOf("zip", "rar", "7z", "tar", "gz", "xz", "jar")

    fun kindOf(file: File): Kind = if (file.isDirectory) Kind.FOLDER else kindOfName(file.name)

    fun kindOfName(name: String): Kind {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            in images -> Kind.IMAGE
            in videos -> Kind.VIDEO
            in audios -> Kind.AUDIO
            in documents -> Kind.DOCUMENT
            "apk" -> Kind.APK
            in archives -> Kind.ARCHIVE
            else -> Kind.OTHER
        }
    }

    fun readableSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes / 1024.0
        var index = 0
        while (value >= 1024 && index < units.lastIndex) {
            value /= 1024
            index++
        }
        return String.format(Locale.US, "%.1f %s", value, units[index])
    }

    fun list(dir: File, sort: Sort, showHidden: Boolean): List<File>? {
        val children = dir.listFiles() ?: return null
        val order: Comparator<File> = when (sort) {
            Sort.NAME -> compareBy { it.name.lowercase(Locale.ROOT) }
            Sort.DATE -> compareByDescending { it.lastModified() }
            Sort.SIZE -> compareByDescending { if (it.isFile) it.length() else 0L }
            Sort.TYPE -> compareBy<File> { it.extension.lowercase(Locale.ROOT) }
                .thenBy { it.name.lowercase(Locale.ROOT) }
        }
        return children
            .filter { showHidden || !it.name.startsWith(".") }
            .sortedWith(compareByDescending<File> { it.isDirectory }.then(order))
    }

    fun walk(root: File, cancelled: () -> Boolean, limit: Int, match: (File) -> Boolean): List<File> {
        val found = ArrayList<File>()
        val pending = ArrayDeque<File>()
        pending.add(root)
        while (pending.isNotEmpty() && found.size < limit && !cancelled()) {
            val children = pending.removeFirst().listFiles() ?: continue
            for (child in children) {
                if (child.name.startsWith(".") || isLink(child)) continue
                if (child.isDirectory) pending.add(child)
                if (found.size < limit && match(child)) found.add(child)
            }
        }
        return found
    }

    fun newestFirst(files: List<File>): List<File> =
        files.map { it to it.lastModified() }.sortedByDescending { it.second }.map { it.first }

    fun rename(file: File, name: String): Boolean {
        if (!isValidName(name)) return false
        if (name == file.name) return true
        val parent = file.parentFile ?: return false
        val target = File(parent, name)
        if (!name.equals(file.name, ignoreCase = true)) {
            return !target.exists() && file.renameTo(target)
        }
        if (parent.list()?.contains(name) == true) return false
        val temporary = unique(parent, "${file.name}.renombrando")
        if (!file.renameTo(temporary)) return false
        if (temporary.renameTo(target)) return true
        temporary.renameTo(file)
        return false
    }

    fun sizeOf(file: File): Long = when {
        isLink(file) -> 0L
        file.isDirectory -> file.listFiles()?.sumOf { sizeOf(it) } ?: 0L
        else -> file.length()
    }

    fun isLink(file: File): Boolean = Files.isSymbolicLink(file.toPath())

    fun isValidName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && !name.contains('/') && !name.contains('\u0000')

    fun unique(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val hasExtension = dot > 0 && !File(dir, name).isDirectory
        val base = if (hasExtension) name.substring(0, dot) else name
        val ext = if (hasExtension) name.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(dir, "$base ($index)$ext")
            index++
        }
        return candidate
    }

    fun isInside(child: File, parent: File): Boolean {
        val parentPath = parent.canonicalFile.toPath()
        return child.canonicalFile.toPath().startsWith(parentPath)
    }

    fun delete(file: File, cancelled: () -> Boolean = { false }) {
        if (cancelled()) throw CancelledException()
        if (file.isDirectory && !isLink(file)) {
            val children = file.listFiles() ?: throw IOException("Sin acceso a ${file.name}")
            children.forEach { delete(it, cancelled) }
        }
        if (!file.delete()) throw IOException("No se pudo eliminar ${file.name}")
    }

    fun requireSpace(dir: File, bytes: Long) {
        val free = dir.usableSpace
        if (bytes > free) {
            throw IOException("Espacio insuficiente: faltan ${readableSize(bytes - free)}")
        }
    }

    fun conflicts(sources: List<File>, targetDir: File): List<File> {
        val destination = targetDir.canonicalFile
        return sources.filter {
            it.parentFile?.canonicalFile != destination && File(targetDir, it.name).exists()
        }
    }

    fun copy(
        source: File,
        targetDir: File,
        conflict: Conflict = Conflict.KEEP,
        progress: Progress? = null,
        cancelled: () -> Boolean = { false }
    ): File {
        if (source.isDirectory && isInside(targetDir, source)) {
            throw IOException("No puedes copiar una carpeta dentro de sí misma")
        }
        val existing = File(targetDir, source.name)
        val clash = existing.exists() && source.parentFile?.canonicalFile != targetDir.canonicalFile
        if (clash && conflict == Conflict.SKIP) return existing
        if (clash && conflict == Conflict.REPLACE && !isInside(source, existing)) {
            if (source.isDirectory && existing.isDirectory) {
                val children = source.listFiles() ?: throw IOException("Sin acceso a ${source.name}")
                children.filterNot { isLink(it) }
                    .forEach { copy(it, existing, conflict, progress, cancelled) }
                return existing
            }
            if (!source.isDirectory && !existing.isDirectory) {
                replace(source, existing, progress, cancelled)
                return existing
            }
        }
        val target = unique(targetDir, source.name)
        try {
            copyTree(source, target, progress, cancelled)
        } catch (error: Exception) {
            if (target.exists()) runCatching { delete(target) }
            throw error
        }
        return target
    }

    fun move(
        source: File,
        targetDir: File,
        conflict: Conflict = Conflict.KEEP,
        progress: Progress? = null,
        cancelled: () -> Boolean = { false }
    ): File {
        if (cancelled()) throw CancelledException()
        if (source.parentFile?.canonicalFile == targetDir.canonicalFile) return source
        if (source.isDirectory && isInside(targetDir, source)) {
            throw IOException("No puedes mover una carpeta dentro de sí misma")
        }
        val existing = File(targetDir, source.name)
        if (existing.exists() && conflict == Conflict.SKIP) return existing
        if (existing.exists() && conflict == Conflict.REPLACE && !isInside(source, existing)) {
            if (source.isDirectory && existing.isDirectory) {
                val children = source.listFiles() ?: throw IOException("Sin acceso a ${source.name}")
                children.forEach { move(it, existing, conflict, progress, cancelled) }
                source.delete()
                return existing
            }
            if (!source.isDirectory && !existing.isDirectory) {
                if (!source.renameTo(existing)) {
                    requireSpace(targetDir, sizeOf(source))
                    replace(source, existing, progress, cancelled)
                    delete(source)
                }
                return existing
            }
        }
        val target = unique(targetDir, source.name)
        if (source.renameTo(target)) return target
        requireSpace(targetDir, sizeOf(source))
        val copied = copy(source, targetDir, Conflict.KEEP, progress, cancelled)
        delete(source)
        return copied
    }

    private fun replace(source: File, target: File, progress: Progress?, cancelled: () -> Boolean) {
        val temporary = File.createTempFile(".copiando", ".tmp", target.absoluteFile.parentFile)
        try {
            copyTree(source, temporary, progress, cancelled)
            if (!temporary.renameTo(target)) throw IOException("No se pudo reemplazar ${target.name}")
        } finally {
            temporary.delete()
        }
    }

    private fun copyTree(source: File, target: File, progress: Progress?, cancelled: () -> Boolean) {
        if (cancelled()) throw CancelledException()
        if (isLink(source)) return
        if (source.isDirectory) {
            if (!target.mkdir()) throw IOException("No se pudo crear ${target.name}")
            val children = source.listFiles() ?: throw IOException("Sin acceso a ${source.name}")
            children.forEach { copyTree(it, File(target, it.name), progress, cancelled) }
        } else {
            progress?.current = source.name
            source.inputStream().use { input ->
                target.outputStream().use { output -> pump(input, output, cancelled, progress) }
            }
            target.setLastModified(source.lastModified())
        }
    }

    private fun pump(
        input: InputStream,
        output: OutputStream,
        cancelled: () -> Boolean,
        progress: Progress? = null
    ) {
        val buffer = ByteArray(128 * 1024)
        while (true) {
            if (cancelled()) throw CancelledException()
            val read = input.read(buffer)
            if (read < 0) return
            output.write(buffer, 0, read)
            if (progress != null) progress.done += read
        }
    }

    fun zip(
        sources: List<File>,
        target: File,
        progress: Progress? = null,
        cancelled: () -> Boolean = { false }
    ) {
        try {
            ZipOutputStream(target.outputStream().buffered()).use { output ->
                sources.forEach { addEntry(output, it, it.name, target, progress, cancelled) }
            }
        } catch (error: Exception) {
            target.delete()
            throw error
        }
    }

    private fun addEntry(
        output: ZipOutputStream,
        file: File,
        path: String,
        target: File,
        progress: Progress?,
        cancelled: () -> Boolean
    ) {
        if (cancelled()) throw CancelledException()
        if (isLink(file) || file.canonicalFile == target.canonicalFile) return
        if (file.isDirectory) {
            output.putNextEntry(ZipEntry("$path/"))
            output.closeEntry()
            val children = file.listFiles() ?: throw IOException("Sin acceso a ${file.name}")
            children.forEach { addEntry(output, it, "$path/${it.name}", target, progress, cancelled) }
        } else {
            output.putNextEntry(ZipEntry(path))
            progress?.current = file.name
            file.inputStream().use { pump(it, output, cancelled, progress) }
            output.closeEntry()
        }
    }

    private fun openZip(archive: File): ZipFile = try {
        ZipFile(archive).also { zip ->
            try {
                zip.entries().toList()
            } catch (error: IllegalArgumentException) {
                zip.close()
                throw ZipException("Nombres no UTF-8")
            }
        }
    } catch (error: ZipException) {
        ZipFile(archive, Charset.forName("IBM437"))
    }

    fun zipItems(archive: File): List<ZipItem> =
        if (RarArchive.handles(archive)) {
            RarArchive.items(archive)
        } else {
            openZip(archive).use { zip ->
                zip.entries().toList().map { ZipItem(it.name, it.size.coerceAtLeast(0)) }
            }
        }

    fun zipChildren(items: List<ZipItem>, folder: String): List<ZipItem> {
        val found = LinkedHashMap<String, ZipItem>()
        for (item in items) {
            if (!item.path.startsWith(folder) || item.path == folder) continue
            val rest = item.path.substring(folder.length)
            val slash = rest.indexOf('/')
            val path = if (slash < 0) item.path else folder + rest.substring(0, slash + 1)
            found[path] = ZipItem(path, if (slash < 0) item.size else 0)
        }
        return found.values.sortedWith(
            compareByDescending<ZipItem> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) }
        )
    }

    fun extractEntry(archive: File, path: String, target: File) {
        if (RarArchive.handles(archive)) return RarArchive.extractEntry(archive, path, target)
        target.parentFile?.mkdirs()
        val partial = File(target.path + ".parte")
        try {
            openZip(archive).use { zip ->
                val entry = zip.getEntry(path) ?: throw IOException("No está en el ZIP")
                zip.getInputStream(entry).use { input ->
                    partial.outputStream().use { pump(input, it, { false }) }
                }
            }
            if (!partial.renameTo(target)) throw IOException("No se pudo extraer")
        } finally {
            partial.delete()
        }
    }

    fun unzip(
        archive: File,
        targetDir: File,
        cancelled: () -> Boolean = { false },
        only: Set<String>? = null,
        progress: Progress? = null
    ): File {
        val root = unique(targetDir, archive.nameWithoutExtension.ifBlank { "extraido" })
        if (!root.mkdir()) throw IOException("No se pudo crear ${root.name}")
        try {
            if (RarArchive.handles(archive)) {
                RarArchive.extractAll(archive, root, cancelled, only, progress)
                return root
            }
            openZip(archive).use { zip ->
                val wanted = zip.entries().toList().filter { entry ->
                    only == null || only.any { entry.name == it || (it.endsWith("/") && entry.name.startsWith(it)) }
                }
                val needed = wanted.sumOf { it.size.coerceAtLeast(0L) }
                requireSpace(root, needed)
                progress?.total = needed
                for (entry in wanted) {
                    if (cancelled()) throw CancelledException()
                    val output = File(root, entry.name)
                    if (!isInside(output, root)) throw IOException("El ZIP contiene rutas no seguras")
                    if (entry.isDirectory) {
                        output.mkdirs()
                    } else {
                        output.parentFile?.mkdirs()
                        progress?.current = output.name
                        zip.getInputStream(entry).use { input ->
                            output.outputStream().use { pump(input, it, cancelled, progress) }
                        }
                    }
                }
            }
        } catch (error: Exception) {
            runCatching { delete(root) }
            if (error is ZipException) throw IOException("ZIP dañado o protegido con contraseña")
            throw error
        }
        return root
    }
}

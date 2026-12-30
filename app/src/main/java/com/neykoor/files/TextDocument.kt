package com.neykoor.files

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.Locale

class TextDocument(val text: String, private val charset: Charset, private val windowsBreaks: Boolean) {

    fun save(target: File, content: String) {
        val output = if (windowsBreaks) content.replace("\n", "\r\n") else content
        val encoding = if (charset.newEncoder().canEncode(output)) charset else Charsets.UTF_8
        val temporary = File.createTempFile(".guardar", ".tmp", target.absoluteFile.parentFile)
        try {
            temporary.writeBytes(output.toByteArray(encoding))
            if (!temporary.renameTo(target)) throw IOException("No se pudo guardar ${target.name}")
        } finally {
            temporary.delete()
        }
    }

    companion object {
        const val LIMIT = 1024 * 1024

        private val extensions = setOf(
            "txt", "md", "json", "xml", "csv", "html", "css", "js", "ts", "kt", "kts", "java", "py",
            "sh", "log", "yml", "yaml", "properties", "gradle", "ini", "conf", "cfg", "toml", "c",
            "cpp", "h", "php", "sql", "bat", "env", "gitignore", "srt"
        )

        fun isText(name: String): Boolean =
            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in extensions

        fun read(file: File): TextDocument {
            if (file.length() > LIMIT) throw IOException("El editor admite archivos de hasta 1 MB")
            val bytes = file.readBytes()
            if (bytes.contains(0.toByte())) throw IOException("Este archivo no es de texto")
            var charset: Charset = Charsets.UTF_8
            val raw = try {
                charset.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (error: CharacterCodingException) {
                charset = Charsets.ISO_8859_1
                String(bytes, charset)
            }
            val windows = raw.contains("\r\n")
            return TextDocument(if (windows) raw.replace("\r\n", "\n") else raw, charset, windows)
        }
    }
}

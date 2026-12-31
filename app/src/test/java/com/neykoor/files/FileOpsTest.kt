package com.neykoor.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FileOpsTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun copyNeverOverwrites() {
        val dir = temp.newFolder("a")
        val file = File(dir, "nota.txt").apply { writeText("uno") }
        val copy = FileOps.copy(file, dir)
        assertEquals("nota (1).txt", copy.name)
        assertEquals("uno", copy.readText())
        assertEquals("uno", file.readText())
    }

    @Test
    fun folderCannotGoInsideItself() {
        val dir = temp.newFolder("a")
        val child = File(dir, "b").apply { mkdir() }
        assertThrows(IOException::class.java) { FileOps.copy(dir, child) }
        assertThrows(IOException::class.java) { FileOps.move(dir, child) }
        assertTrue(child.exists())
    }

    @Test
    fun cancelledMoveKeepsSource() {
        val source = temp.newFile("x.bin")
        val target = temp.newFolder("t")
        assertThrows(CancelledException::class.java) { FileOps.copy(source, target) { true } }
        assertTrue(source.exists())
        assertFalse(File(target, "x.bin").exists())
    }

    @Test
    fun zipRoundTrip() {
        val dir = temp.newFolder("datos")
        File(dir, "sub").mkdir()
        File(dir, "sub/a.txt").writeText("hola")
        val archive = File(temp.root, "datos.zip")
        FileOps.zip(listOf(dir), archive)
        val result = FileOps.unzip(archive, temp.newFolder("out"))
        assertEquals("hola", File(result, "datos/sub/a.txt").readText())
    }

    @Test
    fun unzipRejectsPathTraversal() {
        val archive = temp.newFile("malo.zip")
        ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(ZipEntry("../fuera.txt"))
            it.write(1)
            it.closeEntry()
        }
        val out = temp.newFolder("out")
        assertThrows(IOException::class.java) { FileOps.unzip(archive, out) }
        assertFalse(File(out, "fuera.txt").exists())
    }

    @Test
    fun deleteRemovesTree() {
        val dir = temp.newFolder("d")
        File(dir, "e").mkdir()
        File(dir, "e/f").writeText("x")
        FileOps.delete(dir)
        assertFalse(dir.exists())
    }

    @Test
    fun browsesAndExtractsPartOfZip() {
        val archive = temp.newFile("p.zip")
        ZipOutputStream(archive.outputStream()).use { zip ->
            listOf("a/uno.txt", "a/b/dos.txt", "tres.txt").forEach {
                zip.putNextEntry(ZipEntry(it))
                zip.write(1)
                zip.closeEntry()
            }
        }
        val items = FileOps.zipItems(archive)
        assertEquals(listOf("a/", "tres.txt"), FileOps.zipChildren(items, "").map { it.path })
        assertEquals(listOf("a/b/", "a/uno.txt"), FileOps.zipChildren(items, "a/").map { it.path })
        val result = FileOps.unzip(archive, temp.newFolder("o"), only = setOf("a/b/"))
        assertTrue(File(result, "a/b/dos.txt").exists())
        assertFalse(File(result, "tres.txt").exists())
    }

    @Test
    fun editorKeepsEncodingAndLineBreaks() {
        val file = temp.newFile("n.txt")
        val original = "año\r\nfin".toByteArray(Charsets.ISO_8859_1)
        file.writeBytes(original)
        val document = TextDocument.read(file)
        assertEquals("año\nfin", document.text)
        document.save(file, document.text)
        assertTrue(original.contentEquals(file.readBytes()))
    }

    @Test
    fun extractsOneEntryFromZip() {
        val archive = temp.newFile("g.zip")
        ZipOutputStream(archive.outputStream()).use {
            it.putNextEntry(ZipEntry("fotos/a.jpg"))
            it.write(7)
            it.closeEntry()
        }
        val target = File(temp.root, "cache/0.jpg")
        FileOps.extractEntry(archive, "fotos/a.jpg", target)
        assertEquals(1L, target.length())
    }

    private fun pair(): Pair<File, File> {
        val from = temp.newFolder("origen")
        val to = temp.newFolder("destino")
        File(from, "a.txt").writeText("nuevo")
        File(to, "a.txt").writeText("viejo")
        return File(from, "a.txt") to to
    }

    @Test
    fun replaceOverwritesFile() {
        val (source, target) = pair()
        FileOps.copy(source, target, Conflict.REPLACE)
        assertEquals("nuevo", File(target, "a.txt").readText())
        assertEquals(listOf("a.txt"), target.list()?.toList())
        assertTrue(source.exists())
    }

    @Test
    fun skipKeepsBothUntouched() {
        val (source, target) = pair()
        FileOps.move(source, target, Conflict.SKIP)
        assertEquals("viejo", File(target, "a.txt").readText())
        assertEquals("nuevo", source.readText())
    }

    @Test
    fun cancelledReplaceKeepsOldFile() {
        val (source, target) = pair()
        assertThrows(CancelledException::class.java) {
            FileOps.copy(source, target, Conflict.REPLACE) { true }
        }
        assertEquals("viejo", File(target, "a.txt").readText())
        assertEquals(listOf("a.txt"), target.list()?.toList())
    }

    @Test
    fun replaceMergesFoldersWhenMoving() {
        val source = File(temp.newFolder("origen"), "d").apply { mkdir() }
        File(source, "a.txt").writeText("nuevo")
        val target = temp.newFolder("destino")
        val existing = File(target, "d").apply { mkdir() }
        File(existing, "a.txt").writeText("viejo")
        File(existing, "b.txt").writeText("otro")
        FileOps.move(source, target, Conflict.REPLACE)
        assertEquals("nuevo", File(existing, "a.txt").readText())
        assertEquals("otro", File(existing, "b.txt").readText())
        assertFalse(source.exists())
    }

    @Test
    fun rejectsWhenSpaceIsNotEnough() {
        assertThrows(IOException::class.java) { FileOps.requireSpace(temp.root, Long.MAX_VALUE) }
    }

    @Test
    fun detectsZipWithPassword() {
        val source = temp.newFile("a.txt").apply { writeText("hola") }
        val archive = File(temp.root, "a.zip")
        FileOps.zip(listOf(source), archive)
        assertFalse(ZipHeader.isEncrypted(archive))
        val bytes = archive.readBytes()
        val entry = (0..bytes.size - 4).first {
            bytes[it] == 0x50.toByte() && bytes[it + 1] == 0x4b.toByte() &&
                bytes[it + 2] == 1.toByte() && bytes[it + 3] == 2.toByte()
        }
        bytes[entry + 8] = (bytes[entry + 8].toInt() or 1).toByte()
        archive.writeBytes(bytes)
        assertTrue(ZipHeader.isEncrypted(archive))
    }

    @Test
    fun comparesVersions() {
        assertTrue(Updater.isNewer("1.0.10", "1.0.9"))
        assertFalse(Updater.isNewer("1.0.9", "1.0.9"))
    }
}

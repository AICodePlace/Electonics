package com.aicodeplace.files.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Search, folder size and ZIP, on local storage and (when TEST_SMB_HOST is set) across to SMB. */
class ToolsTest {
    private fun tempLocal() = Files.createTempDirectory("tools").toFile().let { LocalVfs(it.absolutePath, "temp") }

    private fun tree(v: LocalVfs): File {
        val r = File(v.root, "photos").apply { mkdirs() }
        File(r, "2024").mkdir(); File(r, ".hidden").mkdir()
        File(r, "Holiday Beach.jpg").writeBytes(Random(1).nextBytes(1000))
        File(r, "2024/beach-sunset.JPG").writeBytes(Random(2).nextBytes(2000))
        File(r, "2024/notes.txt").writeText("hello")
        File(r, ".hidden/beach-secret.jpg").writeBytes(ByteArray(10))
        return r
    }

    @Test fun folderSizeCountsEverything() {
        val v = tempLocal(); val r = tree(v)
        val s = folderSize(v, listOf(v.stat(r.path)!!))
        assertEquals(4, s.files); assertEquals(3005L + 10, s.bytes); assertEquals(3, s.folders)
    }

    @Test fun searchIsRecursiveCaseInsensitiveAndSkipsHidden() {
        val v = tempLocal(); val r = tree(v)
        val found = ArrayList<String>()
        search(v, r.path, "BEACH", onMatch = { found += it.name })
        assertEquals(setOf("Holiday Beach.jpg", "beach-sunset.JPG"), found.toSet())
        found.clear()
        search(v, r.path, "beach", includeHidden = true, onMatch = { found += it.name })
        assertTrue("beach-secret.jpg" in found)
    }

    private fun roundTrip(src: Vfs, srcDir: String, dest: Vfs, destDir: String) {
        val zipPath = Paths.join(destDir, "archive.zip")
        Zip.compress(src, listOf(src.stat(srcDir)!!), dest, zipPath, onProgress = {}, isCancelled = { false })
        val zip = dest.stat(zipPath)!!
        assertTrue(zip.size > 0)
        val out = Paths.join(destDir, "unpacked")
        var last: TransferProgress? = null
        Zip.extract(dest, zip, dest, out, onProgress = { last = it }, isCancelled = { false })
        assertEquals(4, last!!.doneFiles)
        val sunset = dest.openRead(Paths.join(out, "photos/2024/beach-sunset.JPG")).use { it.readBytes() }
        assertTrue(Random(2).nextBytes(2000).contentEquals(sunset))
        // Extracting again does not overwrite: clashing files get " (1)".
        Zip.extract(dest, zip, dest, out, onProgress = {}, isCancelled = { false })
        assertTrue(dest.list(Paths.join(out, "photos/2024")).any { it.name == "notes (1).txt" })
    }

    @Test fun zipRoundTripLocal() {
        val v = tempLocal(); val r = tree(v)
        roundTrip(v, r.path, v, v.root)
    }

    @Test fun zipRoundTripPhoneToSmb() {
        val host = System.getenv("TEST_SMB_HOST"); assumeTrue(host != null)
        val v = tempLocal(); val r = tree(v)
        SmbVfs(host!!, System.getenv("TEST_SMB_USER") ?: "", System.getenv("TEST_SMB_PASS") ?: "").use { smb ->
            val dir = "/" + (System.getenv("TEST_SMB_SHARE") ?: "test") + "/zip-" + System.nanoTime()
            smb.mkdir(dir)
            try { roundTrip(v, r.path, smb, dir) } finally { smb.deleteRecursively(dir, true) }
        }
    }

    @Test fun zipSlipIsRefused() {
        val v = tempLocal()
        val bytes = ByteArrayOutputStream().also { b ->
            ZipOutputStream(b).use { z -> z.putNextEntry(ZipEntry("../../evil.txt")); z.write(1); z.closeEntry() }
        }.toByteArray()
        File(v.root, "bad.zip").writeBytes(bytes)
        try {
            Zip.extract(v, v.stat(v.root + "/bad.zip")!!, v, v.root + "/out", onProgress = {}, isCancelled = { false })
            fail("zip slip not detected")
        } catch (e: VfsException) {
            assertTrue(e.message!!.contains("Unsafe"))
        }
        assertTrue(!File(File(v.root).parentFile.parentFile, "evil.txt").exists())
    }
}

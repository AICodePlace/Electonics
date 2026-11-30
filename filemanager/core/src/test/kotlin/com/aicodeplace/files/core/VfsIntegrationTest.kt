package com.aicodeplace.files.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/**
 * Runs the same file-system checks against local storage, and against real SMB / NFS servers when
 * TEST_SMB_HOST (+ TEST_SMB_USER, TEST_SMB_PASS, TEST_SMB_SHARE) or TEST_NFS_HOST (+ TEST_NFS_EXPORT)
 * are set. Without them the network tests are skipped (as on CI).
 */
class VfsIntegrationTest {
    private fun env(k: String) = System.getenv(k)?.takeIf { it.isNotBlank() }

    private fun exercise(vfs: Vfs, base: String) {
        val dir = Paths.join(base, "vfs-test-" + System.nanoTime())
        vfs.mkdir(dir)
        try {
            // write + read back, including a file bigger than one network chunk
            val data = Random(1).nextBytes(700_000)
            vfs.openWrite(Paths.join(dir, "a.bin")).use { it.write(data) }
            assertEquals(data.size.toLong(), vfs.stat(Paths.join(dir, "a.bin"))!!.size)
            val back = vfs.openRead(Paths.join(dir, "a.bin")).use { it.readBytes() }
            assertTrue("content round-trip", data.contentEquals(back))
            // read from an offset (used for video seeking)
            val tail = vfs.openRead(Paths.join(dir, "a.bin"), 500_000).use { it.readBytes() }
            assertTrue("offset read", data.copyOfRange(500_000, data.size).contentEquals(tail))

            // overwrite truncates
            vfs.openWrite(Paths.join(dir, "a.bin")).use { it.write(byteArrayOf(1, 2, 3)) }
            assertEquals(3L, vfs.stat(Paths.join(dir, "a.bin"))!!.size)

            // folders, listing, rename
            vfs.mkdir(Paths.join(dir, "sub"))
            vfs.openWrite(Paths.join(dir, "sub/b.txt")).use { it.write("hello".toByteArray()) }
            val names = vfs.list(dir).associateBy { it.name }
            assertTrue(names["sub"]!!.isDir)
            assertFalse(names["a.bin"]!!.isDir)
            vfs.rename(Paths.join(dir, "a.bin"), Paths.join(dir, "renamed.bin"))
            assertNull(vfs.stat(Paths.join(dir, "a.bin")))
            assertNotNull(vfs.stat(Paths.join(dir, "renamed.bin")))

            // copy folder within the same fs: name conflict gets " (1)"
            Transfer(vfs, listOf(names["sub"]!!), vfs, dir, move = false, onProgress = {}, isCancelled = { false }).run()
            assertTrue(vfs.list(dir).any { it.name == "sub (1)" && it.isDir })
            assertEquals("hello", vfs.openRead(Paths.join(dir, "sub (1)/b.txt")).use { String(it.readBytes()) })

            // move into a sub folder (rename path)
            vfs.mkdir(Paths.join(dir, "target"))
            val toMove = vfs.stat(Paths.join(dir, "renamed.bin"))!!
            Transfer(vfs, listOf(toMove), vfs, Paths.join(dir, "target"), move = true, onProgress = {}, isCancelled = { false }).run()
            assertNull(vfs.stat(Paths.join(dir, "renamed.bin")))
            assertNotNull(vfs.stat(Paths.join(dir, "target/renamed.bin")))
        } finally {
            vfs.deleteRecursively(dir, true)
        }
        assertNull(vfs.stat(dir))
    }

    private fun tempLocal(): LocalVfs {
        val d = Files.createTempDirectory("vfs").toFile().apply { deleteOnExit() }
        return LocalVfs(d.absolutePath, "temp")
    }

    @Test fun local() { val v = tempLocal(); exercise(v, v.root) }

    @Test fun smb() {
        val host = env("TEST_SMB_HOST"); assumeTrue("TEST_SMB_HOST not set", host != null)
        val share = env("TEST_SMB_SHARE") ?: "test"
        SmbVfs(host!!, env("TEST_SMB_USER") ?: "", env("TEST_SMB_PASS") ?: "").use { vfs ->
            val shares = vfs.list("/").map { it.name }
            println("SMB shares on $host: $shares")
            assertTrue("share '$share' listed", share in shares)
            exercise(vfs, "/$share")
        }
    }

    @Test fun nfs() {
        val host = env("TEST_NFS_HOST"); assumeTrue("TEST_NFS_HOST not set", host != null)
        NfsVfs(host!!).use { vfs ->
            val exports = vfs.list("/")
            println("NFS exports on $host: ${exports.map { it.name }}")
            val export = exports.first { it.name == (env("TEST_NFS_EXPORT") ?: it.name) }
            exercise(vfs, export.path)
        }
    }

    @Test fun crossFileSystemCopyAndMove() {
        val host = env("TEST_SMB_HOST"); assumeTrue("TEST_SMB_HOST not set", host != null)
        val share = env("TEST_SMB_SHARE") ?: "test"
        val local = tempLocal()
        File(local.root, "pics").mkdir()
        File(local.root, "pics/one.jpg").writeBytes(Random(2).nextBytes(300_000))
        File(local.root, "pics/two.jpg").writeBytes(Random(3).nextBytes(10))
        SmbVfs(host!!, env("TEST_SMB_USER") ?: "", env("TEST_SMB_PASS") ?: "").use { smb ->
            val dest = "/$share/cross-" + System.nanoTime()
            smb.mkdir(dest)
            try {
                val progress = ArrayList<TransferProgress>()
                Transfer(local, listOf(local.stat(local.root + "/pics")!!), smb, dest, move = true,
                    onProgress = { progress += it }, isCancelled = { false }).run()
                assertFalse("moved away from local", File(local.root, "pics").exists())
                assertEquals(setOf("one.jpg", "two.jpg"), smb.list("$dest/pics").map { it.name }.toSet())
                assertEquals(2, progress.last().doneFiles)
                assertEquals(300_010L, progress.last().doneBytes)

                // and back again as a copy
                Transfer(smb, listOf(smb.stat("$dest/pics")!!), local, local.root, move = false, onProgress = {}, isCancelled = { false }).run()
                assertEquals(300_000L, File(local.root, "pics/one.jpg").length())
            } finally {
                smb.deleteRecursively(dest, true)
            }
        }
    }

    @Test fun cancelledCopyLeavesNoPartialFile() {
        val a = tempLocal(); val b = tempLocal()
        File(a.root, "big.bin").writeBytes(ByteArray(3_000_000))
        var reads = 0
        try {
            Transfer(a, listOf(a.stat(a.root + "/big.bin")!!), b, b.root, move = false, onProgress = {}, isCancelled = { ++reads > 3 }).run()
        } catch (_: TransferCancelled) {}
        assertFalse(File(b.root, "big.bin").exists())
    }

    @Test fun scannerFindsServers() {
        val host = env("TEST_SMB_HOST"); assumeTrue("TEST_SMB_HOST not set", host != null)
        val found = java.util.Collections.synchronizedList(ArrayList<FoundHost>())
        var last = 0
        NetworkScanner.scan(listOf(host!!, "192.0.2.1"), onFound = { found += it }, onProgress = { d, _ -> last = d }, isCancelled = { false })
        println("Scanner found: $found")
        assertEquals(2, last)
        val h = found.single()
        assertTrue(h.smb)
        assertEquals(env("TEST_NFS_HOST") != null, h.nfs)
    }

    @Test fun smbGuestListsPublicShare() {
        val host = env("TEST_SMB_HOST"); assumeTrue("TEST_SMB_HOST not set", host != null)
        SmbVfs(host!!).use { vfs ->
            val shares = vfs.list("/").map { it.name }
            println("Guest sees: $shares")
            assertTrue("public" in shares)
            vfs.list("/public") // readable as guest
        }
    }

    @Test fun subnetHosts() {
        val h = NetworkScanner.hostsOf("192.168.1.77", 24)
        assertEquals(254, h.size)
        assertEquals("192.168.1.1", h.first()); assertEquals("192.168.1.254", h.last())
        assertEquals(254, NetworkScanner.hostsOf("10.0.5.9", 8).size) // huge networks are cut to the own /24
    }
}

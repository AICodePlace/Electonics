package com.aicodeplace.postgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LookAlikeTest {
    private fun picture(seed: Int) = Random(seed).let { r -> IntArray(72) { r.nextInt(256) } }

    @Test fun recompressedCopyMatches() {
        val a = picture(1)
        val noisy = IntArray(72) { (a[it] + Random(it).nextInt(-3, 4)).coerceIn(0, 255) } // small changes, as JPEG makes
        val fa = LookAlike.fingerprint(a)
        val fb = LookAlike.fingerprint(noisy)
        assertTrue(LookAlike.distance(fa, fb) <= LookAlike.MAX_DISTANCE)
        assertTrue(LookAlike.same(LookAlike.Candidate(fa, 1080, 1350), LookAlike.Candidate(fb, 640, 800)))
    }

    @Test fun differentPicturesDoNotMatch() {
        val fps = (1..300).map { LookAlike.fingerprint(picture(it)) }
        val groups = LookAlike.groups(fps.map { LookAlike.Candidate(it, 1000, 1000) })
        assertEquals(emptyList<List<Int>>(), groups)
    }

    @Test fun shapeAndLengthMustAgree() {
        val f = LookAlike.fingerprint(picture(7))
        assertFalse(LookAlike.same(LookAlike.Candidate(f, 1000, 1000), LookAlike.Candidate(f, 1000, 1500)))
        assertFalse(LookAlike.same(LookAlike.Candidate(f, 720, 1280, 10_000), LookAlike.Candidate(f, 720, 1280, 30_000)))
        assertTrue(LookAlike.same(LookAlike.Candidate(f, 720, 1280, 10_000), LookAlike.Candidate(f, 1080, 1920, 10_400)))
        assertFalse(LookAlike.same(LookAlike.Candidate(0L, 100, 100), LookAlike.Candidate(0L, 100, 100))) // flat picture
    }

    @Test fun groupsCollectAllCopies() {
        val a = LookAlike.fingerprint(picture(1)); val b = LookAlike.fingerprint(picture(2))
        val items = listOf(a, b, a, a xor 0b11, b).map { LookAlike.Candidate(it, 800, 600) }
        assertEquals(listOf(listOf(0, 2, 3), listOf(1, 4)), LookAlike.groups(items))
    }
}

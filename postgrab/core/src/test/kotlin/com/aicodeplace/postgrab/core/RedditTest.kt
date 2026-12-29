package com.aicodeplace.postgrab.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RedditTest {
    private val listing = Reddit.parseListing(javaClass.getResource("/listing.json")!!.readText())
    private fun post(id: String) = listing.posts.single { it.id == id }

    @Test fun readsPostsAndNextPage() {
        assertEquals("t3_zz9", listing.after)
        assertEquals(10, listing.posts.size) // the comment (t1) is left out
    }

    @Test fun galleryInOrderSkippingFailedItems() {
        val m = post("gal1").media
        assertEquals(listOf("b2", "a1", "c3"), m.map { it.url.substringAfterLast('/').substringBefore('.') })
        assertEquals("https://preview.redd.it/b2.jpg?width=1080&s=def", m[0].url) // &amp; unescaped
        assertEquals(listOf("jpg", "png", "mp4"), m.map { it.ext })
        assertEquals(Kind.GIF, m[2].kind)
        assertEquals(listOf("gal1_0", "gal1_1", "gal1_2"), m.map { it.key })
        assertEquals("2025-12-29_gal1_2_my-trip-day-1.png", m[1].fileName())
    }

    @Test fun redditVideoWithSound() {
        val v = post("vid1").media.single()
        assertEquals(Kind.VIDEO, v.kind)
        assertEquals("https://v.redd.it/abc123/DASH_1080.mp4?source=fallback", v.url)
        assertEquals("https://v.redd.it/abc123/DASH_AUDIO_128.mp4", v.audioUrls.first())
        assertEquals("vid1", v.key)
    }

    @Test fun gifVideoHasNoSound() {
        val g = post("gif1").media.single()
        assertEquals(Kind.GIF, g.kind); assertEquals("mp4", g.ext); assertTrue(g.audioUrls.isEmpty())
    }

    @Test fun directImagesImgurAndRedgifs() {
        assertEquals("jpg", post("img1").media.single().ext)
        assertEquals("2025-12-29_img1.jpg", post("img1").media.single().fileName())
        assertEquals("https://i.imgur.com/AbCd.mp4", post("imgur1").media.single().url)
        assertEquals("happybigdog", post("rg1").media.single().redgifsId)
    }

    @Test fun crosspostUsesTheOriginalsMedia() {
        val v = post("xp1").media.single()
        assertEquals("https://v.redd.it/orig9/DASH_720.mp4?source=fallback", v.url)
        assertTrue("has_audio false: no sound to fetch", v.audioUrls.isEmpty())
        assertEquals("xp1", v.postId)
    }

    @Test fun skippedPostsSayWhy() {
        assertEquals("text post", post("txt1").skipped)
        assertEquals("link to example.com", post("lnk1").skipped)
        assertNull(post("hint1").skipped)
        assertEquals("https://preview.redd.it/hint.jpg?auto=webp&s=1", post("hint1").media.single().url)
    }

    @Test fun usernames() {
        assertEquals("Some_User-1", Reddit.cleanUsername(" u/Some_User-1 "))
        assertEquals("abc", Reddit.cleanUsername("https://www.reddit.com/user/abc/submitted/"))
        assertEquals("abc", Reddit.cleanUsername("/user/abc"))
        assertNull(Reddit.cleanUsername("a b"))
        assertNull(Reddit.cleanUsername("x"))
    }

    @Test fun communities() {
        assertEquals(Source(true, "EarthPorn"), Source.parse("r/EarthPorn", community = false))
        assertEquals(Source(true, "pics"), Source.parse("https://www.reddit.com/r/pics/comments/abc/title/", false))
        assertEquals(Source(true, "de"), Source.parse("de", community = true)) // a bare name follows the switch
        assertEquals(Source(false, "de_user"), Source.parse("de_user", community = false))
        assertEquals(Source(false, "bob"), Source.parse("u/bob", community = true)) // u/ wins over the switch
        assertNull(Source.parse("r/has-dash", false)) // dashes are not allowed in community names
        assertEquals("r/pics", Source(true, "pics").id)
        assertEquals("r/pics", Source(true, "pics").folder)
        assertEquals("bob", Source(false, "bob").folder)
        assertEquals(Source(true, "pics"), Source.fromId("r/pics"))
        assertEquals(Source(false, "bob"), Source.fromId("u/bob"))
    }

    @Test fun sharedLinks() {
        fun r(t: String) = Reddit.readShare(t)
        assertEquals(Shared.Found(Source(false, "bob_1")), r("https://www.reddit.com/user/bob_1/"))
        assertEquals(Shared.Short("https://www.reddit.com/u/bob_1/s/AbCdE12"), r("Check this out https://www.reddit.com/u/bob_1/s/AbCdE12"))
        assertEquals(Shared.Found(Source(true, "pics")), r("https://reddit.com/r/pics/"))
        assertEquals(Shared.Found(Source(true, "pics")), r("https://old.reddit.com/r/pics/top/?t=all"))
        assertEquals(Shared.PostLink("1abcde", "pics"),
            r("A nice photo\nhttps://www.reddit.com/r/pics/comments/1abcde/a_nice_photo/?utm_source=share"))
        assertEquals(Shared.PostLink("1abcde", null), r("https://redd.it/1abcde"))
        assertEquals(Shared.PostLink("xyz12", null), r("https://www.reddit.com/user/bob/comments/xyz12/title/"))
        assertEquals(Shared.Short("https://www.reddit.com/r/pics/s/Xy12AbC"), r("https://www.reddit.com/r/pics/s/Xy12AbC"))
        assertEquals(Shared.Found(Source(false, "bob_1")), r("u/bob_1"))
        assertNull(r("https://example.com/r/pics"))
        assertNull(r("https://i.redd.it/abc.jpg"))
    }

    @Test fun communityShareLinkWithDigits() {
        val link = "https://www.reddit.com/r/Dolcett_Fantasy_2/s/6Ckj9s8xqZ"
        assertEquals(Source(true, "Dolcett_Fantasy_2"), Source.parse(link, community = false))
        assertEquals(Shared.Short(link), Reddit.readShare(link))
        assertEquals(Shared.Found(Source(true, "Dolcett_Fantasy_2")),
            Reddit.readShare("https://www.reddit.com/r/Dolcett_Fantasy_2/?share_id=abc&utm_medium=android_app"))
    }

    @Test fun postInfo() {
        val json = """[{"data":{"children":[{"kind":"t3","data":{"author":"bob","subreddit":"pics"}}]}},{}]"""
        assertEquals("bob" to "pics", Reddit.parsePostInfo(json))
        assertEquals(null to "pics", Reddit.parsePostInfo(json.replace("bob", "[deleted]")))
    }

    @Test fun communityListings() {
        val paths = Reddit.listingPaths(Source(true, "pics"), deep = true)
        assertEquals("/r/pics/new", paths.first())
        assertEquals(7, paths.toSet().size)
        assertEquals(listOf("/r/pics/new"), Reddit.listingPaths(Source(true, "pics"), deep = false))
        assertEquals("https://www.reddit.com/r/pics/top.json?t=all&limit=100&raw_json=1&after=t3_x",
            Reddit.listingUrl("www.reddit.com", "/r/pics/top?t=all", "t3_x", json = true))
        assertEquals("https://oauth.reddit.com/r/pics/new?limit=100&raw_json=1",
            Reddit.listingUrl("oauth.reddit.com", "/r/pics/new", null, json = false))
        assertEquals("https://www.reddit.com/user/bob/submitted.json?sort=new&limit=100&raw_json=1",
            Reddit.listingUrl("www.reddit.com", "/user/bob/submitted?sort=new", null, json = true))
    }

    @Test fun deepScanReadsMoreSorts() {
        assertEquals(1, Reddit.listingPaths("abc", false).size)
        assertEquals(4, Reddit.listingPaths("abc", true).toSet().size)
    }

    @Test fun redgifsAnswer() {
        assertEquals("https://media.redgifs.com/A.mp4",
            Reddit.redgifsUrl("""{"gif":{"id":"a","urls":{"sd":"https://media.redgifs.com/A-mobile.mp4","hd":"https://media.redgifs.com/A.mp4"}}}"""))
        assertNull(Reddit.redgifsUrl("""{"error":{"code":"NotFound"}}"""))
    }
}

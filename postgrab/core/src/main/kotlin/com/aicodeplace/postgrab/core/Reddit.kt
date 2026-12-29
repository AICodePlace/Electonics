package com.aicodeplace.postgrab.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class Kind { IMAGE, GIF, VIDEO }

/**
 * One file to download. [url] is direct, except for RedGifs ([redgifsId] set), which needs one
 * more lookup. A Reddit video comes without sound: [audioUrls] are the places its sound may be,
 * tried in order, then joined to the video.
 */
data class MediaItem(
    val postId: String,
    val index: Int, // position in a gallery, 0 for a single file
    val count: Int, // files in the post
    val kind: Kind,
    val url: String,
    val ext: String,
    val title: String,
    val subreddit: String,
    val created: Long, // seconds since 1970
    val audioUrls: List<String> = emptyList(),
    val redgifsId: String? = null,
) {
    /** A stable key for "already downloaded". */
    val key get() = if (count > 1) "${postId}_$index" else postId

    /** e.g. 2026-12-29_abc123_2_my-title.jpg: sorts by date, and the post can be found again from it. */
    fun fileName(): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(created * 1000))
        val part = if (count > 1) "_${index + 1}" else ""
        val slug = slug(title)
        return "${day}_$postId$part${if (slug.isEmpty()) "" else "_$slug"}.$ext"
    }
}

data class Post(val id: String, val title: String, val media: List<MediaItem>, val skipped: String?)

data class Listing(val posts: List<Post>, val after: String?)

object Reddit {
    /** The listing pages to read for a user. Deep scan reads more sorts, as each stops at about 1,000 posts. */
    fun listingPaths(user: String, deep: Boolean): List<String> {
        val base = "/user/$user/submitted"
        val paths = mutableListOf("$base?sort=new")
        if (deep) paths += listOf("$base?sort=top&t=all", "$base?sort=hot", "$base?sort=controversial&t=all")
        return paths
    }

    /** Usernames are 3-20 letters, digits, - and _; accepts "u/name", "/user/name" and profile links. */
    fun cleanUsername(input: String): String? {
        var s = input.trim().trimEnd('/')
        Regex("""(?:reddit\.com)?/?(?:u|user)/([A-Za-z0-9_-]+)""").find(s)?.let { s = it.groupValues[1] }
        return s.takeIf { Regex("""[A-Za-z0-9_-]{3,20}""").matches(it) }
    }

    fun parseListing(text: String): Listing {
        val data = JSONObject(text).getJSONObject("data")
        val children = data.optJSONArray("children") ?: JSONArray()
        val posts = (0 until children.length())
            .map { children.getJSONObject(it) }
            .filter { it.optString("kind") == "t3" }
            .map { parsePost(it.getJSONObject("data")) }
        return Listing(posts, data.optString("after").takeIf { it.isNotEmpty() && it != "null" })
    }

    fun parsePost(p: JSONObject): Post {
        val id = p.getString("id")
        val title = p.optString("title")
        // A crosspost keeps its media in the original post.
        val src = p.optJSONArray("crosspost_parent_list")?.optJSONObject(0) ?: p
        val found = mutableListOf<Triple<Kind, String, List<String>>>() // kind, url, audio
        var redgifs: String? = null
        val sub = p.optString("subreddit")
        val created = p.optDouble("created_utc", 0.0).toLong()

        when {
            src.optBoolean("is_gallery") || src.has("media_metadata") && src.has("gallery_data") -> {
                val meta = src.optJSONObject("media_metadata")
                val order = src.optJSONObject("gallery_data")?.optJSONArray("items")
                val ids = if (order != null) (0 until order.length()).map { order.getJSONObject(it).getString("media_id") }
                else meta?.keys()?.asSequence()?.toList().orEmpty()
                for (mid in ids) {
                    val m = meta?.optJSONObject(mid) ?: continue
                    if (m.optString("status", "valid") != "valid") continue
                    val s = m.optJSONObject("s") ?: continue
                    when {
                        s.has("mp4") -> found += Triple(Kind.GIF, html(s.getString("mp4")), emptyList())
                        s.has("gif") -> found += Triple(Kind.GIF, html(s.getString("gif")), emptyList())
                        s.has("u") -> found += Triple(Kind.IMAGE, html(s.getString("u")), emptyList())
                    }
                }
            }
            redditVideo(src) != null -> {
                val v = redditVideo(src)!!
                val url = html(v.getString("fallback_url"))
                val audio = if (v.optBoolean("is_gif") || v.has("has_audio") && !v.optBoolean("has_audio")) emptyList()
                else audioCandidates(url)
                found += Triple(if (v.optBoolean("is_gif")) Kind.GIF else Kind.VIDEO, url, audio)
            }
            else -> {
                val url = html(src.optString("url_overridden_by_dest").ifEmpty { src.optString("url") })
                val host = host(url)
                val path = runCatching { URI(url).path ?: "" }.getOrDefault("").lowercase()
                when {
                    host.endsWith("redgifs.com") -> redgifs = path.trimEnd('/').substringAfterLast('/').substringBefore('.')
                        .substringBefore('-').lowercase().takeIf { it.isNotEmpty() }
                    host.endsWith("imgur.com") && path.endsWith(".gifv") ->
                        found += Triple(Kind.VIDEO, url.substringBefore('?').removeSuffix(".gifv") + ".mp4", emptyList())
                    IMAGE_EXT.any { path.endsWith(".$it") } ->
                        found += Triple(if (path.endsWith(".gif")) Kind.GIF else Kind.IMAGE, url, emptyList())
                    path.endsWith(".mp4") -> found += Triple(Kind.VIDEO, url, emptyList())
                    src.optString("post_hint") == "image" -> previewImage(src)?.let { found += Triple(Kind.IMAGE, it, emptyList()) }
                }
                // A link to a video site often still has a Reddit-made video preview.
                if (found.isEmpty() && redgifs == null) {
                    src.optJSONObject("preview")?.optJSONObject("reddit_video_preview")?.let {
                        found += Triple(Kind.VIDEO, html(it.getString("fallback_url")), emptyList())
                    }
                }
            }
        }

        if (redgifs != null) {
            val item = MediaItem(id, 0, 1, Kind.VIDEO, "", "mp4", title, sub, created, redgifsId = redgifs)
            return Post(id, title, listOf(item), null)
        }
        val items = found.mapIndexed { i, (kind, url, audio) ->
            MediaItem(id, i, found.size, kind, url, extOf(url, kind), title, sub, created, audio)
        }
        val skipped = if (items.isNotEmpty()) null else when {
            p.optString("removed_by_category").isNotEmpty() -> "removed"
            p.optBoolean("is_self") -> "text post"
            else -> "link to ${host(p.optString("url")).ifEmpty { "another site" }}"
        }
        return Post(id, title, items, skipped)
    }

    private fun redditVideo(p: JSONObject): JSONObject? =
        p.optJSONObject("secure_media")?.optJSONObject("reddit_video")
            ?: p.optJSONObject("media")?.optJSONObject("reddit_video")

    /** v.redd.it keeps sound in a separate file whose name changed over the years. */
    fun audioCandidates(videoUrl: String): List<String> {
        val base = videoUrl.substringBefore('?').substringBeforeLast('/')
        return listOf("DASH_AUDIO_128.mp4", "DASH_AUDIO_64.mp4", "DASH_audio.mp4", "audio").map { "$base/$it" }
    }

    private fun previewImage(p: JSONObject): String? =
        p.optJSONObject("preview")?.optJSONArray("images")?.optJSONObject(0)?.optJSONObject("source")
            ?.optString("url")?.takeIf { it.isNotEmpty() }?.let(::html)

    /** RedGifs' answer to /v2/gifs/<id>: the best video it offers. */
    fun redgifsUrl(text: String): String? {
        val urls = JSONObject(text).optJSONObject("gif")?.optJSONObject("urls") ?: return null
        return listOf("hd", "sd").map { urls.optString(it) }.firstOrNull { it.isNotEmpty() }
    }

    private val IMAGE_EXT = listOf("jpg", "jpeg", "png", "gif", "webp")

    private fun extOf(url: String, kind: Kind): String {
        val path = runCatching { URI(url).path ?: "" }.getOrDefault("")
        val ext = path.substringAfterLast('.', "").lowercase()
        return when {
            kind == Kind.VIDEO -> "mp4"
            kind == Kind.GIF && url.contains("format=mp4") -> "mp4"
            ext in IMAGE_EXT || ext == "mp4" -> if (ext == "jpeg") "jpg" else ext
            else -> if (kind == Kind.GIF) "gif" else "jpg"
        }
    }

    private fun host(url: String) = runCatching { URI(url).host?.lowercase() ?: "" }.getOrDefault("")

    /** Listing URLs come HTML-escaped unless raw_json=1 is asked for; handle both. */
    private fun html(s: String) = s.replace("&amp;", "&")
}

internal fun slug(title: String): String =
    title.lowercase()
        .replace(Regex("""[^\p{L}\p{N}]+"""), "-")
        .trim('-')
        .take(50)
        .trimEnd('-')

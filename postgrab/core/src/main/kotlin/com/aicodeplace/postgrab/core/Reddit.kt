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

/** What to download: a user's posts or a community (subreddit). */
data class Source(val community: Boolean, val name: String) {
    /** "u/name" or "r/name": the key in the queue and in saved state, and what the screen shows. */
    val id get() = (if (community) "r/" else "u/") + name

    /** Folder under Download/PostGrab: a user's name, or r/<name> (no username is one letter, so these never clash). */
    val folder get() = if (community) "r/$name" else name

    companion object {
        fun fromId(id: String) = Source(id.startsWith("r/"), id.substringAfter('/'))

        /**
         * Reads "name", "u/name", "r/name", "/user/name" or a profile or community link. A bare name is a
         * community when [community] is set, otherwise a user.
         */
        fun parse(input: String, community: Boolean): Source? {
            val s = input.trim().trimEnd('/')
            Regex("""(?:^|/)r/([A-Za-z0-9_]+)(?=$|[/?#\s])""").find(s)?.let { return valid(Source(true, it.groupValues[1])) }
            Regex("""(?:^|/)(?:u|user)/([A-Za-z0-9_-]+)(?=$|[/?#\s])""").find(s)?.let { return valid(Source(false, it.groupValues[1])) }
            if (s.contains('/')) return null
            return valid(Source(community, s))
        }

        private fun valid(src: Source): Source? {
            val ok = if (src.community) Regex("""[A-Za-z0-9_]{2,21}""") else Regex("""[A-Za-z0-9_-]{3,20}""")
            return src.takeIf { ok.matches(it.name) }
        }
    }
}

/** What a link shared to the app points at. */
sealed class Shared {
    /** A profile or a community. */
    data class Found(val source: Source) : Shared()
    /** One post: the app looks up who posted it, then offers that user or the community. */
    data class PostLink(val id: String, val community: String?) : Shared()
    /** A short share link (reddit.com/r/x/s/…, redd.it/…): open it to see where it leads, then read again. */
    data class Short(val url: String) : Shared()
}

data class Post(val id: String, val title: String, val media: List<MediaItem>, val skipped: String?)

data class Listing(val posts: List<Post>, val after: String?)

object Reddit {
    /** The listing pages to read for a user. Deep scan reads more sorts, as each stops at about 1,000 posts. */
    fun listingPaths(user: String, deep: Boolean): List<String> = listingPaths(Source(false, user), deep)

    /**
     * The listings to read, newest first. Each stops at about 1,000 posts, so deep scan reads more
     * sorts; a busy community gets top of the year, month and week too, which reach different posts.
     */
    fun listingPaths(source: Source, deep: Boolean): List<String> {
        if (!source.community) {
            val base = "/user/${source.name}/submitted"
            val paths = mutableListOf("$base?sort=new")
            if (deep) paths += listOf("$base?sort=top&t=all", "$base?sort=hot", "$base?sort=controversial&t=all")
            return paths
        }
        val base = "/r/${source.name}"
        val paths = mutableListOf("$base/new")
        if (deep) paths += listOf("$base/hot", "$base/top?t=all", "$base/top?t=year", "$base/top?t=month",
            "$base/top?t=week", "$base/controversial?t=all")
        return paths
    }

    /** The full URL of one listing page on [host]; `.json` goes on the path, before any query. */
    fun listingUrl(host: String, path: String, after: String?, json: Boolean): String {
        val base = path.substringBefore('?')
        val query = path.substringAfter('?', "")
        val params = listOfNotNull(query.ifEmpty { null }, "limit=100", "raw_json=1", after?.let { "after=$it" })
        return "https://$host$base${if (json) ".json" else ""}?" + params.joinToString("&")
    }

    /**
     * Reads what the Reddit app or a browser shares: a link, often with the post's title before it.
     * Returns null when there is no Reddit link in it.
     */
    fun readShare(text: String): Shared? {
        val url = Regex("""https?://[^\s<>"]+""").find(text)?.value?.trimEnd('.', ',', ')')
            ?: return Source.parse(text, false)?.let { Shared.Found(it) }
        val host = Regex("""^https?://([^/?#]+)""").find(url)?.groupValues?.get(1)?.lowercase() ?: return null
        val path = url.substringAfter(host, "").substringBefore('?').substringBefore('#').trimEnd('/')
        if (host == "redd.it" || host.endsWith(".redd.it") && !host.startsWith("i.") && !host.startsWith("v.")) {
            val id = path.trim('/')
            return if (Regex("""[a-z0-9]{4,10}""").matches(id)) Shared.PostLink(id, null) else null
        }
        if (host != "reddit.com" && !host.endsWith(".reddit.com")) return null
        val parts = path.split('/').filter { it.isNotEmpty() }
        // /comments/<id> and /r/<sub>/comments/<id>/<title>, and /user/<name>/comments/<id>
        val c = parts.indexOf("comments")
        if (c >= 0 && c + 1 < parts.size) {
            val sub = if (parts.firstOrNull() == "r") parts.getOrNull(1) else null
            return Shared.PostLink(parts[c + 1], sub)
        }
        if (parts.getOrNull(2) == "s") return Shared.Short(url)
        if (parts.firstOrNull() in setOf("r", "u", "user")) return Source.parse(path, false)?.let { Shared.Found(it) }
        return null
    }

    /** Who posted a post and where, from /comments/<id>.json: (author or null if deleted, community). */
    fun parsePostInfo(json: String): Pair<String?, String> {
        val d = JSONArray(json).getJSONObject(0).getJSONObject("data").getJSONArray("children").getJSONObject(0).getJSONObject("data")
        val author = d.optString("author").takeIf { it.isNotEmpty() && it != "[deleted]" }
        return author to d.getString("subreddit")
    }

    /** Usernames are 3-20 letters, digits, - and _; accepts "u/name", "/user/name" and profile links. */
    fun cleanUsername(input: String): String? = Source.parse(input, false)?.takeIf { !it.community }?.name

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

package com.aicodeplace.imagegen.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

class ApiException(val code: Int, message: String) : IOException(message)

data class LoraInfo(
    val name: String, val arch: String, val defaultWeight: Double, val triggerWords: List<String> = emptyList(),
    /** sdxl, pony, illustrious, sd15, wan5b or any; null from servers that don't say (then arch decides). */
    val family: String? = null,
    /** sex, bdsm, hentai, pixg, gore or any: the app mode it shows in ("any" shows in every mode). */
    val category: String = "sex",
)

/** LoRAs whose name or keywords hold every typed word (any case); those in [keep] (turned on) always stay. */
fun List<LoraInfo>.search(query: String, keep: (String) -> Boolean = { false }): List<LoraInfo> =
    filter { keep(it.name) || loraMatches(it.name, it.triggerWords, query) }

/** True when every typed word (any case) is in the name or in one of the keywords; an empty query matches all. */
fun loraMatches(name: String, keywords: List<String>, query: String): Boolean =
    query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        .all { w -> name.lowercase().contains(w) || keywords.any { it.lowercase().contains(w) } }

/** The app's modes: each shows its own LoRAs (plus the "any" ones) and has its own colours. */
val MODES = listOf("sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "god")
/** Modes with violence and no sexual content: no sex stories there. */
fun noStories(mode: String?) = mode == "gore"
/** The categories a model or LoRA can have: a mode, or "any" (every mode). God mode shows everything. */
val CATEGORIES = listOf("sex", "bdsm", "hentai", "pixg", "presex", "ansex", "hesex", "gore", "any")
fun modeLabel(mode: String) = when (mode) { "bdsm" -> "BDSM"; "hentai" -> "Hentai"; "pixg" -> "PixG"; "presex" -> "PreSex"; "ansex" -> "AnSex"; "hesex" -> "HeSex"; "gore" -> "Gore"; "god" -> "God"; "any" -> "Every mode"; else -> "Sex" }

/** The modes of a category: one ("sex") or several ("sex,bdsm"). */
fun categoriesOf(category: String?): List<String> = category.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }

/** "Sex, BDSM", or "every mode". */
fun categoryText(category: String?): String {
    val cs = categoriesOf(category)
    return if (cs.isEmpty() || "any" in cs) "every mode" else cs.joinToString(", ") { modeLabel(it) }
}

/** Tap [c] on the mode chips of [selected]: several modes may be on; Every mode stands alone, and Gore never goes
 *  with a sexual mode. Null: that would leave none on. */
fun nextCategories(selected: String, c: String): String? {
    if (c == "any") return "any"
    var next = categoriesOf(selected).filter { it != "any" }
    next = if (c in next) next - c else next + c
    next = if (c == "gore") (if ("gore" in next) listOf("gore") else next) else next.filter { it != "gore" }
    return if (next.isEmpty()) null else CATEGORIES.filter { it in next }.joinToString(",")
}

/** The families a model or LoRA of [arch] can be set to. */
fun familiesFor(arch: String, kind: String): List<String> = when (arch) {
    "sdxl" -> listOf("sdxl", "pony", "illustrious") + (if (kind == "loras") listOf("any") else emptyList())
    "sd15" -> listOf("sd15") + (if (kind == "loras") listOf("any") else emptyList())
    else -> emptyList()
}

/** Whether something of [category] shows in [mode]. Hentai mode shows only hentai models and LoRAs. */
fun inMode(category: String, mode: String?): Boolean {
    val cs = categoriesOf(category)
    return if (mode == "hentai") "hentai" in cs else mode == null || mode == "god" || "any" in cs || mode in cs
}

/** A model or LoRA being put on the GPU VM's disk: queued, downloading, done or error. */
data class DownloadInfo(val state: String, val doneMb: Int = 0, val totalMb: Int? = null, val error: String? = null) {
    companion object {
        fun map(o: JSONObject?): Map<String, DownloadInfo> = o?.keys()?.asSequence()?.associateWith { k ->
            val v = o.getJSONObject(k)
            DownloadInfo(v.optString("state"), v.optInt("done_mb"), if (v.isNull("total_mb")) null else v.optInt("total_mb"),
                v.str("error"))
        } ?: emptyMap()
    }
}

/** One result of a model search on Civitai, civitai.red or Hugging Face. */
data class SearchVersion(
    val id: String, val name: String, val baseModel: String, val family: String?, val sizeMb: Int?,
    val triggerWords: List<String>, val thumb: String?, val url: String,
)

data class SearchItem(
    val source: String, val id: String, val kind: String, val name: String, val suggestedName: String,
    val creator: String?, val nsfw: Boolean, val downloads: Long, val likes: Long, val tags: List<String>,
    val thumb: String?, val page: String, val versions: List<SearchVersion>,
) {
    companion object {
        fun parse(o: JSONObject) = SearchItem(
            source = o.optString("source"), id = o.optString("id"), kind = o.optString("kind"),
            name = o.optString("name"), suggestedName = o.optString("suggested_name"), creator = o.str("creator"),
            nsfw = o.optBoolean("nsfw"), downloads = o.optLong("downloads"), likes = o.optLong("likes"),
            tags = o.optJSONArray("tags").strings(), thumb = o.str("thumb"), page = o.optString("page"),
            versions = o.optJSONArray("versions")?.let { a ->
                (0 until a.length()).map { i ->
                    val v = a.getJSONObject(i)
                    SearchVersion(v.optString("id"), v.optString("name"), v.optString("base_model"), v.str("family"),
                        if (v.isNull("size_mb")) null else v.optInt("size_mb"), v.optJSONArray("trigger_words").strings(),
                        v.str("thumb"), v.optString("url"))
                }
            } ?: emptyList(),
        )
    }
}

data class SearchPage(val items: List<SearchItem>, val next: String?)

/** One idea of a multi generation: waiting, writing (Prompt AI), generating, done, error or cancelled. */
data class BatchItem(val idea: String, val status: String, val prompt: String?, val model: String?,
                     val images: List<String>, val error: String?)

/** target: "image" or "video" (one clip per idea). */
data class Batch(val id: String, val created: Double, val status: String, val count: Int, val items: List<BatchItem>,
                 val target: String = "image") {
    val isVideo get() = target == "video"
    val done get() = items.count { it.status == "done" }
    val finished get() = items.count { it.status in setOf("done", "error", "cancelled") }
    val isRunning get() = status == "running"

    companion object {
        fun parse(o: JSONObject) = Batch(
            id = o.optString("id"), created = o.optDouble("created"), status = o.optString("status"),
            count = o.optInt("count", 1),
            target = if (o.optString("target") == "video") "video" else "image",
            items = o.optJSONArray("items")?.let { a ->
                (0 until a.length()).map { i ->
                    val x = a.getJSONObject(i)
                    BatchItem(x.optString("idea"), x.optString("status"), x.str("prompt"), x.str("model"),
                        x.optJSONArray("images").strings(), x.str("error"))
                }
            } ?: emptyList(),
        )
    }
}

/** A story the chat model writes on the server: waiting, starting (the model), writing, done, error or
 *  cancelled. The list gives only the start of the text; story(id) gives it all. */
data class Story(val id: String, val created: Double, val status: String, val title: String, val women: String,
                 val men: String, val plot: String, val words: Int, val model: String, val part: Int,
                 val parts: Int, val progress: String, val text: String, val error: String?,
                 val notes: String = "", val length: String? = null,
                 /** In the Library (never removed by the server); the bookmarked paragraph; when last edited. */
                 val kept: Boolean = false, val bookmark: Int? = null, val edited: Double? = null,
                 /** The cover picture (a gallery name); "making" or "failed: …"; an edit that can be restored. */
                 val cover: String? = null, val coverStatus: String? = null, val hasPrevious: Boolean = false,
                 /** Next chapters share a series (the first part's id); part 1, 2, … */
                 val series: String? = null, val partNo: Int? = null,
                 /** Pictures between the paragraphs; "choosing the scenes" / "making the pictures" / "failed: …". */
                 val illustrations: List<Illustration> = emptyList(), val illusStatus: String? = null,
                 /** Your 1-5 star rating (null: not rated). */
                 val rating: Int? = null) {
    val illustrating get() = illusStatus?.let { it.startsWith("choosing") || it.startsWith("making") } == true
    val isRunning get() = status in setOf("waiting", "starting", "writing")
    /** The paragraphs, as the server counts them for bookmarks (split on blank lines). */
    val paragraphs: List<String> get() = text.split(Regex("\\n\\s*\\n")).map { it.trim() }.filter { it.isNotEmpty() }

    /** The story as Markdown: "# title", then the paragraphs. */
    fun asMarkdown(): String = "# ${title.ifBlank { "Story" }}\n\n" + paragraphs.joinToString("\n\n") + "\n"
    val wordCount get() = text.split(Regex("\\s+")).count { it.isNotBlank() }

    /** The story as a .txt file: title, the characters and plot, then the text. */
    fun asText(): String = buildString {
        append(title).append("\n\n")
        if (women.isNotBlank()) append("Woman / women: ").append(women.trim()).append('\n')
        if (men.isNotBlank()) append("Man / men: ").append(men.trim()).append('\n')
        if (plot.isNotBlank()) append("Plot: ").append(plot.trim()).append('\n')
        if (notes.isNotBlank()) append("Instructions: ").append(notes.trim()).append('\n')
        append('\n').append(text.trim()).append('\n')
    }

    companion object {
        /** Story lengths: id, label, about how many words. */
        val LENGTHS = listOf(Triple("short", "Short", 1000), Triple("medium", "Medium", 2500), Triple("long", "Long", 5000))
        /** How much a Continue adds: id, label, about how many words. */
        val MORE = listOf(Triple("short", "A little", 500), Triple("medium", "Some", 1000), Triple("long", "A lot", 2000))
        fun parse(o: JSONObject) = Story(
            id = o.optString("id"), created = o.optDouble("created"), status = o.optString("status"),
            title = o.optString("title"), women = o.optString("women"), men = o.optString("men"),
            plot = o.optString("plot"), words = o.optInt("words"), model = o.optString("model"),
            part = o.optInt("part"), parts = o.optInt("parts", 1), progress = o.optString("progress"),
            text = o.optString("text"), error = o.str("error"), notes = o.optString("notes"),
            length = o.str("length"), kept = o.optBoolean("kept", false),
            bookmark = if (o.has("bookmark") && !o.isNull("bookmark")) o.optInt("bookmark") else null,
            edited = if (o.has("edited") && !o.isNull("edited")) o.optDouble("edited") else null,
            cover = o.str("cover"), coverStatus = o.str("cover_status"), hasPrevious = !o.str("prev_text").isNullOrEmpty(),
            series = o.str("series"), partNo = if (o.has("part_no") && !o.isNull("part_no")) o.optInt("part_no") else null,
            illustrations = o.optJSONArray("illustrations")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    a.optJSONObject(i)?.let { x ->
                        val p = x.opt("p")
                        if (p is Number && x.optString("image").isNotEmpty()) Illustration(p.toInt(), x.optString("image")) else null
                    }
                }
            } ?: emptyList(),
            illusStatus = o.str("illus_status"),
            rating = if (o.has("rating") && !o.isNull("rating")) o.optInt("rating").takeIf { it in 1..5 } else null,
        )
    }
}

/** A picture shown after paragraph [p] of a story. */
data class Illustration(val p: Int, val image: String)

/** A Cast character (21 or older), kept on the server. */
data class CastMember(val id: String?, val name: String, val gender: String, val age: Int,
                      val looks: String = "", val personality: String = "", val style: String = "") {
    /** "Elena, 32, woman: tall; confident; wears …", as the server's story.character_text. */
    val text: String get() {
        val rest = listOf(looks, personality, if (style.isNotBlank()) "wears $style" else "").filter { it.isNotBlank() }.joinToString("; ")
        return "$name, $age, $gender" + if (rest.isNotEmpty()) ": $rest" else ""
    }
    fun toJson(): JSONObject = JSONObject().put("name", name).put("gender", gender).put("age", age)
        .put("looks", looks).put("personality", personality).put("style", style).also { if (id != null) it.put("id", id) }

    companion object {
        fun parse(o: JSONObject) = CastMember(o.str("id"), o.optString("name"), o.optString("gender", "woman"),
            o.optInt("age", 30), o.optString("looks"), o.optString("personality"), o.optString("style"))
    }
}

/** A prompt template: {slot}s filled from short lists; a {character} slot takes someone from the Cast. */
/** A Sort into albums: album -> pictures added, catch-all album -> taken out, pictures looked at, days (0: all). */
data class SortResult(val added: Map<String, Int>, val moved: Map<String, Int>, val checked: Int, val days: Int)

/** One model on the Models screen. kind: llm (agent, chat) | picture (video, images);
 *  state: off | queued | downloading | starting | loading | ready | error; downloaded: on the GPU's disk. */
data class ModelRow(val kind: String, val name: String, val title: String, val sizeGb: Double?, val state: String,
                    val progress: String, val error: String?, val downloaded: Boolean, val category: String) {
    val busy get() = state in listOf("queued", "downloading", "starting", "loading")
    companion object {
        fun parse(o: JSONObject) = ModelRow(o.optString("kind"), o.optString("name"), o.optString("title"),
            if (o.isNull("size_gb")) null else o.optDouble("size_gb"), o.optString("state", "off"),
            o.optString("progress"), if (o.isNull("error")) null else o.optString("error"), o.optBoolean("downloaded"),
            o.optString("category"))
    }
}
data class ModelGroup(val id: String, val title: String, val models: List<ModelRow>)
data class ModelsOverview(val gpu: String, val groups: List<ModelGroup>) {
    companion object {
        fun parse(o: JSONObject): ModelsOverview {
            val g = o.optJSONArray("groups") ?: JSONArray()
            return ModelsOverview(o.optString("gpu"), (0 until g.length()).map { i ->
                val x = g.getJSONObject(i); val m = x.optJSONArray("models") ?: JSONArray()
                ModelGroup(x.optString("id"), x.optString("title"), (0 until m.length()).map { ModelRow.parse(m.getJSONObject(it)) })
            })
        }
    }
}

data class PromptTemplate(val id: String?, val name: String, val kind: String, val mode: String, val prompt: String,
                          val slots: Map<String, List<String>> = emptyMap(), val negative: String? = null,
                          val model: String? = null, val loras: Map<String, Double> = emptyMap(),
                          val size: String? = null, val shape: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("kind", kind).put("mode", mode).put("prompt", prompt)
        .put("slots", JSONObject(slots.mapValues { JSONArray(it.value) }))
        .also { o ->
            if (id != null) o.put("id", id)
            negative?.let { o.put("negative", it) }; model?.let { o.put("model", it) }
            size?.let { o.put("size", it) }; shape?.let { o.put("shape", it) }
            if (loras.isNotEmpty()) o.put("loras", JSONObject(loras))
        }

    companion object {
        fun parse(o: JSONObject): PromptTemplate {
            val sl = o.optJSONObject("slots")
            val lo = o.optJSONObject("loras")
            return PromptTemplate(o.str("id"), o.optString("name"), o.optString("kind", "image"), o.optString("mode", "any"),
                o.optString("prompt"),
                sl?.keys()?.asSequence()?.associateWith { k -> sl.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList() } ?: emptyMap(),
                o.str("negative"), o.str("model"),
                lo?.keys()?.asSequence()?.associateWith { lo.optDouble(it) } ?: emptyMap(), o.str("size"), o.str("shape"))
        }
    }
}

/** Saved story instructions (Extra instructions). */
data class StoryPreset(val id: String?, val name: String, val text: String) {
    companion object { fun parse(o: JSONObject) = StoryPreset(o.str("id"), o.optString("name"), o.optString("text")) }
}

/** The {slot} names of a template, in order, once each. */
fun templateSlots(prompt: String): List<String> = Regex("\\{(\\w+)\\}").findAll(prompt).map { it.groupValues[1] }.distinct().toList()

/** Same as the server's story.fill_template: an empty slot disappears with its comma. */
fun fillTemplate(prompt: String, values: Map<String, String>): String {
    var t = Regex("\\{(\\w+)\\}").replace(prompt) { (values[it.groupValues[1]] ?: "").trim() }
    t = Regex("\\s*,(\\s*,)+").replace(t, ",")
    t = Regex("\\s+(in|at|with|on|wearing)\\s*(,|$)").replace(t) { it.groupValues[2] }
    t = Regex("\\s+,").replace(t, ",")
    t = Regex("^\\s*,\\s*|\\s*,\\s*$").replace(t, "")
    return Regex("\\s{2,}").replace(t, " ").trim()
}

/** A word rule: built-in words (locked) and the owner's own words, which can be added and removed. */
data class RuleList(val id: String, val title: String, val about: String, val builtin: List<String>, val words: List<String>)
data class RuleText(val id: String, val title: String, val text: String)
data class Rules(val lists: List<RuleList>, val texts: List<RuleText>) {
    companion object {
        fun parse(o: JSONObject) = Rules(
            lists = o.optJSONArray("lists")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { x ->
                RuleList(x.optString("id"), x.optString("title"), x.optString("about"),
                    x.optJSONArray("builtin").strings(), x.optJSONArray("words").strings()) } } } ?: emptyList(),
            texts = o.optJSONArray("texts")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { x ->
                RuleText(x.optString("id"), x.optString("title"), x.optString("text")) } } } ?: emptyList(),
        )
    }
}

/** The ideas in a multi-generator text: paragraphs separated by a blank line. */
fun splitIdeas(text: String): List<String> =
    text.replace("\r", "").split(Regex("\n\\s*\n")).map { it.trim().replace(Regex("\\s*\n\\s*"), " ") }.filter { it.isNotEmpty() }

/** Where a LoRA or model added by hand comes from. */
val MANUAL_SITES = listOf("hf" to "Hugging Face", "civitai" to "Civitai", "civitai_red" to "civitai.red", "link" to "Other link")

/**
 * The catalog source for something added by hand, or an error message for the user.
 *  - Hugging Face: a file link (…/blob/main/x.safetensors or …/resolve/…), "owner/repo/path/x.safetensors",
 *    "hf:…", or for a model "owner/repo" (a diffusers repo).
 *  - Civitai / civitai.red: a version link (…?modelVersionId=123), a download link, or a version id.
 */
fun manualSource(site: String, input: String, lora: Boolean): Result<String> {
    val t = input.trim().removeSuffix("/")
    fun err(m: String) = Result.failure<String>(IllegalArgumentException(m))
    if (t.isEmpty()) return err("Paste the link first.")
    return when (site) {
        "hf" -> {
            if (t.startsWith("hf:")) return Result.success(t)
            val path = t.substringAfter("huggingface.co/", t).substringBefore("?")
            val parts = path.split("/").filter { it.isNotEmpty() }
            when {
                parts.size >= 4 && parts[2] in setOf("blob", "resolve") ->
                    Result.success("hf:${parts[0]}/${parts[1]}/${parts.drop(4).joinToString("/")}")
                        .takeIf { parts.size >= 5 } ?: err("That link has no file in it.")
                parts.size >= 3 && parts.last().endsWith(".safetensors") -> Result.success("hf:" + parts.joinToString("/"))
                parts.size == 2 && !lora -> Result.success(parts.joinToString("/"))
                parts.size == 2 -> err("Give the LoRA's file: open it on Hugging Face and copy the link of the .safetensors file.")
                else -> err("Not a Hugging Face file link or owner/repo.")
            }
        }
        "civitai", "civitai_red" -> {
            val host = if (site == "civitai") "civitai.com" else "civitai.red"
            val version = Regex("modelVersionId=(\\d+)").find(t)?.groupValues?.get(1)
                ?: Regex("/api/download/models/(\\d+)").find(t)?.groupValues?.get(1)
                ?: t.takeIf { it.all(Char::isDigit) }
            if (version == null) err("Open the version you want on $host and copy its link (it has ?modelVersionId=…).")
            else Result.success("https://$host/api/download/models/$version")
        }
        else -> if (t.startsWith("https://") || t.startsWith("http://")) Result.success(t) else err("The link must start with https://")
    }
}

/** A chat model on the server: "chat" (roleplay) or "prompt" (Prompt AI), and its state on the GPU. */
/** A chat model on the Manage tab, with whether the owner removed it. */
data class ManagedLlm(val name: String, val role: String, val title: String, val sizeGb: Double?, val source: String, val removed: Boolean) {
    companion object {
        fun list(o: JSONObject): List<ManagedLlm> {
            val a = o.optJSONArray("models") ?: return emptyList()
            return (0 until a.length()).map { i -> a.getJSONObject(i).let { m ->
                ManagedLlm(m.optString("name"), m.optString("role", "chat"), m.optString("title"),
                    if (m.isNull("size_gb")) null else m.optDouble("size_gb"), m.optString("source"), m.optBoolean("removed"))
            } }
        }
    }
}

data class LlmModel(
    val name: String, val role: String, val title: String, val exclusive: Boolean, val sizeGb: Double?,
    val state: String, val progress: String, val error: String?,
) {
    val isReady get() = state == "ready"
    val isBusy get() = state in setOf("starting", "downloading", "loading")

    companion object {
        fun list(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> parse(it.getJSONObject(i)) } } ?: emptyList()
        fun parse(o: JSONObject) = LlmModel(
            o.optString("name"), o.optString("role", "chat"), o.optString("title"), o.optBoolean("exclusive"),
            if (o.has("size_gb") && !o.isNull("size_gb")) o.optDouble("size_gb") else null,
            o.optString("state", "off"), o.optString("progress"), o.str("error"),
        )
    }
}

data class ChatMsg(val role: String, val content: String) {
    fun toJson(): JSONObject = JSONObject().put("role", role).put("content", content)

    companion object {
        fun parse(o: JSONObject) = ChatMsg(o.optString("role"), o.optString("content"))
    }
}

/** What Prompt AI chose: everything the Create or Video tab needs. */
/** One prompt of the Complex tab: the variation it came from and the written prompt. */
data class PlanItem(val idea: String, val result: PromptResult) {
    fun toJson(): JSONObject = result.toJson().put("idea", idea)
    companion object {
        fun parse(o: JSONObject) = PlanItem(o.optString("idea"), PromptResult.parse(o))
        fun listToJson(l: List<PlanItem>) = JSONArray(l.map { it.toJson() }).toString()
        fun listFromJson(s: String?): List<PlanItem> = try {
            JSONArray(s ?: "[]").let { a -> (0 until a.length()).map { parse(a.getJSONObject(it)) } }
        } catch (_: Exception) { emptyList() }
    }
}

/** The Complex tab's job: variations of an idea, each written into a full prompt (they come in one by one). */
data class Plan(val id: String, val status: String, val count: Int, val items: List<PlanItem>, val errors: Int,
                val progress: String, val error: String?) {
    val isRunning get() = status == "planning" || status == "writing"
    companion object {
        fun parse(o: JSONObject) = Plan(o.optString("id"), o.optString("status"), o.optInt("count", 1),
            o.optJSONArray("items")?.let { a -> (0 until a.length()).map { PlanItem.parse(a.getJSONObject(it)) } } ?: emptyList(),
            o.optInt("errors"), o.optString("progress"), o.optString("error").takeIf { !o.isNull("error") && it.isNotEmpty() })
    }
}

data class PromptResult(
    val target: String, val model: String, val loras: List<Pair<String, Double>>, val prompt: String,
    val negativePrompt: String?, val shape: String, val seconds: Double?, val notes: String,
) {
    val isVideo get() = target == "video"

    /** As the server takes it back (Complex tab: Make all). */
    fun toJson(): JSONObject = JSONObject().put("target", target).put("model", model)
        .put("loras", JSONArray(loras.map { (n, w) -> JSONObject().put("name", n).put("weight", w) }))
        .put("prompt", prompt).put("negative_prompt", negativePrompt ?: JSONObject.NULL).put("shape", shape)
        .put("seconds", seconds ?: JSONObject.NULL).put("notes", notes)

    companion object {
        fun parse(o: JSONObject): PromptResult {
            val l = o.optJSONArray("loras") ?: JSONArray()
            return PromptResult(
                o.optString("target", "image"), o.optString("model"),
                (0 until l.length()).map { l.getJSONObject(it).let { x -> x.optString("name") to x.optDouble("weight", 0.8) } },
                o.optString("prompt"), o.str("negative_prompt"), o.optString("shape", "portrait"),
                if (o.has("seconds") && !o.isNull("seconds")) o.optDouble("seconds") else null, o.optString("notes"),
            )
        }
    }
}

/** A chat reply (or a Prompt AI answer) as it is being written. */
data class ChatJob(val status: String, val text: String, val progress: String, val error: String?, val result: PromptResult?,
                   val storyPlan: StoryPlan? = null) {
    val isDone get() = status == "done" || status == "error"

    companion object {
        fun parse(o: JSONObject) = ChatJob(o.optString("status"), o.optString("text"), o.optString("progress"),
            o.str("error"), o.optJSONObject("result")?.let { PromptResult.parse(it) },
            o.optJSONObject("result")?.takeIf { it.has("plot") }?.let { StoryPlan.parse(it) })
    }
}

/** Prompt AI's Story tab: the Story creator's fields, the plot as numbered parts. */
data class StoryPlan(val title: String, val women: String, val men: String, val plot: String, val notes: String, val length: String) {
    fun toJson(): JSONObject = JSONObject().put("title", title).put("women", women).put("men", men).put("plot", plot)
        .put("notes", notes).put("length", length)
    companion object {
        fun parse(o: JSONObject) = StoryPlan(o.optString("title"), o.optString("women"), o.optString("men"),
            o.optString("plot"), o.optString("notes"), o.optString("length").takeIf { it in setOf("short", "medium", "long") } ?: "medium")
        fun fromJson(s: String?): StoryPlan? = try { s?.let { parse(JSONObject(it)) } } catch (_: Exception) { null }
    }
}

/** Short label for a model family: SDXL, Pony, Illustrious, SD 1.5, Video. */
fun familyLabel(family: String?) = when (family) {
    "pony" -> "Pony"; "illustrious" -> "Illustrious"; "sd15" -> "SD 1.5"; "any" -> "any"
    null, "" -> "SDXL"
    "wan14b" -> "Video 14B (A100)"
    else -> if (isVideoArch(family)) "Video" else "SDXL"
}

/** The pictures on a Civitai page, small, from Civitai's public API (no token needed). Blocking: call off the main thread.
 *  [civitaiUrl]: the page link the catalog keeps (…/models/<id>?modelVersionId=<v>). */
fun civitaiPictures(civitaiUrl: String, width: Int = 320): List<String> {
    val v = Regex("modelVersionId=(\\d+)").find(civitaiUrl)?.groupValues?.get(1)
    val m = Regex("/models/(\\d+)").find(civitaiUrl)?.groupValues?.get(1)
    val url = when { v != null -> "https://civitai.com/api/v1/model-versions/$v"; m != null -> "https://civitai.com/api/v1/models/$m"; else -> return emptyList() }
    val c = URI(url).toURL().openConnection() as HttpURLConnection
    c.connectTimeout = 15000; c.readTimeout = 20000; c.setRequestProperty("User-Agent", "ImageGen")
    try {
        if (c.responseCode != 200) return emptyList()
        val o = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val images = if (v != null) o.optJSONArray("images") else o.optJSONArray("modelVersions")?.optJSONObject(0)?.optJSONArray("images")
        return (0 until (images?.length() ?: 0)).mapNotNull { images!!.optJSONObject(it) }
            .filter { it.optString("type", "image") == "image" && it.optString("url").isNotEmpty() }
            .map { it.optString("url").replace(Regex("/(original=true|width=\\d+)(,[^/]*)?/"), "/width=$width/") }
    } finally { c.disconnect() }
}

/** One model or LoRA in the server's catalog. */
data class CatalogEntry(
    val kind: String,                 // models | loras
    val name: String,
    val source: String,
    val arch: String,
    val defaultWeight: Double = 1.0,
    val triggerWords: List<String> = emptyList(),
    val baseModel: String? = null,
    val title: String? = null,
    val civitaiUrl: String? = null,
    val sizeMb: Int? = null,
    val family: String? = null,
    val category: String = "sex",
) {
    companion object {
        fun parse(kind: String, o: JSONObject) = CatalogEntry(
            kind = kind,
            name = o.optString("name"),
            source = o.optString("source"),
            arch = o.optString("arch", "sdxl"),
            defaultWeight = o.optDouble("default_weight", 1.0),
            triggerWords = o.optJSONArray("trigger_words").strings(),
            baseModel = o.str("base_model"),
            title = o.str("title"),
            civitaiUrl = o.str("civitai_url"),
            sizeMb = if (o.has("size_mb")) o.optInt("size_mb") else null,
            family = o.str("family"),
            category = o.optString("category", "sex").ifBlank { "sex" },
        )
    }
}

data class Catalog(val defaultModel: String, val models: List<CatalogEntry>, val loras: List<CatalogEntry>) {
    companion object {
        fun parse(o: JSONObject): Catalog {
            fun list(kind: String) = o.optJSONArray(kind)?.let { a ->
                (0 until a.length()).map { CatalogEntry.parse(kind, a.getJSONObject(it)) }
            } ?: emptyList()
            return Catalog(o.optString("default_model"), list("models"), list("loras"))
        }
    }
}

data class Defaults(
    val negativePrompt: String = "",
    val steps: Int = 30,
    val cfg: Double = 5.5,
    val width: Int = 832,
    val height: Int = 1216,
    val scheduler: String = "dpmpp_2m_karras",
)

/** Something that happened on the server: a state change, a stuck Colab call, a finished job... */
data class AppEvent(val id: Long, val time: Double, val level: String, val kind: String, val text: String,
                    /** What the GPU itself did: started, stopped, loaded or unloaded a model. */
                    val gpu: Boolean = false) {
    /** Pops up and counts on the bell: real failures only. Warnings (Colab is slow...) stay in the list. */
    val isProblem get() = level == "error"

    companion object {
        fun parse(o: JSONObject) = AppEvent(o.optLong("id"), o.optDouble("time"), o.optString("level", "info"),
            o.optString("kind"), o.optString("text"),
            o.optBoolean("gpu", o.optString("kind") in listOf("state", "colab", "session", "gpu")))
    }
}

/** A `colab` command the server is running right now, and for how long. */
data class ColabCall(val cmd: String, val seconds: Double) {
    companion object {
        fun list(a: JSONArray?) = a?.let { (0 until it.length()).map { i ->
            val o = it.getJSONObject(i); ColabCall(o.optString("cmd"), o.optDouble("seconds"))
        } } ?: emptyList()
    }
}

data class EventPage(val events: List<AppEvent>, val lastId: Long, val calls: List<ColabCall>)

/** Civitai's numbers for a model or LoRA: downloads, thumbs up (the likes) and thumbs down. */
data class CivitaiStats(val downloads: Long?, val up: Long?, val down: Long?)

/** 1234 -> "1.2k", 2400000 -> "2.4M". */
fun shortCount(n: Long): String = when {
    n >= 10_000_000 -> "${n / 1_000_000}M"
    n >= 1_000_000 -> "%.1fM".format(java.util.Locale.US, n / 1e6)
    n >= 10_000 -> "${n / 1000}k"
    n >= 1000 -> "%.1fk".format(java.util.Locale.US, n / 1e3)
    else -> n.toString()
}

/** A Colab session on the account. [ours]: the one ImageGen uses. [joinable]: ImageGen can take it over. */
data class ColabSession(
    val name: String?,
    val endpoint: String,
    val hardware: String?,
    val shape: String?,
    val variant: String?,
    val ours: Boolean,
    val joinable: Boolean,
    val training: Boolean = false,
    /** Started outside ImageGen (the Colab website): ImageGen can adopt it and then use it as its own. */
    val adoptable: Boolean = false,
) {
    val label get() = name ?: endpoint
    val key get() = endpoint

    companion object {
        fun parse(o: JSONObject) = ColabSession(o.str("name"), o.optString("endpoint"), o.str("hardware"),
            o.str("shape"), o.str("variant"), o.optBoolean("ours"), o.optBoolean("joinable"), o.optBoolean("training"),
            o.optBoolean("adoptable"))
    }
}

data class ColabSessions(val sessions: List<ColabSession>, val balance: Double?, val ratePerHour: Double?) {
    companion object {
        fun parse(o: JSONObject): ColabSessions {
            val a = o.optJSONArray("sessions")
            val u = o.optJSONObject("usage") ?: JSONObject()
            return ColabSessions(
                (0 until (a?.length() ?: 0)).map { ColabSession.parse(a!!.getJSONObject(it)) },
                if (u.isNull("balance") || !u.has("balance")) null else u.optDouble("balance"),
                if (u.isNull("rate_per_hour") || !u.has("rate_per_hour")) null else u.optDouble("rate_per_hour"),
            )
        }
    }
}

data class ServerState(
    val state: String,                // off | starting | ready | stopping | error
    val message: String,
    val gpu: String?,
    val gpus: List<String>,
    val autoStopMinutes: Double,
    /** What a new GPU loads first: "pictures" or "agent" (the agent's chat model, no picture model). */
    val startWith: String = "pictures",
    /** A high-RAM machine (`colab new --high-mem`), and whether smaller GPUs are tried when the one asked for isn't free. */
    val highMem: Boolean = false,
    val fallback: Boolean = true,
    val idleMinutes: Double,
    val stopsInMinutes: Double?,
    val model: String?,
    val status: String?,
    val gpuInfo: String?,
    val models: Map<String, String>,  // name -> arch
    val loras: List<LoraInfo>,
    val defaults: Defaults,
    val schedulers: List<String>,
    val uiUrl: String?,
    val uiUser: String?,
    val uiPassword: String?,
    val jobsRunning: Int,
    val defaultModel: String? = null,
    /** A Colab call has had no answer for a while: the GPU is not responding. */
    val stuck: Boolean = false,
    val colabCalls: List<ColabCall> = emptyList(),
    val lastEventId: Long = 0,
    /** Model name -> family (sdxl, pony, illustrious...): which LoRAs suit it. */
    val modelFamilies: Map<String, String> = emptyMap(),
    val llms: List<LlmModel> = emptyList(),
    /** The VM types to start, with their GPU memory and compute-unit cost. */
    val gpuOptions: List<GpuOption> = GpuOption.DEFAULTS,
    /** Model name -> category (sex, bdsm, hentai, pixg, gore or any). */
    val modelCategories: Map<String, String> = emptyMap(),
    /** "models/name" or "loras/name" -> download size in MB, where known. */
    val sizes: Map<String, Int> = emptyMap(),
    /** Pre-downloads on the VM ("kind/name" -> state), and what is already on its disk. */
    val downloads: Map<String, DownloadInfo> = emptyMap(),
    val onDisk: Set<String> = emptySet(),
    val diskFreeGb: Double? = null,
    val diskTotalGb: Double? = null,
) {
    fun modelCategory(name: String) = modelCategories[name] ?: "any"
    /** The image models shown in [mode]. */
    fun imageModelsIn(mode: String?) = imageModels.filter { inMode(modelCategory(it), mode) }
    fun videoModelsIn(mode: String?) = videoModels.filter { inMode(modelCategory(it), mode) }
    val isReady get() = state == "ready"
    val isBusy get() = state == "starting" || state == "stopping"
    fun archOf(model: String?) = models[model ?: this.model] ?: "sdxl"
    fun familyOf(model: String?) = modelFamilies[model ?: this.model]

    /** The LoRAs made for this model: same arch, and same family (Pony LoRAs for Pony models...);
     *  with a mode, only that mode's LoRAs and the "any" ones. */
    fun lorasFor(model: String?, mode: String? = null): List<LoraInfo> {
        val arch = archOf(model)
        val family = familyOf(model)
        return loras.filter { l ->
            l.arch == arch && (family == null || l.family == null || l.family == "any" || l.family == family) &&
                inMode(l.category, mode)
        }
    }
    /** The picture models a LoRA works with (same arch and family); with a mode, only that mode's. */
    fun modelsForLora(lora: String, mode: String? = null): List<String> =
        imageModels.filter { m -> (mode == null || inMode(modelCategories[m] ?: "any", mode)) && lorasFor(m).any { it.name == lora } }
    val imageModels get() = models.filterValues { !isVideoArch(it) }.keys.toList()
    val videoModels get() = models.filterValues { isVideoArch(it) }.keys.toList()

    companion object {
        fun parse(o: JSONObject): ServerState {
            val loras = o.optJSONObject("loras")?.let { l ->
                l.keys().asSequence().sorted().map { k ->
                    val v = l.getJSONObject(k)
                    LoraInfo(k, v.optString("arch", "sdxl"), v.optDouble("default_weight", 1.0),
                        v.optJSONArray("trigger_words").strings(), v.str("family"),
                        v.optString("category", "sex").ifBlank { "sex" })
                }.toList()
            } ?: emptyList()
            val models = o.optJSONObject("models")?.let { m ->
                m.keys().asSequence().sorted().associateWith { m.optString(it, "sdxl") }
            } ?: emptyMap()
            val d = o.optJSONObject("defaults")
            val defaults = if (d == null || d.length() == 0) Defaults() else Defaults(
                negativePrompt = d.str("negative_prompt") ?: "",
                steps = d.optInt("steps", 30),
                cfg = d.optDouble("cfg", 5.5),
                width = d.optInt("width", 832),
                height = d.optInt("height", 1216),
                scheduler = d.str("scheduler") ?: "dpmpp_2m_karras",
            )
            return ServerState(
                state = o.optString("state", "off"),
                message = o.str("message") ?: "",
                gpu = o.str("gpu"),
                gpus = o.optJSONArray("gpus").strings().ifEmpty { GpuOption.DEFAULTS.map { it.id } },
                autoStopMinutes = o.optDouble("auto_stop_minutes", 30.0),
                startWith = if (o.optString("start_with") == "agent") "agent" else "pictures",
                highMem = o.optBoolean("high_mem", false),
                fallback = o.optBoolean("fallback", true),
                idleMinutes = o.optDouble("idle_minutes", 0.0),
                stopsInMinutes = if (o.isNull("stops_in_minutes")) null else o.optDouble("stops_in_minutes"),
                model = o.str("model"),
                status = o.str("status"),
                gpuInfo = o.str("gpu_info"),
                models = models,
                loras = loras,
                defaults = defaults,
                schedulers = o.optJSONArray("schedulers").strings(),
                uiUrl = o.str("ui_url"),
                uiUser = o.str("ui_user"),
                uiPassword = o.str("ui_password"),
                jobsRunning = o.optInt("jobs_running", 0),
                defaultModel = o.str("default_model"),
                llms = LlmModel.list(o.optJSONArray("llms")),
                gpuOptions = GpuOption.list(o.optJSONArray("gpu_options")),
                modelFamilies = o.optJSONObject("model_families")?.let { m ->
                    m.keys().asSequence().associateWith { m.optString(it) }
                } ?: emptyMap(),
                modelCategories = o.optJSONObject("model_categories")?.let { m ->
                    m.keys().asSequence().associateWith { m.optString(it) }
                } ?: emptyMap(),
                sizes = o.optJSONObject("sizes")?.let { m -> m.keys().asSequence().associateWith { m.optInt(it) } }
                    ?: emptyMap(),
                downloads = DownloadInfo.map(o.optJSONObject("downloads")),
                onDisk = o.optJSONArray("on_disk").strings().toSet(),
                diskFreeGb = o.optJSONObject("disk")?.optDouble("free_gb"),
                diskTotalGb = o.optJSONObject("disk")?.optDouble("total_gb"),
                stuck = o.optBoolean("stuck"),
                colabCalls = ColabCall.list(o.optJSONArray("colab_calls")),
                lastEventId = o.optLong("last_event_id"),
            )
        }
    }
}

/** A Colab VM type: [cuPerHour] is Colab's compute units per hour, e.g. "1.5–1.7". */
data class GpuOption(val id: String, val label: String, val vramGb: Int, val cuPerHour: String, val note: String) {
    companion object {
        val DEFAULTS = listOf(
            GpuOption("T4", "T4", 16, "1.1–1.2", "Cheapest, about 2–3× slower than L4. Free tier too."),
            GpuOption("L4", "L4", 24, "1.5–1.7", "Good speed for images and video, low cost. Recommended."),
            GpuOption("A100", "A100", 40, "5.3–5.4", "Fast; about 3× the cost of L4."),
            GpuOption("A100-80", "A100 80GB", 80, "6.8–7.5", "A100 with high RAM (80 GB), about 4–5× the cost of L4."),
            GpuOption("G4", "G4", 96, "about 10", "NVIDIA RTX PRO 6000 (96 GB): the most room, about 6× the cost of L4."),
        )

        fun list(a: JSONArray?): List<GpuOption> {
            if (a == null || a.length() == 0) return DEFAULTS
            return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
                GpuOption(o.optString("id"), o.optString("label", o.optString("id")), o.optInt("vram_gb"),
                    o.optString("cu_per_hour"), o.optString("note"))
            }
        }
    }
}

data class GenParams(
    val prompt: String,
    val negativePrompt: String? = null,
    val model: String? = null,
    val loras: List<Pair<String, Double>> = emptyList(),
    val width: Int? = null,
    val height: Int? = null,
    val steps: Int? = null,
    val cfg: Double? = null,
    val scheduler: String? = null,
    val seed: Long = -1,
    val count: Int = 1,
    /** Video only: a gallery image to start from (image-to-video), the length and frame rate. */
    val image: String? = null,
    val frames: Int? = null,
    val fps: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("prompt", prompt)
        negativePrompt?.let { put("negative_prompt", it) }
        model?.let { put("model", it) }
        put("loras", JSONArray().apply {
            loras.forEach { (n, w) -> put(JSONObject().put("name", n).put("weight", w)) }
        })
        width?.let { put("width", it) }
        height?.let { put("height", it) }
        steps?.let { put("steps", it) }
        cfg?.let { put("cfg", it) }
        scheduler?.let { put("scheduler", it) }
        put("seed", seed)
        put("count", count)
        image?.let { put("image", it) }
        frames?.let { put("frames", it) }
        fps?.let { put("fps", it) }
    }
}

/** What Inpaint sends: the picture, the mask (PNG, base64; white = redraw) and how to redraw it. */
data class InpaintRequest(
    val image: String, val maskPngBase64: String, val prompt: String, val negativePrompt: String,
    val strength: Double, val onlyMasked: Boolean, val padding: Int, val count: Int, val model: String?,
    val loras: List<Pair<String, Double>>, val mode: String,
)

data class Job(
    val status: String,               // queued | running | done | error
    val progress: String,
    val images: List<String>,
    val error: String?,
    val seed: Long?,
    val model: String?,
) {
    val finished get() = status == "done" || status == "error"

    companion object {
        fun parse(o: JSONObject) = Job(
            status = o.optString("status"),
            progress = o.str("progress") ?: "",
            images = o.optJSONArray("images").strings(),
            error = o.str("error"),
            seed = if (o.has("seed") && !o.isNull("seed")) o.optLong("seed") else null,
            model = o.str("model"),
        )
    }
}

data class ImageInfo(
    val name: String,
    val time: Long,
    val prompt: String,
    val negativePrompt: String?,
    val model: String?,
    val loras: List<Pair<String, Double>>,
    val seed: Long?,
    val steps: Int?,
    val cfg: Double?,
    val width: Int?,
    val height: Int?,
    val scheduler: String?,
    val frames: Int? = null,
    val fps: Int? = null,
    val startImage: String? = null,
    /** A heart (favourite), kept on the server. */
    val fav: Boolean = false,
    /** Stars 0-5 (0 = not rated), kept on the server. */
    val rating: Int = 0,
) {
    val isVideo get() = name.endsWith(".mp4")
    val seconds get() = if (frames != null && fps != null && fps > 0) frames.toDouble() / fps else null

    /** Settings to make this image again (same seed). */
    fun toParams() = GenParams(
        prompt = prompt, negativePrompt = negativePrompt, model = model, loras = loras,
        width = width, height = height, steps = steps, cfg = cfg, scheduler = scheduler, seed = seed ?: -1,
    )

    companion object {
        fun parse(o: JSONObject): ImageInfo {
            val m = o.optJSONObject("meta") ?: JSONObject()
            val loras = m.optJSONArray("loras")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    when (val x = a.get(i)) {
                        is JSONArray -> x.optString(0) to x.optDouble(1, 1.0)
                        is JSONObject -> x.optString("name") to x.optDouble("weight", 1.0)
                        else -> null
                    }
                }
            } ?: emptyList()
            return ImageInfo(
                fav = o.optBoolean("fav", false),
                rating = o.optInt("rating", 0).coerceIn(0, 5),
                name = o.getString("name"),
                time = o.optLong("time"),
                prompt = m.str("prompt") ?: "",
                negativePrompt = m.str("negative_prompt"),
                model = m.str("model"),
                loras = loras,
                seed = if (m.has("seed")) m.optLong("seed") else null,
                steps = if (m.has("steps")) m.optInt("steps") else null,
                cfg = if (m.has("cfg")) m.optDouble("cfg") else null,
                width = if (m.has("width")) m.optInt("width") else null,
                height = if (m.has("height")) m.optInt("height") else null,
                scheduler = m.str("scheduler"),
                frames = if (m.has("frames")) m.optInt("frames") else null,
                fps = if (m.has("fps")) m.optInt("fps") else null,
                startImage = m.str("start_image"),
            )
        }
    }
}

/** A LoRA training: a draft with pictures until it starts, then its progress on the GPU. */
data class Train(
    val id: String, val created: Double, val status: String, val name: String, val trigger: String, val caption: String,
    val model: String, val strength: String, val rank: Int, val resolution: Int, val category: String,
    val images: List<String>, val captions: Map<String, String>, val imageCount: Int, val steps: Int, val step: Int,
    val total: Int?, val loss: Double?, val etaS: Double?, val progress: String, val error: String?, val lora: String?,
    val partial: Boolean, val gpu: String = "main",
) {
    val running get() = status in TRAIN_RUNNING

    companion object {
        val TRAIN_RUNNING = setOf("starting", "uploading", "preparing", "loading", "caching", "training", "saving")
        fun parse(o: JSONObject) = Train(
            o.optString("id"), o.optDouble("created", 0.0), o.optString("status", "draft"), o.optString("name"),
            o.optString("trigger"), o.optString("caption"), o.optString("model"), o.optString("strength", "normal"),
            o.optInt("rank", 16), o.optInt("resolution", 1024), o.optString("category", "sex"),
            o.optJSONArray("images").strings(),
            o.optJSONObject("captions")?.let { c -> c.keys().asSequence().associateWith { c.optString(it) } } ?: emptyMap(),
            o.optInt("image_count", 0), o.optInt("steps", 0), o.optInt("step", 0),
            if (o.isNull("total") || !o.has("total")) null else o.optInt("total"),
            if (o.isNull("loss") || !o.has("loss")) null else o.optDouble("loss"),
            if (o.isNull("eta_s") || !o.has("eta_s")) null else o.optDouble("eta_s"),
            o.optString("progress"), o.str("error"), o.str("lora"), o.optBoolean("partial"), o.optString("gpu", "main"),
        )
    }
}

/** Fields of a training to create or change; null ones are left out. */
data class TrainFields(
    val name: String? = null, val trigger: String? = null, val caption: String? = null, val model: String? = null,
    val strength: String? = null, val rank: Int? = null, val resolution: Int? = null, val category: String? = null,
    val captions: Map<String, String>? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        name?.let { put("name", it) }; trigger?.let { put("trigger", it) }; caption?.let { put("caption", it) }
        model?.let { put("model", it) }; strength?.let { put("strength", it) }; rank?.let { put("rank", it) }
        resolution?.let { put("resolution", it) }; category?.let { put("category", it) }
        captions?.let { put("captions", JSONObject(it)) }
    }
}

data class ImagePage(val total: Int, val images: List<ImageInfo>)

/** A Chat-tab conversation saved on the server (list view), to reopen and continue later. */
data class SavedChatInfo(val id: String, val title: String, val plain: Boolean, val character: String?, val model: String?,
                         val count: Int, val created: Double, val updated: Double) {
    companion object {
        fun parse(o: JSONObject) = SavedChatInfo(o.optString("id"), o.optString("title", "Chat"), o.optString("mode") == "plain",
            o.str("character"), o.str("model"), o.optInt("count"), o.optDouble("created", 0.0), o.optDouble("updated", 0.0))
    }
}

/** A whole saved chat. character: its fields (id, name, persona, scenario, greeting, userName) for a role play. */
data class SavedChat(val id: String, val title: String, val plain: Boolean, val character: JSONObject?, val model: String?,
                     val messages: List<ChatMsg>) {
    companion object {
        fun parse(o: JSONObject) = SavedChat(o.optString("id"), o.optString("title", "Chat"), o.optString("mode") == "plain",
            o.optJSONObject("character"), o.str("model"),
            o.optJSONArray("messages")?.let { a -> (0 until a.length()).map { ChatMsg.parse(a.getJSONObject(it)) } } ?: emptyList())
    }
}

/** A gallery album: a named group of pictures and videos (an item can be in several). */
data class Album(val id: String, val name: String, val count: Int, val cover: String?) {
    companion object {
        fun parse(o: JSONObject) = Album(o.optString("id"), o.optString("name"), o.optInt("count"),
            o.optString("cover").takeIf { !o.isNull("cover") && it.isNotEmpty() })
    }
}

/** Talks to the Colab ImageGen backend on your server. Blocking: call it off the main thread. */
class ApiClient(baseUrl: String, private val key: String) {
    val base: String = normalizeUrl(baseUrl)
    val authHeader get() = "Bearer $key"

    fun health(): Boolean = request("GET", "/api/health", auth = false).optBoolean("ok")
    fun state(): ServerState = ServerState.parse(request("GET", "/api/state"))
    fun startSession(gpu: String) = ServerState.parse(request("POST", "/api/session", JSONObject().put("gpu", gpu)))
    fun stopSession() = ServerState.parse(request("DELETE", "/api/session"))
    fun generate(p: GenParams): String = request("POST", "/api/generate", p.toJson()).getString("job")
    fun job(id: String) = Job.parse(request("GET", "/api/jobs/${enc(id)}"))

    /** Redraws the white part of [r]'s mask in a gallery picture: a job like [generate]'s. */
    fun inpaint(r: InpaintRequest): String = request("POST", "/api/inpaint", JSONObject()
        .put("image", r.image).put("mask", r.maskPngBase64).put("prompt", r.prompt)
        .put("negative_prompt", r.negativePrompt.ifBlank { null }).put("strength", r.strength)
        .put("only_masked", r.onlyMasked).put("padding", r.padding).put("count", r.count)
        .put("model", r.model).put("mode", r.mode)
        .put("loras", JSONArray().apply { r.loras.forEach { (n, w) -> put(JSONObject().put("name", n).put("weight", w)) } })
    ).getString("job")

    /** The picture tools (POST /api/edit): [body] holds op (upscale|fix|vary|outpaint|pose), image and the
     *  tool's options; a job like [generate]'s. */
    fun edit(body: JSONObject): String = request("POST", "/api/edit", body).getString("job")

    /** The server's image/video queue of the last hour, newest first: (id, kind "image"|"video", job). */
    fun jobs(): List<Triple<String, String, Job>> {
        val a = request("GET", "/api/jobs").optJSONArray("jobs") ?: return emptyList()
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            Triple(o.optString("id"), o.optString("kind", "image"), Job.parse(o))
        }
    }
    fun loadModel(name: String) { request("POST", "/api/load", JSONObject().put("model", name)) }

    // -- chat models
    fun llms(): List<LlmModel> = LlmModel.list(request("GET", "/api/llm").optJSONArray("models"))
    /** Every chat model, also removed ones (Manage → Chat models). */
    fun llmManage(): List<ManagedLlm> = ManagedLlm.list(request("GET", "/api/llm/manage"))
    /** [title]: "" for the original text; [removed]: true leaves it out of every list. Back comes the whole list. */
    fun llmEdit(name: String, title: String? = null, removed: Boolean? = null): List<ManagedLlm> =
        ManagedLlm.list(request("PUT", "/api/llm/manage/${enc(name)}",
            JSONObject().apply { title?.let { put("title", it) }; removed?.let { put("removed", it) } }))
    fun startLlm(name: String): List<LlmModel> =
        LlmModel.list(request("POST", "/api/llm/start", JSONObject().put("model", name)).optJSONArray("models"))
    fun stopLlm(name: String): List<LlmModel> =
        LlmModel.list(request("POST", "/api/llm/stop", JSONObject().put("model", name)).optJSONArray("models"))
    fun chat(model: String, messages: List<ChatMsg>, temperature: Double, maxTokens: Int): String =
        request("POST", "/api/chat", JSONObject().put("model", model).put("temperature", temperature)
            .put("max_tokens", maxTokens).put("messages", JSONArray().apply { messages.forEach { put(it.toJson()) } }))
            .getString("job")
    fun chatJob(id: String) = ChatJob.parse(request("GET", "/api/chat/${enc(id)}"))
    fun promptAi(idea: String, target: String, model: String?, mode: String = "sex"): String =
        request("POST", "/api/promptai", JSONObject().put("idea", idea).put("target", target).put("mode", mode)
            .apply { if (model != null) put("model", model) }).getString("job")
    /** Prompt AI's Story tab: the reader's own words -> the Story creator's fields. -> chat job id */
    fun promptStory(text: String, parts: Int, model: String?): String =
        request("POST", "/api/promptai/story", JSONObject().put("text", text).put("parts", parts)
            .apply { if (model != null) put("model", model) }).getString("job")
    fun log(): String = request("GET", "/api/log").optString("log")

    // -- events and Colab sessions
    fun events(since: Long = 0, limit: Int = 200): EventPage {
        val o = request("GET", "/api/events?since=$since&limit=$limit")
        val a = o.optJSONArray("events") ?: JSONArray()
        return EventPage((0 until a.length()).map { AppEvent.parse(a.getJSONObject(it)) }, o.optLong("last_id"),
            ColabCall.list(o.optJSONArray("colab_calls")))
    }

    /** Every Colab session on the account. Slow (asks Colab): up to a minute or two. */
    fun colabSessions() = ColabSessions.parse(request("GET", "/api/colab/sessions", readTimeoutMs = 150_000))

    /** Stops and deletes a session (works even while a call is stuck). Returns the new list. */
    fun deleteColabSession(key: String) =
        ColabSessions.parse(request("DELETE", "/api/colab/sessions/${enc(key)}", readTimeoutMs = 240_000))

    /** Makes ImageGen use a running session instead of starting a new one. */
    fun joinColabSession(key: String) =
        ServerState.parse(request("POST", "/api/colab/sessions/${enc(key)}/join", JSONObject(), readTimeoutMs = 150_000))

    /** Stops Colab calls that have had no answer for a while. Returns how many. */
    fun cancelStuck(): Int = request("POST", "/api/colab/cancel", JSONObject()).optInt("cancelled")

    fun addModel(kind: String, name: String, source: String, arch: String, weight: Double = 1.0) =
        ServerState.parse(request("POST", "/api/models", JSONObject()
            .put("kind", kind).put("name", name).put("source", source).put("arch", arch).put("weight", weight)))

    // -- catalog: works while the GPU is off; changes reach a running GPU too
    fun catalog() = Catalog.parse(request("GET", "/api/catalog"))

    /** Civitai's downloads and thumbs up (likes) / down per catalog name; kept a day on the server. */
    fun catalogStats(): Map<String, CivitaiStats> {
        val o = request("GET", "/api/catalog/stats").optJSONObject("stats") ?: return emptyMap()
        return o.keys().asSequence().associateWith { k ->
            val v = o.optJSONObject(k)
            fun n(f: String) = if (v == null || v.isNull(f) || !v.has(f)) null else v.optLong(f)
            CivitaiStats(n("downloads"), n("up"), n("down"))
        }
    }

    /** Looks a Civitai link up. With [dryRun] nothing is added: shows what would be. */
    fun civitai(url: String, name: String? = null, weight: Double = 1.0, dryRun: Boolean = false,
                category: String? = null, triggerWords: List<String>? = null): CatalogEntry {
        val o = request("POST", "/api/catalog/civitai", JSONObject().put("url", url).put("weight", weight)
            .put("dry_run", dryRun).apply {
                if (!name.isNullOrBlank()) put("name", name.trim())
                if (category != null) put("category", category)
                if (triggerWords != null) put("trigger_words", JSONArray(triggerWords))
            })
        return CatalogEntry.parse(o.optString("kind"), o)
    }

    fun addEntry(kind: String, name: String, source: String, arch: String, weight: Double = 1.0,
                 triggerWords: List<String> = emptyList(), family: String? = null, category: String? = null) =
        CatalogEntry.parse(kind, request(
        "POST", "/api/catalog/$kind", JSONObject().put("name", name.trim()).put("source", source.trim())
            .put("arch", arch).put("weight", weight).put("trigger_words", JSONArray(triggerWords))
            .apply { family?.let { put("family", it) }; category?.let { put("category", it) } }))

    // -- multi generator: ideas run one after another on the server
    /** video: one clip per idea; seconds 2-5, or null for Prompt AI's choice. */
    fun startBatch(ideas: List<String>, mode: String, model: String?, count: Int, label: Boolean = false,
                   video: Boolean = false, seconds: Int? = null) = Batch.parse(request(
        "POST", "/api/batch", JSONObject().put("ideas", JSONArray(ideas)).put("mode", mode).put("count", count)
            .put("label", label).put("target", if (video) "video" else "image")
            .apply { if (model != null) put("model", model); if (video && seconds != null) put("seconds", seconds) }))
    /** [pick]: the owner's model and LoRAs (manual); null: Prompt AI picks the LoRAs that fit the idea (auto). */
    fun startPlan(idea: String, target: String, count: Int, model: String?, mode: String, pick: CxPick? = null) = Plan.parse(request(
        "POST", "/api/promptai/plan", JSONObject().put("idea", idea).put("target", target).put("count", count)
            .put("mode", mode).apply { if (model != null) put("model", model); if (pick != null) put("pick", pick.toJson()) }))
    fun plan(id: String) = Plan.parse(request("GET", "/api/promptai/plan/${enc(id)}"))
    fun cancelPlan(id: String) = Plan.parse(request("POST", "/api/promptai/plan/${enc(id)}/cancel", JSONObject()))
    /** Runs finished prompts through Multi (each made count times; videos once). */
    fun startPromptBatch(items: List<PlanItem>, target: String, mode: String, count: Int, label: Boolean) = Batch.parse(request(
        "POST", "/api/batch", JSONObject().put("prompts", JSONArray(items.map { it.toJson() })).put("target", target)
            .put("mode", mode).put("count", count).put("label", label)))
    fun batches(): List<Batch> = request("GET", "/api/batch").optJSONArray("batches")?.let { a ->
        (0 until a.length()).map { Batch.parse(a.getJSONObject(it)) } } ?: emptyList()
    fun cancelBatch(id: String) { request("POST", "/api/batch/${enc(id)}/cancel", JSONObject()) }

    // -- rules and keywords the owner can tune
    fun rules() = Rules.parse(request("GET", "/api/rules"))
    fun saveRules(lists: Map<String, List<String>>, texts: Map<String, String>) = Rules.parse(request(
        "PUT", "/api/rules", JSONObject()
            .put("lists", JSONObject().apply { lists.forEach { (k, v) -> put(k, JSONArray(v)) } })
            .put("texts", JSONObject().apply { texts.forEach { (k, v) -> put(k, v) } })))

    // -- stories: written on the server by a chat model
    fun startStory(women: String, men: String, plot: String, notes: String, length: String, model: String?, title: String = "") = Story.parse(request(
        "POST", "/api/story", JSONObject().put("women", women).put("men", men).put("plot", plot).put("notes", notes)
            .put("length", length)
            .apply { if (model != null) put("model", model); if (title.isNotBlank()) put("title", title) }))
    fun stories(): List<Story> = request("GET", "/api/story").optJSONArray("stories")?.let { a ->
        (0 until a.length()).map { Story.parse(a.getJSONObject(it)) } } ?: emptyList()
    fun story(id: String) = Story.parse(request("GET", "/api/story/${enc(id)}"))
    fun continueStory(id: String, length: String, notes: String, model: String?) = Story.parse(request(
        "POST", "/api/story/${enc(id)}/continue", JSONObject().put("length", length).put("notes", notes)
            .apply { if (model != null) put("model", model) }))
    /** Rename, edit, keep in the Library or bookmark. Pass only what changes; bookmark = JSONObject.NULL clears it. */
    fun patchStory(id: String, title: String? = null, text: String? = null, kept: Boolean? = null,
                   bookmark: Any? = null, restore: Boolean = false, rating: Int? = null) = Story.parse(request("POST", "/api/story/${enc(id)}", JSONObject().apply {  // PATCH: HttpURLConnection cannot
        title?.let { put("title", it) }
        text?.let { put("text", it) }
        kept?.let { put("kept", it) }
        bookmark?.let { put("bookmark", it) }
        if (restore) put("restore", true)
        rating?.let { put("rating", it) }
    }))
    fun cancelStory(id: String) { request("POST", "/api/story/${enc(id)}/cancel", JSONObject()) }
    fun deleteStory(id: String) { request("DELETE", "/api/story/${enc(id)}") }

    fun updateLora(name: String, weight: Double? = null, triggerWords: List<String>? = null, category: String? = null) =
        CatalogEntry.parse("loras", request("POST", "/api/catalog/loras/${enc(name)}", JSONObject().apply {
            weight?.let { put("default_weight", it) }
            category?.let { put("category", it) }
            triggerWords?.let { put("trigger_words", JSONArray(it)) }
        }))

    /** Put models and LoRAs on the GPU VM's disk now (not on the GPU): items are (kind, name). */
    fun startDownloads(items: List<Pair<String, String>>) {
        request("POST", "/api/downloads", JSONObject().put("items", JSONArray().apply {
            items.forEach { (k, n) -> put(JSONObject().put("kind", k).put("name", n)) }
        }))
    }
    fun cancelDownloads() { request("POST", "/api/downloads/cancel", JSONObject()) }

    /** source: civitai_red, civitai or hf; kind: loras or models. */
    fun search(source: String, kind: String, query: String, cursor: String? = null): SearchPage {
        val o = request("GET", "/api/search?source=${enc(source)}&kind=${if (kind.startsWith("video")) "loras&video=" + kind.removePrefix("video").ifEmpty { "all" } else enc(kind)}&q=${enc(query)}" +
            (cursor?.let { "&cursor=${enc(it)}" } ?: ""))
        val a = o.optJSONArray("items") ?: JSONArray()
        return SearchPage((0 until a.length()).map { SearchItem.parse(a.getJSONObject(it)) }, o.str("next"))
    }

    fun addFromHf(repo: String, kind: String, name: String, category: String, triggerWords: List<String>? = null) =
        CatalogEntry.parse(kind, request("POST", "/api/catalog/hf", JSONObject().put("repo", repo).put("kind", kind)
            .put("name", name).put("category", category)
            .apply { if (triggerWords != null) put("trigger_words", JSONArray(triggerWords)) }))

    fun updateModel(name: String, category: String) =
        CatalogEntry.parse("models", request("POST", "/api/catalog/models/${enc(name)}", JSONObject().put("category", category)))

    /** [family]: sdxl, pony, illustrious, sd15, any, or "auto" (from Civitai's base model). */
    fun setFamily(kind: String, name: String, family: String) =
        CatalogEntry.parse(kind, request("POST", "/api/catalog/$kind/${enc(name)}", JSONObject().put("family", family)))

    fun removeEntry(kind: String, name: String) { request("DELETE", "/api/catalog/$kind/${enc(name)}") }
    fun setDefaultModel(name: String) = Catalog.parse(request("PUT", "/api/catalog/default", JSONObject().put("model", name)))

    /** Which download tokens are set on the server (the values are never sent back). */
    fun tokens(): Map<String, Boolean> = request("GET", "/api/secrets").let { o ->
        o.keys().asSequence().associateWith { o.optBoolean(it) }
    }

    fun setToken(which: String, value: String): Map<String, Boolean> =
        request("PUT", "/api/secrets", JSONObject().put("${which}_token", value.trim())).let { o ->
            o.keys().asSequence().associateWith { o.optBoolean(it) }
        }

    fun setGpuSettings(highMem: Boolean? = null, fallback: Boolean? = null) = ServerState.parse(request("PUT", "/api/settings",
        JSONObject().apply { highMem?.let { put("high_mem", it) }; fallback?.let { put("fallback", it) } }))

    fun setStartWith(what: String) =
        ServerState.parse(request("PUT", "/api/settings", JSONObject().put("start_with", what)))

    fun unloadModel() = ServerState.parse(request("POST", "/api/model/unload", JSONObject()))

    fun setAutoStop(minutes: Double) =
        ServerState.parse(request("PUT", "/api/settings", JSONObject().put("auto_stop_minutes", minutes)))

    /** kind: all | image | video | fav; album: an album id, "none" (in no album), "today", "yesterday" (made then, any album) or "" (any). */
    fun images(offset: Int = 0, limit: Int = 100, kind: String = "all", q: String = "", album: String = "", sort: String = "new"): ImagePage {
        val o = request("GET", "/api/images?offset=$offset&limit=$limit&kind=${enc(kind)}&q=${enc(q)}" +
            (if (album.isNotEmpty()) "&album=${enc(album)}" else "") +
            (if (album == "today" || album == "yesterday") "&tz=${-java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000}" else "") + (if (sort == "best") "&sort=best" else ""))
        val a = o.getJSONArray("images")
        return ImagePage(o.optInt("total"), (0 until a.length()).map { ImageInfo.parse(a.getJSONObject(it)) })
    }

    fun imageUrl(name: String) = "$base/api/images/${enc(name)}"
    fun thumbUrl(name: String) = "$base/api/images/${enc(name)}/thumb"
    fun deleteImage(name: String) { request("DELETE", "/api/images/${enc(name)}") }
    /** Several gallery items at once: (deleted, failed) names. */
    fun favorite(name: String, on: Boolean) { request("POST", "/api/images/${enc(name)}/favorite", JSONObject().put("on", on)) }
    /** Stars 0-5 (0 clears them). */
    fun rateImage(name: String, rating: Int) { request("POST", "/api/images/${enc(name)}/rating", JSONObject().put("rating", rating)) }
    /** The album as a zip, streamed into [out]; the number of bytes. */
    fun albumZip(id: String, out: java.io.OutputStream): Long =
        open("GET", "/api/albums/${enc(id)}/zip", null, true, readTimeoutMs = 900_000) { it.copyTo(out) }
    fun makeCover(id: String) = Story.parse(request("POST", "/api/story/${enc(id)}/cover", JSONObject()))
    fun nextChapter(id: String, length: String, notes: String) =
        Story.parse(request("POST", "/api/story/${enc(id)}/next", JSONObject().put("length", length).put("notes", notes)))
    /** The roleplay chat (kept on the phone) turned into a story by the chat model. */
    fun storyFromChat(title: String, name: String, persona: String, scenario: String, userName: String,
                      messages: List<ChatMsg>, notes: String, model: String?) = Story.parse(request(
        "POST", "/api/story/from-chat", JSONObject().put("title", title)
            .put("character", JSONObject().put("name", name).put("persona", persona).put("scenario", scenario))
            .put("user_name", userName).put("messages", JSONArray(messages.map { it.toJson() })).put("notes", notes)
            .apply { if (model != null) put("model", model) }))
    /** A better version of the story, written as a new story "1 <title>"; the original stays. */
    fun rewriteStory(id: String, notes: String) =
        Story.parse(request("POST", "/api/story/${enc(id)}/rewrite", JSONObject().put("notes", notes)))
    fun illustrate(id: String, count: Int) = Story.parse(request("POST", "/api/story/${enc(id)}/illustrate", JSONObject().put("count", count)))
    private fun list(path: String) = request("GET", "/api/$path").optJSONArray(path)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
    fun cast() = list("characters").map(CastMember::parse)
    fun saveCastMember(c: CastMember) = CastMember.parse(request("POST", "/api/characters", c.toJson()))
    fun deleteCastMember(id: String) { request("DELETE", "/api/characters/${enc(id)}") }
    fun templates() = list("templates").map(PromptTemplate::parse)
    fun saveTemplate(t: PromptTemplate) = PromptTemplate.parse(request("POST", "/api/templates", t.toJson()))
    fun deleteTemplate(id: String) { request("DELETE", "/api/templates/${enc(id)}") }
    fun presets() = list("presets").map(StoryPreset::parse)
    fun savePreset(name: String, text: String) = StoryPreset.parse(request("POST", "/api/presets", JSONObject().put("name", name).put("text", text)))
    fun deletePreset(id: String) { request("DELETE", "/api/presets/${enc(id)}") }
    fun workflowDraft(): WfDraft = WfDraft.parse(request("GET", "/api/workflow/draft"))
    fun saveWorkflowDraft(d: WfDraft) { request("POST", "/api/workflow/draft", d.toJson()) }
    /** Puts sets at the end of the Workflow tab's list; returns how many. */
    fun addWorkflowSets(sets: List<WfImage>): Int = request("POST", "/api/workflow/draft/sets",
        JSONObject().put("sets", JSONArray(sets.map { it.toJson() }))).optInt("added")
    fun startWorkflow(body: JSONObject): WfRun = WfRun.parse(request("POST", "/api/workflow", body))
    fun workflows(): List<WfRun> = request("GET", "/api/workflow").optJSONArray("workflows")?.let { a ->
        (0 until a.length()).map { WfRun.parse(a.getJSONObject(it)) } } ?: emptyList()
    fun savedWorkflows(): List<WfSaved> = request("GET", "/api/workflow/saved").optJSONArray("saved")?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) }.map { WfSaved(it.optString("id"), it.optString("name"), it.optDouble("updated"),
            WfDraft.parse(it.optJSONObject("draft") ?: JSONObject())) } } ?: emptyList()
    fun saveWorkflow(name: String, d: WfDraft) { request("POST", "/api/workflow/saved", JSONObject().put("name", name).put("draft", d.toJson())) }
    fun deleteSavedWorkflow(id: String) { request("DELETE", "/api/workflow/saved/${enc(id)}") }
    fun agentChats(): List<AgentChat> = request("GET", "/api/agent").optJSONArray("chats")?.let { a ->
        (0 until a.length()).map { AgentChat.parse(a.getJSONObject(it)) } } ?: emptyList()
    fun agentChat(id: String) = AgentChat.parse(request("GET", "/api/agent/${enc(id)}"))
    fun agentSay(id: String?, message: String, model: String?, mode: String, autoGpu: Boolean, length: String) =
        AgentChat.parse(request("POST", "/api/agent", JSONObject().put("message", message).put("mode", mode).put("auto_gpu", autoGpu)
            .put("length", length).put("tz", java.util.TimeZone.getDefault().id)
            .apply { if (id != null) put("id", id); if (model != null) put("model", model) }))
    fun agentCancel(id: String) { request("POST", "/api/agent/${enc(id)}/cancel", JSONObject()) }
    fun agentDelete(id: String) { request("DELETE", "/api/agent/${enc(id)}") }
    fun cancelWorkflow(id: String) { request("POST", "/api/workflow/${enc(id)}/cancel") }
    fun pauseWorkflow(id: String) { request("POST", "/api/workflow/${enc(id)}/pause") }
    fun resumeWorkflow(id: String) { request("POST", "/api/workflow/${enc(id)}/start") }
    fun rerunWorkflow(id: String) { request("POST", "/api/workflow/${enc(id)}/rerun") }
    fun copyWorkflow(id: String) { request("POST", "/api/workflow/${enc(id)}/copy") }
    fun deleteWorkflowSet(id: String, n: Int) { request("DELETE", "/api/workflow/${enc(id)}/sets/$n") }
    fun editWorkflowSet(id: String, n: Int, set: WfImage) { request("PUT", "/api/workflow/${enc(id)}/sets/$n", set.toJson()) }

    /** Role-play characters for the Chat tab, shared with the web app: {id, name, persona, scenario, greeting, userName}. */
    fun roleplayList(): List<JSONObject> = request("GET", "/api/roleplay").optJSONArray("roleplay")?.let { a ->
        (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
    fun saveRoleplay(o: JSONObject) { request("POST", "/api/roleplay", o) }
    fun deleteRoleplay(id: String) { request("DELETE", "/api/roleplay/${enc(id)}") }

    fun savedChats(): List<SavedChatInfo> = request("GET", "/api/chats").optJSONArray("chats")?.let { a ->
        (0 until a.length()).map { SavedChatInfo.parse(a.getJSONObject(it)) } } ?: emptyList()
    fun savedChat(id: String) = SavedChat.parse(request("GET", "/api/chats/${enc(id)}"))
    /** Saves a chat (id: update that saved chat). character: null for a plain chat. */
    fun saveChat(id: String?, title: String?, plain: Boolean, character: JSONObject?, model: String?, messages: List<ChatMsg>) =
        SavedChatInfo.parse(request("POST", "/api/chats", JSONObject().apply {
            id?.let { put("id", it) }
            title?.takeIf { it.isNotBlank() }?.let { put("title", it) }
            put("mode", if (plain) "plain" else "roleplay")
            character?.let { put("character", it) }
            model?.let { put("model", it) }
            put("messages", JSONArray().apply { messages.forEach { put(it.toJson()) } })
        }))
    /** A chat saved as .txt by ImageGen -> a new saved chat. */
    fun importChat(text: String) = SavedChatInfo.parse(request("POST", "/api/chats/import", JSONObject().put("text", text)))
    fun renameChat(id: String, title: String) = SavedChatInfo.parse(request("POST", "/api/chats/${enc(id)}", JSONObject().put("title", title)))
    fun deleteSavedChat(id: String) { request("DELETE", "/api/chats/${enc(id)}") }
    /** Every model by use (agent, chat, video, images) with its state on the GPU. */
    fun modelsOverview() = ModelsOverview.parse(request("GET", "/api/models/overview"))
    /** action: download | start | stop. */
    fun modelsAction(kind: String, name: String, action: String) = ModelsOverview.parse(request("POST", "/api/models/action",
        JSONObject().put("kind", kind).put("name", name).put("action", action)))
    fun albums(): List<Album> = request("GET", "/api/albums").optJSONArray("albums")?.let { a ->
        (0 until a.length()).map { Album.parse(a.getJSONObject(it)) } } ?: emptyList()
    /** Sorts pictures into the albums of the owner's auto-album rules (days 2: today and yesterday; 0: the whole
     *  gallery) and takes them out of catch-all albums like Mix. */
    fun autoAlbums(days: Int = 2): SortResult {
        val body = JSONObject()
        if (days > 0) body.put("days", days).put("tz", -java.util.TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60000)
        val r = request("POST", "/api/auto-albums/run", body)
        fun counts(o: JSONObject?) = o?.keys()?.asSequence()?.associateWith { o.optInt(it) } ?: emptyMap()
        return SortResult(counts(r.optJSONObject("added")), counts(r.optJSONObject("moved")), r.optInt("checked"), days)
    }
    fun createAlbum(name: String, items: List<String> = emptyList()) =
        Album.parse(request("POST", "/api/albums", JSONObject().put("name", name).put("items", JSONArray(items))))
    fun renameAlbum(id: String, name: String) = Album.parse(request("PATCH", "/api/albums/${enc(id)}", JSONObject().put("name", name)))
    fun deleteAlbum(id: String) { request("DELETE", "/api/albums/${enc(id)}") }
    fun albumItems(id: String, add: List<String>, remove: List<String> = emptyList()) = Album.parse(request(
        "POST", "/api/albums/${enc(id)}/items", JSONObject().put("add", JSONArray(add)).put("remove", JSONArray(remove))))
    fun deleteImages(names: List<String>): Pair<List<String>, List<String>> {
        val r = request("POST", "/api/images/delete", JSONObject().put("names", JSONArray(names)))
        fun list(k: String) = r.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        return list("deleted") to list("failed")
    }
    fun downloadImage(name: String): ByteArray = open("GET", "/api/images/${enc(name)}", null, true) { it.readBytes() }

    // -- LoRA training
    fun trains(): List<Train> = request("GET", "/api/train").optJSONArray("trains")?.let { a ->
        (0 until a.length()).map { Train.parse(a.getJSONObject(it)) } } ?: emptyList()
    fun newTrain(f: TrainFields) = Train.parse(request("POST", "/api/train", f.toJson()))
    fun editTrain(id: String, f: TrainFields) = Train.parse(request("PATCH", "/api/train/${enc(id)}", f.toJson()))
    /** One picture's bytes as the body (no JSON). */
    fun addTrainImage(id: String, bytes: ByteArray): Train = open("POST", "/api/train/${enc(id)}/images", null, true,
        readTimeoutMs = 300_000, raw = bytes) { Train.parse(JSONObject(it.readBytes().decodeToString()).getJSONObject("train")) }
    fun trainImageUrl(id: String, file: String, size: Int = 256) = "$base/api/train/${enc(id)}/images/${enc(file)}?size=$size"
    fun removeTrainImage(id: String, file: String) = Train.parse(request("DELETE", "/api/train/${enc(id)}/images/${enc(file)}"))
    /** [gpu]: "main" (the running session) or a GPU type for a Colab session of its own. */
    fun startTrain(id: String, gpu: String) = Train.parse(request("POST", "/api/train/${enc(id)}/start", JSONObject().put("gpu", gpu)))
    fun cancelTrain(id: String) = Train.parse(request("POST", "/api/train/${enc(id)}/cancel", JSONObject()))
    fun deleteTrain(id: String) { request("DELETE", "/api/train/${enc(id)}") }

    private fun request(method: String, path: String, body: JSONObject? = null, auth: Boolean = true,
                        readTimeoutMs: Int = 60_000): JSONObject =
        open(method, path, body, auth, readTimeoutMs) { s ->
            val text = s.readBytes().decodeToString()
            if (text.isBlank()) JSONObject() else JSONObject(text)
        }

    private fun <T> open(method: String, path: String, body: JSONObject?, auth: Boolean,
                         readTimeoutMs: Int = 60_000, raw: ByteArray? = null, read: (java.io.InputStream) -> T): T {
        val c = URI(base + path).toURL().openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = readTimeoutMs
            c.setRequestProperty("Accept", "application/json")
            if (auth) c.setRequestProperty("Authorization", authHeader)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            } else if (raw != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/octet-stream")
                c.setFixedLengthStreamingMode(raw.size)
                c.outputStream.use { it.write(raw) }
            }
            val code = c.responseCode
            if (code !in 200..299) {
                val err = c.errorStream?.use { it.readBytes().decodeToString() } ?: ""
                val detail = runCatching { JSONObject(err).optString("detail") }.getOrNull()
                throw ApiException(code, when {
                    !detail.isNullOrBlank() -> detail
                    code == 401 -> "Wrong API key."
                    code == 502 || code == 503 -> "The server is up but the backend is not running."
                    code == 504 -> "Colab took too long to answer. Try again."
                    else -> "Server error $code"
                })
            }
            return c.inputStream.use(read)
        } finally {
            c.disconnect()
        }
    }

    companion object {
        /** "img.example.com" -> "https://img.example.com"; drops a trailing "/" or "/api". */
        fun normalizeUrl(url: String): String {
            var u = url.trim().trimEnd('/')
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
            if (u.endsWith("/api")) u = u.removeSuffix("/api")
            return u
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    }
}

internal fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key)
internal fun JSONArray?.strings(): List<String> = this?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()

/** Image shapes, with sizes that suit each model type (SDXL ~1 MP, SD 1.5 ~0.4 MP). */
enum class SizePreset(val label: String, private val xl: Pair<Int, Int>, private val sd15: Pair<Int, Int>) {
    PORTRAIT("Portrait", 832 to 1216, 512 to 768),
    LANDSCAPE("Landscape", 1216 to 832, 768 to 512),
    SQUARE("Square", 1024 to 1024, 512 to 512),
    TALL("Tall 9:16", 768 to 1344, 448 to 768),
    WIDE("Wide 16:9", 1344 to 768, 768 to 448);

    fun size(arch: String) = if (arch == "sd15") sd15 else xl

    companion object {
        /** The preset closest in shape to width x height (for "reuse settings"). */
        fun closest(width: Int, height: Int): SizePreset {
            val r = width.toDouble() / height
            return entries.minBy { val (w, h) = it.xl; kotlin.math.abs(w.toDouble() / h - r) }
        }
    }
}

/** Model types that make videos (Wan 2.2 TI2V-5B). */
fun isVideoArch(arch: String?) = arch == "wan5b" || arch == "wan14b"

fun isVideoName(name: String) = name.endsWith(".mp4")

/** Video shapes for Wan 2.2 TI2V-5B (sizes are multiples of 32). */
enum class VideoShape(val label: String, val width: Int, val height: Int) {
    PORTRAIT("Portrait", 480, 832),
    LANDSCAPE("Landscape", 832, 480),
    SQUARE("Square", 640, 640),
    PORTRAIT_HD("Portrait HD", 704, 1280),
    LANDSCAPE_HD("Landscape HD", 1280, 704);

    companion object {
        fun closest(width: Int, height: Int) =
            entries.minBy { kotlin.math.abs(it.width.toDouble() / it.height - width.toDouble() / height) +
                kotlin.math.abs(it.width * it.height - width * height) / 1e6 }
    }
}

/** Frames for a clip of [seconds] at [fps]: Wan wants 4k+1 frames. */
fun framesFor(seconds: Double, fps: Int = 24): Int = ((seconds * fps).toInt() / 4) * 4 + 1


/** Workflow: a picture set makes [count] pictures with this model and these LoRAs and puts them in [album]. */
/** [keywords]: the LoRA keywords to put in every prompt of the set (empty: Prompt AI picks). */
data class WfLora(val name: String, val weight: Double, val keywords: List<String> = emptyList())
data class WfImage(val album: String = "", val model: String = "", val loras: List<WfLora> = emptyList(), val count: Int = 10,
                   val shape: String = "portrait", val prompt: String = "",
                   /** "image": pictures; "video": clips of [seconds] seconds. */
                   val kind: String = "image", val seconds: Int = 3,
                   /** A finished prompt (Prompt AI → Complex): each picture is made from it as it is, not rewritten. */
                   val exact: Boolean = false, val negative: String = "") {
    val video get() = kind == "video"
    fun toJson(): JSONObject = JSONObject().put("album", album).put("model", model).put("count", count).put("shape", shape)
        .put("kind", kind).put("seconds", seconds).apply { if (exact) put("exact", true).put("negative", negative) }
        .put("prompt", prompt).put("loras", JSONArray().apply { loras.forEach { put(JSONObject().put("name", it.name).put("weight", it.weight).put("keywords", JSONArray(it.keywords))) } })

    companion object {
        fun parse(o: JSONObject) = WfImage(o.optString("album"), o.optString("model"),
            o.optJSONArray("loras")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                .map { l -> WfLora(l.optString("name"), l.optDouble("weight", 0.8),
                    l.optJSONArray("keywords")?.let { k -> (0 until k.length()).map { k.optString(it) }.filter { it.isNotBlank() } } ?: emptyList()) }.filter { it.name.isNotBlank() } } ?: emptyList(),
            o.optInt("count", 1).coerceIn(1, 50), o.optString("shape", "portrait").takeIf { it in listOf("portrait", "landscape", "square") } ?: "portrait",
            o.optString("prompt"), if (o.optString("kind") == "video") "video" else "image", o.optInt("seconds", 3).coerceIn(2, 5),
            o.optBoolean("exact"), if (o.isNull("negative")) "" else o.optString("negative"))

        /** A finished prompt as its own Workflow set (made as it is, [count] times). */
        fun fromResult(r: PromptResult, count: Int = 1) = WfImage("", r.model, r.loras.map { (n, w) -> WfLora(n, w) },
            if (r.isVideo) 1 else count.coerceIn(1, 50), r.shape.takeIf { it in listOf("portrait", "landscape", "square") } ?: "portrait",
            r.prompt, if (r.isVideo) "video" else "image", (r.seconds ?: 3.0).toInt().coerceIn(2, 5), true, r.negativePrompt ?: "")
    }
}

/** Prompt AI → Complex, manual: the model and LoRAs the owner picked with + ([WfLora.keywords]: the ones they ticked). */
data class CxPick(val video: Boolean, val model: String, val loras: List<WfLora>) {
    fun toJson(): JSONObject = JSONObject().put("model", model).put("loras", JSONArray().apply {
        loras.forEach { put(JSONObject().put("name", it.name).put("weight", it.weight).put("keywords", JSONArray(it.keywords))) } })
    fun save(): String = toJson().put("video", video).toString()
    companion object {
        fun load(s: String?): CxPick? = try {
            val o = JSONObject(s ?: return null)
            val w = WfImage.parse(o)
            CxPick(o.optBoolean("video"), w.model, w.loras).takeIf { it.model.isNotBlank() }
        } catch (_: Exception) { null }
    }
}

/** The Workflow tab's lists, kept on the server so the web app shows the same. */
data class WfDraft(val stories: String = "", val images: List<WfImage> = emptyList(), val storiesOn: Boolean = true,
                   val imagesOn: Boolean = true, val autoGpu: Boolean = true,
                   /** After each story: make its cover / its pictures. */
                   val storyCover: Boolean = false, val storyPictures: Boolean = false) {
    fun toJson(): JSONObject = JSONObject().put("stories", stories).put("stories_on", storiesOn).put("images_on", imagesOn)
        .put("story_cover", storyCover).put("story_pictures", storyPictures)
        .put("auto_gpu", autoGpu).put("images", JSONArray().apply { images.forEach { put(it.toJson()) } })

    companion object {
        fun parse(o: JSONObject) = WfDraft(o.optString("stories"),
            o.optJSONArray("images")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map(WfImage::parse) } ?: emptyList(),
            o.optBoolean("stories_on", true), o.optBoolean("images_on", true), o.optBoolean("auto_gpu", true),
            o.optBoolean("story_cover", false), o.optBoolean("story_pictures", false))
    }
}

/** A named Workflow list kept on the server. */
data class WfSaved(val id: String, val name: String, val updated: Double, val draft: WfDraft)

data class WfStep(val label: String, val status: String, val error: String?, val done: Int = 0, val count: Int = 0,
                  val extras: String? = null, val video: Boolean = false)
data class WfRun(val id: String, val status: String, val step: String, val error: String?, val stories: List<WfStep>, val images: List<WfStep>,
                 /** For a run set for later: when it starts (seconds since 1970). */
                 val at: Double? = null,
                 /** When it was made (seconds since 1970). */
                 val created: Double = 0.0,
                 /** The picture sets in full (album, model, LoRAs, what they show), to see, change or copy. */
                 val sets: List<WfImage> = emptyList(),
                 /** The story ideas as written. */
                 val storyTexts: List<String> = emptyList()) {
    val running get() = status == "running"
    val scheduled get() = status == "scheduled"
    /** Waiting its turn: it starts by itself when the run before it ends. */
    val queued get() = status == "queued"
    val active get() = running || queued || scheduled
    val paused get() = status == "paused"

    companion object {
        private fun JSONObject.err() = optString("error").takeIf { it.isNotBlank() && it != "null" }
        fun parse(o: JSONObject) = WfRun(o.optString("id"), o.optString("status"), o.optString("step"), o.err(),
            o.optJSONArray("stories")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map {
                WfStep(it.optString("title").takeIf { t -> t.isNotBlank() && t != "null" } ?: it.optString("text"), it.optString("status"), it.err(),
                    extras = it.optString("extras").takeIf { t -> t.isNotBlank() && t != "null" }) } } ?: emptyList(),
            o.optJSONArray("images")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map {
                WfStep(it.optString("album"), it.optString("status"), it.err(), it.optInt("done"), it.optInt("count"),
                    video = it.optString("kind") == "video") } } ?: emptyList(),
            if (o.isNull("at")) null else o.optDouble("at").takeIf { !it.isNaN() },
            o.optDouble("created", 0.0).takeIf { !it.isNaN() } ?: 0.0,
            o.optJSONArray("images")?.let { a -> (0 until a.length()).map { WfImage.parse(a.getJSONObject(it)) } } ?: emptyList(),
            o.optJSONArray("stories")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("text") } } ?: emptyList())
    }
}


/** The Agent tab: a chat with the owner's chat model, which works the app with tools (steps). */
data class AgentStep(val action: String, val message: String, val ok: Boolean, val result: String)
data class AgentMsg(val user: Boolean, val content: String, val steps: List<AgentStep>)
data class AgentChat(val id: String, val title: String, val updated: Double, val model: String?, val status: String,
                     val progress: String, val error: String?, val messages: List<AgentMsg>) {
    val thinking get() = status == "thinking"

    companion object {
        private fun JSONObject.s(k: String) = optString(k).takeIf { it.isNotBlank() && it != "null" }
        fun parse(o: JSONObject) = AgentChat(o.optString("id"), o.optString("title", "Chat"), o.optDouble("updated", 0.0), o.s("model"),
            o.optString("status", "idle"), o.optString("progress"), o.s("error"),
            o.optJSONArray("messages")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) }.map { m ->
                AgentMsg(m.optString("role") == "user", m.optString("content"),
                    m.optJSONArray("steps")?.let { b -> (0 until b.length()).map { b.getJSONObject(it) }.map { x ->
                        AgentStep(x.optString("action"), x.optString("message"), x.optBoolean("ok", true), x.optString("result")) } } ?: emptyList())
            } } ?: emptyList())
    }
}

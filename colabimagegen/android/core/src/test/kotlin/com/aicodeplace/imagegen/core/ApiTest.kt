package com.aicodeplace.imagegen.core

import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

/** Runs ApiClient against a tiny fake backend that answers like backend/app.py. */
class ApiTest {
    private lateinit var server: HttpServer
    private lateinit var api: ApiClient
    private val requests = mutableListOf<Triple<String, String, String>>() // method, path, body

    private val stateJson = """
        {"state":"ready","message":"Ready · juggernaut-xl","gpu":"L4","gpus":["L4","T4"],"started_at":1,
         "auto_stop_minutes":30.0,"idle_minutes":2.5,"stops_in_minutes":27.5,"model":"juggernaut-xl",
         "status":"ready","gpu_info":"NVIDIA L4, 9.1/22.5 GB used",
         "models":{"juggernaut-xl":"sdxl","realistic-vision-v6":"sd15"},
         "loras":{"detail-tweaker-xl":{"arch":"sdxl","default_weight":1.0}},
         "defaults":{"negative_prompt":"lowres","steps":30,"cfg":5.5,"width":832,"height":1216,"scheduler":"dpmpp_2m_karras"},
         "schedulers":["dpmpp_2m_karras","euler_a"],"ui_url":"https://x.trycloudflare.com","ui_user":"admin",
         "ui_password":"pw","jobs_running":0}
    """.trimIndent()

    private val sessionsJson = """
        {"sessions":[{"name":"imggen","endpoint":"gpu-l4-s-abc","hardware":"L4","shape":"Standard","variant":"GPU",
                      "ours":true,"joinable":true},
                     {"name":null,"endpoint":"m-s-usc1b4","hardware":"CPU","shape":"Standard","variant":"DEFAULT",
                      "ours":false,"joinable":false}],
         "usage":{"balance":599.32,"rate_per_hour":2.73}}
    """.trimIndent()

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.toString()
            val body = ex.requestBody.readBytes().decodeToString()
            requests += Triple(ex.requestMethod, path, body)
            val authed = ex.requestHeaders.getFirst("Authorization") == "Bearer good-key-123456"
            val (code, out) = when {
                path == "/api/health" -> 200 to """{"ok":true}"""
                !authed -> 401 to """{"detail":"Wrong API key."}"""
                path == "/api/train/t1/images" && ex.requestMethod == "POST" ->
                    if (ex.requestHeaders.getFirst("Content-Type") != "application/octet-stream") 400 to """{"detail":"bad type"}"""
                    else 200 to """{"train":{"id":"t1","created":5,"status":"draft","name":"red-ball","trigger":"r3db4ll",
                        "caption":"a red ball","model":"juggernaut-xl","strength":"normal","rank":16,"resolution":1024,
                        "category":"sex","images":["img_001.jpg"],"captions":{"img_001.jpg":"r3db4ll, close"},
                        "image_count":1,"steps":1500,"step":0,"total":null,"loss":null,"eta_s":null,"error":null}}"""
                path == "/api/train/t1/start" -> 200 to """{"id":"t1","status":"starting","gpu":"L4","images":[]}"""
                path == "/api/train" && ex.requestMethod == "POST" ->
                    200 to """{"id":"t1","created":5,"status":"training","name":"${JSONObject(body).getString("name")}",
                        "trigger":"r3db4ll","model":"juggernaut-xl","images":[],"captions":{},"image_count":6,"steps":1500,
                        "step":300,"total":1500,"loss":0.081,"eta_s":1500.0,"progress":"step 300"}"""
                path == "/api/state" -> 200 to stateJson
                path == "/api/generate" && ex.requestMethod == "POST" ->
                    if (JSONObject(body).getString("prompt").isBlank()) 400 to """{"detail":"Prompt is empty."}"""
                    else 200 to """{"job":"abc123"}"""
                path == "/api/jobs/abc123" ->
                    200 to """{"status":"done","progress":"downloading","images":["a_1.png","a_2.png"],"error":null,"seed":42,"model":"juggernaut-xl"}"""
                path.startsWith("/api/images?") -> 200 to """
                    {"total":2,"images":[
                     {"name":"a_1.png","time":100,"meta":{"prompt":"a cat","model":"juggernaut-xl","loras":[["detail-tweaker-xl",0.8]],
                      "seed":42,"steps":30,"cfg":5.5,"width":832,"height":1216,"scheduler":"euler_a","negative_prompt":"lowres"}},
                     {"name":"web ui.png","time":90,"meta":{}}]}""".trimIndent()
                path == "/api/images/web%20ui.png" && ex.requestMethod == "DELETE" -> 204 to ""
                path == "/api/session" && ex.requestMethod == "POST" -> 409 to """{"detail":"Session is already ready."}"""
                path == "/api/catalog" -> 200 to """
                    {"default_model":"juggernaut-xl",
                     "models":[{"name":"juggernaut-xl","source":"RunDiffusion/Juggernaut-XL-v9","arch":"sdxl"}],
                     "loras":[{"name":"film","source":"https://civitai.com/api/download/models/1","arch":"sdxl",
                               "default_weight":0.8,"trigger_words":["kodak portra"],"base_model":"SDXL 1.0",
                               "civitai_url":"https://civitai.com/models/9","size_mb":200}]}""".trimIndent()
                path == "/api/catalog/civitai" -> {
                    val b = JSONObject(body)
                    200 to """{"kind":"loras","name":"${b.optString("name", "film-grain")}","source":"https://civitai.com/api/download/models/5",
                        "arch":"sdxl","default_weight":${b.optDouble("weight")},"trigger_words":["grain"],"base_model":"Pony",
                        "token_set":true}"""
                }
                path == "/api/catalog/loras/film" && ex.requestMethod == "POST" ->
                    200 to """{"name":"film","source":"s","arch":"sdxl","default_weight":${JSONObject(body).getDouble("default_weight")}}"""
                path == "/api/catalog/loras/film" && ex.requestMethod == "DELETE" -> 204 to ""
                path == "/api/secrets" -> 200 to (if (ex.requestMethod == "PUT")
                    """{"civitai_token":${JSONObject(body).getString("civitai_token").isNotEmpty()},"hf_token":false}"""
                    else """{"civitai_token":false,"hf_token":false}""")
                path.startsWith("/api/events?since=3") -> 200 to """
                    {"events":[{"id":4,"time":1797350000.5,"level":"warn","kind":"colab","text":"A Colab call has had no answer"},
                               {"id":5,"time":1797350010.0,"level":"info","kind":"job","text":"1 image ready in 9 s"}],
                     "last_id":5,"colab_calls":[{"cmd":"exec","seconds":42.5}]}""".trimIndent()
                path == "/api/colab/sessions" -> 200 to sessionsJson
                path == "/api/colab/sessions/m-s-usc1b4" && ex.requestMethod == "DELETE" -> 200 to sessionsJson
                path == "/api/colab/sessions/gpu-l4-s-abc/join" && ex.requestMethod == "POST" ->
                    200 to stateJson.replace("\"state\":\"ready\"", "\"state\":\"starting\"")
                path == "/api/colab/sessions/m-s-usc1b4/join" ->
                    400 to """{"detail":"This session can't be joined"}"""
                path == "/api/colab/cancel" && ex.requestMethod == "POST" -> 200 to """{"cancelled":1,"state":"ready"}"""
                else -> 404 to """{"detail":"No such thing."}"""
            }
            val bytes = out.toByteArray()
            ex.sendResponseHeaders(code, if (code == 204) -1 else bytes.size.toLong())
            if (code != 204) ex.responseBody.use { it.write(bytes) } else ex.close()
        }
        server.start()
        api = ApiClient("http://127.0.0.1:${server.address.port}/", "good-key-123456")
    }

    @After
    fun tearDown() = server.stop(0)

    @Test
    fun parsesPlansAndRoundTripsItems() {
        val p = Plan.parse(org.json.JSONObject("""{"id":"p1","status":"writing","count":3,"errors":0,"progress":"writing prompt 2 of 3","error":null,
            "items":[{"idea":"red dress","target":"image","model":"juggernaut-xl","loras":[{"name":"deskate2","weight":0.9}],
            "prompt":"d3sk8te, red dress","negative_prompt":"blurry","shape":"portrait","seconds":null,"notes":""}]}"""))
        assertEquals(true, p.isRunning)
        assertEquals(null, p.error)
        assertEquals("red dress", p.items[0].idea)
        assertEquals(listOf("deskate2" to 0.9), p.items[0].result.loras)
        val back = PlanItem.listFromJson(PlanItem.listToJson(p.items))
        assertEquals(p.items, back)
        assertEquals("deskate2", p.items[0].toJson().getJSONArray("loras").getJSONObject(0).getString("name"))
    }

    @Test
    fun parsesAlbums() {
        val a = Album.parse(org.json.JSONObject("""{"id":"ab12","name":"Beach","count":3,"cover":"x.png"}"""))
        assertEquals(Album("ab12", "Beach", 3, "x.png"), a)
        assertEquals(null, Album.parse(org.json.JSONObject("""{"id":"c","name":"Empty","count":0,"cover":null}""")).cover)
    }

    @Test
    fun normalizesUrls() {
        assertEquals("https://img.example.com", ApiClient.normalizeUrl(" img.example.com/ "))
        assertEquals("https://img.example.com", ApiClient.normalizeUrl("https://img.example.com/api/"))
        assertEquals("http://10.0.0.5:8090", ApiClient.normalizeUrl("http://10.0.0.5:8090"))
    }

    @Test
    fun parsesState() {
        val s = api.state()
        assertTrue(s.isReady)
        assertEquals("L4", s.gpu)
        assertEquals(27.5, s.stopsInMinutes!!, 0.001)
        assertEquals("sd15", s.archOf("realistic-vision-v6"))
        assertEquals("sdxl", s.archOf(null))
        assertEquals(listOf("detail-tweaker-xl"), s.loras.map { it.name })
        assertEquals(1216, s.defaults.height)
        assertEquals("pw", s.uiPassword)
    }

    @Test
    fun wrongKeyGives401WithMessage() {
        val bad = ApiClient("http://127.0.0.1:${server.address.port}", "nope")
        assertTrue(bad.health())
        val e = runCatching { bad.state() }.exceptionOrNull() as ApiException
        assertEquals(401, e.code)
        assertEquals("Wrong API key.", e.message)
    }

    @Test
    fun generateSendsParamsAndPollsJob() {
        val id = api.generate(GenParams("a cat", model = "juggernaut-xl", loras = listOf("detail-tweaker-xl" to 0.8),
            width = 832, height = 1216, seed = 42, count = 2))
        assertEquals("abc123", id)
        val sent = JSONObject(requests.last { it.second == "/api/generate" }.third)
        assertEquals("a cat", sent.getString("prompt"))
        assertEquals(0.8, sent.getJSONArray("loras").getJSONObject(0).getDouble("weight"), 0.0)
        assertEquals(2, sent.getInt("count"))
        assertFalse(sent.has("steps"))
        val job = api.job(id)
        assertTrue(job.finished)
        assertEquals(listOf("a_1.png", "a_2.png"), job.images)
        assertEquals(42L, job.seed)
    }

    @Test
    fun serverErrorDetailBecomesMessage() {
        val e = runCatching { api.generate(GenParams(" ")) }.exceptionOrNull() as ApiException
        assertEquals(400, e.code)
        assertEquals("Prompt is empty.", e.message)
        val e2 = runCatching { api.startSession("L4") }.exceptionOrNull() as ApiException
        assertEquals("Session is already ready.", e2.message)
    }

    @Test
    fun parsesImagesAndReuse() {
        val page = api.images()
        assertEquals(2, page.total)
        val a = page.images[0]
        assertEquals(listOf("detail-tweaker-xl" to 0.8), a.loras)
        val p = a.toParams()
        assertEquals(42L, p.seed)
        assertEquals("euler_a", p.scheduler)
        val empty = page.images[1]
        assertEquals("", empty.prompt)
        assertNull(empty.seed)
        api.deleteImage("web ui.png")
        assertEquals("DELETE", requests.last().first)
        assertTrue(api.thumbUrl("web ui.png").endsWith("/api/images/web%20ui.png/thumb"))
    }

    @Test
    fun catalogCivitaiAndTokens() {
        val c = api.catalog()
        assertEquals("juggernaut-xl", c.defaultModel)
        val film = c.loras.single()
        assertEquals(listOf("kodak portra"), film.triggerWords)
        assertEquals(200, film.sizeMb)
        assertEquals(0.8, film.defaultWeight, 0.0)

        val preview = api.civitai("https://civitai.com/models/5", name = "grainy", weight = 0.6, dryRun = true)
        assertEquals("loras", preview.kind)
        assertEquals("grainy", preview.name)
        assertEquals(0.6, preview.defaultWeight, 0.0)
        assertTrue(JSONObject(requests.last().third).getBoolean("dry_run"))

        assertEquals(0.5, api.updateLora("film", weight = 0.5).defaultWeight, 0.0)
        api.removeEntry("loras", "film")
        assertEquals("DELETE", requests.last().first)

        assertEquals(false, api.tokens()["civitai_token"])
        assertEquals(true, api.setToken("civitai", " abc ")["civitai_token"])
        assertEquals("abc", JSONObject(requests.last().third).getString("civitai_token"))
    }

    @Test
    fun eventsAndStuckState() {
        val page = api.events(since = 3)
        assertEquals(5L, page.lastId)
        assertEquals(listOf(4L, 5L), page.events.map { it.id })
        assertFalse(page.events[0].isProblem)  // a warning stays in the list without a pop-up
        assertFalse(page.events[1].isProblem)
        assertTrue(page.events[0].copy(level = "error").isProblem)
        assertEquals(42.5, page.calls.single().seconds, 0.0)
        val s = api.state()
        assertFalse(s.stuck)
        assertEquals(0L, s.lastEventId)
    }

    @Test
    fun colabSessionsJoinDeleteCancel() {
        val list = api.colabSessions()
        assertEquals(599.32, list.balance!!, 0.0)
        assertEquals(2, list.sessions.size)
        val ours = list.sessions[0]
        assertTrue(ours.ours && ours.joinable)
        val other = list.sessions[1]
        assertNull(other.name)
        assertEquals("m-s-usc1b4", other.label)
        assertFalse(other.joinable)

        assertEquals(2, api.deleteColabSession(other.key).sessions.size)
        assertEquals("DELETE", requests.last().first)
        assertEquals("starting", api.joinColabSession(ours.key).state)
        val e = runCatching { api.joinColabSession(other.key) }.exceptionOrNull() as ApiException
        assertEquals(400, e.code)
        assertEquals(1, api.cancelStuck())
    }

    @Test
    fun sizePresets() {
        assertEquals(832 to 1216, SizePreset.PORTRAIT.size("sdxl"))
        assertEquals(512 to 768, SizePreset.PORTRAIT.size("sd15"))
        assertEquals(SizePreset.LANDSCAPE, SizePreset.closest(1200, 800))
        assertEquals(SizePreset.SQUARE, SizePreset.closest(512, 512))
    }

    @Test fun ideasAndManualSources() {
        assertEquals(listOf("one idea on two lines", "second", "third"),
            splitIdeas("one idea\non two lines\n\nsecond\n  \n\n\nthird\n"))
        assertEquals("hf:owner/repo/loras/x.safetensors",
            manualSource("hf", "https://huggingface.co/owner/repo/blob/main/loras/x.safetensors", true).getOrThrow())
        assertEquals("hf:owner/repo/x.safetensors", manualSource("hf", "owner/repo/x.safetensors", true).getOrThrow())
        assertEquals("owner/repo", manualSource("hf", "owner/repo", false).getOrThrow())
        assertTrue(manualSource("hf", "owner/repo", true).isFailure)
        assertEquals("https://civitai.red/api/download/models/456",
            manualSource("civitai_red", "https://civitai.red/models/123/x?modelVersionId=456", true).getOrThrow())
        assertEquals("https://civitai.com/api/download/models/789", manualSource("civitai", "789", true).getOrThrow())
        assertTrue(manualSource("civitai", "https://civitai.com/models/123/x", true).isFailure)
        assertTrue(manualSource("link", "ftp://x", true).isFailure)
    }

    @Test
    fun storyLibraryFields() {
        val kept = Story.parse(JSONObject("""{"id":"a","status":"done","text":"p1\n\np2","kept":true,"bookmark":1,"edited":12.5}"""))
        assertTrue(kept.kept)
        assertEquals(1, kept.bookmark)
        assertEquals(12.5, kept.edited!!, 0.0)
        assertEquals(listOf("p1", "p2"), kept.paragraphs)
        val plain = Story.parse(JSONObject("""{"id":"b","status":"done","text":"x"}"""))
        assertFalse(plain.kept)
        assertNull(plain.bookmark)
        assertNull(plain.edited)
    }

    @Test
    fun storyCoverAndPrevious() {
        val st = Story.parse(JSONObject("""{"id":"a","status":"done","text":"x","cover":"c.png","cover_status":"making","prev_text":"old"}"""))
        assertEquals("c.png", st.cover)
        assertEquals("making", st.coverStatus)
        assertTrue(st.hasPrevious)
        val plain = Story.parse(JSONObject("""{"id":"b","status":"done","text":"x"}"""))
        assertNull(plain.cover)
        assertFalse(plain.hasPrevious)
    }

    @Test
    fun imageFavourite() {
        assertTrue(ImageInfo.parse(JSONObject("""{"name":"a.png","time":1,"meta":{},"fav":true}""")).fav)
        assertFalse(ImageInfo.parse(JSONObject("""{"name":"a.png","time":1,"meta":{}}""")).fav)
    }

    @Test
    fun storySeriesAndIllustrations() {
        val st = Story.parse(JSONObject("""{"id":"a","status":"done","text":"x","series":"s1","part_no":2,
            "illustrations":[{"p":1,"image":"i.png"},{"p":"bad"}],"illus_status":"making the pictures"}"""))
        assertEquals("s1", st.series)
        assertEquals(2, st.partNo)
        assertEquals(listOf(Illustration(1, "i.png")), st.illustrations)
        assertEquals("making the pictures", st.illusStatus)
        assertTrue(Story.parse(JSONObject("""{"id":"b","status":"done","text":"x"}""")).illustrations.isEmpty())
    }

    @Test
    fun castAndTemplates() {
        val c = CastMember.parse(JSONObject("""{"id":"c1","name":"Elena","gender":"woman","age":32,"looks":"tall","personality":"","style":"red dresses"}"""))
        assertEquals("Elena, 32, woman: tall; wears red dresses", c.text)
        assertEquals(32, c.toJson().getInt("age"))
        assertEquals("Elena, 32 in a bar", fillTemplate("{character} in {place}, {light}", mapOf("character" to "Elena, 32", "place" to "a bar")))
        assertEquals("photo, sharp", fillTemplate("photo, {a}, {b}, sharp", emptyMap()))
        assertEquals(listOf("a", "b"), templateSlots("x {a} y {b} {a}"))
        val t = PromptTemplate.parse(JSONObject("""{"id":"t","name":"P","kind":"video","mode":"any","prompt":"{x}","slots":{"x":["1","2"]},"loras":{"l":0.5}}"""))
        assertEquals(listOf("1", "2"), t.slots["x"])
        assertEquals(0.5, t.loras["l"]!!, 0.0)
        assertEquals("video", t.kind)
    }

    @Test
    fun trainingUploadAndParse() {
        val t = api.addTrainImage("t1", byteArrayOf(1, 2, 3, 4))
        assertEquals("POST", requests.last().first)
        assertEquals(4, requests.last().third.length)
        assertEquals(listOf("img_001.jpg"), t.images)
        assertEquals("r3db4ll, close", t.captions["img_001.jpg"])
        assertNull(t.total); assertNull(t.loss); assertFalse(t.running)
        val n = api.newTrain(TrainFields(name = "red-ball", trigger = "r3db4ll", rank = 16))
        val sent = JSONObject(requests.last().third)
        assertEquals(16, sent.getInt("rank")); assertFalse(sent.has("caption"))
        assertTrue(n.running); assertEquals(1500, n.total); assertEquals(0.081, n.loss!!, 1e-9)
        assertEquals("L4", api.startTrain("t1", "L4").gpu)
        assertEquals("L4", JSONObject(requests.last().third).getString("gpu"))
        assertTrue(api.trainImageUrl("t1", "img_001.jpg").endsWith("/api/train/t1/images/img_001.jpg?size=256"))
    }


    @Test fun loraSearchLooksInNameAndKeywordsAnyCase() {
        val l = listOf(LoraInfo("Red_Dress_XL", "sdxl", 0.8, listOf("crimson gown")),
            LoraInfo("beach", "sdxl", 0.8, listOf("Bikini", "sand")), LoraInfo("other", "sdxl", 0.8))
        assertEquals(listOf("Red_Dress_XL"), l.search("DRESS").map { it.name })
        assertEquals(listOf("beach"), l.search("bikini").map { it.name })
        assertEquals(listOf("Red_Dress_XL"), l.search("red gown").map { it.name })
        assertEquals(3, l.search("  ").size)
        assertEquals(listOf("beach", "other"), l.search("bikini", keep = { it == "other" }).map { it.name })
    }
}

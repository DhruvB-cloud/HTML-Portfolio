package app.checkout.core

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StylistTest {
    private val server = MockWebServer()
    private val json = ObjectMapper()

    @BeforeTest fun start() = server.start()
    @AfterTest fun stop() = server.shutdown()

    private fun reply(stop: String, vararg content: String) = MockResponse()
        .setHeader("content-type", "application/json")
        .setBody("""{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
            "content":[${content.joinToString(",")}],"stop_reason":"$stop","stop_sequence":null,
            "usage":{"input_tokens":1,"output_tokens":1}}""")

    private fun text(t: String) = """{"type":"text","text":"$t"}"""
    private fun tool(id: String, name: String, input: String) = """{"type":"tool_use","id":"$id","name":"$name","input":$input}"""

    private class FakeHost : StylistHost {
        val said = mutableListOf<String>(); val shopping = mutableListOf<String>(); var verdict: Verdict? = null; var photos = 0
        override fun say(text: String) { said += text }
        override fun takePhoto(reason: String): ByteArray { photos++; return byteArrayOf(1, 2, 3) }
        override fun weather(place: String?) = """{"temp_c":14,"place":"${place ?: "here"}"}"""
        override fun wardrobe() = listOf(WardrobeItem("w1", "Denim jacket", "Outerwear", photoJpeg = byteArrayOf(9)))
        override fun addToShoppingList(item: String, notes: String) { shopping += "$item|$notes" }
        override fun showVerdict(verdict: Verdict) { this.verdict = verdict }
        override fun isActive() = true
    }

    private fun body(): JsonNode = json.readTree(server.takeRequest().body.readUtf8())

    @Test fun fullConversationLoop() {
        server.enqueue(reply("end_turn", text("Looking good! What's the occasion?")))
        server.enqueue(reply("tool_use", tool("t1", "take_photo", """{"reason":"retake"}""")))
        server.enqueue(reply("tool_use", tool("t2", "get_weather", "{}"), tool("t3", "get_wardrobe", "{}")))
        server.enqueue(reply("tool_use",
            tool("t4", "add_to_shopping_list", """{"item":"White sneakers","notes":"for jeans"}"""),
            tool("t5", "give_verdict", """{"score":7,"headline":"Nice","decision":"small tweak","what_works":["colours"],
                "what_to_change":["shoes"],"alternatives":[{"description":"Add the jacket","wardrobe_item_ids":["w1"]}],
                "venues":[{"name":"Office","estimated_stay":"8 h","note":"30 min drive"}],"estimated_return":"7 pm"}""")))
        server.enqueue(reply("end_turn", text("Seven out of ten. Say click or thank you bye.")))

        val host = FakeHost()
        val s = Stylist("sk-test", host, baseUrl = server.url("/").toString())
        s.send("[start]", byteArrayOf(5, 6))
        s.send("Office, feeling good, back by 7")

        // First request: model, fallback, beta header, effort, photo + text
        val r1 = server.takeRequest()
        val b1 = json.readTree(r1.body.readUtf8())
        assertEquals("/v1/messages", r1.path)
        assertTrue(r1.getHeader("anthropic-beta")!!.contains("server-side-fallback-2026-07-01"))
        assertEquals("claude-opus-5-5", b1["model"].asText())
        assertEquals("default", b1["fallbacks"].asText())
        assertEquals("medium", b1["output_config"]["effort"].asText())
        assertEquals("adaptive", b1["thinking"]["type"].asText())
        assertEquals(5, b1["tools"].size())
        assertEquals("image", b1["messages"][0]["content"][0]["type"].asText())

        body() // second user turn
        // Third request carries the photo tool result as image + text
        val photoResult = body()["messages"].last()["content"][0]
        assertEquals("tool_result", photoResult["type"].asText())
        assertEquals("image", photoResult["content"][0]["type"].asText())
        // Fourth: weather + wardrobe results in ONE user message
        val wr = body()["messages"].last()["content"]
        assertEquals(2, wr.size())
        assertTrue(wr[0]["content"].asText().contains("temp_c"))
        assertTrue(wr[1]["content"][0]["text"].asText().contains("id=w1"))
        val last = body()["messages"]
        // history alternates user/assistant correctly
        assertEquals(listOf("user","assistant","user","assistant","user","assistant","user","assistant","user"), last.map { it["role"].asText() })

        assertEquals(1, host.photos)
        assertEquals(listOf("White sneakers|for jeans"), host.shopping)
        assertEquals(7, host.verdict!!.score)
        assertEquals("w1", host.verdict!!.alternatives[0].itemIds[0])
        assertEquals("8 h", host.verdict!!.venues[0].stay)
        assertEquals(listOf("Looking good! What's the occasion?", "Seven out of ten. Say click or thank you bye."), host.said)
    }

    @Test fun toolErrorIsReportedNotThrown() {
        server.enqueue(reply("tool_use", tool("t1", "get_weather", "{}")))
        server.enqueue(reply("end_turn", text("Which city are you in?")))
        val host = object : StylistHost by FakeHost() {
            override fun weather(place: String?): String = throw IllegalStateException("Location unavailable")
        }
        Stylist("k", host, baseUrl = server.url("/").toString()).send("hi")
        server.takeRequest()
        val res = body()["messages"].last()["content"][0]
        assertEquals(true, res["is_error"].asBoolean())
        assertEquals("Location unavailable", res["content"].asText())
    }

    @Test fun badKeyGivesSpokenMessage() {
        server.enqueue(MockResponse().setResponseCode(401).setHeader("content-type", "application/json")
            .setBody("""{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}"""))
        val e = runCatching { Stylist("bad", FakeHost(), baseUrl = server.url("/").toString()).send("hi") }.exceptionOrNull()
        assertTrue(e is StylistException && e.message!!.contains("API key"), "got $e")
    }
}

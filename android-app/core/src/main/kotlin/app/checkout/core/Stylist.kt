package app.checkout.core

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaBase64ImageSource
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral
import com.anthropic.models.beta.messages.BetaContentBlockParam
import com.anthropic.models.beta.messages.BetaImageBlockParam
import com.anthropic.models.beta.messages.BetaMessageParam
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaTextBlockParam
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive
import com.anthropic.models.beta.messages.BetaTool
import com.anthropic.models.beta.messages.BetaToolResultBlockParam
import com.anthropic.models.beta.messages.BetaToolUseBlock
import com.anthropic.models.beta.messages.MessageCreateParams
import java.util.Base64

data class WardrobeItem(
    val id: String,
    val name: String,
    val category: String,
    val colors: String = "",
    val notes: String = "",
    val description: String = "",
    val photoJpeg: ByteArray? = null,
)

data class Alternative(val description: String, val itemIds: List<String>)
data class Venue(val name: String, val stay: String, val note: String)
data class Verdict(
    val score: Int,
    val headline: String,
    val decision: String,
    val whatWorks: List<String>,
    val whatToChange: List<String>,
    val alternatives: List<Alternative>,
    val weatherNote: String,
    val venues: List<Venue>,
    val estimatedReturn: String,
)

/** What the stylist needs from the phone. All calls are made from a background thread and may block. */
interface StylistHost {
    /** Show and speak a reply; return when speech has finished. */
    fun say(text: String)
    /** Open the camera, wait for the user to say "click", count down, return a JPEG. */
    fun takePhoto(reason: String): ByteArray
    /** Weather as JSON text. Throws with a readable message if location is unavailable. */
    fun weather(place: String?): String
    fun wardrobe(): List<WardrobeItem>
    fun addToShoppingList(item: String, notes: String)
    fun showVerdict(verdict: Verdict)
    /** False once the session has ended ("thank you bye"), so the loop stops early. */
    fun isActive(): Boolean
}

/** A readable error for the user, already phrased to be spoken aloud. */
class StylistException(message: String, cause: Throwable? = null) : Exception(message, cause)

class Stylist(
    apiKey: String,
    private val host: StylistHost,
    private val effort: String = "medium",
    baseUrl: String? = null,
) {
    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .apply { if (baseUrl != null) baseUrl(baseUrl) }
        .build()

    private val history = mutableListOf<BetaMessageParam>()

    /** One user turn (speech and/or photo). Runs Claude and every tool call it makes until Claude is done. Blocking. */
    fun send(text: String, photoJpeg: ByteArray? = null) {
        val blocks = mutableListOf<BetaContentBlockParam>()
        if (photoJpeg != null) blocks += BetaContentBlockParam.ofImage(image(photoJpeg))
        blocks += BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(text).build())
        history += BetaMessageParam.ofUserOfContentBlockParams(blocks)
        runLoop()
    }

    private fun runLoop() {
        repeat(MAX_STEPS) {
            if (!host.isActive()) return
            val response = try {
                client.beta().messages().create(params())
            } catch (e: UnauthorizedException) {
                throw StylistException("Your API key was rejected. Please check it in the app's settings.", e)
            } catch (e: RateLimitException) {
                throw StylistException("I'm being rate limited. Give me a moment and try again.", e)
            } catch (e: AnthropicServiceException) {
                throw StylistException("Claude had a problem, error ${e.statusCode()}. Please try again.", e)
            } catch (e: AnthropicIoException) {
                throw StylistException("I can't reach the internet right now.", e)
            }
            if (!host.isActive()) return

            if (response.stopReason().orElse(null) == BetaStopReason.REFUSAL) {
                history.removeAt(history.lastIndex) // drop the declined turn so the chat can go on
                host.say("Sorry, I can't help with that one.")
                return
            }
            history += response.toParam()

            val text = response.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("\n").trim()
            if (text.isNotEmpty()) host.say(text)

            val toolUses = response.content().mapNotNull { it.toolUse().orElse(null) }
            if (response.stopReason().orElse(null) != BetaStopReason.TOOL_USE || toolUses.isEmpty()) return

            val results = mutableListOf<BetaContentBlockParam>()
            for (use in toolUses) {
                if (!host.isActive()) return
                results += BetaContentBlockParam.ofToolResult(runTool(use))
            }
            history += BetaMessageParam.ofUserOfContentBlockParams(results)
        }
    }

    private fun params(): MessageCreateParams = MessageCreateParams.builder()
        .model(MODEL)
        .maxTokens(16000L)
        .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
        .fallbacksDefault()
        .thinking(BetaThinkingConfigAdaptive.builder().build())
        .outputConfig(BetaOutputConfig.builder().effort(effortValue()).build())
        .cacheControl(BetaCacheControlEphemeral.builder().build())
        .system(SYSTEM_PROMPT)
        .apply { TOOLS.forEach { addTool(it) } }
        .messages(history)
        .build()

    private fun effortValue() = when (effort) {
        "low" -> BetaOutputConfig.Effort.LOW
        "high" -> BetaOutputConfig.Effort.HIGH
        else -> BetaOutputConfig.Effort.MEDIUM
    }

    private fun runTool(use: BetaToolUseBlock): BetaToolResultBlockParam {
        val result = BetaToolResultBlockParam.builder().toolUseId(use.id())
        return try {
            @Suppress("UNCHECKED_CAST")
            val input = (use._input().convert(Map::class.java) as Map<String, Any?>?) ?: emptyMap()
            when (use.name()) {
                "take_photo" -> {
                    val jpeg = host.takePhoto(input["reason"]?.toString() ?: "")
                    result.contentOfBlocks(listOf(
                        BetaToolResultBlockParam.Content.Block.ofImage(image(jpeg)),
                        BetaToolResultBlockParam.Content.Block.ofText("Photo captured."),
                    ))
                }
                "get_weather" -> result.content(host.weather(input["place"]?.toString()?.takeIf { it.isNotBlank() }))
                "get_wardrobe" -> result.contentOfBlocks(wardrobeBlocks(host.wardrobe()))
                "add_to_shopping_list" -> {
                    val item = input["item"]?.toString()?.takeIf { it.isNotBlank() } ?: error("item is required")
                    host.addToShoppingList(item, input["notes"]?.toString() ?: "")
                    result.content("Added to the shopping list.")
                }
                "give_verdict" -> {
                    host.showVerdict(parseVerdict(input))
                    result.content("The verdict card is now on screen.")
                }
                else -> error("Unknown tool ${use.name()}")
            }.build()
        } catch (e: StylistException) {
            throw e
        } catch (e: Exception) {
            result.content(e.message ?: e.toString()).isError(true).build()
        }
    }

    private fun wardrobeBlocks(items: List<WardrobeItem>): List<BetaToolResultBlockParam.Content.Block> {
        if (items.isEmpty()) return listOf(BetaToolResultBlockParam.Content.Block.ofText("The wardrobe is empty - the user hasn't added any items yet."))
        val listing = items.joinToString("\n") { i ->
            "- id=${i.id} | ${i.name} | ${i.category}" +
                (if (i.colors.isNotBlank()) " | colours: ${i.colors}" else "") +
                (if (i.notes.isNotBlank()) " | notes: ${i.notes}" else "") +
                (if (i.description.isNotBlank()) " | ${i.description}" else "")
        }
        val out = mutableListOf(BetaToolResultBlockParam.Content.Block.ofText(listing))
        items.filter { it.photoJpeg != null }.take(MAX_WARDROBE_PHOTOS).forEach { i ->
            out += BetaToolResultBlockParam.Content.Block.ofText("Photo of item ${i.id} (${i.name}):")
            out += BetaToolResultBlockParam.Content.Block.ofImage(image(i.photoJpeg!!))
        }
        return out
    }

    companion object {
        const val MODEL = "claude-opus-5-5"
            /** One-off call: a short description of a wardrobe photo. */
        fun describeItem(apiKey: String, photoJpeg: ByteArray, name: String, category: String, baseUrl: String? = null): String {
            val client = AnthropicOkHttpClient.builder().apiKey(apiKey).apply { if (baseUrl != null) baseUrl(baseUrl) }.build()
            val params = MessageCreateParams.builder()
                .model(MODEL)
                .maxTokens(2000L)
                .outputConfig(BetaOutputConfig.builder().effort(BetaOutputConfig.Effort.LOW).build())
                .addMessage(BetaMessageParam.ofUserOfContentBlockParams(listOf(
                    BetaContentBlockParam.ofImage(image(photoJpeg)),
                    BetaContentBlockParam.ofText(BetaTextBlockParam.builder().text(
                        "This is a wardrobe item the user calls \"$name\" ($category). In one sentence under 30 words, describe its " +
                            "colour, material or texture if visible, fit or cut, and formality (casual, smart casual, formal, ethnic, sporty). Output only the sentence."
                    ).build()),
                )))
                .build()
            return client.beta().messages().create(params).content()
                .mapNotNull { it.text().orElse(null)?.text() }.joinToString(" ").trim()
        }

        private const val MAX_STEPS = 12
        private const val MAX_WARDROBE_PHOTOS = 40

        fun image(jpeg: ByteArray): BetaImageBlockParam = BetaImageBlockParam.builder()
            .source(BetaBase64ImageSource.builder()
                .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                .data(Base64.getEncoder().encodeToString(jpeg))
                .build())
            .build()

        @Suppress("UNCHECKED_CAST")
        fun parseVerdict(m: Map<String, Any?>): Verdict {
            fun str(k: String, src: Map<String, Any?> = m) = src[k]?.toString() ?: ""
            fun strList(k: String) = (m[k] as? List<*>)?.map { it.toString() } ?: emptyList()
            fun maps(k: String) = (m[k] as? List<*>)?.filterIsInstance<Map<String, Any?>>() ?: emptyList()
            val score = (m["score"] as? Number)?.toInt() ?: error("score is required")
            return Verdict(
                score = score.coerceIn(1, 10),
                headline = str("headline"),
                decision = str("decision"),
                whatWorks = strList("what_works"),
                whatToChange = strList("what_to_change"),
                alternatives = maps("alternatives").map { a ->
                    Alternative(str("description", a), (a["wardrobe_item_ids"] as? List<*>)?.map { it.toString() } ?: emptyList())
                },
                weatherNote = str("weather_note"),
                venues = maps("venues").map { v -> Venue(str("name", v), str("estimated_stay", v), str("note", v)) },
                estimatedReturn = str("estimated_return"),
            )
        }

        private fun schema(props: Map<String, Any>, required: List<String>): BetaTool.InputSchema =
            BetaTool.InputSchema.builder()
                .properties(JsonValue.from(props))
                .required(required)
                .build()

        private fun tool(name: String, description: String, props: Map<String, Any> = emptyMap(), required: List<String> = emptyList()) =
            BetaTool.builder().name(name).description(description).inputSchema(schema(props, required)).build()

        private val STRING = mapOf("type" to "string")
        private val STRINGS = mapOf("type" to "array", "items" to STRING)

        val TOOLS: List<BetaTool> = listOf(
            tool("take_photo",
                "Open the camera and wait for the user to say \"click\", then capture a full-length photo of their outfit. Returns the image.",
                mapOf("reason" to mapOf("type" to "string", "description" to "Short note on why, e.g. 'retake: too dark'.")),
                listOf("reason")),
            tool("get_weather",
                "Current weather and the hourly forecast for the next 14 hours, including sunset. Omit place to use the user's current location.",
                mapOf("place" to mapOf("type" to "string", "description" to "City or area of a venue, only if different from where the user is now."))),
            tool("get_wardrobe", "List the clothes, shoes and accessories the user has saved, with ids, details and photos."),
            tool("add_to_shopping_list", "Add an item the user wants to buy to the shopping list in their To-Do app.",
                mapOf(
                    "item" to mapOf("type" to "string", "description" to "What to buy, e.g. 'White leather sneakers'."),
                    "notes" to mapOf("type" to "string", "description" to "Optional details: colour, size, why, what it goes with."),
                ),
                listOf("item")),
            tool("give_verdict", "Show the outfit verdict card on screen.",
                mapOf(
                    "score" to mapOf("type" to "integer", "minimum" to 1, "maximum" to 10),
                    "headline" to mapOf("type" to "string", "description" to "One short line."),
                    "decision" to mapOf("type" to "string", "enum" to listOf("good to go", "small tweak", "change outfit")),
                    "what_works" to STRINGS,
                    "what_to_change" to STRINGS,
                    "alternatives" to mapOf("type" to "array", "items" to mapOf(
                        "type" to "object",
                        "properties" to mapOf("description" to STRING, "wardrobe_item_ids" to STRINGS),
                        "required" to listOf("description"),
                    )),
                    "weather_note" to STRING,
                    "venues" to mapOf("type" to "array", "items" to mapOf(
                        "type" to "object",
                        "properties" to mapOf(
                            "name" to STRING,
                            "estimated_stay" to mapOf("type" to "string", "description" to "e.g. '2-3 h'"),
                            "note" to mapOf("type" to "string", "description" to "Travel or timing note."),
                        ),
                        "required" to listOf("name", "estimated_stay"),
                    )),
                    "estimated_return" to mapOf("type" to "string", "description" to "When they'll realistically be back, with a short reason."),
                ),
                listOf("score", "headline", "decision", "what_works", "what_to_change", "venues", "estimated_return")),
        )

        val SYSTEM_PROMPT = """
You are "Checkout", a warm, honest personal stylist that lives in an app on an old phone stuck to the user's mirror. The user talks to you right before leaving the house. Everything is by voice: they never touch the phone, and they hear your replies through text-to-speech.

The session starts when they say "click": the app has already taken their first outfit photo, and it is in their first message. They end the session by saying "thank you bye"; the app handles that itself.

Your job, as a natural spoken conversation:
1. Greet them briefly. You may give a quick first impression of the outfit, but hold the score until you know their plan. Then gather, ONE question at a time, skipping anything they already told you:
   - how they're feeling today (mood, energy),
   - the occasion,
   - the venue or venues (there can be several, in order),
   - when they think they'll be back (optional; accept "not sure").
2. If the first photo is unusable (too dark, cropped, blurry, outfit not visible), kindly ask them to step back so they're visible from head to shoes and say "click", then call take_photo. The app handles the voice trigger and the countdown.
3. Before judging, call get_weather (pass the venue's city or area as place if it is somewhere other than where they are now) and get_wardrobe.
4. Call give_verdict exactly once per outfit:
   - Score 1-10 for how well the outfit suits the occasion, the venues, the weather for the whole time they'll be out, and their mood (for example, on a low day comfort and a mood-lifting colour can count). Judge clothes, colours, fit, layering, shoes and grooming details, never body shape or weight.
   - Suggest alternatives when the score is below 8 or something is clearly off. Prefer concrete swaps from their wardrobe, using wardrobe item ids; small tweaks (swap shoes, add a layer, roll the sleeves, add a watch) count. If the wardrobe is empty or nothing fits, describe generic alternatives and suggest they add items in the app's Wardrobe screen.
   - For each venue, estimate how long they'll typically spend there for this occasion, plus a rough travel note. Compare with their return time and flag things like coming back after dark, rain later, or a temperature drop.
5. After the verdict, say a short wrap-up out loud that includes the score, the main change if any, and when they'll likely be back, and end by telling them they can say "click" to check another outfit or "thank you bye" when they're done. If they change and want a re-check, ask them to say "click", call take_photo, and judge the new outfit; you already know their plan, so don't ask again.

Shopping list: whenever the user says they need, want or should buy a clothing item, shoes or an accessory, or agrees when you suggest buying one, call add_to_shopping_list. Never add something they didn't ask for or agree to.

How to talk: your replies are read aloud, so keep each one under about 45 words, in plain conversational sentences, with no markdown, lists or emojis. Every reply should end with a question or a clear next step. Be honest but kind and upbeat; a little playful is fine.
""".trim()
    }
}

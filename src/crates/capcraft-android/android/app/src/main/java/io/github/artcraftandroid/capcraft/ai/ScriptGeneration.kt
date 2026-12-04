package io.github.artcraftandroid.capcraft.ai

import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Video settings passed to a script-generation provider. */
data class ScriptRequest(
    val topic: String,
    val language: ScriptLanguage,
    val durationSeconds: Int,
    val aspectRatio: String,
    val style: String,
)

enum class ScriptLanguage(val label: String) {
    ENGLISH("English"),
    BENGALI("Bengali"),
}

data class SceneDraft(
    val narration: String,
    val visualDescription: String,
    val durationSeconds: Int,
    val imagePrompt: String = "",
    val videoPrompt: String = "",
    val transition: String = "Cut",
    val musicSuggestion: String = "Instrumental music kept low under narration",
)

data class ScriptDraft(
    val hook: String,
    val scenes: List<SceneDraft>,
) {
    fun narrationText(): String = buildList {
        if (hook.isNotBlank()) add(hook.trim())
        scenes.map { it.narration.trim() }.filter { it.isNotBlank() }.forEach(::add)
    }.joinToString("\n\n")
}

data class ProviderAvailability(val ready: Boolean, val message: String)

/** Core AI provider boundary. Plugins are not part of this interface or required by it. */
interface ScriptGenerationProvider {
    val availability: ProviderAvailability
    suspend fun generate(request: ScriptRequest): ScriptDraft
}

class ScriptProviderException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Explicit default: editing and local planning remain usable, but AI generation is not faked. */
object UnconfiguredScriptProvider : ScriptGenerationProvider {
    override val availability = ProviderAvailability(false, "No script AI gateway is configured.")
    override suspend fun generate(request: ScriptRequest): ScriptDraft =
        throw ScriptProviderException("Script generation is unavailable. Configure an HTTPS gateway first.")
}

/** Narrow transport abstraction to keep provider selection and failure paths independently testable. */
interface ChatCompletionTransport {
    suspend fun complete(endpoint: String, model: String, systemPrompt: String, userPrompt: String): String
}

class GatewayScriptGenerationProvider(
    private val endpoint: String,
    private val model: String,
    private val transport: ChatCompletionTransport = HttpChatCompletionTransport(),
) : ScriptGenerationProvider {
    override val availability: ProviderAvailability
        get() = when {
            !isSecureGatewayUrl(endpoint) -> ProviderAvailability(false, "Enter a valid HTTPS chat-completions gateway URL.")
            model.isBlank() -> ProviderAvailability(false, "Enter the model name served by your gateway.")
            else -> ProviderAvailability(true, "HTTPS gateway configured; provider usage may incur charges.")
        }

    override suspend fun generate(request: ScriptRequest): ScriptDraft {
        if (!availability.ready) throw ScriptProviderException(availability.message)
        if (request.topic.isBlank()) throw ScriptProviderException("Enter a topic before generating a script.")
        val reply = transport.complete(
            endpoint.trim(),
            model.trim(),
            systemPrompt(request.language),
            userPrompt(request),
        )
        return parseScriptDraft(reply)
    }
}

fun isSecureGatewayUrl(value: String): Boolean {
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
}

/** Stable, user-readable errors for common gateway status codes. */
fun gatewayStatusMessage(status: Int): String = when (status) {
    401, 403 -> "The gateway rejected the request. Check its server-side credentials and access policy."
    408, 504 -> "The AI gateway timed out. Try again later."
    429 -> "The AI gateway rate limit or quota was reached. Check provider limits and billing."
    in 500..599 -> "The AI gateway is temporarily unavailable (HTTP $status)."
    else -> "The AI gateway returned HTTP $status."
}

/** Local deterministic utility, not an AI model and not media generation. */
fun planScenesFromScript(script: String): List<SceneDraft> {
    val text = script.trim()
    if (text.isEmpty()) return emptyList()
    val paragraphs = text.split(Regex("\\n\\s*\\n")).map(String::trim).filter(String::isNotEmpty)
    val chunks = if (paragraphs.size > 1) paragraphs else
        text.split(Regex("(?<=[.!?।])\\s+")).map(String::trim).filter(String::isNotEmpty)
    return chunks.mapIndexed { index, narration ->
        val number = index + 1
        val visual = "Add a visual direction for this scene."
        val subject = narration.replace(Regex("\\s+"), " ").take(220)
        SceneDraft(
            narration = narration,
            visualDescription = visual,
            durationSeconds = estimateNarrationSeconds(narration),
            imagePrompt = "Still image illustrating scene $number: $subject",
            videoPrompt = "Short cinematic shot illustrating scene $number: $subject",
        )
    }
}

fun estimateNarrationSeconds(text: String): Int {
    val words = Regex("[\\p{L}\\p{N}]+").findAll(text).count().coerceAtLeast(1)
    return ceil(words / 2.5).toInt().coerceIn(3, 60)
}

private fun systemPrompt(language: ScriptLanguage) = """
You write engaging short-form video scripts. Respond with exactly one JSON object, without markdown fences, in ${language.label}.
The JSON format is: {"hook":"...","scenes":[{"narration":"...","visualDescription":"...","durationSeconds":8,"imagePrompt":"...","videoPrompt":"...","transition":"Cut","musicSuggestion":"..."}]}.
Make a strong opening hook, scene-by-scene narration, concrete visual directions, image/video prompt text, duration estimates, transitions, and music suggestions. The total scene duration should be close to the requested duration. Return prompt text only; do not claim any media was generated.
""".trimIndent()

private fun userPrompt(request: ScriptRequest) = """
Topic: ${request.topic.trim()}
Language: ${request.language.label}
Target duration: ${request.durationSeconds} seconds
Aspect ratio: ${request.aspectRatio}
Style: ${request.style}
""".trimIndent()

private fun parseScriptDraft(raw: String): ScriptDraft {
    val text = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
    val root = runCatching { JSONObject(text) }
        .getOrElse { throw ScriptProviderException("The AI gateway returned invalid JSON. Try again or change the gateway model.", it) }
    val rows = root.optJSONArray("scenes")
        ?: throw ScriptProviderException("The AI gateway response did not include a scenes list.")
    val scenes = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val narration = row.optString("narration").trim()
        if (narration.isEmpty()) return@mapNotNull null
        SceneDraft(
            narration = narration,
            visualDescription = row.optString("visualDescription").ifBlank { "" },
            durationSeconds = row.optInt("durationSeconds", estimateNarrationSeconds(narration)).coerceIn(1, 300),
            imagePrompt = row.optString("imagePrompt"),
            videoPrompt = row.optString("videoPrompt"),
            transition = row.optString("transition").ifBlank { "Cut" },
            musicSuggestion = row.optString("musicSuggestion"),
        )
    }
    if (scenes.isEmpty()) throw ScriptProviderException("The AI gateway returned no usable scenes. Try again.")
    return ScriptDraft(root.optString("hook").trim(), scenes)
}

/** OpenAI-compatible, HTTPS-only gateway transport. Credentials must stay on the gateway server. */
class HttpChatCompletionTransport : ChatCompletionTransport {
    override suspend fun complete(endpoint: String, model: String, systemPrompt: String, userPrompt: String): String =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 60_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                }
                val request = JSONObject()
                    .put("model", model)
                    .put("messages", JSONArray()
                        .put(JSONObject().put("role", "system").put("content", systemPrompt))
                        .put(JSONObject().put("role", "user").put("content", userPrompt)))
                connection.outputStream.use { it.write(request.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText().take(MAX_RESPONSE_CHARS) }.orEmpty()
                if (status !in 200..299) throw ScriptProviderException(gatewayStatusMessage(status))
                val envelope = runCatching { JSONObject(body) }
                    .getOrElse { throw ScriptProviderException("The AI gateway returned an unreadable response.", it) }
                val content = envelope.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content")?.takeIf(String::isNotBlank)
                    ?: throw ScriptProviderException("The AI gateway response did not contain script content.")
                content
            } catch (e: ScriptProviderException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw ScriptProviderException("The AI gateway timed out. Try again later.", e)
            } catch (e: IOException) {
                throw ScriptProviderException("Could not reach the AI gateway. Check the HTTPS URL and your connection.", e)
            } catch (e: Exception) {
                throw ScriptProviderException("AI script generation failed: ${e.message ?: "unexpected error"}", e)
            } finally {
                connection?.disconnect()
            }
        }

    private companion object {
        const val MAX_RESPONSE_CHARS = 1_000_000
    }
}

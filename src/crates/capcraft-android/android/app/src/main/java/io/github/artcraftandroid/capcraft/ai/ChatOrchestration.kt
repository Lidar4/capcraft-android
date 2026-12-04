package io.github.artcraftandroid.capcraft.ai

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A persisted conversational turn. Attachments are references only; files remain user-owned. */
data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: ChatRole,
    val text: String,
    val attachment: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

enum class ChatRole { USER, ASSISTANT, SYSTEM }

data class Conversation(
    val id: String,
    val title: String,
    val messages: List<ChatMessage>,
    val updatedAt: Long,
)

/** Small JSON-backed history store; no credentials or provider responses are written here. */
class ConversationStore(private val preferences: SharedPreferences) {
    private val key = "conversations.v1"

    fun list(): List<Conversation> = runCatching {
        val rows = JSONArray(preferences.getString(key, "[]"))
        (0 until rows.length()).mapNotNull { parse(rows.optJSONObject(it)) }
            .sortedByDescending { it.updatedAt }
    }.getOrDefault(emptyList())

    fun create(): Conversation = Conversation(UUID.randomUUID().toString(), "New conversation", emptyList(), System.currentTimeMillis())

    fun save(conversation: Conversation) {
        val all = list().filterNot { it.id == conversation.id } + conversation
        val rows = JSONArray()
        all.sortedByDescending { it.updatedAt }.forEach { item ->
            rows.put(JSONObject().apply {
                put("id", item.id)
                put("title", item.title)
                put("updatedAt", item.updatedAt)
                put("messages", JSONArray().apply { item.messages.forEach { message -> put(message.toJson()) } })
            })
        }
        preferences.edit().putString(key, rows.toString()).apply()
    }

    fun delete(id: String) {
        val rows = JSONArray()
        list().filterNot { it.id == id }.forEach { item ->
            rows.put(JSONObject().apply {
                put("id", item.id); put("title", item.title); put("updatedAt", item.updatedAt)
                put("messages", JSONArray().apply { item.messages.forEach { put(it.toJson()) } })
            })
        }
        preferences.edit().putString(key, rows.toString()).apply()
    }

    private fun parse(row: JSONObject?): Conversation? {
        if (row == null) return null
        val messages = row.optJSONArray("messages") ?: JSONArray()
        return Conversation(
            id = row.optString("id").takeIf { it.isNotBlank() } ?: return null,
            title = row.optString("title", "Conversation"),
            messages = (0 until messages.length()).mapNotNull { parseMessage(messages.optJSONObject(it)) },
            updatedAt = row.optLong("updatedAt", 0L),
        )
    }

    private fun parseMessage(row: JSONObject?): ChatMessage? = row?.let {
        ChatMessage(
            id = it.optString("id").ifBlank { UUID.randomUUID().toString() },
            role = runCatching { ChatRole.valueOf(it.optString("role")) }.getOrDefault(ChatRole.SYSTEM),
            text = it.optString("text"),
            attachment = it.optString("attachment").takeIf(String::isNotBlank),
            createdAt = it.optLong("createdAt", 0L),
        )
    }

    private fun ChatMessage.toJson() = JSONObject().apply {
        put("id", id); put("role", role.name); put("text", text); put("createdAt", createdAt)
        if (attachment != null) put("attachment", attachment)
    }
}

enum class ChatIntent { SCRIPT, CAPTIONS, VOICE, SCENE_PLAN, UNKNOWN }

data class ChatRoute(val intent: ChatIntent, val language: ScriptLanguage, val clarification: String? = null)

/** Intent routing is deliberately conservative: it only invokes a capability when requested. */
object ChatIntentRouter {
    fun route(text: String): ChatRoute {
        val value = text.trim()
        val bengali = Regex("[\\u0980-\\u09FF]").containsMatchIn(value)
        val lower = value.lowercase()
        val intent = when {
            listOf("script", "স্ক্রিপ্ট", "story", "গল্প", "video", "ভিডিও").any { it in lower || it in value } -> ChatIntent.SCRIPT
            listOf("caption", "subtitle", "ক্যাপশন", "সাবটাইটেল").any { it in lower || it in value } -> ChatIntent.CAPTIONS
            listOf("voice", "tts", "ভয়েস", "ভয়েস", "কণ্ঠ").any { it in lower || it in value } -> ChatIntent.VOICE
            listOf("scene", "দৃশ্য", "storyboard", "শট").any { it in lower || it in value } -> ChatIntent.SCENE_PLAN
            else -> ChatIntent.UNKNOWN
        }
        val clarification = if (intent == ChatIntent.SCRIPT && value.length < 8) {
            if (bengali) "ভিডিওটির বিষয় বা মূল বার্তাটি কী?" else "What should the video be about?"
        } else null
        return ChatRoute(intent, if (bengali) ScriptLanguage.BENGALI else ScriptLanguage.ENGLISH, clarification)
    }
}

fun Conversation.append(message: ChatMessage): Conversation = copy(
    title = if (title == "New conversation" && message.role == ChatRole.USER) message.text.take(42) else title,
    messages = messages + message,
    updatedAt = System.currentTimeMillis(),
)

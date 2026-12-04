package io.github.artcraftandroid.capcraft.ui.home

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ai.AiJobKind
import io.github.artcraftandroid.capcraft.ai.AiJobManager
import io.github.artcraftandroid.capcraft.ai.ChatIntent
import io.github.artcraftandroid.capcraft.ai.ChatIntentRouter
import io.github.artcraftandroid.capcraft.ai.ChatMessage
import io.github.artcraftandroid.capcraft.ai.ChatRole
import io.github.artcraftandroid.capcraft.ai.Conversation
import io.github.artcraftandroid.capcraft.ai.ConversationStore
import io.github.artcraftandroid.capcraft.ai.GatewayScriptGenerationProvider
import io.github.artcraftandroid.capcraft.ai.ScriptProviderException
import io.github.artcraftandroid.capcraft.ai.ScriptRequest
import io.github.artcraftandroid.capcraft.ai.append
import io.github.artcraftandroid.capcraft.ai.isSecureGatewayUrl
import io.github.artcraftandroid.capcraft.ui.Palette
import kotlinx.coroutines.launch

private val chatCard = Color(0xFF1C1E22)
private val chatMuted = Color(0xFFB1B3BA)

@Composable
internal fun ChatStudioContent(
    preset: AIStudioPreset? = null,
    onPresetApplied: () -> Unit = {},
    onOpenProject: (ScriptRequest, String, String, List<io.github.artcraftandroid.capcraft.ai.SceneDraft>, (Boolean) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ai_script_gateway", 0) }
    val store = remember(prefs) { ConversationStore(prefs) }
    val jobs = remember { AiJobManager() }
    val scope = rememberCoroutineScope()
    var conversations by remember { mutableStateOf(store.list()) }
    var conversation by remember { mutableStateOf(conversations.firstOrNull() ?: store.create()) }
    var draft by remember { mutableStateOf("") }
    var attachment by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var endpoint by remember { mutableStateOf(prefs.getString("endpoint", "").orEmpty()) }
    var model by remember { mutableStateOf(prefs.getString("model", "").orEmpty()) }

    LaunchedEffect(preset) {
        if (preset != null) {
            draft = preset.topic
            onPresetApplied()
        }
    }

    DisposableEffect(jobs) { onDispose { jobs.close() } }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) draft = if (draft.isBlank()) text else "$draft $text"
    }
    val attachmentPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        attachment = uri?.toString()
    }
    fun save(updated: Conversation) {
        conversation = updated
        store.save(updated)
        conversations = store.list()
    }
    fun send(text: String = draft) {
        val value = text.trim()
        if (value.isBlank() && attachment == null || busy) return
        draft = ""
        val userText = value.ifBlank { "Please use this attached media." }
        var updated = conversation.append(ChatMessage(role = ChatRole.USER, text = userText, attachment = attachment))
        attachment = null
        save(updated)
        val route = ChatIntentRouter.route(value)
        if (route.clarification != null) {
            save(updated.append(ChatMessage(role = ChatRole.ASSISTANT, text = route.clarification)))
            return
        }
        if (route.intent != ChatIntent.SCRIPT) {
            val answer = if (route.language.name == "BENGALI") {
                "এই কাজটি করতে একটি ভিডিও/প্রজেক্ট বেছে নিন এবং বিদ্যমান Editor-এর $route workflow ব্যবহার করুন। আমি কোনো ফল বানিয়ে দেখাচ্ছি না।"
            } else {
                "Attach or open a project first; the existing Editor owns $route. I will not fabricate a result here."
            }
            save(updated.append(ChatMessage(role = ChatRole.ASSISTANT, text = answer)))
            return
        }
        val endpoint = prefs.getString("endpoint", "").orEmpty()
        val model = prefs.getString("model", "").orEmpty()
        val provider = GatewayScriptGenerationProvider(endpoint, model)
        if (!provider.availability.ready) {
            save(updated.append(ChatMessage(role = ChatRole.ASSISTANT, text = provider.availability.message + " Open the planner below to configure it, or use the local editor tools.")))
            return
        }
        busy = true
        status = "Sending the brief to the configured HTTPS gateway…"
        scope.launch {
            try {
                val request = ScriptRequest(value, route.language, 30, "9:16", "Clear explainer")
                val draftResult = jobs.submit(AiJobKind.SCRIPT, timeoutMillis = 75_000) { provider.generate(request) }.await()
                val reply = "Script ready: ${draftResult.hook.ifBlank { draftResult.scenes.firstOrNull()?.narration.orEmpty() }}"
                updated = updated.append(ChatMessage(role = ChatRole.ASSISTANT, text = reply))
                save(updated)
                onOpenProject(request, draftResult.hook, draftResult.narrationText(), draftResult.scenes) { }
            } catch (failure: ScriptProviderException) {
                save(updated.append(ChatMessage(role = ChatRole.ASSISTANT, text = failure.message ?: "Script generation failed.")))
            } catch (failure: Exception) {
                save(updated.append(ChatMessage(role = ChatRole.ASSISTANT, text = "Script generation failed: ${failure.message ?: "unexpected error"}")))
            } finally { busy = false; status = null }
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF101114)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("AI Studio chat", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            ChatButton("New") { conversation = store.create(); draft = "" }
        }
        ChatField("HTTPS gateway URL", endpoint, { endpoint = it.take(500) }, "https://your-server.example/v1/chat/completions")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
            ChatField("Gateway model", model, { model = it.take(120) }, "Model name", Modifier.weight(1f))
            ChatButton("Save") {
                if (endpoint.isBlank() && model.isBlank()) {
                    prefs.edit().remove("endpoint").remove("model").apply()
                    status = "Gateway settings cleared."
                } else if (!isSecureGatewayUrl(endpoint) || model.isBlank()) {
                    status = "Use an HTTPS gateway URL and model name. Credentials stay on the gateway."
                } else {
                    prefs.edit().putString("endpoint", endpoint.trim()).putString("model", model.trim()).apply()
                    status = "Gateway settings saved."
                }
            }
        }
        if (conversations.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                conversations.take(4).forEach { old -> ChatButton(old.title.take(16)) { conversation = old } }
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (conversation.messages.isEmpty()) item { ChatBubble(ChatRole.ASSISTANT, "Tell me what video you want to make. বাংলা বা English—দুটোতেই লিখতে পারেন। Example: ‘বাংলায় ৩০ সেকেন্ডের একটি ভ্রমণ ভিডিওর স্ক্রিপ্ট বানাও।’") }
            items(conversation.messages, key = { it.id }) { message -> ChatBubble(message.role, message.text, message.attachment) }
        }
        status?.let { Text(it, color = chatMuted, fontSize = 12.sp) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.Bottom) {
            BasicTextField(
                value = draft, onValueChange = { draft = it.take(4000) },
                textStyle = androidx.compose.ui.text.TextStyle(color = Palette.Text, fontSize = 14.sp),
                cursorBrush = SolidColor(Palette.Accent),
                decorationBox = { inner -> Box(Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(10.dp)).background(chatCard).padding(12.dp)) { if (draft.isBlank()) Text("Message AI Studio…", color = chatMuted, fontSize = 13.sp); inner() } },
            )
            ChatButton("Attach") { attachmentPicker.launch("*/*") }
            ChatButton("Mic") {
                voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak your video brief")
                })
            }
            ChatButton("Send") { send() }
        }
        Text("Script requests use the configured HTTPS provider. Captions, TTS and media stay in the existing editor until a project is attached.", color = chatMuted, fontSize = 11.sp)
    }
}

@Composable
private fun ChatBubble(role: ChatRole, text: String, attachment: String? = null) {
    val user = role == ChatRole.USER
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
        Box(Modifier.clip(RoundedCornerShape(12.dp)).background(if (user) Palette.Accent.copy(alpha = .22f) else chatCard).padding(11.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(text, color = Palette.Text, fontSize = 13.sp)
                attachment?.let { Text("Attachment: $it", color = chatMuted, fontSize = 10.sp) }
            }
        }
    }
}

@Composable
private fun ChatButton(label: String, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Accent).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
        Text(label, color = Palette.OnAccent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ChatField(label: String, value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = chatMuted, fontSize = 10.sp)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = Palette.Text, fontSize = 12.sp),
            cursorBrush = SolidColor(Palette.Accent),
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().height(38.dp).clip(RoundedCornerShape(8.dp)).background(chatCard).padding(horizontal = 9.dp, vertical = 9.dp)) {
                    if (value.isBlank()) Text(hint, color = chatMuted, fontSize = 11.sp)
                    inner()
                }
            },
        )
    }
}

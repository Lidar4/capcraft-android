package io.github.artcraftandroid.capcraft.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ai.AiJobKind
import io.github.artcraftandroid.capcraft.ai.AiJobManager
import io.github.artcraftandroid.capcraft.ai.GatewayScriptGenerationProvider
import io.github.artcraftandroid.capcraft.ai.SceneDraft
import io.github.artcraftandroid.capcraft.ai.ScriptDraft
import io.github.artcraftandroid.capcraft.ai.ScriptLanguage
import io.github.artcraftandroid.capcraft.ai.ScriptProviderException
import io.github.artcraftandroid.capcraft.ai.ScriptRequest
import io.github.artcraftandroid.capcraft.ai.UnconfiguredMediaGenerationProvider
import io.github.artcraftandroid.capcraft.ai.planScenesFromScript
import io.github.artcraftandroid.capcraft.core.SpeechModel
import io.github.artcraftandroid.capcraft.core.captionModels
import io.github.artcraftandroid.capcraft.core.voiceModels
import io.github.artcraftandroid.capcraft.ui.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class AIStudioPreset(
    val title: String,
    val style: String,
    val durationSeconds: Int,
    val aspectRatio: String,
    val language: ScriptLanguage = ScriptLanguage.ENGLISH,
    val topic: String = "",
)

internal val AI_STUDIO_PRESETS = listOf(
    AIStudioPreset("Quick explainer", "Clear explainer", 30, "9:16", topic = "Explain a useful idea in a few scenes"),
    AIStudioPreset("Product story", "Product showcase", 30, "9:16", topic = "Introduce a product and its main benefit"),
    AIStudioPreset("Travel short", "Cinematic travel", 60, "9:16", topic = "A place worth visiting"),
    AIStudioPreset("Landscape feature", "Documentary", 60, "16:9", topic = "A short documentary story"),
)

private val studioBackground = Color(0xFF101114)
private val studioCard = Color(0xFF1C1E22)
private val studioBorder = Color(0xFF34373D)
private val studioMuted = Color(0xFFB1B3BA)

private fun sceneNarrationSource(script: String, hook: String): String {
    val trimmed = script.trim()
    val opening = hook.trim()
    return when {
        opening.isEmpty() -> trimmed
        trimmed == opening -> ""
        trimmed.startsWith("$opening\n") -> trimmed.removePrefix(opening).trim()
        else -> trimmed
    }
}

@Composable
internal fun AIStudioContent(
    preset: AIStudioPreset?,
    onPresetApplied: () -> Unit,
    onOpenProject: (ScriptRequest, String, String, List<SceneDraft>, (Boolean) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("ai_script_gateway", 0) }
    val scope = rememberCoroutineScope()
    val jobs = remember { AiJobManager() }
    var topic by remember { mutableStateOf("") }
    var language by remember { mutableStateOf(ScriptLanguage.ENGLISH) }
    var duration by remember { mutableStateOf(30) }
    var aspectRatio by remember { mutableStateOf("9:16") }
    var style by remember { mutableStateOf("Clear explainer") }
    var endpoint by remember { mutableStateOf(preferences.getString("endpoint", "").orEmpty()) }
    var model by remember { mutableStateOf(preferences.getString("model", "").orEmpty()) }
    var hook by remember { mutableStateOf("") }
    var script by remember { mutableStateOf("") }
    var scenes by remember { mutableStateOf<List<SceneDraft>>(emptyList()) }
    var generating by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf(false) }
    var openingProject by remember { mutableStateOf(false) }
    var localModels by remember { mutableStateOf<List<SpeechModel>>(emptyList()) }
    var modelStatus by remember { mutableStateOf("Checking local speech models…") }

    DisposableEffect(jobs) {
        onDispose { jobs.close() }
    }

    LaunchedEffect(preset) {
        if (preset != null) {
            topic = preset.topic
            language = preset.language
            duration = preset.durationSeconds
            aspectRatio = preset.aspectRatio
            style = preset.style
            preview = false
            onPresetApplied()
        }
    }

    LaunchedEffect(Unit) {
        val result = withContext(Dispatchers.IO) { runCatching { captionModels() + voiceModels() } }
        result.onSuccess { models ->
            localModels = models
            val installed = models.count { it.downloaded }
            modelStatus = if (models.isEmpty()) {
                "No local speech models are available yet."
            } else {
                "$installed of ${models.size} local speech models installed. Models are downloaded only from the editor when you choose one."
            }
        }.onFailure {
            modelStatus = "Local speech model status is unavailable until the editing engine is initialized."
        }
    }

    val provider = remember(endpoint, model) { GatewayScriptGenerationProvider(endpoint, model) }
    val request = ScriptRequest(topic.trim(), language, duration, aspectRatio, style)
    val canOpen = script.isNotBlank()

    if (preview) {
        ProjectPreview(
            request = request,
            hook = hook,
            script = script,
            scenes = scenes,
            onBack = { preview = false },
            openingProject = openingProject,
            onOpenProject = {
                if (!openingProject) {
                    openingProject = true
                    onOpenProject(request, hook, script, scenes) { succeeded ->
                        if (!succeeded) openingProject = false
                    }
                }
            },
        )
        return
    }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Plan a video", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Write and shape a script here, then review it before opening a project in CapCraft’s existing editor.", color = studioMuted, fontSize = 13.sp)

        SectionCard("Video brief") {
            StudioField("Topic", topic, { topic = it.take(500) }, "What should the video be about?")
            ChoiceGroup("Language", listOf("English" to (language == ScriptLanguage.ENGLISH), "বাংলা" to (language == ScriptLanguage.BENGALI))) {
                language = if (it == "বাংলা") ScriptLanguage.BENGALI else ScriptLanguage.ENGLISH
            }
            ChoiceGroup("Target duration", listOf(15, 30, 60, 90).map { "$it sec" to (duration == it) }) {
                duration = it.removeSuffix(" sec").toInt()
            }
            ChoiceGroup("Format", listOf("Vertical · 9:16" to (aspectRatio == "9:16"), "Landscape · 16:9" to (aspectRatio == "16:9"))) {
                aspectRatio = if (it.contains("16:9")) "16:9" else "9:16"
            }
            ChoiceGroup("Style", listOf("Clear explainer", "Cinematic travel", "Documentary", "Product showcase").map { it to (style == it) }) {
                style = it
            }
        }

        SectionCard("Script generation provider") {
            val statusText = if (provider.availability.ready) "HTTPS gateway URL and model are set; server-side access will be checked on generation." else provider.availability.message
            Text(statusText, color = if (provider.availability.ready) Palette.Accent else studioMuted, fontSize = 12.sp)
            StudioField("HTTPS chat-completions gateway URL", endpoint, { endpoint = it.take(500) }, "https://your-server.example/v1/chat/completions")
            StudioField("Gateway model", model, { model = it.take(120) }, "Model name supplied by your gateway")
            ActionButton("Save gateway settings", enabled = true) {
                if (endpoint.isBlank() && model.isBlank()) {
                    preferences.edit().remove("endpoint").remove("model").apply()
                    notice = "Gateway settings cleared. Script generation is unavailable until a gateway is configured."
                    error = null
                } else if (!provider.availability.ready) {
                    error = provider.availability.message
                    notice = null
                } else {
                    preferences.edit().putString("endpoint", endpoint.trim()).putString("model", model.trim()).apply()
                    notice = "Gateway URL and model saved. No API credential is stored in CapCraft."
                    error = null
                }
            }
            Text("Use a gateway you trust. CapCraft sends the topic and script brief to this HTTPS endpoint; provider credentials must remain on the gateway server. The gateway/provider may charge for use. CapCraft does not generate images or video from these prompts.", color = studioMuted, fontSize = 11.sp)
        }

        ActionButton("Generate script with configured AI", enabled = !generating && provider.availability.ready && topic.isNotBlank()) {
            error = null
            notice = null
            generating = true
            scope.launch {
                try {
                    val draft: ScriptDraft = jobs.submit(AiJobKind.SCRIPT, timeoutMillis = 75_000) {
                        progress(0f, "Contacting gateway")
                        val result = provider.generate(request)
                        progress(1f, "Script received")
                        result
                    }.await()
                    hook = draft.hook
                    scenes = draft.scenes
                    script = draft.narrationText()
                    notice = "Script returned by the configured gateway. Review and edit it before opening the editor."
                } catch (failure: ScriptProviderException) {
                    error = failure.message ?: "Script generation failed."
                } catch (failure: Exception) {
                    error = "Script generation failed: ${failure.message ?: "unexpected error"}"
                } finally {
                    generating = false
                }
            }
        }
        if (generating) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text("Waiting for gateway response…", color = studioMuted, fontSize = 12.sp)
        }
        error?.let { StatusMessage(it, error = true) }
        notice?.let { StatusMessage(it, error = false) }
        if (!provider.availability.ready) {
            Text("No AI provider is configured. Script editing, local scene planning, captions, and voice tools remain available without an API account.", color = studioMuted, fontSize = 12.sp)
        }
        SectionCard("Image and video generation") {
            val mediaStatus = UnconfiguredMediaGenerationProvider.status
            Text(mediaStatus.message, color = studioMuted, fontSize = 12.sp)
            Text(mediaStatus.capabilities.costDisclosure, color = studioMuted, fontSize = 11.sp)
        }
        SectionCard("Local speech models") {
            Text(modelStatus, color = studioMuted, fontSize = 12.sp)
            if (localModels.isNotEmpty()) {
                localModels.groupBy { it.family }.forEach { (family, models) ->
                    val ready = models.count { it.downloaded }
                    Text(
                        "${family.replaceFirstChar { it.uppercase() }} · $ready/${models.size} ready",
                        color = if (ready > 0) Palette.Accent else studioMuted,
                        fontSize = 12.sp,
                    )
                }
            }
            Text(
                "Whisper models provide on-device transcription and captions. Voice models provide on-device TTS. Model size and download controls remain in the existing editor workflow.",
                color = studioMuted,
                fontSize = 11.sp,
            )
        }

        SectionCard("Editable script") {
            StudioField("Opening hook", hook, {
                hook = it.take(1000)
                if (scenes.isNotEmpty()) {
                    script = buildList {
                        if (hook.isNotBlank()) add(hook.trim())
                        scenes.map { scene -> scene.narration.trim() }.filter { it.isNotBlank() }.forEach(::add)
                    }.joinToString("\n\n")
                }
            }, "A strong first line")
            StudioField("Narration and dialogue", script, { script = it.take(12_000) }, "Type or paste narration. Use blank lines to separate scenes.", minHeight = 150)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Split into scene cards", enabled = script.isNotBlank()) {
                    scenes = planScenesFromScript(sceneNarrationSource(script, hook))
                    notice = "Scene cards were split locally from your text; no AI or media generation was used."
                    error = null
                }
                ActionButton("Clear draft", enabled = script.isNotBlank() || hook.isNotBlank()) {
                    script = ""; hook = ""; scenes = emptyList(); error = null; notice = "Draft cleared."
                }
            }
            Text("Local scene splitting estimates narration time and formats editable image/video prompt text. It does not call an AI model or create media.", color = studioMuted, fontSize = 11.sp)
        }

        if (scenes.isNotEmpty()) {
            Text("Scene plan · ${scenes.size} scenes", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            scenes.forEachIndexed { index, scene ->
                SceneEditor(scene = scene, number = index + 1, onChange = { updated ->
                    scenes = scenes.toMutableList().also { it[index] = updated }
                    script = buildList {
                        if (hook.isNotBlank()) add(hook.trim())
                        scenes.map { it.narration.trim() }.filter { it.isNotBlank() }.forEach(::add)
                    }.joinToString("\n\n")
                })
            }
        }

        ActionButton("Review project", enabled = canOpen && !generating) {
            if (scenes.isEmpty()) scenes = planScenesFromScript(sceneNarrationSource(script, hook))
            preview = true
        }
        Text("Voiceover and captions use CapCraft’s existing on-device editor tools. Opening the project loads this script into its teleprompter; AI Studio does not replace the editor or claim to generate video.", color = studioMuted, fontSize = 11.sp)
    }
}

@Composable
private fun ProjectPreview(
    request: ScriptRequest,
    hook: String,
    script: String,
    scenes: List<SceneDraft>,
    onBack: () -> Unit,
    openingProject: Boolean,
    onOpenProject: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Review your video plan", color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("Nothing has been added to the editor yet. Confirm the brief and scene plan first.", color = studioMuted, fontSize = 13.sp)
        SectionCard("Project settings") {
            Text("Topic: ${request.topic.ifBlank { "Untitled video" }}", color = Palette.Text, fontSize = 14.sp)
            Text("${request.language.label} · ${request.durationSeconds} sec · ${request.aspectRatio} · ${request.style}", color = studioMuted, fontSize = 12.sp)
        }
        SectionCard("Hook and narration") {
            if (hook.isNotBlank()) Text("Hook: $hook", color = Palette.Text, fontSize = 14.sp)
            Text(script, color = Palette.Text, fontSize = 13.sp)
        }
        Text("Scene plan · ${scenes.size} scenes", color = Palette.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        scenes.forEachIndexed { index, scene ->
            SectionCard("Scene ${index + 1} · ${scene.durationSeconds}s · ${scene.transition}") {
                PreviewRow("Narration", scene.narration)
                PreviewRow("Visual", scene.visualDescription)
                PreviewRow("Image prompt text", scene.imagePrompt)
                PreviewRow("Video prompt text", scene.videoPrompt)
                PreviewRow("Music", scene.musicSuggestion)
            }
        }
        Text("Prompts are text only. No image or video file is generated. Voice, transcription and subtitle workflows are available in the existing editor and run locally when their speech models are present.", color = studioMuted, fontSize = 11.sp)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionButton("Back to edit", enabled = true, onClick = onBack)
            ActionButton(if (openingProject) "Saving project…" else "Create project & open editor", enabled = script.isNotBlank() && !openingProject, onClick = onOpenProject)
        }
    }
}

@Composable
private fun SceneEditor(scene: SceneDraft, number: Int, onChange: (SceneDraft) -> Unit) {
    SectionCard("Scene $number") {
        StudioField("Narration / dialogue", scene.narration, { onChange(scene.copy(narration = it.take(3000))) }, "Scene narration")
        StudioField("Visual description / shot", scene.visualDescription, { onChange(scene.copy(visualDescription = it.take(1200))) }, "Describe what viewers should see")
        StudioField("Image-generation prompt text", scene.imagePrompt, { onChange(scene.copy(imagePrompt = it.take(1500))) }, "Text prompt only")
        StudioField("Video-generation prompt text", scene.videoPrompt, { onChange(scene.copy(videoPrompt = it.take(1500))) }, "Text prompt only")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Duration", color = studioMuted, fontSize = 12.sp)
            ActionButton("−", enabled = scene.durationSeconds > 1) { onChange(scene.copy(durationSeconds = scene.durationSeconds - 1)) }
            Text("${scene.durationSeconds}s", color = Palette.Text, fontSize = 13.sp)
            ActionButton("+", enabled = scene.durationSeconds < 300) { onChange(scene.copy(durationSeconds = scene.durationSeconds + 1)) }
        }
        ChoiceGroup("Transition", listOf("Cut", "Dissolve", "Swipe", "Zoom").map { it to (scene.transition == it) }) {
            onChange(scene.copy(transition = it))
        }
        StudioField("Music suggestion", scene.musicSuggestion, { onChange(scene.copy(musicSuggestion = it.take(500))) }, "Optional mood or music direction")
    }
}

@Composable
private fun PreviewRow(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = studioMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(value.ifBlank { "Not specified" }, color = Palette.Text, fontSize = 12.sp)
    }
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(studioCard).border(1.dp, studioBorder, RoundedCornerShape(14.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Text(title, color = Palette.Text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun StudioField(label: String, value: String, onValueChange: (String) -> Unit, hint: String, minHeight: Int = 42) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = studioMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            textStyle = androidx.compose.ui.text.TextStyle(color = Palette.Text, fontSize = 13.sp),
            cursorBrush = SolidColor(Palette.Accent),
            decorationBox = { inner ->
                Box(
                    Modifier.fillMaxWidth().height(minHeight.dp).clip(RoundedCornerShape(8.dp)).background(studioBackground)
                        .border(1.dp, studioBorder, RoundedCornerShape(8.dp)).padding(horizontal = 11.dp, vertical = 9.dp),
                    contentAlignment = Alignment.TopStart,
                ) {
                    if (value.isEmpty()) Text(hint, color = Palette.TextTertiary, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    inner()
                }
            },
            singleLine = minHeight <= 50,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ChoiceGroup(title: String, choices: List<Pair<String, Boolean>>, onSelected: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = studioMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            choices.forEach { (label, selected) ->
                ChoiceChip(label, selected) { onSelected(label) }
            }
        }
    }
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(18.dp)).background(if (selected) Palette.Accent.copy(alpha = 0.2f) else studioBackground)
            .border(1.dp, if (selected) Palette.Accent else studioBorder, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (selected) Palette.Accent else Palette.Text, fontSize = 11.sp, maxLines = 1) }
}

@Composable
private fun ActionButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(9.dp)).background(if (enabled) Palette.Accent else studioBorder)
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 13.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (enabled) Palette.OnAccent else studioMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
}

@Composable
private fun StatusMessage(text: String, error: Boolean) {
    Text(text, color = if (error) Palette.Danger else Palette.Accent, fontSize = 12.sp)
}

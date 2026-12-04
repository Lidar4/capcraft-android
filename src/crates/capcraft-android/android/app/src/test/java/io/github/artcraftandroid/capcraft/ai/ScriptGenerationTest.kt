package io.github.artcraftandroid.capcraft.ai

import java.io.File
import java.util.Properties
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ScriptGenerationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun gatewayAcceptsOnlyHttpsWithHost() {
        assertTrue(isSecureGatewayUrl("https://gateway.example/v1/chat/completions"))
        assertFalse(isSecureGatewayUrl("http://gateway.example/v1/chat/completions"))
        assertFalse(isSecureGatewayUrl("https:///missing-host"))
        assertFalse(isSecureGatewayUrl("not a URL"))
    }

    @Test
    fun unavailableProviderFailsExplicitly() = runBlocking {
        assertFalse(UnconfiguredScriptProvider.availability.ready)
        val failure = runCatching {
            UnconfiguredScriptProvider.generate(
                ScriptRequest("A topic", ScriptLanguage.ENGLISH, 30, "9:16", "Explainer"),
            )
        }.exceptionOrNull()
        assertTrue(failure is ScriptProviderException)
        assertTrue(failure?.message.orEmpty().contains("unavailable"))
    }

    @Test
    fun mediaProviderReportsUnavailableAndNeverReturnsPromptAsAnAsset() = runBlocking {
        val status = UnconfiguredMediaGenerationProvider.status
        assertFalse(status.available)
        assertFalse(status.capabilities.image)
        assertFalse(status.capabilities.video)
        val failure = runCatching {
            UnconfiguredMediaGenerationProvider.generate(
                MediaGenerationRequest(GeneratedMediaKind.VIDEO, "a river at sunrise", "9:16", 5),
            )
        }.exceptionOrNull()
        assertTrue(failure is MediaProviderUnavailableException)
        assertTrue(failure?.message.orEmpty().contains("unavailable"))
    }

    @Test
    fun gatewayErrorsExplainAuthTimeoutQuotaAndServerFailures() {
        assertTrue(gatewayStatusMessage(401).contains("server-side credentials"))
        assertTrue(gatewayStatusMessage(429).contains("quota"))
        assertTrue(gatewayStatusMessage(504).contains("timed out"))
        assertTrue(gatewayStatusMessage(503).contains("temporarily unavailable"))
    }

    @Test
    fun localScenePlanningSplitsParagraphsAndEstimatesDuration() {
        val plan = planScenesFromScript("Hello world.\n\nবাংলা গল্প শুরু।")
        assertEquals(2, plan.size)
        assertEquals("Hello world.", plan[0].narration)
        assertEquals("বাংলা গল্প শুরু।", plan[1].narration)
        assertTrue(plan.all { it.durationSeconds >= 3 })
        assertTrue(plan[0].imagePrompt.contains("Still image"))
        assertTrue(plan[0].videoPrompt.contains("Short cinematic shot"))
    }

    @Test
    fun scriptDraftBuildsTeleprompterTextWithHookFirst() {
        val draft = ScriptDraft(
            hook = "Wait for it.",
            scenes = listOf(SceneDraft("The story begins.", "A wide shot", 5)),
        )
        assertEquals("Wait for it.\n\nThe story begins.", draft.narrationText())
    }

    @Test
    fun projectStorePersistsScriptAndSceneMetadataForEditorHandoff() {
        val directory = temporary.newFolder("ai-project")
        val request = ScriptRequest("বাংলা গল্প", ScriptLanguage.BENGALI, 30, "9:16", "Documentary")
        val scenes = listOf(SceneDraft("প্রথম দৃশ্য", "নদীর দৃশ্য", 7, "still prompt", "video prompt", "Dissolve", "Soft instrumental"))

        AiProjectStore.save(directory, request, "শুরুটা", "শুরুটা\n\nপ্রথম দৃশ্য", scenes)

        assertEquals("শুরুটা\n\nপ্রথম দৃশ্য", AiProjectStore.readScript(directory))
        val plan = Properties().apply {
            File(directory, AiProjectStore.PLAN_FILE).inputStream().use { load(it) }
        }
        assertEquals("1", plan.getProperty("sceneCount"))
        assertEquals("9:16", plan.getProperty("aspectRatio"))
        assertEquals("Dissolve", plan.getProperty("scene.1.transition"))
        assertTrue(File(directory, AiProjectStore.SCRIPT_FILE).isFile)
    }
}

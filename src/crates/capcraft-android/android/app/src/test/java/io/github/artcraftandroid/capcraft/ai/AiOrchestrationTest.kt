package io.github.artcraftandroid.capcraft.ai

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiOrchestrationTest {
    @Test
    fun jobReportsProgressAndCompletes() = runBlocking {
        AiJobManager().use { manager ->
            val handle = manager.submit(AiJobKind.SCRIPT) {
                progress(0.25f, "Generating")
                "done"
            }
            assertEquals("done", handle.await())
            val snapshot = manager.snapshots.value.getValue(handle.id)
            assertEquals(AiJobState.Succeeded, snapshot.state)
            assertEquals(1f, snapshot.progress)
        }
    }

    @Test
    fun jobCanBeCancelledWithoutBlockingTheCaller() = runBlocking {
        AiJobManager().use { manager ->
            val handle = manager.submit(AiJobKind.ASR) {
                delay(10_000)
                "unreachable"
            }
            assertTrue(manager.cancel(handle.id))
            val cancelled = runCatching { handle.await() }.exceptionOrNull()
            assertTrue(cancelled is kotlinx.coroutines.CancellationException)
            assertEquals(AiJobState.Cancelled, manager.snapshots.value.getValue(handle.id).state)
        }
    }

    @Test
    fun timeoutFailsTheJob() = runBlocking {
        AiJobManager().use { manager ->
            val handle = manager.submit(AiJobKind.TTS, timeoutMillis = 20) { delay(200); Unit }
            val failure = runCatching { handle.await() }.exceptionOrNull()
            assertTrue(failure is kotlinx.coroutines.TimeoutCancellationException)
            assertTrue(manager.snapshots.value.getValue(handle.id).state is AiJobState.Failed)
        }
    }

    @Test
    fun retryRunsTheSameOperationAgain() = runBlocking {
        AiJobManager().use { manager ->
            var runs = 0
            val first = manager.submit(AiJobKind.MEDIA) { ++runs; error("try again") }
            runCatching { first.await() }
            val retry = manager.retry(first.id, AiJobKind.MEDIA) ?: error("retry unavailable")
            runCatching { retry.await() }
            assertEquals(2, runs)
        }
    }

    @Test
    fun modelRegistryNeverTreatsInsufficientStorageAsReady() {
        val model = AiModelRegistry.fromNative("base", "Base", "whisper", 1_000, downloaded = false)
        val registry = AiModelRegistry(listOf(model))
        assertFalse(registry.storageStatus("base", 1_100).enough)
        assertTrue(registry.storageStatus("base", 1_200).enough)
        assertEquals(AiModelFamily.WHISPER_ASR, model.family)
        assertTrue(ScriptLanguage.BENGALI in model.languages)
    }

    @Test
    fun providerManagerDoesNotAdvertiseUnconfiguredCapabilities() {
        val local = AiProviderManager.localSpeech(ttsReady = true, asrReady = false)
        val gateway = AiProviderManager.configuredGateway("http://unsafe.example", "model")
        val manager = AiProviderManager(listOf(local, gateway))
        assertTrue(manager.canUse(local.id, AiCapability.TTS))
        assertFalse(manager.canUse(local.id, AiCapability.CAPTIONS))
        assertFalse(manager.canUse(gateway.id, AiCapability.SCRIPT))
    }
}

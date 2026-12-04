package io.github.artcraftandroid.capcraft.ai

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** The user-visible category of an asynchronous AI operation. */
enum class AiJobKind { SCRIPT, TTS, ASR, CAPTIONS, HIGHLIGHTS, MEDIA, MODEL_DOWNLOAD }

data class AiJobSnapshot(
    val id: String,
    val kind: AiJobKind,
    val state: AiJobState,
    val progress: Float = 0f,
    val stage: String = "Queued",
    val error: String? = null,
)

sealed interface AiJobState {
    data object Queued : AiJobState
    data object Running : AiJobState
    data object Succeeded : AiJobState
    data object Cancelled : AiJobState
    data class Failed(val reason: String) : AiJobState
}

/** Context supplied to a job operation so native work can report progress safely. */
class AiJobContext internal constructor(
    private val onProgress: (Float, String) -> Unit,
) {
    fun progress(fraction: Float, stage: String) {
        onProgress(fraction.coerceIn(0f, 1f), stage.ifBlank { "Working" })
    }
}

class AiJobHandle<T> internal constructor(
    val id: String,
    private val result: kotlinx.coroutines.Deferred<T>,
) {
    suspend fun await(): T = result.await()
}

/**
 * Owns long-running AI work outside the Compose main thread. It deliberately knows nothing about
 * the Rust engine: TTS, ASR, script generation and optional media providers can all use it.
 */
class AiJobManager(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : AutoCloseable {
    private val running = ConcurrentHashMap<String, Job>()
    private val retryBlocks = ConcurrentHashMap<String, suspend AiJobContext.() -> Any?>()
    private val _snapshots = MutableStateFlow<Map<String, AiJobSnapshot>>(emptyMap())
    val snapshots: StateFlow<Map<String, AiJobSnapshot>> = _snapshots.asStateFlow()

    fun <T> submit(
        kind: AiJobKind,
        timeoutMillis: Long? = null,
        operation: suspend AiJobContext.() -> T,
    ): AiJobHandle<T> {
        val id = UUID.randomUUID().toString()
        @Suppress("UNCHECKED_CAST")
        retryBlocks[id] = operation as (suspend AiJobContext.() -> Any?)
        update(AiJobSnapshot(id, kind, AiJobState.Queued))
        val deferred = kotlinx.coroutines.CompletableDeferred<T>()
        val job = scope.launch {
            update(AiJobSnapshot(id, kind, AiJobState.Running, stage = "Starting"))
            val context = AiJobContext { fraction, stage ->
                val current = _snapshots.value[id] ?: return@AiJobContext
                update(current.copy(progress = fraction, stage = stage))
            }
            try {
                val value = if (timeoutMillis != null && timeoutMillis > 0) {
                    withTimeout(timeoutMillis) { operation(context) }
                } else {
                    operation(context)
                }
                deferred.complete(value)
                update(AiJobSnapshot(id, kind, AiJobState.Succeeded, 1f, "Complete"))
            } catch (cancelled: CancellationException) {
                deferred.cancel(cancelled)
                update(AiJobSnapshot(id, kind, AiJobState.Cancelled, stage = "Cancelled"))
            } catch (failure: Throwable) {
                deferred.completeExceptionally(failure)
                update(AiJobSnapshot(id, kind, AiJobState.Failed(failure.message ?: "AI job failed"), error = failure.message))
            } finally {
                running.remove(id)
            }
        }
        running[id] = job
        return AiJobHandle(id, deferred)
    }

    fun cancel(id: String): Boolean = running.remove(id)?.let { it.cancel(); true } ?: false

    /** Re-runs a failed or cancelled job with a new lifecycle id. */
    fun retry(id: String, kind: AiJobKind): AiJobHandle<Any?>? =
        retryBlocks[id]?.let { submit(kind, operation = it) }

    fun forget(id: String) {
        running[id]?.cancel()
        running.remove(id)
        retryBlocks.remove(id)
        _snapshots.value = _snapshots.value - id
    }

    private fun update(snapshot: AiJobSnapshot) {
        _snapshots.value = _snapshots.value + (snapshot.id to snapshot)
    }

    override fun close() {
        running.values.forEach(Job::cancel)
        running.clear()
        retryBlocks.clear()
        scope.coroutineContext[Job]?.cancel()
    }
}

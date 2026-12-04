package io.github.artcraftandroid.capcraft.ai

import java.io.File

/** Image and video generation are optional media capabilities, independent of script AI and plugins. */
enum class GeneratedMediaKind { IMAGE, VIDEO }

data class MediaGenerationCapabilities(
    val image: Boolean,
    val video: Boolean,
    val costDisclosure: String,
)

data class MediaProviderStatus(
    val providerName: String,
    val available: Boolean,
    val capabilities: MediaGenerationCapabilities,
    val message: String,
)

data class MediaGenerationRequest(
    val kind: GeneratedMediaKind,
    val prompt: String,
    val aspectRatio: String,
    val durationSeconds: Int? = null,
)

data class GeneratedMedia(val file: File, val kind: GeneratedMediaKind, val mimeType: String)

/** Common adapter surface for optional remote or local media models. */
interface MediaGenerationProvider {
    val status: MediaProviderStatus
    suspend fun generate(request: MediaGenerationRequest): GeneratedMedia
}

class MediaProviderUnavailableException(message: String) : Exception(message)

/** No media model is currently shipped or configured; prompt text is not treated as generated media. */
object UnconfiguredMediaGenerationProvider : MediaGenerationProvider {
    override val status = MediaProviderStatus(
        providerName = "Not configured",
        available = false,
        capabilities = MediaGenerationCapabilities(
            image = false,
            video = false,
            costDisclosure = "No provider is configured, so no generation charge can be incurred by CapCraft.",
        ),
        message = "Image and video generation are unavailable. Scene prompts are text only.",
    )

    override suspend fun generate(request: MediaGenerationRequest): GeneratedMedia =
        throw MediaProviderUnavailableException(status.message)
}

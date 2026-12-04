package io.github.artcraftandroid.capcraft.ai

/** Capabilities exposed by an AI provider. */
enum class AiCapability { SCRIPT, TTS, ASR, CAPTIONS, HIGHLIGHTS, IMAGE, VIDEO }

data class AiProviderDescriptor(
    val id: String,
    val displayName: String,
    val local: Boolean,
    val capabilities: Set<AiCapability>,
    val available: Boolean,
    val statusMessage: String,
    val estimatedCost: String = "No cost information provided",
)

/**
 * Central provider status used by AI Studio. It does not make network calls or store secrets; the
 * configured HTTPS gateway remains responsible for its own credentials.
 */
class AiProviderManager(providers: List<AiProviderDescriptor>) {
    private val byId = providers.associateBy { it.id }

    fun all(): List<AiProviderDescriptor> = byId.values.toList()

    fun available(capability: AiCapability): List<AiProviderDescriptor> =
        byId.values.filter { it.available && capability in it.capabilities }

    fun status(id: String): AiProviderDescriptor? = byId[id]

    fun canUse(providerId: String, capability: AiCapability): Boolean =
        byId[providerId]?.let { it.available && capability in it.capabilities } == true

    companion object {
        fun localSpeech(
            ttsReady: Boolean,
            asrReady: Boolean,
        ): AiProviderDescriptor = AiProviderDescriptor(
            id = "capcraft-local-speech",
            displayName = "CapCraft local speech",
            local = true,
            capabilities = buildSet {
                if (ttsReady) add(AiCapability.TTS)
                if (asrReady) {
                    add(AiCapability.ASR)
                    add(AiCapability.CAPTIONS)
                    add(AiCapability.HIGHLIGHTS)
                }
            },
            available = ttsReady || asrReady,
            statusMessage = when {
                ttsReady && asrReady -> "Local TTS and Whisper speech recognition are ready."
                ttsReady -> "Local TTS is ready; install a Whisper model for captions."
                asrReady -> "Whisper recognition is ready; install a voice model for TTS."
                else -> "Download a local speech model before using this capability."
            },
            estimatedCost = "Runs on this device; uses storage, CPU, RAM and battery.",
        )

        fun configuredGateway(endpoint: String, model: String): AiProviderDescriptor {
            val ready = isSecureGatewayUrl(endpoint) && model.isNotBlank()
            return AiProviderDescriptor(
                id = "configured-script-gateway",
                displayName = "Configured HTTPS script gateway",
                local = false,
                capabilities = if (ready) setOf(AiCapability.SCRIPT) else emptySet(),
                available = ready,
                statusMessage = if (ready) "Ready; provider billing and credentials are managed by the gateway." else "Not configured. Use an HTTPS endpoint and model name.",
                estimatedCost = "May incur provider charges; no credential is stored in CapCraft.",
            )
        }

        fun optionalMedia(provider: MediaProviderStatus): AiProviderDescriptor = AiProviderDescriptor(
            id = "optional-media-${provider.providerName.lowercase().replace(' ', '-')}",
            displayName = provider.providerName,
            local = false,
            capabilities = buildSet {
                if (provider.capabilities.image) add(AiCapability.IMAGE)
                if (provider.capabilities.video) add(AiCapability.VIDEO)
            },
            available = provider.available,
            statusMessage = provider.message,
            estimatedCost = provider.capabilities.costDisclosure,
        )
    }
}

package io.github.artcraftandroid.capcraft.ai

/** A model family exposed by the existing native speech layer. */
enum class AiModelFamily { WHISPER_ASR, KOKORO_TTS, POCKET_TTS, OTHER }

data class AiModelDescriptor(
    val id: String,
    val label: String,
    val family: AiModelFamily,
    val sizeBytes: Long,
    val downloaded: Boolean,
    val languages: Set<ScriptLanguage> = emptySet(),
    val license: String = "See the model's upstream license before redistribution.",
    val source: String? = null,
) {
    val requiredStorageBytes: Long get() = sizeBytes + sizeBytes / 5
}

data class ModelStorageStatus(
    val requiredBytes: Long,
    val availableBytes: Long,
    val enough: Boolean,
)

/**
 * Platform-neutral registry used by Android UI and tests. Native model discovery supplies the
 * descriptors; this class never downloads files and therefore cannot surprise the user with a
 * large transfer or storage use.
 */
class AiModelRegistry(private val models: List<AiModelDescriptor>) {
    fun all(): List<AiModelDescriptor> = models
    fun installed(): List<AiModelDescriptor> = models.filter { it.downloaded }
    fun byFamily(family: AiModelFamily): List<AiModelDescriptor> = models.filter { it.family == family }
    fun find(id: String): AiModelDescriptor? = models.firstOrNull { it.id == id }

    fun storageStatus(id: String, availableBytes: Long): ModelStorageStatus {
        val model = find(id) ?: error("Unknown AI model: $id")
        return ModelStorageStatus(model.requiredStorageBytes, availableBytes, availableBytes >= model.requiredStorageBytes)
    }

    companion object {
        /** Converts the real UniFFI record without depending on generated bindings in unit tests. */
        fun fromNative(
            id: String,
            label: String,
            family: String,
            sizeBytes: Long,
            downloaded: Boolean,
        ): AiModelDescriptor {
            val normalized = family.lowercase()
            val kind = when {
                normalized == "whisper" -> AiModelFamily.WHISPER_ASR
                normalized == "kokoro" -> AiModelFamily.KOKORO_TTS
                normalized == "pocket" -> AiModelFamily.POCKET_TTS
                else -> AiModelFamily.OTHER
            }
            val languages = when (kind) {
                AiModelFamily.WHISPER_ASR -> if (id.endsWith(".en")) setOf(ScriptLanguage.ENGLISH) else setOf(ScriptLanguage.ENGLISH, ScriptLanguage.BENGALI)
                AiModelFamily.KOKORO_TTS, AiModelFamily.POCKET_TTS -> setOf(ScriptLanguage.ENGLISH)
                AiModelFamily.OTHER -> emptySet()
            }
            return AiModelDescriptor(id, label, kind, sizeBytes, downloaded, languages)
        }
    }
}

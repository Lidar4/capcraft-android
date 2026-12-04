package io.github.artcraftandroid.capcraft.ai

import java.io.File
import java.util.Properties

/** App-private project sidecars used to hand an AI Studio script to the existing editor. */
object AiProjectStore {
    const val SCRIPT_FILE = "ai-script.txt"
    const val PLAN_FILE = "ai-plan.properties"

    fun save(
        projectDirectory: File,
        request: ScriptRequest,
        hook: String,
        script: String,
        scenes: List<SceneDraft>,
    ) {
        require(script.isNotBlank()) { "A script is required before opening the editor." }
        if (!projectDirectory.isDirectory && !projectDirectory.mkdirs()) {
            error("Could not create the AI project directory.")
        }
        writeAtomically(File(projectDirectory, SCRIPT_FILE), script.trim() + "\n")

        val properties = Properties().apply {
            setProperty("topic", request.topic)
            setProperty("language", request.language.name)
            setProperty("durationSeconds", request.durationSeconds.toString())
            setProperty("aspectRatio", request.aspectRatio)
            setProperty("style", request.style)
            setProperty("hook", hook)
            setProperty("sceneCount", scenes.size.toString())
            scenes.forEachIndexed { index, scene ->
                val prefix = "scene.${index + 1}."
                setProperty(prefix + "narration", scene.narration)
                setProperty(prefix + "visualDescription", scene.visualDescription)
                setProperty(prefix + "durationSeconds", scene.durationSeconds.toString())
                setProperty(prefix + "imagePrompt", scene.imagePrompt)
                setProperty(prefix + "videoPrompt", scene.videoPrompt)
                setProperty(prefix + "transition", scene.transition)
                setProperty(prefix + "musicSuggestion", scene.musicSuggestion)
            }
        }
        val plan = File(projectDirectory, PLAN_FILE)
        val temporary = File(projectDirectory, PLAN_FILE + ".tmp")
        temporary.outputStream().use { properties.store(it, "CapCraft AI Studio scene plan") }
        if (!temporary.renameTo(plan)) {
            temporary.delete()
            error("Could not save the scene plan into the project.")
        }
    }

    fun readScript(projectDirectory: File): String =
        runCatching { File(projectDirectory, SCRIPT_FILE).takeIf(File::isFile)?.readText()?.trim().orEmpty() }
            .getOrDefault("")

    private fun writeAtomically(destination: File, content: String) {
        val temporary = File(destination.parentFile, destination.name + ".tmp")
        temporary.writeText(content, Charsets.UTF_8)
        if (!temporary.renameTo(destination)) {
            temporary.delete()
            error("Could not save the script into the project.")
        }
    }
}

package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatOrchestrationTest {
    @Test
    fun routesBengaliScriptAndAsksForEssentialTopic() {
        val route = ChatIntentRouter.route("স্ক্রিপ্ট বানাও")
        assertEquals(ChatIntent.SCRIPT, route.intent)
        assertEquals(ScriptLanguage.BENGALI, route.language)
        assertTrue(route.clarification!!.contains("বিষয়"))
    }

    @Test
    fun routesEnglishScriptWithoutFabricatingProviderResult() {
        val route = ChatIntentRouter.route("Write a travel video script about Cox's Bazar")
        assertEquals(ChatIntent.SCRIPT, route.intent)
        assertEquals(ScriptLanguage.ENGLISH, route.language)
        assertEquals(null, route.clarification)
    }

    @Test
    fun conversationStorePersistsMessagesAndAttachments() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("chat-test-${System.nanoTime()}", Context.MODE_PRIVATE)
        val store = ConversationStore(preferences)
        val saved = store.create().append(ChatMessage(ChatRole.USER, "Make a video", "content://clip"))
        store.save(saved)
        val restored = store.list().single()
        assertEquals(saved.id, restored.id)
        assertEquals("content://clip", restored.messages.single().attachment)
        assertEquals("Make a video", restored.messages.single().text)
    }
}

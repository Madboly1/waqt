package com.example.glassproductivity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantConversationTest {

    @Test
    fun `history window keeps the newest entries and drops the oldest`() {
        val history = (1..AssistantConversation.HISTORY_WINDOW + 4).map { "turn$it" to "message$it" }
        val window = AssistantConversation.historyWindow(history)
        assertEquals(AssistantConversation.HISTORY_WINDOW, window.size)
        assertEquals("message5", window.first().second)
        assertEquals("message${AssistantConversation.HISTORY_WINDOW + 4}", window.last().second)
    }

    @Test
    fun `history window keeps a short conversation whole`() {
        val history = listOf("user" to "هلا", "model" to "أهلاً بيك")
        assertEquals(history, AssistantConversation.historyWindow(history))
    }

    @Test
    fun `history window skips blank entries`() {
        val history = listOf("user" to "قبل", "model" to "  ", "user" to "بعد")
        assertEquals(listOf("user" to "قبل", "user" to "بعد"), AssistantConversation.historyWindow(history))
    }

    @Test
    fun `a stored voice message replays the words that were heard`() {
        val stored = "WAQT_AUDIO:/data/user/0/com.example.glassproductivity/files/chat_audio/voice_1.aac\nعايز أظبط جدول النهارده"
        assertEquals("[رسالة صوتية] عايز أظبط جدول النهارده", AssistantConversation.storedMessageText(stored))
    }

    @Test
    fun `a stored voice message without a transcript stays a voice turn`() {
        val stored = "WAQT_AUDIO:/data/user/0/com.example.glassproductivity/files/chat_audio/voice_1.aac"
        assertEquals("[رسالة صوتية]", AssistantConversation.storedMessageText(stored))
    }

    @Test
    fun `a stored image replays its caption`() {
        assertEquals("[صورة مرفقة] خد بالك من دي", AssistantConversation.storedMessageText("WAQT_IMAGE:/tmp/a.jpg\nخد بالك من دي"))
    }

    @Test
    fun `typed text is replayed unchanged`() {
        assertEquals("كمّل الخطة", AssistantConversation.storedMessageText("كمّل الخطة"))
    }

    @Test
    fun `a voice turn without a transcript still keeps a user turn`() {
        assertTrue(AssistantConversation.voiceTurnText("   ") == "[رسالة صوتية]")
        assertEquals("[رسالة صوتية] تمام", AssistantConversation.voiceTurnText(" تمام "))
    }
}

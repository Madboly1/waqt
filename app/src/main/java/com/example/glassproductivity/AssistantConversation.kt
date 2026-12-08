package com.example.glassproductivity

/**
 * Conversation bookkeeping for the in-app assistant.
 *
 * The chat is one conversation: typed turns, images and voice messages all share the same
 * history window, and a voice turn is stored together with the words the model actually heard,
 * so the next message continues the same conversation instead of starting a new one.
 */
object AssistantConversation {
    /** Entries kept in memory and sent with each request; user and model turns count separately. */
    const val HISTORY_WINDOW = 16

    /** The tail of [history] that is sent with the next request. */
    fun historyWindow(history: List<Pair<String, String>>): List<Pair<String, String>> {
        val usable = history.filter { it.second.isNotBlank() }
        return if (usable.size <= HISTORY_WINDOW) usable else usable.takeLast(HISTORY_WINDOW)
    }

    /** How a stored message is replayed to the model on the next turn. */
    fun storedMessageText(content: String): String {
        return when {
            content.startsWith("WAQT_IMAGE:") -> "[صورة مرفقة] " + content.substringAfter("\n", "")
            content.startsWith("WAQT_AUDIO:") -> voiceTurnText(content.substringAfter("\n", ""))
            else -> content
        }
    }

    /** The user turn recorded for a voice message, so what was said stays part of the conversation. */
    fun voiceTurnText(heardTranscript: String): String {
        val heard = heardTranscript.trim()
        return if (heard.isBlank()) "[رسالة صوتية]" else "[رسالة صوتية] $heard"
    }
}

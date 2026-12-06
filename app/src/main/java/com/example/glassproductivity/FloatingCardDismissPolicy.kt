package com.example.glassproductivity

/**
 * Decides whether closing the floating reminder card also completes the task.
 *
 * The card's ✕ button only dismisses the reminder. Marking a task or habit as
 * done must be an explicit action, never a side effect of closing the card.
 */
internal object FloatingCardDismissPolicy {

    const val POMODORO_SESSION_ID = "pomodoro_session"

    fun shouldMarkCompleted(completeTask: Boolean, itemId: String, isFloatingNoteMode: Boolean): Boolean {
        if (!completeTask) return false
        if (isFloatingNoteMode) return false
        if (itemId.isBlank()) return false
        return itemId != POMODORO_SESSION_ID
    }
}

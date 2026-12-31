package app.crack.presentation

import app.crack.domain.*

sealed interface ComposerAction : AppAction {
    data class Write(val root: Long? = null, val parent: Long? = null) : ComposerAction
    data class Edit(val text: String) : ComposerAction
    data object Send : ComposerAction
    data object Discard : ComposerAction
}

data class ComposerUiState(val draft: Draft? = null, val confirmDiscard: Boolean = false)

class ComposerViewModel(
    private val publish: PublishCrack, private val conversations: ConversationRepository,
    initial: ComposerUiState = ComposerUiState()
) : FeatureViewModel<ComposerUiState>(initial) {
    internal fun reset() = replace(ComposerUiState())

    internal fun write(action: ComposerAction.Write, thread: Discussion?, member: Long?) {
        if (current.draft != null || member == null) return
        val (root, parent) = action
        if (root == null && parent != null) return
        if (root != null && (thread?.root?.id != root || !thread.canWrite(member, parent))) return
        replace(ComposerUiState(Draft(root, parent)))
    }

    internal fun edit(text: String) = update {
        val draft = it.draft
        if (draft == null || draft.closed) it else it.copy(draft = draft.edit(text))
    }

    internal fun back() {
        val draft = current.draft ?: return
        if (current.confirmDiscard || (!draft.closed && draft.text.isNotBlank())) {
            update { it.copy(confirmDiscard = !it.confirmDiscard) }
        } else reset()
    }

    internal fun discard() { if (current.confirmDiscard) reset() }
    internal fun lock(id: Long) = update {
        if (it.draft?.root == id) ComposerUiState(it.draft.copy(closed = true)) else it
    }

    // Preserve the idempotency key until the server acknowledges the operation.
    internal suspend fun sendCrack(draft: Draft) = publish(draft).also { reset() }
    internal suspend fun sendDish(draft: Draft) = conversations.answer(draft).also { reset() }
}

package app.crack.presentation

import app.crack.domain.*
import app.crack.domain.Target

sealed interface ModerationAction : AppAction {
    data class Options(val target: Target) : ModerationAction
    data class Moderate(val target: Target, val reason: String?) : ModerationAction
    data class ShowHidden(val more: Boolean = false) : ModerationAction
    data class Restore(val receipt: Receipt) : ModerationAction
}

data class ModerationUiState(
    val options: Target? = null, val hidden: List<Receipt> = emptyList(), val hiddenBefore: Long? = null
)

class ModerationViewModel(
    private val repository: ModerationRepository, private val moderate: ModeratePost,
    initial: ModerationUiState = ModerationUiState()
) : FeatureViewModel<ModerationUiState>(initial) {
    internal fun reset() = replace(ModerationUiState())
    internal fun options(target: Target?) = update { it.copy(options = target) }

    internal suspend fun hide(action: ModerationAction.Moderate) {
        moderate(action.target, action.reason)
        options(null)
    }

    internal suspend fun load(more: Boolean) {
        val page = repository.hidden(if (more) current.hiddenBefore else null)
        update { it.copy(hidden = if (more) it.hidden + page.results else page.results, hiddenBefore = page.before) }
    }

    internal suspend fun restore(receipt: Receipt) {
        repository.restore(receipt.id)
        update { old -> old.copy(hidden = old.hidden.filterNot { it.id == receipt.id }) }
    }
}

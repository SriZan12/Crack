package app.crack.presentation

import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class Screen { Starting, Welcome, Code, Home, Mine, Thread, Account, Hidden }

sealed interface AppAction {
    data object Start : AppAction
    data object Back : AppAction
    data object Retry : AppAction
    data object Dismiss : AppAction
}

typealias Dispatch = (AppAction) -> Unit

data class NavigationState(
    val screen: Screen = Screen.Starting,
    val busy: Boolean = false,
    val message: String? = null,
    val canRetry: Boolean = false,
    val threadFrom: Screen = Screen.Home,
    val profileFrom: Screen = Screen.Home
)

data class AppUiState(
    val nav: NavigationState = NavigationState(),
    val auth: AuthUiState = AuthUiState(),
    val profile: ProfileUiState = ProfileUiState(),
    val home: HomeUiState = HomeUiState(),
    val thread: ConversationUiState = ConversationUiState(),
    val composer: ComposerUiState = ComposerUiState(),
    val moderation: ModerationUiState = ModerationUiState()
)

abstract class FeatureViewModel<T>(initial: T) : ViewModel() {
    private val mutable = MutableStateFlow(initial)
    val state = mutable.asStateFlow()
    protected val current get() = state.value
    protected fun update(transform: (T) -> T) = mutable.update(transform)
    protected fun replace(value: T) { mutable.value = value }
}

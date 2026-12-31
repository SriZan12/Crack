package app.crack.presentation

import app.crack.domain.*

sealed interface AuthAction : AppAction {
    // Credentials stay out of saved UI state and generated toString().
    class Sign(val mode: AuthMode, val name: String, val password: String, val avatar: String) : AuthAction
    data object SavedCode : AuthAction
    data object Logout : AuthAction
}

data class AuthUiState(val recovery: String? = null) {
    override fun toString() = "AuthUiState(redacted)"
}

class AuthViewModel(private val account: AccountRepository, initial: AuthUiState = AuthUiState()) :
    FeatureViewModel<AuthUiState>(initial) {
    internal val signedIn get() = account.signedIn
    internal suspend fun restore() = account.me()
    internal suspend fun sign(action: AuthAction.Sign): Member {
        val result = account.authenticate(action.mode, action.name, action.password, action.avatar)
        replace(AuthUiState(result.recoveryCode))
        return result.user
    }
    internal fun clear() = replace(AuthUiState())
    internal suspend fun logout() = account.logout()
}

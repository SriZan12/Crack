package app.crack.presentation

import app.crack.domain.AccountRepository
import app.crack.domain.Member

sealed interface ProfileAction : AppAction {
    data object Open : ProfileAction
    data class Save(val name: String, val avatar: String) : ProfileAction
}

data class ProfileUiState(val user: Member? = null)

class ProfileViewModel(private val account: AccountRepository, initial: ProfileUiState = ProfileUiState()) :
    FeatureViewModel<ProfileUiState>(initial) {
    internal fun identify(user: Member?) = replace(ProfileUiState(user))
    internal suspend fun save(action: ProfileAction.Save) =
        account.update(action.name, action.avatar).also(::identify)
}
